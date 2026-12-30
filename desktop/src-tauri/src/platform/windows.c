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
static bool permitted(void) {
  return !IsClipboardFormatAvailable(
             RegisterClipboardFormatW(L"com.unify.received")) &&
         !IsClipboardFormatAvailable(CF_HDROP) &&
         !IsClipboardFormatAvailable(RegisterClipboardFormatW(
             L"ExcludeClipboardContentFromMonitorProcessing")) &&
         !IsClipboardFormatAvailable(
             RegisterClipboardFormatW(L"CanIncludeInClipboardHistory")) &&
         !IsClipboardFormatAvailable(
             RegisterClipboardFormatW(L"CanUploadToCloudClipboard"));
}
static void mark_received(void) {
  HGLOBAL m = GlobalAlloc(GHND, 1);
  if (m &&
      !SetClipboardData(RegisterClipboardFormatW(L"com.unify.received"), m))
    GlobalFree(m);
}
char *unify_read(void) {
  if (!acquire(watcher))
    return NULL;
  char *out = NULL;
  if (permitted()) {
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
      if (ok)
        mark_received();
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

// Convert the common Windows clipboard DIB formats to top-down RGBA.
unsigned char *unify_image(size_t *length, unsigned *width, unsigned *height) {
  if (!acquire(watcher))
    return NULL;
  unsigned char *out = NULL;
  if (!permitted())
    goto done;
  HGLOBAL handle = GetClipboardData(CF_DIB);
  if (!handle || GlobalSize(handle) < sizeof(BITMAPINFOHEADER))
    goto done;
  const BITMAPINFOHEADER *b = GlobalLock(handle);
  if (!b)
    goto done;
  if (b->biSize >= 40 && b->biSize <= 124 && b->biCompression == BI_RGB &&
      (b->biBitCount == 24 || b->biBitCount == 32) && b->biWidth > 0 &&
      b->biWidth <= 8192 && b->biHeight >= -8192 && b->biHeight <= 8192 &&
      b->biHeight && b->biClrUsed == 0) {
    unsigned w = b->biWidth, h = abs(b->biHeight), step = b->biBitCount / 8;
    unsigned stride = (w * step + 3) & ~3U;
    if (w * h <= 20000000 && b->biSize + stride * h <= GlobalSize(handle)) {
      out = malloc(w * h * 4);
      if (out) {
        *width = w;
        *height = h;
        *length = w * h * 4;
        for (unsigned y = 0; y < h; y++) {
          const unsigned char *src = (const unsigned char *)b + b->biSize +
                                     (b->biHeight > 0 ? h - 1 - y : y) * stride;
          unsigned char *dst = out + y * w * 4;
          for (unsigned x = 0; x < w; x++, src += step, dst += 4) {
            dst[0] = src[2];
            dst[1] = src[1];
            dst[2] = src[0];
            dst[3] = 255;
          }
        }
      }
    }
  }
  GlobalUnlock(handle);
done:
  CloseClipboard();
  return out;
}
bool unify_put_image(const unsigned char *rgba, size_t len, unsigned w,
                     unsigned h, bool isolated) {
  if (isolated || !watcher || !w || !h || w > 4096 || h > 4096 ||
      len != w * h * 4)
    return false;
  HGLOBAL handle = GlobalAlloc(GHND, sizeof(BITMAPINFOHEADER) + len);
  if (!handle)
    return false;
  BITMAPINFOHEADER *b = GlobalLock(handle);
  if (!b) {
    GlobalFree(handle);
    return false;
  }
  b->biSize = sizeof(*b);
  b->biWidth = w;
  b->biHeight = h;
  b->biPlanes = 1;
  b->biBitCount = 32;
  b->biCompression = BI_RGB;
  b->biSizeImage = (DWORD)len;
  unsigned char *dst = (unsigned char *)(b + 1);
  for (unsigned y = 0; y < h; y++)
    for (unsigned x = 0; x < w; x++, dst += 4) {
      const unsigned char *p = rgba + 4 * ((h - 1 - y) * w + x);
      dst[0] = p[2];
      dst[1] = p[1];
      dst[2] = p[0];
      dst[3] = p[3];
    }
  GlobalUnlock(handle);
  bool ok = false;
  if (acquire(watcher)) {
    ok = EmptyClipboard() && SetClipboardData(CF_DIB, handle) != NULL;
    if (ok)
      mark_received();
    CloseClipboard();
  }
  if (!ok)
    GlobalFree(handle);
  return ok;
}
