# Unify

Local clipboard sync and file sharing for Android, macOS and Windows. Unify runs a desktop TLS service and a native Android companion. No account, relay, analytics or cloud backend.

**Android 0.1.1 · Desktop 0.1.0 developer preview.** Android 16 emulator and Rust interoperability tested. Physical devices, Windows execution and release signing are outstanding. See [progress](docs/PROGRESS.md) and [platform limits](docs/COMPATIBILITY.md).

## First connection

1. Open Unify on the computer. Allow local network access if prompted. Both devices must have synchronized clocks and be on a private network that permits traffic between clients.
2. Choose **Add device → Create pairing code**. If multiple network addresses appear, select the address on the phone's network.
3. Open Unify on Android, tap **Start sync → Scan QR code**, then allow camera access. Verify the request and choose **Approve** on the computer. The QR expires in two minutes.
4. Copy ordinary text on the computer. Paste it into a text field on the phone. Try a different line in the opposite direction after setting up background access.
5. For another desktop, save an invitation from the pairing screen, move the file privately to the other computer, and open it from **Add device** there. Delete both copies. Pair each pair of devices that should sync directly.

## Copy from Android to your computer

Keep **Start sync** active, enable **Sync text** and allow Clipboard for the paired device at both ends. Test with a sentence like “Hello from my phone” so the secret filter doesn't suppress it.

**With TypeMate AI, Gboard or another keyboard**, copy text in any app and return to Unify within 60 seconds. Tapping the running notification opens Unify if service notifications are enabled. Unify automatically checks for the latest eligible copy when it regains focus. Look for “Clipboard delivered” before pasting on your computer. This works with the existing desktop app.

**For automatic background sending**, go to **Sync → Enhanced clipboard**, enable Unify Keyboard and select it as the default input method. This is an optional basic Latin keyboard with no suggestions or autocorrect. Switch back using its Switch key. Your usual keyboard cannot remain selected simultaneously. Bengali and other Unicode text can still be copied and pasted. Manufacturer policies can limit background operation.

Use **Transfers** on desktop or **Files** on Android. The receiver reviews each offer by default. Files go to Downloads/Unify on desktop and Download/Unify on Android. Re-send interrupted transfers. Turn on optional notifications or call state on both devices. Select allowed apps on Android. Remove trust on both sides before pairing again.

## Engineering

- [Build and run](docs/DEVELOPMENT.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Protocol](docs/PROTOCOL.md) and [envelope schema](protocol/envelope.schema.json)
- [Security model](docs/SECURITY.md)
- [Tests and hardware checklist](docs/TESTING.md)

The two applications build independently. Node is used only for frontend tooling. No server installation is required.
