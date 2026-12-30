use crate::*;
use std::ffi::{c_char, CStr};
extern "C" {
    fn unify_image(len: *mut usize, w: *mut u32, h: *mut u32) -> *mut u8;
    fn unify_put_image(bytes: *const u8, len: usize, w: u32, h: u32, isolated: bool) -> bool;
    fn unify_power() -> i32;
    fn unify_read() -> *mut c_char;
    #[cfg(any(not(test), target_os = "macos"))]
    #[cfg_attr(test, link_name = "unify_test_private_pasteboard")]
    fn unify_write(s: *const c_char) -> bool;
    fn free(p: *mut std::ffi::c_void);
    #[cfg(target_os = "macos")]
    fn unify_count() -> i64;
    #[cfg(windows)]
    fn unify_wait() -> bool;
}
pub fn status() -> Value {
    let p = unsafe { unify_power() };
    json!({"battery":if p<0{None}else{Some(p%1000)},"charging":p>=1000,"network":"LAN"})
}
#[cfg(any(not(test), target_os = "macos"))]
pub fn write(s: &str) -> bool {
    std::ffi::CString::new(s).is_ok_and(|v| unsafe { unify_write(v.as_ptr()) })
}
pub fn monitor(h: Arc<Hub>) {
    std::thread::spawn(move || unsafe {
        #[cfg(target_os = "macos")]
        let mut count = unify_count();
        loop {
            #[cfg(target_os = "macos")]
            {
                std::thread::sleep(Duration::from_millis(if h.watching() { 650 } else { 2500 }));
                let next = unify_count();
                if next == count {
                    continue;
                }
                count = next;
            }
            #[cfg(windows)]
            if !unify_wait() {
                h.note("Clipboard listener unavailable");
                break;
            }
            if !h.watching() {
                continue;
            }
            let images = h.db.lock().settings.images;
            if images {
                let (mut len, mut w, mut ht) = (0, 0, 0);
                let ptr = unify_image(&mut len, &mut w, &mut ht);
                if !ptr.is_null() {
                    let bytes = std::slice::from_raw_parts(ptr, len).to_vec();
                    free(ptr.cast());
                    let img = if w == 0 {
                        image::load_from_memory_with_format(&bytes, image::ImageFormat::Png).ok()
                    } else {
                        image::RgbaImage::from_raw(w, ht, bytes)
                            .map(image::DynamicImage::ImageRgba8)
                    };
                    match img.and_then(|img| clipboard::picture::fit(img).ok()) {
                        Some(png) => h.publish(clipboard::picture::MIME, encode(png)),
                        None => h.note("Unable to read image"),
                    }
                    continue;
                }
            }
            let ptr = unify_read();
            if ptr.is_null() {
                continue;
            }
            let text = CStr::from_ptr(ptr).to_str().ok().map(str::to_string);
            free(ptr.cast());
            if let Some(s) = text {
                h.local_clip(s);
            }
        }
    });
}

pub fn write_image(bytes: &[u8]) -> bool {
    let Ok(img) = clipboard::picture::parse(bytes) else {
        return false;
    };
    #[cfg(target_os = "macos")]
    let (data, w, h) = (bytes, img.width(), img.height());
    #[cfg(windows)]
    let pixels = img.to_rgba8();
    #[cfg(windows)]
    let (data, w, h) = (pixels.as_raw().as_slice(), img.width(), img.height());
    unsafe { unify_put_image(data.as_ptr(), data.len(), w, h, cfg!(test)) }
}
#[cfg(all(test, target_os = "macos"))]
mod tests {
    #[test]
    fn image_roundtrip() {
        let png = crate::clipboard::picture::fit(image::DynamicImage::new_rgba8(80, 55)).unwrap();
        assert!(super::write_image(&png));
        assert!(!super::write_image(b"invalid"));
    }
}
