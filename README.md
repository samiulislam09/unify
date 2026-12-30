# Unify

Local clipboard sync and file sharing for Android, macOS and Windows. Unify runs a desktop TLS service and a native Android companion. No account, relay, analytics or cloud backend.

**Android and desktop 0.4.0 developer preview.** Android 16 emulator and Rust interoperability tested. Physical devices, Windows execution and release signing are outstanding. See [progress](docs/PROGRESS.md) and [platform limits](docs/COMPATIBILITY.md).

## First connection

1. Open Unify on the computer. Allow local network access if prompted. Both devices must have synchronized clocks and be on a private network that permits traffic between clients.
2. Choose **Add device → Create pairing code**. If multiple network addresses appear, select the address on the phone's network.
3. Open Unify on Android, tap **Start sync → Scan QR code**, then allow camera access. Verify the request and choose **Approve** on the computer. The QR expires in two minutes.
4. Copy ordinary text on the computer. Paste it into a text field on the phone. Try a different line in the opposite direction after following the steps below.
5. For another desktop, save an invitation from the pairing screen, move the file privately to the other computer, and open it from **Add device** there. Delete both copies. Pair each pair of devices that should sync directly.

## Automatic connection

Pair once. After that, keep the desktop app running in the menu bar or tray and **Start sync** active on Android. No internet is needed for local sync. When both devices return to a reachable private network, the phone discovers the computer and retries saved addresses automatically. A network change resets stale connections. Reconnection may take a minute after sleep. An existing VPN address override takes priority over local discovery.

- Enable **Settings → Launch at login** on the computer and **Settings → Resume sync after reboot** on Android to start after login or a phone reboot. These options are off by default. The phone remembers an explicit Stop. If the OS blocks a restart, open Unify and tap **Start sync**.
- If still offline, open **Diagnostics** on desktop. Check that ports 46017 and 46018 are listening and choose **Refresh discovery**. In **Devices** on Android, tap **Retry now**. Check Wi-Fi client isolation, guest networks, local network permission, firewall, VPN and clocks. Keep both apps updated. A shared Wi-Fi name alone cannot guarantee reachability.
- With TypeMate AI selected, reconnecting restores the connection. Android still needs Unify to be in the foreground to read a new phone copy. Use **Send Clipboard** or return to Unify within one minute.

## New in 0.4

- **Smart clipboard.** Enable history locally. Eligible links, phone numbers, common English street addresses and code snippets show actions in history. Web, maps and dialer actions require a click. Check the destination before opening it. Desktop dialing requires a connected Android phone with call permission. Copy clean code strips Markdown fences and can format JSON on desktop. Detection is heuristic and filtered entries are skipped.
- **Menu bar and tray.** Use **Copy recent** for the five newest items and **Ring phone** for a permitted connected phone. Text stays hidden until you enable **Clipboard → Menu bar previews**. Images are labeled without previews.
- **Smart Drop Zone on Mac.** Enable it in Settings and wait a few seconds. Drag up to 24 regular files from Finder to the right edge of a display. Hold briefly and drop on a device row to offer immediately. Only connected devices with file permission appear, up to eight at once. Check the destination before dropping. Use Transfers to review before sending.
- **Power use.** Offline retries pause without a network. Unchanged status reports are suppressed. Idle phone folder scans slow to 30 seconds while the screen is off. Hidden desktop pages pause dashboard polling. Battery savings have not been measured on hardware.
- **Updates.** In Settings, opt into daily GitHub checks and verified desktop downloads or choose **Check now**. Choose **Install and restart** to apply a desktop update. Android checks on app resume and opens GitHub for manual installation. This requires a published release. Local sharing works without GitHub.

## Copy from Android to your computer

Keep **Start sync** active, enable **Clipboard sync** on Android and **Universal clipboard** on desktop and allow Clipboard for the paired device at both ends. Test with a sentence like “Hello from my phone” so the secret filter doesn't suppress it.

