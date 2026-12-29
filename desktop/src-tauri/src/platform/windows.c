#define WIN32_LEAN_AND_MEAN
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <windows.h>
static HWND watcher;
static bool acquire(HWND w) {
  for (int i = 0; i < 6; ++i) {
    if (OpenClipboard(w))
      return true;
    Sleep(12);
  }
  return false;
}
bool unify_wait(void) {
  if (!watcher) {
    watcher = CreateWindowExW(0, L"STATIC", L"Unify", 0, 0, 0, 0, 0,
                              HWND_MESSAGE, NULL, NULL, NULL);
    if (!watcher || !AddClipboardFormatListener(watcher))
      return false;
  }
  MSG msg;
  while (GetMessageW(&msg, NULL, 0, 0) > 0) {
    if (msg.message == WM_CLIPBOARDUPDATE)
      return true;
    DispatchMessageW(&msg);
  }
  return false;
}
char *unify_read(void) {
  if (!acquire(watcher))
    return NULL;
  char *out = NULL;
  if (!IsClipboardFormatAvailable(RegisterClipboardFormatW(
          L"ExcludeClipboardContentFromMonitorProcessing")) &&
      !IsClipboardFormatAvailable(
          RegisterClipboardFormatW(L"CanIncludeInClipboardHistory")) &&
      !IsClipboardFormatAvailable(
          RegisterClipboardFormatW(L"CanUploadToCloudClipboard"))) {
    HANDLE data = GetClipboardData(CF_UNICODETEXT);
    if (data && GlobalSize(data) <= 131074) {
      wchar_t *w = GlobalLock(data);
      if (w) {
        size_t n = GlobalSize(data) / sizeof(wchar_t);
        if (wmemchr(w, 0, n)) {
          int len = WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, w, -1,
                                        NULL, 0, NULL, NULL);
          if (len > 0 && len <= 65537) {
            out = malloc(len);
            if (out)
              WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, w, -1, out,
                                  len, NULL, NULL);
          }
        }
        GlobalUnlock(data);
      }
    }
  }
  CloseClipboard();
  return out;
}
bool unify_write(const char *s) {
  int len = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, s, -1, NULL, 0);
  if (!len || !watcher || !acquire(watcher))
    return false;
  HGLOBAL h = GlobalAlloc(GMEM_MOVEABLE, len * sizeof(wchar_t));
  bool ok = false;
  if (h) {
    wchar_t *w = GlobalLock(h);
    if (w) {
      MultiByteToWideChar(CP_UTF8, 0, s, -1, w, len);
      GlobalUnlock(h);
      ok = EmptyClipboard() && SetClipboardData(CF_UNICODETEXT, h) != NULL;
    }
    if (!ok)
      GlobalFree(h);
  }
  CloseClipboard();
  return ok;
}
int unify_power(void) {
  SYSTEM_POWER_STATUS p;
  return (GetSystemPowerStatus(&p) && p.BatteryLifePercent <= 100)
             ? p.BatteryLifePercent + ((p.BatteryFlag & 8) ? 1000 : 0)
             : -1;
}
