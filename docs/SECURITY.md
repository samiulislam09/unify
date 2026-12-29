# Security and privacy

This is a development build pending independent review. Use test devices and non-sensitive data. Do not distribute the debug APK as a production build.

## Trust boundary

- Only private IPv4, link-local IPv4 and unique-local IPv6 TCP addresses are eligible on desktop. No wildcard bind, router configuration, public relay or cloud service. A LAN may contain hostile devices. mDNS publishes an ID, protocol and service port. Discovery is never proof of identity.
- The QR or invitation carries a short-lived random token, the server certificate and endpoint. Anyone who obtains it can request pairing until it is consumed or expires. Keep it private. Do not open invitations from strangers. Check the phone and desktop before approving. Invitation files remain in Downloads until manually removed.
- Each desktop stores its signing key and certificate in the OS credential store through keyring. Android generates an ECDSA key in Android Keystore. The client checks the leaf certificate and hostname, then proves key possession against a fresh challenge. Revocation locally removes trust, queues and session access. Remove both records before re-pairing.
- Control messages are scoped by peer identity, version, recipient, age and permissions. Desktop limits concurrent connections, new connections per listener and per-session messages. Unknown event types have no effect. Replay IDs are held in session memory. TLS prevents unauthenticated replay across sessions. No defense is claimed against a compromised paired endpoint.
- Each HTTPS file request needs a separate single-use bearer ticket issued over the authenticated control session. The receiver controls the destination, requires a safe single filename, checks length and SHA-256 and rejects collisions on desktop. Files are untrusted. Keep automatic acceptance off unless the source is trusted. No malware scanning is performed.

## Local data

When a running phone sync regains focus it checks the [Android copy timestamp](https://developer.android.com/reference/android/content/ClipDescription#getTimestamp()). It ignores entries older than the current session, entries copied before per-device permission was enabled, previously seen entries and copies at least 60 seconds old. Incoming clips are tagged to prevent forwarding them on a later focus change.

Clipboard text is never written to Unify's database or diagnostic output. One pending text per peer is kept briefly for reconnect. Platform-marked sensitive entries are skipped on capture. Secret filtering is heuristic, can miss passwords or suppress legitimate source code and is independently configurable. Clipboard history from the operating system or other apps is outside this protection.

Notification forwarding is opt-in on both ends. Source apps are individually allowlisted. Previews, private content and DND overrides default off. Native OS notifications can remain after the app clears its in-memory inbox. Enabling notification access for a peer also authorizes supported dismissal and reply actions. The desktop stores device metadata, filenames, sizes, timestamps and transfer outcomes locally. Clear transfer history in Transfers or Files. Trust metadata relies on user-profile and application sandbox protections. Android backup is disabled.

## Remaining review

Audit native IPC and file capabilities, Android notification access and keyboard disclosures, cross-user trust isolation, address changes, connection floods, maximum memory under hostile traffic, temporary files after crashes, code signing and dependency advisories before wider deployment. The pinned TLS provider uses classical algorithms. Rustls reports a deprecation warning for the ring provider. This build has no post-quantum negotiation guarantee.
