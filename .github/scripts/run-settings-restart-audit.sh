#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_SERIAL:?Set the serial for a clean, disposable emulator; this audit changes app settings.}"
case "$ANDROID_SERIAL" in emulator-*) ;; *) echo 'Refusing to target a non-emulator' >&2; exit 2;; esac
PKG=com.filorax.player
COMPONENT="$PKG.test/androidx.test.runner.AndroidJUnitRunner"
TEST=com.example.streamplayer.SettingsRestartAuditTest
OUT="${1:-settings-restart-results}"
mkdir -p "$OUT"
adb shell getprop ro.kernel.qemu | tr -d '\r' | grep -Fx 1 >/dev/null
phase() {
  adb shell am instrument -w -r -e class "$TEST#$1" -e restartAuditPhase "$2" "$COMPONENT" \
    | tee "$OUT/$2.txt"
  grep -Eq '^OK \(1 test\)' "$OUT/$2.txt"
  ! grep -Eq 'INSTRUMENTATION_STATUS_CODE: -[1-9]' "$OUT/$2.txt"
}
adb shell am force-stop "$PKG"
phase writeFixture write
adb shell am force-stop "$PKG"
adb shell am force-stop "$PKG.test"
if [[ -n "$(adb shell pidof "$PKG" | tr -d '\r')" ]]; then
  echo "App process did not stop" >&2
  exit 1
fi
phase verifyAfterRestart verify