**With TypeMate AI, Gboard or another keyboard**, copy text or an eligible image in another app and return to Unify within 60 seconds. Tapping the running notification opens Unify if service notifications are enabled. Unify automatically checks for the latest eligible copy when it regains focus. Look for “Clipboard delivered” before pasting on your computer.

**For automatic background sending**, go to **Sync → Enhanced clipboard**, enable Unify Keyboard and select it as the default input method. This is an optional basic Latin keyboard with no suggestions or autocorrect. Switch back using its Switch key. Your usual keyboard cannot remain selected simultaneously. Bengali and other Unicode text can still be copied and pasted. Manufacturer policies can limit background operation.

## Image clipboard and history

1. Update both apps. Go to **Sync** on Android and **Clipboard** on the computer. Turn on **Include images** at both ends. Start sync on the phone.
2. Choose **Copy image** in a source app or copy a screenshot to the clipboard. With TypeMate AI selected, open Unify within one minute after copying on Android. Paste in an app that accepts images. A screenshot saved only as a file can be sent with Quick Share.
3. To keep recent copies, enable **Clipboard history** separately on each device. While sync runs, Unify keeps 20 recent eligible local and incoming copies plus up to 20 pins encrypted on that device. Search for text or enter “Image” to find pictures. **Copy** restores locally. Use **Pin** to keep a copy through normal rotation. Use **Delete** for one item or **Clear history** for all. Turning off history also deletes its entries. The OS clipboard is separate.

Both features start off. Images are sent as static PNGs and may be reduced to fit 4096 pixels per side, 8,388,608 pixels total and 3 MiB. Images are not scanned for secrets. Android exposes a received image through a temporary read grant. Paste before the app process exits or the image is replaced. Use Quick Share to keep the original file.

## Quick Share

- **Android** — Choose **Share → Unify** for files, photos, text or a link. Review the selection in **Files** and tap a connected computer. Text replaces that computer's clipboard and uses clipboard permissions. You can keep your usual keyboard selected.
- **Mac** — Install Unify in Applications. Select files in Finder, then choose **Services → Quick Share with Unify** or **Open With → Unify**. Review the files in **Transfers**, pick the device and click **Send**.
- **Windows** — Turn on **Quick Share in Explorer** in **Transfers**. Right-click a file and choose **Quick Share with Unify** under **Show more options** if needed. Review before sending. Turn off the option to remove the menu entry for your account.

Select up to 24 files. File sharing preserves original bytes, including embedded metadata. Quick Share uses your paired Unify devices on the local network.

Use **Transfers** on desktop or **Files** on Android. The receiver reviews each offer by default. Files go to Downloads/Unify on desktop and Download/Unify on Android. For an interrupted transfer, offer the same unchanged file to the same device again within 15 minutes. A cached partial can be reused and the full file is checked before publication. Turn on optional notifications or call state on both devices. Select allowed apps on Android. Remove trust on both sides before pairing again.

## Phone tools in 0.3

Update both devices, open **Devices** on the phone and start sync. Choose the paired computer. Open **Phone tools** on the desktop and select that phone. Most features default off. Use trusted networks and test data with this developer build.

### Clipboard and links

- **Keep TypeMate AI.** In Android Quick Settings, edit the tiles and add **Send Clipboard**. Copy an item and tap the tile within a minute. It opens a brief foreground window and sends the latest eligible copy using the existing clipboard permissions. All permitted clipboard peers are eligible. The tile does not grant Android background access.
- **Desktop shortcuts.** Open **Clipboard** to enable ⌘ Shift V on macOS or Ctrl Shift V on Windows. The shortcut opens the clipboard panel. Check for conflicts with other shortcuts. The menu bar and tray offer clipboard history, file sharing and phone tools.
- **Browser handoff.** Share a single HTTP or HTTPS link to Unify on Android. Review it in **Phone tools** before opening. Send a URL back from **Controls**. Open Unify on Android and review the destination before tapping **Open link**. Both ends require clipboard permission.

### Files and screenshots

