use crate::*;
use std::ffi::{c_char, CStr};
extern "C" {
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
                std::thread::sleep(Duration::from_millis(650));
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
