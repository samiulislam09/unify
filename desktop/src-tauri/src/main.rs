#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod clipboard;
mod commands;
mod discovery;
mod file_transfer;
#[cfg(target_os = "macos")]
mod finder;
mod hub;
mod pairing;
mod phone;
mod platform;
mod protocol;
mod quick_share;
mod security;
mod smart;
mod storage;
mod transport;
mod updates;
use anyhow::{ensure, Context, Result};
use hub::*;
use pairing::*;
use parking_lot::Mutex;
use protocol::*;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::{HashMap, VecDeque},
    sync::Arc,
    time::Duration,
};
use storage::*;
use tauri::{
    menu::{Menu, MenuItem},
    tray::TrayIconBuilder,
    Emitter, Manager,
};
const PORT: u16 = 46017;
fn show(a: &tauri::AppHandle) {
    if let Some(w) = a.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}
fn replace_items(menu: &tauri::menu::Submenu<tauri::Wry>, items: &[(String, String)]) {
    for item in menu.items().unwrap_or_default() {
        let _ = menu.remove(&item);
    }
    for (id, title) in items {
        if let Ok(item) =
            MenuItem::with_id(menu.app_handle(), id.as_str(), title, true, None::<&str>)
        {
            let _ = menu.append(&item);
        }
    }
    let _ = menu.set_enabled(!items.is_empty());
}
fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|a, args, _| {
            show(a);
            quick_share::receive(a, quick_share::from_args(args))
        }))
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .plugin(tauri_plugin_autostart::Builder::new().build())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_notification::init())
        .invoke_handler(tauri::generate_handler![commands::request])
        .setup(|app| {
            let dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&dir)?;
            let h = Arc::new(Hub::new(
                security::Identity::open()?,
                Store::open(&dir.join("unify.sqlite"))?,
                Some(app.handle().clone()),
            ));
            app.manage(h.clone());
            if h.db.lock().settings.shortcut && phone::shortcut(app.handle(), true).is_err() {
                h.note("Clipboard shortcut unavailable")
            }
            tauri::async_runtime::spawn(phone::watch(h.clone()));
            tauri::async_runtime::spawn(updates::monitor(h.clone()));
            quick_share::install(app.handle());
            quick_share::receive(
                app.handle(),
                quick_share::from_args(std::env::args().collect()),
            );
            let menu = Menu::new(app)?;
            let status =
                MenuItem::with_id(app, "status", "No devices online", false, None::<&str>)?;
            menu.append(&status)?;
            for (id, label) in [
                ("open", "Open dashboard"),
                ("history", "Clipboard history"),
                ("phone", "Phone tools"),
                ("files", "Send files…"),
                ("clipboard", "Toggle clipboard"),
                ("alerts", "Toggle notifications"),
                ("quit", "Quit Unify"),
            ] {
                menu.append(&MenuItem::with_id(app, id, label, true, None::<&str>)?)?;
            }
            let recent = tauri::menu::Submenu::new(app, "Copy recent", false)?;
            menu.append(&recent)?;
            let ring = tauri::menu::Submenu::new(app, "Ring phone", false)?;
            menu.append(&ring)?;
            let state = h.clone();
            TrayIconBuilder::new()
                .icon(app.default_window_icon().context("icon")?.clone())
                .tooltip("Unify")
                .menu(&menu)
                .on_menu_event(move |app, e| match e.id.as_ref() {
                    item if item.starts_with("restore-") => {
                        if state.restore(&item[8..]).is_err() {
                            state.note("Clipboard item unavailable")
                        }
                    }
                    item if item.starts_with("ring-") => {
                        if !state.send(&item[5..], "device.ring", json!({})) {
                            state.note("Phone disconnected")
                        }
                    }
                    "quit" => app.exit(0),
                    "clipboard" | "alerts" => {
                        let mut db = state.db.lock();
                        let mut settings = db.settings.clone();
                        if e.id.as_ref() == "clipboard" {
                            settings.clipboard = !settings.clipboard;
                            state.out.lock().clear()
                        } else {
                            settings.alerts = !settings.alerts;
                            if !settings.alerts {
                                state.inbox.lock().clear()
                            }
                        }
                        let _ = db.configure(settings);
                    }
                    id => {
                        show(app);
                        let _ = app.emit("navigate", id);
                    }
                })
                .build(app)?;
            platform::monitor(h.clone());
            tauri::async_runtime::spawn(transport::listen(h.clone()));
            tauri::async_runtime::spawn(transport::reconnect(h.clone()));
            let d = h.clone();
            tauri::async_runtime::spawn(async move {
                loop {
                    if discovery::advertise(d.clone()).await.is_err() {
                        d.discovery_ok
                            .store(false, std::sync::atomic::Ordering::Relaxed);
                        d.note("Discovery unavailable. Retrying in 30 seconds.");
                        tokio::time::sleep(Duration::from_secs(30)).await;
                    }
                }
            });
            tauri::async_runtime::spawn(async move {
                let mut prev = String::new();
                let mut revision = None;
                let mut phones = vec![];
                #[cfg(target_os = "macos")]
                let mut targets = String::new();
                loop {
                    #[cfg(target_os = "macos")]
                    quick_share::targets(&h, &mut targets);
                    let key = {
                        let db = h.db.lock();
                        (db.revision, db.settings.history, db.settings.previews)
                    };
                    if revision != Some(key) {
                        let entries = h.db.lock().menu_entries().unwrap_or_default();
                        replace_items(&recent, &entries);
                        revision = Some(key);
                    }
                    let mut next = vec![];
                    let label = {
                        let db = h.db.lock();
                        let live = h.live.lock();
                        live.iter()
                            .filter_map(|(id, s)| {
                                db.peers.get(id).map(|p| {
                                    if p.os == "Android" {
                                        next.push((
                                            format!("ring-{id}"),
                                            p.name.replace('&', "&&"),
                                        ));
                                    }
                                    format!(
                                        "{}{}",
                                        p.name,
                                        s.status["battery"]
                                            .as_u64()
                                            .map(|v| format!(" {v}%"))
                                            .unwrap_or_default()
                                    )
                                })
                            })
                            .collect::<Vec<_>>()
                            .join(", ")
                    };
                    next.sort();
                    if phones != next {
                        replace_items(&ring, &next);
                        phones = next;
                    }
                    if label != prev {
                        let _ = status.set_text(if label.is_empty() {
                            "No devices online"
                        } else {
                            &label
                        });
                        prev = label;
                    }
                    tokio::time::sleep(Duration::from_secs(5)).await;
                }
            });
            Ok(())
        })
        .on_window_event(|w, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = w.hide();
            }
        })
        .build(tauri::generate_context!())
        .expect("Unable to start Unify")
        .run(|_app, _event| {
            #[cfg(target_os = "macos")]
            if let tauri::RunEvent::Opened { urls } = _event {
                quick_share::receive(
                    _app,
                    urls.into_iter()
                        .filter_map(|u| u.to_file_path().ok())
                        .collect(),
                );
            }
        });
}
