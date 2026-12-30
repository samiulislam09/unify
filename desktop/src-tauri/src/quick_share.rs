use crate::*;
use std::path::PathBuf;

pub fn from_args(args: Vec<String>) -> Vec<PathBuf> {
    if args.get(1).map(String::as_str) != Some("--quick-share") {
        return vec![];
    }
    args.into_iter().skip(2).map(PathBuf::from).collect()
}

fn selected(paths: Vec<PathBuf>) -> Vec<PathBuf> {
    let mut out = Vec::new();
    for file in paths {
        if !file.is_absolute() || file.to_str().is_none() {
            continue;
        }
        #[cfg(windows)]
        if !matches!(file.components().next(),Some(std::path::Component::Prefix(p)) if matches!(p.kind(),std::path::Prefix::Disk(_)))
        {
            continue;
        }
        if file.is_file() && !out.contains(&file) {
            out.push(file)
        }
        if out.len() == 24 {
            break;
        }
    }
    out
}
pub fn receive(app: &tauri::AppHandle, paths: Vec<PathBuf>) {
    if paths.is_empty() {
        return;
    }
    let Some(h) = app.try_state::<Arc<Hub>>() else {
        return;
    };
    let files = selected(paths);
    if files.is_empty() {
        h.note("Quick Share needs regular files");
        return;
    }
    let mut pending = h.share.lock();
    for file in files {
        if !pending.contains(&file) && pending.len() < 24 {
            pending.push(file)
        }
    }
    drop(pending);
    show(app);
}
#[cfg(target_os = "macos")]
pub fn install(app: &tauri::AppHandle) {
    use std::{
        ffi::{c_char, CStr},
        sync::OnceLock,
    };
    static APP: OnceLock<tauri::AppHandle> = OnceLock::new();
    extern "C" fn receive_files(data: *const c_char) {
        if data.is_null() {
            return;
        }
        let json = unsafe { CStr::from_ptr(data) }.to_bytes();
        if let (Some(app), Ok(files)) = (APP.get(), serde_json::from_slice::<Vec<PathBuf>>(json)) {
            receive(app, files)
        }
    }
    extern "C" {
        fn unify_install_share(callback: extern "C" fn(*const c_char));
    }
    let _ = APP.set(app.clone());
    unsafe { unify_install_share(receive_files) }
}
#[cfg(windows)]
pub fn install(_: &tauri::AppHandle) {}
#[cfg(windows)]
const MENU: &str = r"Software\Classes\*\shell\Unify.QuickShare";
#[cfg(windows)]
pub fn enabled() -> bool {
    use winreg::{enums::HKEY_CURRENT_USER, RegKey};
    RegKey::predef(HKEY_CURRENT_USER).open_subkey(MENU).is_ok()
}
#[cfg(not(windows))]
pub fn enabled() -> bool {
    true
}

#[cfg(windows)]
pub fn configure(on: bool) -> Result<()> {
    use winreg::{enums::HKEY_CURRENT_USER, RegKey};
    let root = RegKey::predef(HKEY_CURRENT_USER);
    if !on {
        if enabled() {
            root.delete_subkey_all(MENU)?
        }
        return Ok(());
    }
    let path = std::env::current_exe()?;
    let exe = path.to_str().context("invalid executable path")?;
    let (menu, _) = root.create_subkey(MENU)?;
    menu.set_value("", &"Quick Share with Unify")?;
    menu.set_value("Icon", &format!("\"{exe}\",0"))?;
    menu.set_value("MultiSelectModel", &"Document")?;
    let (command, _) = menu.create_subkey("command")?;
    command.set_value("", &format!("\"{exe}\" --quick-share \"%1\""))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn explicit_regular_files_only() {
        let file = std::env::current_exe().unwrap();
        assert!(from_args(vec!["app".into(), file.display().to_string()]).is_empty());
        let files = from_args(vec![
            "app".into(),
            "--quick-share".into(),
            file.display().to_string(),
            file.display().to_string(),
            "relative".into(),
            file.parent().unwrap().display().to_string(),
        ]);
        assert_eq!(selected(files), vec![file]);
    }
}

#[cfg(target_os = "macos")]
pub fn targets(h: &Hub, previous: &mut String) {
    use std::{
        ffi::{c_char, CStr, CString},
        sync::OnceLock,
    };
    static APP: OnceLock<tauri::AppHandle> = OnceLock::new();
    extern "C" fn receive_drop(id: *const c_char, files: *const c_char) -> bool {
        if id.is_null() || files.is_null() {
            return false;
        }
        let Some(app) = APP.get() else { return false };
        let h = app.state::<Arc<Hub>>().inner().clone();
        let Ok(id) = unsafe { CStr::from_ptr(id) }.to_str() else {
            return false;
        };
        let Ok(files) =
            serde_json::from_slice::<Vec<PathBuf>>(unsafe { CStr::from_ptr(files) }.to_bytes())
        else {
            return false;
        };
        let count = files.len();
        let paths = selected(files);
        if count == 0 || paths.len() != count {
            return false;
        }
        {
            let db = h.db.lock();
            if !db.settings.dropzone
                || !db.peers.get(id).is_some_and(|p| p.files)
                || !h.live.lock().contains_key(id)
            {
                return false;
            }
        }
        let target = id.to_owned();
        tauri::async_runtime::spawn(async move {
            for file in paths {
                if file_transfer::offer(h.clone(), target.clone(), file)
                    .await
                    .is_err()
                {
                    h.note("Could not offer a dropped file");
                } else {
                    h.note("File offered from Drop Zone");
                }
            }
        });
        true
    }
    extern "C" {
        fn unify_targets(
            data: *const c_char,
            send: extern "C" fn(*const c_char, *const c_char) -> bool,
        );
    }
    let Some(app) = &h.app else { return };
    let mut list = vec![];
    {
        let db = h.db.lock();
        if db.settings.dropzone {
            let live = h.live.lock();
            for p in db
                .peers
                .values()
                .filter(|p| p.files && live.contains_key(&p.id))
            {
                list.push(json!({"name":format!("{}  ·  {}",p.name,&hash(&p.id)[..5]),"id":p.id}));
            }
        }
    }
    list.sort_by_key(|e| e["id"].to_string());
    list.truncate(8);
    let json = json!(list).to_string();
    if *previous == json {
        return;
    }
    let _ = APP.get_or_init(|| app.clone());
    let Ok(data) = CString::new(json.as_str()) else {
        return;
    };
    if app
        .run_on_main_thread(move || unsafe { unify_targets(data.as_ptr(), receive_drop) })
        .is_ok()
    {
        *previous = json;
    }
}
