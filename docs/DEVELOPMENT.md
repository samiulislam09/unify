# Development

Use a current stable Rust toolchain, Node 22.12+ or Node 24 with npm, JDK 17, Android SDK 36, build tools and platform tools. Set ANDROID_HOME and JAVA_HOME. The checked-in Gradle wrapper downloads Gradle 9.6.0. The desktop and Android build roots are independent.

## Desktop

macOS requires Apple Command Line Tools. Windows requires Visual Studio Build Tools with Desktop development with C++, the Windows SDK, the MSVC Rust target and WebView2. Run from the repository root.

```sh
cd desktop
npm ci
npm run build
cargo test --locked --manifest-path src-tauri/Cargo.toml
npm run tauri -- dev
```

Quit from the tray before starting a new instance. Release commands from desktop follow.

```sh
# Local Mac
npm run tauri -- build --bundles app
# Mac with both Rust targets installed
npm run tauri -- build --target universal-apple-darwin --bundles app,dmg
# Windows PowerShell
npm run tauri -- build --bundles nsis
```

Find results in src-tauri/target/release/bundle or the corresponding target-specific release/bundle directory. Local ad hoc signatures do not provide Apple Developer ID or notarization. Production distribution requires release credentials. Avoid weakening OS security settings.

## Android

```sh
cd android
./gradlew testDebugUnitTest assembleDebug
adb devices
adb -s DEVICE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE_SERIAL shell am start -n com.unify/.MainActivity
```

On Windows use gradlew.bat. Use the serial printed by adb. The debug package is com.unify. Use Android Studio's signed bundle workflow with your own signing credentials for distribution. Do not commit signing keys.

## Troubleshooting

- No address on desktop means no eligible interface or another process owns TCP 46017 or 46018. Use an ordinary private Wi-Fi network. Do not forward either port to the internet.
- If multicast is filtered, use the address in the QR or override it before scanning. Guest networks and some hotspots isolate clients. The two devices still need a direct TCP route.
- If an identity changes after reinstall, remove the old pairing on both devices. Generate a fresh invitation. Synchronize clocks.
- A computer with an existing file of the same name rejects publication. Rename the file before retrying. Use a local folder with hard-link support.
- On Android, background sending requires the default IME. The service alone does not grant that access. Check battery restrictions, the service notification and per-device permissions.

