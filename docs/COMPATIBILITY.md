# Platform support

| Path | Access and limits |
| --- | --- |
| Android 10–16 | An ordinary app can read when focused. A connected-device foreground service does not grant read access. Background writes depend on OS policy. A selected default input method may read in the background. The APK includes an optional basic keyboard. It replaces your active keyboard while selected. |
| Shizuku | Disabled. AOSP checks package ownership, user, app ops and focus or an exception. A shell testing exception alone does not establish an authorized, portable callback path for this app. No root, hidden APIs or privileged prompts. |
| macOS | NSPasteboard changeCount and plain string. Respect pasteboard access decisions and confidential or transient types. |
| Windows | AddClipboardFormatListener posts WM_CLIPBOARDUPDATE to a message window. Skip opt-out formats. |
| Calls | READ_PHONE_STATE allows coarse ringing, off-hook and idle state. No call log or contact permission. A ringing-to-idle transition alone cannot distinguish rejection from a missed call. |
| Controls | ACTION_DIAL can prompt a user without dialing silently. Direct calls generally require CALL_PHONE. The old answer/end TelecomManager methods are deprecated. Full answer, reject, hangup and mute support calls for an eligible InCallService and appropriate role, with a complete incoming and ongoing call UI. Unify does not request that role. |
| Audio | macOS IOBluetoothHandsFreeDevice and Windows PhoneLineTransportDevice are investigation paths only. Bluetooth pairing, desktop entitlements or package capabilities, OS support and actual two-way audio routing have not been established. Both adapters disabled. No cellular recording. |
| SMS | No SMS or call-log permission, no default-handler claim. A qualifying default SMS client or approved exception would be needed for restricted permissions in Play distribution. Notification access is not an SMS database or delivery receipt. |

Primary references

- [Android 10 privacy](https://developer.android.com/about/versions/10/privacy/changes#clipboard-data) and [Android 16 ClipboardService](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/services/core/java/com/android/server/clipboard/ClipboardService.java)
- [Shizuku project discussion on shell identity](https://github.com/RikkaApps/Shizuku/discussions/320)
- [NSPasteboard](https://developer.apple.com/documentation/appkit/nspasteboard/changecount) and [Windows clipboard events](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-addclipboardformatlistener)
- [InCallService](https://developer.android.com/reference/android/telecom/InCallService) and [default handlers](https://developer.android.com/guide/topics/permissions/default-handlers)
- [Apple hands-free](https://developer.apple.com/documentation/iobluetooth/iobluetoothhandsfreedevice) and [Windows Bluetooth phone lines](https://learn.microsoft.com/en-us/uwp/api/windows.applicationmodel.calls.phonelinetransportdevice)

