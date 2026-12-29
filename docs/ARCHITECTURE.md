# Architecture

## Desktop

The Tauri window uses React, TypeScript, Vite, Tailwind, Zustand and a shadcn-style Radix switch. A local command adapter returns state snapshots and validates requested operations. Closing the window hides it. Use Quit from the menu bar or tray to exit. Startup at login is optional.

Rust owns identities, trust, network sessions, clipboard access, transfers and notification delivery. SQLite stores settings, trust records and the latest 50 transfer records. Keys live separately in the OS credential store. A shared hub holds bounded queues and volatile notifications. Desktop peers are directly paired. The invitation recipient maintains the outbound connection and the issuer listens. There is no hub device that silently forwards private data to other peers.

On macOS, an Objective-C adapter checks the pasteboard change counter every 650 ms and only fetches changed text if permitted. Windows uses a hidden message window, AddClipboardFormatListener and a bounded clipboard-open retry. Power comes from IOKit or GetSystemPowerStatus. A process-wide tray menu displays connected device names and available battery levels.

## Android

Compose observes a StateFlow. Room stores peers and a bounded file journal. A user-started connectedDevice foreground service observes network and clipboard callbacks. Stopping the service stops all network sessions. The keyboard is optional and does not send keystrokes. The notification listener and phone-state listener require separate opt-in. No boot receiver or wake lock is installed.

NSD resolves local services. OkHttp connects to the selected interface using a per-device DNS resolver for unify.local and a pinned leaf. Network callbacks restart discovery and backoff retries use saved addresses as a fallback. A missed heartbeat eventually tears down stale sessions. A failed pairing must be restarted with a new invitation.

## Boundaries

Control messages and file bodies travel on different TLS sockets. Only short-lived pending clipboard text is retained by the app in memory. File content passes through bounded buffers. The desktop verifies a temporary file before publishing via a no-replace hard link. Android uses pending MediaStore entries. Desktop directories must support hard links. Text and files remain in the system clipboard or Downloads according to local OS behavior.

The v1 client and server have distinct roles. The Android Link and Rust transport modules own the concrete network backends. BLE, remote relay, a fully interchangeable transport interface, Android-to-Android hosting and automatic multi-hop routing are outside this build.
