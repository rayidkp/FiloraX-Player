#!/usr/bin/env bash
# Builds only the pinned RTMP native/Java library; does not execute the fork's Gradle/scripts.
set -euo pipefail
export LC_ALL=C TZ=UTC SOURCE_DATE_EPOCH=315532800
root="$(cd "$(dirname "$0")/.." && pwd)"
ndk="$(cd "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to pinned Android NDK r28c}" && pwd)"
grep -Eq '^Pkg.Revision[[:space:]]*=[[:space:]]*28\.2\.13676358[[:space:]]*$' "$ndk/source.properties" ||
    { echo "Expected Android NDK r28c (28.2.13676358)." >&2; exit 1; }
archive="$1"
printf '%s  %s\n' c04f68f6d56be877c06596edb830aec4d9a3f13dfa2ec1b29d386958fe62ec4b "$archive" | sha256sum -c -
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
tar -xzf "$archive" --strip-components=1 -C "$work"
lib="$work/rtmp-client"
stage="$work/aar"
mkdir -p "$stage/META-INF" "$work/classes"
# Keep the original build glue, JNI package names, and sources, but add the missing
# common-page constraint and request the modern NDK's flexible-page support.
python3 - "$lib/CMakeLists.txt" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
src = p.read_text()
old = '"-Wl,-z,max-page-size=16384"'
assert src.count(old) == 1
p.write_text(src.replace(old, old + '\n                       "-Wl,-z,common-page-size=16384"'))
# Clang in NDK 28 requires the standard declaration before memcpy is used.
flv = p.parent / 'src/main/cpp/flvmuxer/xiecc_rtmp.c'
flv_src = flv.read_text()
assert '#include <string.h>' not in flv_src
flv.write_text('#include <string.h>\n' + flv_src)
PY
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    out="$work/build-$abi"
    cmake -G Ninja -S "$lib" -B "$out" \
        -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-24 \
        -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
        -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_C_FLAGS="-ffile-prefix-map=$work=/rtmp-source -ffile-prefix-map=$ndk=/android-ndk"
    cmake --build "$out" --target rtmp-jni
    install -D "$out/librtmp-jni.so" "$stage/jni/$abi/librtmp-jni.so"
done
mapfile -t sources < <(find "$lib/src/main/java" -name '*.java' -type f | sort)
javac --release 8 -d "$work/classes" "${sources[@]}"
jar --create --date=1980-01-01T00:00:02Z --file "$stage/classes.jar" -C "$work/classes" .
cat > "$stage/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.antmedia.rtmp_client">
  <uses-sdk android:minSdkVersion="24" />
</manifest>
XML
cp "$work/LICENSE" "$stage/META-INF/RTMP-APACHE-2.0.txt"
cp "$lib/src/main/cpp/librtmp/COPYING" "$stage/META-INF/RTMP-LGPL-2.1.txt"
python3 - "$stage" "$root/app/build/rtmp-qa" <<'PY'
from pathlib import Path
import hashlib
import struct
import sys
import zipfile

stage, dest = map(Path, sys.argv[1:])
for f in sorted(stage.glob("jni/*/*.so")):
    data = f.read_bytes()
    assert data.startswith(b'\x7fELF') and data[5] == 1, f
    is64 = data[4] == 2
    e = struct.unpack_from('<HHIQQQIHHHHHH' if is64 else '<HHIIIIIHHHHHH', data, 16)
    loads = relro = 0
    for i in range(e[9]):
        ph = struct.unpack_from('<IIQQQQQQ' if is64 else '<IIIIIIII', data, e[4] + i * e[8])
        p_type = ph[0]
        offset, vaddr, memsz, align = (ph[2], ph[3], ph[6], ph[7]) if is64 else (ph[1], ph[2], ph[5], ph[7])
        if p_type == 1:
            loads += 1
            assert align >= 16384 and (vaddr - offset) % 16384 == 0, (f, ph)
        elif p_type == 0x6474e552:
            relro += 1
            assert (vaddr + memsz) % 16384 == 0, (f, ph)
    assert loads >= 2 and relro == 1, f

dest.mkdir(parents=True, exist_ok=True)
tmp = dest / 'rtmp-client.aar.tmp'
with zipfile.ZipFile(tmp, 'w') as z:
    for f in sorted(stage.rglob('*')):
        if f.is_file():
            entry = zipfile.ZipInfo(f.relative_to(stage).as_posix(), (1980, 1, 1, 0, 0, 2))
            z.writestr(entry, f.read_bytes())
digest = hashlib.sha256(tmp.read_bytes()).hexdigest()
tmp.replace(dest / 'rtmp-client.aar')
(dest / 'rtmp-client.aar.sha256').write_text(digest + '\n')
print(f'{digest}  {dest / "rtmp-client.aar"}')
PY
cp "$archive" "$root/app/build/rtmp-qa/rtmp-corresponding-source.tar.gz"
