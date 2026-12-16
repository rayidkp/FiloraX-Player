#!/usr/bin/env bash
set -euo pipefail
repo=rayidkp/FiloraX-Player
tag=v1.22-beta
test "$GITHUB_REPOSITORY" = "$repo"
test "$GITHUB_REF_NAME" = filorax-beta-abi-v1.22
(cd abi-dist && sha256sum -c ABI-SHA256SUMS.txt)
release="$(gh api "repos/$repo/releases/tags/$tag")"
universal=FiloraX-Player-1.22.apk
jq -e --arg universal "$universal" '.tag_name=="v1.22-beta" and (.name=="Beta" or .name=="FiloraX Player Beta") and .prerelease and (.draft|not) and any(.assets[]; .name==$universal and .state=="uploaded")' <<< "$release" >/dev/null
release_id="$(jq -r .id <<< "$release")"
universal_id="$(jq -r --arg n "$universal" '.assets[]|select(.name==$n)|.id' <<< "$release")"
original_digest="$(jq -r --arg n "$universal" '.assets[]|select(.name==$n)|.digest' <<< "$release")"
gh api --method PATCH "repos/$repo/releases/assets/$universal_id" -f 'label=Universal (AIO) APK' >/dev/null

while IFS='|' read -r file label; do
  expected="sha256:$(sha256sum "abi-dist/$file" | awk '{print $1}')"
  existing="$(jq -r --arg n "$file" '.assets[]|select(.name==$n)|.digest' <<< "$release")"
  if [ -z "$existing" ]; then
    gh release upload "$tag" --repo "$repo" "abi-dist/$file#$label"
  else
    test "$existing" = "$expected"
  fi
  remote="$(gh api "repos/$repo/releases/$release_id/assets?per_page=100" --jq ".[]|select(.name == \"$file\")|.digest")"
  test "$remote" = "$expected"
done <<'ASSETS'
FiloraX-Player-1.22-arm64-v8a.apk|ARM64 (arm64-v8a)
FiloraX-Player-1.22-armeabi-v7a.apk|32-bit ARM (armeabi-v7a)
FiloraX-Player-1.22-x86.apk|32-bit x86
FiloraX-Player-1.22-x86_64.apk|64-bit x86 (x86_64)
FiloraX-Player-1.22-abi-source.tar.gz|Corresponding source for the ABI-specific APKs
ABI-SHA256SUMS.txt|SHA-256 checksums for ABI-specific downloads
ASSETS

jq -r .body <<< "$release" > "$RUNNER_TEMP/beta-notes.md"
if ! grep -Fq '## Choose an APK' "$RUNNER_TEMP/beta-notes.md"; then
  cat >> "$RUNNER_TEMP/beta-notes.md" <<'NOTES'

## Choose an APK

| Download | Use it for |
| --- | --- |
| **Universal (AIO)** | Includes all four supported architectures. Choose this if you’re unsure or already use the original Beta. |
| **ARM64 (arm64-v8a)** | Most modern Android phones and tablets. |
| **32-bit ARM (armeabi-v7a)** | Older devices running 32-bit ARM Android. |
| **x86** | 32-bit Intel Android environments. |
| **x86_64** | 64-bit Intel/AMD Android environments and emulators. |

Install only one APK. The smaller architecture-specific builds use a different signing certificate from the original Universal Beta, so they are **for fresh installs only**, not in-place replacements. Keep your existing install if it contains Locked Folder videos. Export those videos before making any switch.

The ABI-specific assets have their own corresponding source archive and SHA-256 file.
NOTES
fi
gh release edit "$tag" --repo "$repo" --title "FiloraX Player Beta" --notes-file "$RUNNER_TEMP/beta-notes.md"
final="$(gh api "repos/$repo/releases/tags/$tag")"
jq -e --arg n "$universal" --arg d "$original_digest" '
  .name=="FiloraX Player Beta" and (.draft|not) and .prerelease and (.body|contains("## Choose an APK")) and
  any(.assets[]; .name==$n and .digest==$d and .label=="Universal (AIO) APK") and
  ([.assets[]|select(.name|endswith(".apk"))]|length)==5
' <<< "$final" >/dev/null
