use crate::*;
#[tauri::command]
pub async fn request(
    h: tauri::State<'_, Arc<Hub>>,
    action: String,
    args: Value,
) -> Result<Value, String> {
    if action == "check_update" || action == "install_update" {
        let target = if action == "install_update" {
            Some(args["version"].as_str().ok_or("missing version")?)
        } else {
            None
        };
        return h
            .updates
            .run(&h, target)
            .await
            .map(|_| Value::Null)
            .map_err(|_| "Updater unavailable".into());
    }
    perform(h.inner().clone(), &action, args)
        .map_err(|_| "Action unavailable. Check the device, permission and connection.".into())
}
fn perform(h: Arc<Hub>, act: &str, a: Value) -> Result<Value> {
    let id = a["id"].as_str().unwrap_or("");
    match act {
        "phone" => return phone::command(&h, id, &a),
        "rescan" => {
            h.rescan();
            h.note("Refreshing local discovery and retrying offline computers");
        }
        "state" => {
            let db = h.db.lock();
            let live = h.live.lock();
            let pair = h.pairing.lock();
            let peers:Vec<_>=db.peers.values().map(|p|json!({"device":p,"heartbeat":live.get(&p.id).map(|s|s.at),"online":live.contains_key(&p.id),"status":live.get(&p.id).map(|s|&s.status)})).collect();
            return Ok(
                json!({"version":env!("CARGO_PKG_VERSION"),"update":*h.updates.status.lock(),"discovery":h.discovery_ok.load(std::sync::atomic::Ordering::Relaxed),"bindErrors":*h.bind_errors.lock(),"os":std::env::consts::OS,"explorer":quick_share::enabled(),"quick":!h.share.lock().is_empty(),"revision":db.revision,"name":h.name,"id":h.me.id,"peers":peers,"ips":h.bound.lock().keys().cloned().collect::<Vec<_>>(),"settings":db.settings,"pending":pair.pending.as_ref().map(|r|&r.peer),"invite":pair.offer.as_ref().filter(|o|o.expires>now()),"activity":*h.activity.lock(),"inbox":*h.inbox.lock(),"jobs":h.jobs.lock().values().cloned().collect::<Vec<_>>(),"history":db.history()?,"nearby":h.found.lock().len()}),
            );
        }
        "invite" => {
            let ip = h
                .bound
                .lock()
                .keys()
                .find(|ip| id.is_empty() || ip.to_string() == id)
                .copied()
                .context("no network")?;
            let mut pair = h.pairing.lock();
            ensure!(pair.pending.is_none());
            pair.offer = Some(Invite {
                version: 1,
                id: h.me.id.clone(),
                name: h.name.clone(),
                os: std::env::consts::OS.into(),
                host: ip.to_string(),
                port: PORT,
                cert: h.me.cert.clone(),
                token: format!("{}{}", uid().replace('-', ""), uid().replace('-', "")),
                expires: now() + 120000,
            });
        }
        "stop" => h.pairing.lock().offer = None,
        "approve" | "decline" => {
            let mut pair = h.pairing.lock();
            ensure!(pair
                .pending
                .as_ref()
                .is_some_and(|r| r.peer.id == id && r.expires > now()));
            if let Some(r) = pair.pending.take() {
                let _ = r.answer.send(act == "approve");
            }
        }
        "export" => {
            let app = h.app.as_ref().context("app")?;
            let invite = h.pairing.lock().offer.clone().context("expired")?;
            let path = app
                .path()
                .download_dir()?
                .join(format!("Unify-{}.unify", &uid()[..8]));
            let mut options = std::fs::OpenOptions::new();
            options.write(true).create_new(true);
            #[cfg(unix)]
            {
                use std::os::unix::fs::OpenOptionsExt;
                options.mode(0o600);
            }
            let mut file = options.open(&path)?;
            std::io::Write::write_all(&mut file, &serde_json::to_vec(&invite)?)?;
            h.note("Invitation saved in Downloads. Delete it after pairing.");
        }
        "join" => {
            let path = std::path::Path::new(id);
            ensure!(
                path.extension().is_some_and(|v| v == "unify")
                    && path.is_file()
                    && path.metadata()?.len() <= 4096
            );
            let i: Invite = serde_json::from_slice(&std::fs::read(path)?)?;
            i.validate()?;
            ensure!(
                i.id != h.me.id
                    && !h.db.lock().peers.contains_key(&i.id)
                    && h.dialing.lock().insert(i.id.clone())
            );
            let p = Peer {
                id: i.id.clone(),
                name: i.name,
                os: i.os,
                key: String::new(),
                cert: i.cert,
                host: i.host,
                port: i.port,
                caps: vec![],
                clipboard: true,
                files: true,
                auto: false,
                alerts: false,
                calls: false,
                seen: now(),
            };
            tauri::async_runtime::spawn(async move {
                if transport::dial(h.clone(), p, i.token).await.is_err() {
                    h.note("Could not pair. Check the code or try again.")
                }
                h.dialing.lock().remove(&i.id);
            });
        }
        "settings" => {
            let s: Settings = serde_json::from_value(a["settings"].clone())?;
            let old = h.db.lock().settings.clone();
            if old.shortcut != s.shortcut {
                phone::shortcut(h.app.as_ref().context("app")?, s.shortcut)?;
            }
            h.db.lock().configure(s.clone())?;
            if old.vpn && !s.vpn {
                h.live.lock().clear();
                h.phones.lock().clear();
            }
            h.out.lock().clear();
            if !s.alerts {
                h.inbox.lock().clear()
            }
        }
        "revoke" => h.revoke(id)?,
        "take_share" => return Ok(json!(std::mem::take(&mut *h.share.lock()))),
        #[cfg(windows)]
        "explorer" => quick_share::configure(a["enabled"] == true)?,
        "smart" => smart::action(
            &h,
            id,
            a["kind"].as_str().unwrap_or(""),
            a["target"].as_str().unwrap_or(""),
        )?,
        "clips" => return Ok(json!(h.db.lock().entries(id)?)),
        "forget_clip" => h.db.lock().discard(id)?,
        "pin_clip" => h.db.lock().pin(id)?,
        "copy_clip" => h.restore(id)?,
        "clear_history" => h.db.lock().clear_history()?,
        "permission" => {
            let mut db = h.db.lock();
            let mut p = db.peers.get(id).cloned().context("missing")?;
            match a["key"].as_str().unwrap_or("") {
                "clipboard" => p.clipboard = !p.clipboard,
                "alerts" => p.alerts = !p.alerts,
                "calls" => p.calls = !p.calls,
                "auto" => p.auto = !p.auto,
                "files" => p.files = !p.files,
                _ => anyhow::bail!("permission"),
            }
            db.save(p.clone())?;
            drop(db);
            if !p.clipboard {
                h.out.lock().remove(id);
            }
            if !p.files {
                if let Some(phone) = h.phones.lock().get_mut(id) {
                    phone.close_folder();
                }
                file_transfer::disconnect(&h, id)
            }
            if !p.alerts {
                h.inbox.lock().retain(|e| e["peer"] != id);
            }
        }
        "send" => {
            let paths: Vec<std::path::PathBuf> = serde_json::from_value(a["paths"].clone())?;
            ensure!(paths.len() <= 24);
            let target = id.to_string();
            tauri::async_runtime::spawn(async move {
                for path in paths {
                    if file_transfer::offer(h.clone(), target.clone(), path)
                        .await
                        .is_err()
                    {
                        h.note("Could not offer a file")
                    }
                }
            });
        }
        "accept" => file_transfer::accept(&h, id)?,
        "cancel" => file_transfer::cancel(&h, id),
        "ring" => {
            ensure!(h.db.lock().peers.contains_key(id) && h.send(id, "device.ring", json!({})))
        }
        "dismiss" | "reply" => {
            let db = h.db.lock();
            ensure!(db.settings.alerts && db.peers.get(id).is_some_and(|p| p.alerts));
            ensure!(h.send(
                id,
                if act == "dismiss" {
                    "notification.dismissed"
                } else {
                    "notification.reply"
                },
                json!({"key":a["key"],"text":a["text"]})
            ));
        }
        _ => anyhow::bail!("unknown"),
    }
    Ok(Value::Null)
}
