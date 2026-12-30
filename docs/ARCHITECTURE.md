# Architecture

## Desktop

The Tauri window uses React, TypeScript, Vite, Tailwind, Zustand and a shadcn-style Radix switch. A local command adapter returns state snapshots and validates requested operations. Closing the window hides it. Use Quit from the menu bar or tray to exit. Startup at login is optional.

Rust owns identities, trust, network sessions, clipboard access, transfers and notification delivery. SQLite stores settings, trust records and the latest 50 transfer records. Keys live separately in the OS credential store. A shared hub holds bounded queues and volatile notifications. Desktop peers are directly paired. The invitation recipient maintains the outbound connection and the issuer listens. There is no hub device that silently forwards private data to other peers.

On macOS, an Objective-C adapter checks the pasteboard change counter every 650 ms and only fetches permitted changed clipboard content. Windows uses a hidden message window, AddClipboardFormatListener and a bounded clipboard-open retry. Power comes from IOKit or GetSystemPowerStatus. A process-wide tray menu displays connected device names and available battery levels.

## Android

Compose observes a StateFlow. Room stores peers and a bounded file journal. A user-started connectedDevice foreground service observes network and clipboard callbacks. Stopping the service stops all network sessions. The keyboard is optional and does not send keystrokes. The notification listener and phone-state listener require separate opt-in. No boot receiver or wake lock is installed.

NSD resolves local services. OkHttp connects to the selected interface using a per-device DNS resolver for unify.local and a pinned leaf. Network callbacks restart discovery and backoff retries use saved addresses as a fallback. A missed heartbeat eventually tears down stale sessions. A failed pairing must be restarted with a new invitation.

## Boundaries

Control messages and file bodies travel on different TLS sockets. Text and chunked PNGs use the control connection. A per-peer pending copy expires after a minute. Optional per-device history encrypts up to 20 recent copies and 20 pins and never publishes the history list. Android share intents, macOS Services and file-open events, and the opt-in Explorer verb feed a review screen. File selections reuse the existing offer and transfer logic. File content passes through bounded buffers. Desktop publishes a verified temporary file with a no-clobber operation. Android uses pending MediaStore entries. Desktop directories must support hard links. Text and files remain in the system clipboard or Downloads according to local OS behavior.

Phone tools use the same pinned socket. Android document handles stay inside an authenticated folder session. macOS can optionally bridge these reads to a loopback WebDAV volume. The screen service downscales frames and drops work under network pressure. The desktop stores only the latest compressed frame and polls it while the live view is visible. Folder watchers handle new files and never propagate deletes.

The v1 client and server have distinct roles. The Android Link and Rust transport modules own the concrete network backends. BLE, remote relay, a fully interchangeable transport interface, Android-to-Android hosting and automatic multi-hop routing are outside this build.