- **Folder browsing.** Choose a folder under the paired computer on Android. Desktop **Files** lists its contents. Open subfolders and download items by name. Downloads go to the configured destination. Uploads use **Send to phone** or Finder Quick Share and land in **Download/Unify**. Stop sharing to revoke the folder grant for this computer.
- **Finder.** In **Phone tools → Files** choose **Enable and copy address**. Press ⌘ K in Finder, paste the private loopback address and connect as a guest if prompted. The volume is read-only. Keep this address private. Any local app that obtains it may read the shared files during this connection. The Mac serves no other phone folders. Eject the volume and choose **Stop Finder access** when finished. Reconnect using a fresh address after a disconnect. Large folders show up to 1,600 entries in Finder. Use the paginated Unify browser for larger folders or storage providers that do not support seeking.
- **Search.** Search the phone’s shared folder and this computer’s encrypted clipboard history from one screen. The phone scans up to 100 folders or 5,000 items, and returns the first 80 matches. Other clipboard histories stay on their own devices.
- **Screenshot sync.** Choose the phone’s Screenshots folder separately. New PNG, JPEG or WebP files up to 32 MiB with names beginning with Screenshot or Screen Capture are offered at original quality. Other naming conventions may need Quick Share. Screenshots can contain private information.
- **Sync new files.** Select a folder independently on either side. While connected, new files at the top level are offered to the other device after two stable checks. Previously existing files, offline changes, edits, deletions and subfolders stay local. Use separate source and download folders to prevent loops. Avoid huge folders. The scanner normally checks every six seconds while awake.
- **Review.** Incoming offers require approval in Transfers or Files by default. Per-device auto-accept covers all files from that device. Use it only if you trust that device. Name collisions can prevent a download.

### Screen, camera and input

1. Open **Live view** on desktop. On the phone tap **Mirror screen**, select the scope of sharing and approve the Android system dialog. You can stop from either side, Android’s screen sharing indicator or the service notification. Locking the phone, leaving Live view for about nine seconds after watching or losing the connection ends sharing. Android may hide protected screens.
2. For optional mouse control, enable **Unify gestures** in Android Accessibility. Allow taps and swipes in the phone dialog for each session. This shares the entire screen. Click or drag on the live image. Only grant this to a computer that you trust to operate your unlocked phone.
3. To type remotely, enable **Remote typing** in the phone’s device permissions, allow typing again in the sharing dialog, select **Unify Keyboard** and focus a regular text field during screen sharing. Send text from Live view. Switch back to TypeMate after typing.
4. For camera video, tap **Webcam** on the phone. Keep that activity visible. In Live view choose **Clean view** and capture the Unify window in OBS. Start [OBS Virtual Camera](https://obsproject.com/kb/virtual-camera-guide) and choose it in your meeting app. Capture only the feed, and stop OBS before exiting clean view with Escape. The feed is low-rate JPEG video without audio. A native webcam driver is not bundled.

### Playback, calling and remote connections

- To control phone playback from **Controls**, enable Media controls for that computer and allow Android notification access. Notification forwarding has a separate switch. Playback uses the first active media session.
- Enable call state at both ends and grant phone state permission. **Calls** can request the Android dialer. Review the number and place the call on the phone. Answer, reject and end require a second opt-in for the computer and Android call permission. Availability depends on the device and Android version. Audio stays on the phone. Caller identification, call audio routing, mute and call logs are outside this build.
- Pair on the LAN first. For use away from home, connect both devices to an existing private VPN. Enable **Settings → Private VPN connections** on the computer. Enter the computer’s numeric VPN IP in Android device permissions and choose **Apply address**. Clear the field to resume local discovery. Your VPN must route TCP 46017 and 46018 between these devices. Keep public port forwarding off. Unify does not operate a relay or supply a VPN service.

## Engineering

- [Signed updater releases](docs/UPDATES.md)
- [Build and run](docs/DEVELOPMENT.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Protocol](docs/PROTOCOL.md) and [envelope schema](protocol/envelope.schema.json)
- [Security model](docs/SECURITY.md)
- [Tests and hardware checklist](docs/TESTING.md)

The two applications build independently. Node is used only for frontend tooling. No server installation is required.
