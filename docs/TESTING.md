# Verification

Run on macOS or Windows with an Android emulator or test phone. Use synthetic content. The emulator script requires Bash, adb and a fresh Android Studio emulator. It installs debug and instrumentation APKs only on the named emulator. Do not run clipboard probes on a personal device with valuable clipboard content.

```sh
(cd desktop && npm ci && npm run build && cargo test --locked --manifest-path src-tauri/Cargo.toml)
(cd android && ./gradlew testDebugUnitTest assembleDebug assembleDebugAndroidTest)
adb devices
bash scripts/interop.sh emulator-5554
```

The interop test launches an isolated host on loopback ports 46191 and 46192. A one-use test invitation reaches the emulator through adb, with automatic approval confined to Rust test code. It uses Android Keystore and an ephemeral Rust identity. A focused Android test activity copies Unicode text, Rust receives the event and sends a reply, and Android verifies the actual clipboard. Rust substitutes an in-memory sink for the native pasteboard. The test sends a 1,300,033-byte file to Android and returns it through HTTPS. The emulator deletes its test download. Local samples remain under the ignored Cargo target directory.

## Clipboard probe

Run after the script above on a disposable emulator. Test with the normal keyboard first. Then select Unify Keyboard under the emulator's system keyboard settings, repeat, and switch back. The probe verifies focus, copies sample text, returns Home, and checks whether reading remains possible for the selected mode.

```sh
adb -s emulator-5554 shell settings get secure default_input_method
adb -s emulator-5554 shell am instrument -w -e class com.unify.ProbeTest com.unify.test/androidx.test.runner.AndroidJUnitRunner
```

## Physical device checklist

Build and install using [Development](DEVELOPMENT.md). Record device model, OS version, architecture, network and outcome separately for Mac–Android, Windows–Android and Mac–Windows.

- [ ] Pair with the physical QR camera, reject an unexpected request and retry with a new QR. Confirm an expired or replayed QR fails. Match identity IDs. Check a second desktop using a .unify file.
- [ ] Confirm no content moves without approval. Reopen apps to verify Keychain, Windows credential store and Android Keystore persistence. Revoke on each side while connected and offline. Check permission toggles with queued clipboard text.
- [ ] Try private Wi-Fi, Ethernet to Wi-Fi, hotspot, multiple adapters, an address change and blocked multicast. Check auto-reconnect after sleep, Wi-Fi loss and a desktop restart. Check idle battery use and CPU over an hour.
- [ ] In Notes or Notepad copy Bengali text, emoji, multiline code and a URL. Paste on Android without opening Unify. Select the optional IME and copy from another Android app. Confirm one update and no ping-pong. Repeat with the regular keyboard and confirm the restriction. Check marked-sensitive clips, OTPs, secrets, over-limit content and simultaneous edits.
- [ ] Transfer an empty file, multiple files, a large video, duplicate names and a Unicode filename. Cancel at half progress and repeat with connectivity loss or insufficient storage. Check no partial file is published. Try the Android share sheet and desktop drag and drop.

```sh
# macOS
shasum -a 256 "/path/to/file"
# Windows PowerShell
Get-FileHash -Algorithm SHA256 -LiteralPath 'C:\path\to\file'
# Android on a test device
adb -s DEVICE_SERIAL shell sha256sum /sdcard/Download/Unify/sample.bin
```

- [ ] Deny permissions individually. Restart the foreground service, stop it from its notification, close the desktop window, quit via tray, and check opt-in login startup. Validate Android power restrictions after reboot.
- [ ] Check battery, charging, ring permission, DND suppression, app allowlist, hidden previews, notification updates, dismissal and supported replies. Verify a test cellular call shows state only. Never use emergency numbers.
- [ ] Verify no clipboard, pairing secret, notification body or key material in logs. Exercise keyboard navigation, dark mode, screen readers, scaled displays and a small phone screen.

