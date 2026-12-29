# Unify progress

A developer preview with working native applications. No physical device behavior is marked hardware validated. The emulator is a test environment.

| Area | State | Evidence and remaining work |
| --- | --- | --- |
| Environment and platform research | Implemented | macOS 15 Intel, Command Line Tools, Rust, Node 24, JDK 17, Android SDK 36. See Compatibility. |
| Android clipboard access | Automated tests passed | Android 16 x86_64 emulator. Focused read succeeds, ordinary background read unavailable, default IME background read succeeds. Background callbacks across OEMs still need testing. |
| Desktop and Android builds | Implemented | React TypeScript production build, Intel and Apple Silicon Tauri app bundles, Android debug APK, Android instrumented APK. |
| Windows builds | Hardware validation required | Shared Tauri code, Windows C adapter and Windows CI job included. No local Windows SDK or MSVC linker. CI has not run. |
| Pinned TLS, proof of possession, token consumption, trust and rejection | Automated tests passed | Rust tests include a live handshake with wrong certificate and unregistered device rejection, plus SQLite revocation. Emulator test includes Android Keystore authentication. |
| QR camera, mDNS, private IPv6, manual override, dynamic IPs | Hardware validation required | Implemented. Test harness injects an invitation and uses emulator loopback. No physical scan or LAN validation. |
| Heartbeat, retry, permissions, tray, autostart, sleep and wake | Hardware validation required | Backoff bounds tested. Network changes and long-running recovery need testing. Android service startup observed. Restart after Android reboot is manual. |
| Clipboard text, Unicode, loop and conflict handling, filters | Automated tests passed | Rust and Android unit tests plus bidirectional WSS exchange. The emulator test uses a second app to copy and a private macOS pasteboard for native write verification. |
| macOS pasteboard, Windows clipboard listener, multiple desktops | Hardware validation required | Native adapters implemented. Each desired connection is paired directly. |
| Streaming files, integrity, filenames and cancellation | Automated tests passed | Rust unit tests and 1,300,033-byte HTTPS download and upload via Android MediaStore. Large files, permissions, user cancellation mid-network and full disks still need hardware checks. |
| Pickers, drag and drop, Android share sheet, progress, history and auto-accept | Hardware validation required | Implemented. Desktop destination configurable. Android writes to Download/Unify. |
| Battery, phone ring, status and notifications | Hardware validation required | Implemented per-device opt-in, native alerts, preview controls, app allowlist, dismissal and supported reply actions. Notification icons and full OS-level dismissal propagation remain incomplete. Desktop reports LAN rather than a specific adapter type. |
| Call integration | In progress | Coarse state notification path implemented. No caller identity, missed-call inference, duration, controls, dialing or audio. No default phone role. |
| SMS and sensitive platform access | Blocked by operating system restrictions | No SMS role or restricted access requested. No SMS history, sending or delivery tracking. |
| Shizuku and Bluetooth HFP | In progress | Investigated only. No validated adapter or user prompt. |
| File resume, Android custom destination, BLE, remote connectivity, clipboard history, images, rich text | Not started | No capability advertised. |
| Packaging, CI, performance and security | In progress | Local developer builds, setup guide, tests and workflow included. Signing for distribution, notarization, Windows execution, independent review, power profiling, assistive technology checks and hardware matrix remain open. |

## Test record

- Rust default suite passed 10 tests. The separate opt-in emulator test also passed.
- Android JVM suite passed 5 tests. Both instrumentation probe modes passed. The interop test passed with the final debug APK.
- The Android welcome and active pairing views were checked on the emulator. The desktop dashboard was checked in an isolated frontend preview. Native macOS UI runtime and keychain prompts still require validation.
- Gradle warns about deprecated build features. Kotlin warns about a legacy phone state callback and parameter names. Rustls warns about its classical ring provider. No claim of a production security audit.

