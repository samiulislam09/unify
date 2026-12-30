# Verification

Run on macOS or Windows with an Android emulator or test phone. Use synthetic content. The emulator script requires Bash, adb and a fresh Android Studio emulator. It installs debug and instrumentation APKs only on the named emulator. Do not run clipboard probes on a personal device with valuable clipboard content.

```sh
(cd desktop && npm ci && npm run build && cargo test --locked --manifest-path src-tauri/Cargo.toml)
(cd android && ./gradlew testDebugUnitTest assembleDebug assembleDebugAndroidTest)
adb devices
bash scripts/interop.sh emulator-5554
```

The interop test launches an isolated host on loopback ports 46191 and 46192. A one-use test invitation reaches the emulator through adb, with automatic approval confined to Rust test code. It uses Android Keystore and an ephemeral Rust identity. A test-only activity running under a separate Android UID takes focus and copies Unicode text. With another keyboard selected, Unify must recover the copy on return. With Unify Keyboard selected, the reply must arrive before the test activity gives back focus. Rust verifies the exact content hash. On macOS the native writer targets a temporary private NSPasteboard and reads the value back, preserving the user's general pasteboard. Other desktops use a test sink. The test sends a 1,300,033-byte file to Android and returns it through HTTPS. The test returns the file via the Android share parser and file sender. It also streams multi-part images both ways, verifies dimensions and sample pixels, reloads encrypted history, restores a picture, deletes an item and clears history. The emulator deletes its temporary media and download. Local samples remain under the ignored Cargo target directory.

## Phone tools on a disposable emulator

With a fresh emulator, create a folder under Documents named UnifyTest and a file Unify-demo.txt containing test-folder followed by a newline. Set UNIFY_PHONE_TEST=2 when running the interop script for an interactive document check. Wait for “Phone tools ready”, then grant UnifyTest under Folder browsing on the paired computer. The Mac test checks both the loopback WebDAV body and the regular download. This does not mount a Finder volume.

Set UNIFY_PHONE_TEST=1 for the full interactive check. Start Mirror screen and approve a synthetic display. Start Webcam with the emulator camera. The host stops each stream after receiving a frame. Select UnifyTest as the shared folder, then again for screenshots. Add a synthetic Screenshot_Unify.png to that folder after the watcher starts. The host accepts the offer and verifies the document. The test has an eight-minute timeout. Always use a clean test folder.

- [ ] Verify the global shortcut, Settings conflicts, Send Clipboard tile with TypeMate, pinned items through restart and clipboard permissions.
- [ ] Exercise gesture consent, locked phone, session timeout, revocation, protected apps, remote typing with regular and password fields, camera switching and OBS clean view.
- [ ] Exercise a real Finder mount, disconnect during a read, VPN-only routes, nested filename search and new files in each watched folder.
- [ ] Check media control with no active session, dialer confirmation and authorized call controls on a non-emergency test call. Validate provider and manufacturer restrictions.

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
- [ ] In Notes or Notepad copy Bengali text, emoji, multiline code and a URL. Paste on Android without opening Unify. Select the optional IME and copy from another Android app. Confirm one update and no ping-pong. Repeat with the regular keyboard. Return to Unify within 60 seconds and verify delivery. Repeat after waiting 65 seconds and verify the expired copy is ignored. Reopen Unify after a desktop copy and confirm that it does not echo. Check marked-sensitive clips, OTPs, secrets, over-limit content and simultaneous edits.
- [ ] Enable images on both ends. Test copied screenshots, large photos, image-aware paste targets, one peer with images disabled, local-only restore and reconnection with a newer copy. Use a regular Android keyboard and return to Unify within one minute.
- [ ] Test history off, the 20-entry limit, search, restart, per-entry deletion, clear and disabling history. Check that confidential text stays out of history.
- [ ] Open single and multiple files via Finder Services, Open With, Explorer and Android Share. Check cancellation, explicit destination selection and file integrity. Share Android text with two paired computers and check only the chosen one receives it.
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
- [ ] Check battery, charging, ring permission, DND suppression, app allowlist, hidden previews, notification updates, dismissal and supported replies. Test the state-only case with controls disabled. Never use emergency numbers.
- [ ] Verify no clipboard, pairing secret, notification body or key material in logs. Exercise keyboard navigation, dark mode, screen readers, scaled displays and a small phone screen.


## 0.4 regression checks

The interoperability test drops the established connection after link handoff. A second authenticated connection must use the original trust record before the clipboard and file checks can proceed. On real devices test switching Wi-Fi, changing DHCP leases, sleep and wake, and reboot with restart enabled and disabled. Confirm that Stop persists and that a sleeping phone can be woken normally. Check discovery on isolated Wi-Fi, VPN override and blocked ports. Test Finder drops on multiple displays with permission revocation, disabled history and hidden previews. Verify a signed feed upgrade on a spare installation. Measure battery impact separately with and without folder watching.
