use crate::*;
use tauri_plugin_global_shortcut::{GlobalShortcutExt, ShortcutState};

#[derive(Default)]
pub struct Phone {
    #[cfg(target_os = "macos")]
    pub finder: Option<finder::Share>,
    pub folder: Value,
    request: String,
    download: Option<(String, String, u64, u64)>,
    pub link: String,
    message: String,
    call: String,
    session: String,
    at: u64,
    camera: bool,
    control: bool,
    typing: bool,
    frame: String,
    seq: u64,
}

impl Phone {
    fn clear_video(&mut self) {
        self.frame.clear();
        self.session.clear();
        self.at = 0;
        self.control = false;
        self.typing = false;
        self.camera = false;
    }
    pub fn close_folder(&mut self) {
        #[cfg(target_os = "macos")]
        {
            self.finder = None;
        }
        self.folder = Value::Null;
        self.request.clear();
        self.download = None;
    }
    pub fn requested(&mut self, e: &Event) -> bool {
        let Some((key, name, size, expires)) = &self.download else {
            return false;
        };
        if *expires < now()
            || key != e.get("request")
            || name != e.get("name")
            || e.payload["size"].as_u64() != Some(*size)
        {
            return false;
        }
        self.download = None;
        self.message = "Downloading to your Unify folder".into();
        true
    }
    pub fn event(&mut self, p: &Peer, e: &Event) {
        #[cfg(target_os = "macos")]
        if e.kind == "folder.result" && p.files {
            if let Some(share) = &self.finder {
                if share.reply(e) {
                    return;
                }
            }
        }
        match e.kind.as_str() {
            "folder.closed" => self.close_folder(),
            "folder.result"
                if p.files && !self.request.is_empty() && self.request == e.get("request") =>
            {
                if e.payload["entries"]
                    .as_array()
                    .is_some_and(|entries| entries.len() <= 80 && entries.iter().all(valid_entry))
                {
                    self.folder = e.payload.clone();
                } else if !e.get("error").is_empty() {
                    self.folder = json!({"error":e.get("error").chars().take(180).collect::<String>(),"request":self.request});
                }
                self.request.clear();
            }
            "phone.message" => self.message = e.get("message").chars().take(180).collect(),
            "phone.link" if p.clipboard && web(e.get("value")) => self.link = e.get("value").into(),
            "screen.ready" if uuid::Uuid::parse_str(e.get("session")).is_ok() => {
                if self.session != e.get("session") {
                    self.clear_video()
                }
                self.session = e.get("session").into();
                self.at = now();
                self.camera = e.payload["camera"] == true;
                self.typing = !self.camera && e.payload["typing"] == true;
                self.control = !self.camera && e.payload["control"] == true;
            }
            "screen.frame"
                if !self.session.is_empty()
                    && e.get("session") == self.session
                    && now() < self.at + 6500 =>
            {
                let data = e.get("jpeg");
                if valid_frame(data) {
                    self.frame = data.into();
                    self.seq = self.seq.wrapping_add(1);
                }
            }
            "screen.end" if self.session == e.get("session") => self.clear_video(),
            "call.incoming" | "call.active" | "call.ended" if p.calls => self.call = e.kind.clone(),
            _ => {}
        }
    }
    fn snapshot(&mut self, a: &Value, files: bool, clip: bool, calls: bool) -> Value {
        if now() > self.at + 6500 {
            self.clear_video()
        }
        let jpeg = if a["seq"].as_u64() != Some(self.seq) && !self.frame.is_empty() {
            Some(&self.frame)
        } else {
            None
        };
        #[cfg(target_os = "macos")]
        let mounted = self.finder.is_some();
        #[cfg(not(target_os = "macos"))]
        let mounted = false;
        json!({"mounted":mounted,"folder":if files{&self.folder}else{&Value::Null},"message":self.message,"link":if clip{&self.link}else{""},"call":if calls{&self.call}else{""},"session":self.session,"camera":self.camera,"control":self.control,"typing":self.typing,"seq":self.seq,"jpeg":jpeg})
    }
}
fn valid_entry(row: &Value) -> bool {
    row["name"].as_str().is_some_and(|s| s.len() <= 1024)
        && row["directory"].is_boolean()
        && row["size"].as_i64().is_some()
        && row["token"]
            .as_str()
            .is_some_and(|v| uuid::Uuid::parse_str(v).is_ok())
}
fn valid_frame(data: &str) -> bool {
    if data.len() > 327680 {
        return false;
    }
    let Ok(jpeg) = decode(data) else { return false };
    if !jpeg.starts_with(&[255, 216]) || !jpeg.ends_with(&[255, 217]) {
        return false;
    }
    image::ImageReader::with_format(std::io::Cursor::new(jpeg), image::ImageFormat::Jpeg)
        .into_dimensions()
        .is_ok_and(|(w, h)| w > 0 && h > 0 && w <= 1024 && h <= 1024)
}
pub fn web(value: &str) -> bool {
    value.len() <= 4096
        && !value.chars().any(char::is_control)
        && tauri::Url::parse(value).is_ok_and(|u| {
            matches!(u.scheme(), "http" | "https")
                && u.host().is_some()
                && u.username().is_empty()
                && u.password().is_none()
        })
}
pub fn command(h: &Arc<Hub>, id: &str, a: &Value) -> Result<Value> {
    let op = a["op"].as_str().context("op")?;
    let db = h.db.lock();
    let p = db.peers.get(id).context("device")?;
    ensure!(p.caps.iter().any(|v| v == "phone.v1") && h.live.lock().contains_key(id));
    let mut all = h.phones.lock();
    let phone = all.entry(id.into()).or_default();
    let clip = p.clipboard && db.settings.clipboard;
    let mut data = a["data"].clone();
    #[cfg(target_os = "macos")]
    if op == "finder" {
        ensure!(p.files);
        if a["data"]["enabled"] == true {
            if phone.finder.is_none() {
                phone.finder = Some(finder::start(h, id)?);
            }
            if h.app.is_some() {
                ensure!(platform::write(&phone.finder.as_ref().unwrap().url))
            }
        } else {
            phone.finder = None;
        }
        return Ok(Value::Null);
    }
    if op == "state" {
        return Ok(phone.snapshot(a, p.files, clip, p.calls));
    }
    if op == "openLink" {
        ensure!(clip && web(&phone.link) && a["data"]["value"] == phone.link);
        open::that_detached(tauri::Url::parse(&phone.link)?.as_str())?;
        phone.link.clear();
        return Ok(Value::Null);
    }
    if op == "downloads" {
        let path = if db.settings.folder.is_empty() {
            h.app
                .as_ref()
                .context("app")?
                .path()
                .download_dir()?
                .join("Unify")
        } else {
            std::path::PathBuf::from(&db.settings.folder)
        };
        ensure!(path.is_dir());
        open::that_detached(path)?;
        return Ok(Value::Null);
    }
    if op == "dismissMessage" {
        phone.message.clear();
        return Ok(Value::Null);
    }
    if op == "dismiss" {
        phone.link.clear();
        phone.message.clear();
        return Ok(Value::Null);
    }
    match op {
        "folder.list" | "folder.get" => {
            ensure!(p.files);
            let request = uid();
            if op == "folder.get" {
                let entry = phone.folder["entries"]
                    .as_array()
                    .context("folder")?
                    .iter()
                    .find(|v| v["token"] == data["token"] && v["directory"] == false)
                    .context("selection")?;
                phone.download = Some((
                    request.clone(),
                    entry["name"].as_str().unwrap().into(),
                    entry["size"].as_u64().unwrap_or(u64::MAX),
                    now() + 180000,
                ));
                phone.message = "Requesting file…".into();
            } else {
                phone.folder = Value::Null;
            }
            phone.request = request.clone();
            data["request"] = json!(request);
        }
        "phone.media" => ensure!(matches!(
            data["action"].as_str(),
            Some("previous" | "play" | "pause" | "next")
        )),
        "phone.call" => ensure!(
            p.calls
                && matches!(
                    data["action"].as_str(),
                    Some("dial" | "answer" | "reject" | "hangup")
                )
        ),
        "phone.link" => ensure!(clip && web(data["value"].as_str().unwrap_or(""))),
        "screen.watch" | "screen.gesture" | "screen.type" | "screen.stop" => {
            ensure!(
                !phone.session.is_empty()
                    && data["session"] == phone.session
                    && now() < phone.at + 6500
            );
            if op == "screen.gesture" {
                ensure!(phone.control)
            }
            if op == "screen.type" {
                ensure!(
                    phone.typing
                        && !phone.camera
                        && data["text"].as_str().is_some_and(|s| s.len() <= 2048)
                )
            }
        }
        _ => anyhow::bail!("invalid operation"),
    }
    ensure!(data.is_object() && data.to_string().len() <= 16384);
    drop(all);
    drop(db);
    ensure!(h.send(id, op, data));
    Ok(Value::Null)
}
pub fn shortcut(app: &tauri::AppHandle, on: bool) -> Result<()> {
    let keys = "CommandOrControl+Shift+V";
    let hot = app.global_shortcut();
    if on && !hot.is_registered(keys) {
        hot.on_shortcut(keys, |app, _, event| {
            if event.state == ShortcutState::Pressed {
                show(app);
                let _ = app.emit("navigate", "history");
            }
        })?;
    } else if !on && hot.is_registered(keys) {
        hot.unregister(keys)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn validate_inputs() {
        assert!(!web("file:///etc/passwd"));
        assert!(!web("https://someone@example.org"));
        assert!(web("https://example.org/demo"));
        assert!(!valid_frame("YWJj"));
        let mut buf = std::io::Cursor::new(Vec::new());
        image::DynamicImage::new_rgb8(300, 600)
            .write_to(&mut buf, image::ImageFormat::Jpeg)
            .unwrap();
        assert!(valid_frame(&encode(buf.into_inner())));
        let mut phone = Phone::default();
        let mut offer = Event::new(
            "a",
            "b",
            "file.offer",
            json!({"request":"ok","name":"wrong","size":8}),
        );
        phone.download = Some(("ok".into(), "test".into(), 8, now() + 3000));
        assert!(!phone.requested(&offer));
        offer.payload["name"] = json!("test");
        assert!(phone.requested(&offer));
        assert!(!phone.requested(&offer));
    }
}

// A watch only publishes new, stable regular files. Never mirror deletions.
pub async fn watch(h: Arc<Hub>) {
    use std::{path::PathBuf, time::SystemTime};
    let mut baselines: HashMap<(String, String), HashMap<PathBuf, (u64, SystemTime, bool)>> =
        HashMap::new();
    loop {
        tokio::time::sleep(Duration::from_secs(6)).await;
        let watches = {
            let db = h.db.lock();
            let live = h.live.lock();
            db.settings
                .watch
                .iter()
                .filter(|(id, _)| {
                    live.contains_key(*id) && db.peers.get(*id).is_some_and(|p| p.files)
                })
                .map(|(id, path)| (id.clone(), path.clone()))
                .collect::<Vec<_>>()
        };
        baselines.retain(|pair, _| watches.contains(pair));
        for pair in watches {
            let Ok(mut dir) = tokio::fs::read_dir(&pair.1).await else {
                continue;
            };
            let mut files = HashMap::new();
            let mut complete = true;
            loop {
                let entry = match dir.next_entry().await {
                    Ok(Some(e)) => e,
                    Ok(None) => break,
                    Err(_) => {
                        complete = false;
                        break;
                    }
                };
                if files.len() >= 20000 {
                    complete = false;
                    break;
                }
                if entry.file_name().to_string_lossy().starts_with('.')
                    || !entry.file_type().await.is_ok_and(|ft| ft.is_file())
                {
                    continue;
                }
                let Ok(m) = entry.metadata().await else {
                    continue;
                };
                let Ok(changed) = m.modified() else { continue };
                let path = entry.path();
                let old = baselines.get(&pair).and_then(|b| b.get(&path));
                let mut sent = !baselines.contains_key(&pair) || old.is_some_and(|v| v.2);
                if !sent
                    && old.is_some_and(|v| v.0 == m.len() && v.1 == changed)
                    && h.jobs.lock().len() < 22
                {
                    if h.db.lock().settings.watch.get(&pair.0) == Some(&pair.1) {
                        sent = file_transfer::offer_checked(
                            h.clone(),
                            pair.0.clone(),
                            path.clone(),
                            Some(&pair.1),
                        )
                        .await
                        .is_ok();
                    }
                }
                files.insert(path, (m.len(), changed, sent));
            }
            if complete {
                baselines.insert(pair, files);
            }
        }
    }
}
