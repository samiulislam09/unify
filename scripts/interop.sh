#!/bin/bash
# Only run on a disposable emulator. It must have no Unify pairings.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?Usage: bash scripts/interop.sh emulator-5554}
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || { echo "Use an Android Studio emulator"; exit 2; }
device() { adb -s "$serial" "$@"; }
(cd android && ./gradlew assembleDebug assembleDebugAndroidTest)
device install -r -t android/app/build/outputs/apk/debug/app-debug.apk
device install -r -t android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
cd desktop/src-tauri
cargo test --no-run --locked
invite=target/android-test.unify
[[ ! -e "$invite" ]] || { echo "An earlier test invitation still exists. Check for a running test."; exit 1; }
cargo test --locked android_loopback -- --ignored --nocapture &
server=$!
for n in {1..60}; do
  [[ -s "$invite" ]] && break
  sleep 1
done
[[ -s "$invite" ]] || { echo "Test service unavailable"; exit 1; }
device shell 'run-as com.unify mkdir -p files'
device shell 'run-as com.unify sh -c "cat > files/android-test.unify"' < "$invite"
result=$(device shell am instrument -w -e phone "${UNIFY_PHONE_TEST:-0}" -e class com.unify.InteropTest com.unify.test/androidx.test.runner.AndroidJUnitRunner)
echo "$result"
wait "$server"
grep -Fq 'OK (1 test)' <<< "$result"
