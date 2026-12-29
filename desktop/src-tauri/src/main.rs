#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod clipboard;
mod commands;
mod discovery;
mod file_transfer;
mod hub;
mod pairing;
mod platform;
mod protocol;
mod security;
mod storage;
mod transport;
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
fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|a, _, _| show(a)))
        .plugin(tauri_plugin_autostart::Builder::new().build())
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
            let menu = Menu::new(app)?;
            let status =
                MenuItem::with_id(app, "status", "No devices online", false, None::<&str>)?;
            menu.append(&status)?;
            for (id, label) in [
                ("open", "Open dashboard"),
                ("files", "Send files…"),
                ("clipboard", "Toggle clipboard"),
                ("alerts", "Toggle notifications"),
                ("quit", "Quit Unify"),
            ] {
                menu.append(&MenuItem::with_id(app, id, label, true, None::<&str>)?)?;
            }
            let state = h.clone();
            TrayIconBuilder::new()
                .icon(app.default_window_icon().context("icon")?.clone())
                .tooltip("Unify")
                .menu(&menu)
                .on_menu_event(move |app, e| match e.id.as_ref() {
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
                if discovery::advertise(d.clone()).await.is_err() {
                    d.note("Discovery unavailable")
                }
            });
            tauri::async_runtime::spawn(async move {
                let mut prev = String::new();
                loop {
                    let label = {
                        let db = h.db.lock();
                        let live = h.live.lock();
                        live.iter()
                            .filter_map(|(id, s)| {
                                db.peers.get(id).map(|p| {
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
        .run(tauri::generate_context!())
        .expect("Unable to start Unify");
}
