use crate::*;
use clipboard::picture;
use tauri_plugin_notification::NotificationExt;
use tokio::sync::mpsc::Sender;
pub struct Live {
    pub serial: String,
    pub sender: Sender<Event>,
    pub status: Value,
    pub at: u64,
}
pub struct Hub {
    pub updates: updates::Updates,
    pub epoch: std::sync::atomic::AtomicU64,
    pub discovery_ok: std::sync::atomic::AtomicBool,
    pub bind_errors: Mutex<Vec<String>>,
    pub partials: Mutex<Vec<file_transfer::Partial>>,
    pub phones: Mutex<HashMap<String, phone::Phone>>,
    pub share: Mutex<Vec<std::path::PathBuf>>,
    pub me: security::Identity,
    pub name: String,
    pub app: Option<tauri::AppHandle>,
    pub db: Mutex<Store>,
    pub pairing: Mutex<Pairing>,
    pub live: Mutex<HashMap<String, Live>>,
    pub found: Mutex<HashMap<String, (String, u16, u64)>>,
    pub bound: Mutex<std::collections::BTreeMap<std::net::IpAddr, tokio::task::AbortHandle>>,
    pub clock: Mutex<clipboard::Clock>,
    pub out: Mutex<HashMap<String, Event>>,
    pub activity: Mutex<VecDeque<Value>>,
    pub jobs: Mutex<HashMap<String, file_transfer::Job>>,
    pub inbox: Mutex<VecDeque<Value>>,
    pub dialing: Mutex<std::collections::HashSet<String>>,
}
impl Hub {
    pub fn new(me: security::Identity, db: Store, app: Option<tauri::AppHandle>) -> Self {
        Self {
            updates: Default::default(),
            epoch: Default::default(),
            discovery_ok: Default::default(),
            bind_errors: Default::default(),
            partials: Default::default(),
            phones: Default::default(),
            share: Default::default(),
            me,
            db: Mutex::new(db),
            app,
            name: hostname::get()
                .unwrap_or_default()
                .to_string_lossy()
                .chars()
                .take(48)
                .collect(),
            pairing: Default::default(),
            live: Default::default(),
            found: Default::default(),
            bound: Default::default(),
            clock: Default::default(),
            out: Default::default(),
            activity: Default::default(),
            jobs: Default::default(),
            inbox: Default::default(),
            dialing: Default::default(),
        }
    }
    pub fn rescan(&self) {
        self.found.lock().clear();
        self.epoch
            .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }
    pub fn epoch(&self) -> u64 {
        self.epoch.load(std::sync::atomic::Ordering::Relaxed)
    }
    pub fn note(&self, s: &str) {
        let mut list = self.activity.lock();
        list.push_front(json!({"at":now(),"text":s}));
        list.truncate(20)
    }
    pub fn notify(&self, title: &str, body: &str) {
        if let Some(a) = &self.app {
            let _ = a.notification().builder().title(title).body(body).show();
        }
    }
    pub fn send(&self, id: &str, kind: &str, payload: Value) -> bool {
        self.dispatch(Event::new(&self.me.id, id, kind, payload))
    }
    pub fn dispatch(&self, mut e: Event) -> bool {
        // Queue a reference to the current copy. A slow peer must not accumulate image bodies.
        if e.kind == "clipboard.updated" {
            e.payload = Value::Null;
        }
        self.live
            .lock()
            .get(&e.target_device_id)
            .is_some_and(|v| v.sender.try_send(e).is_ok())
    }
    pub fn revoke(&self, id: &str) -> Result<()> {
        self.db.lock().remove(id)?;
        self.live.lock().remove(id);
        self.phones.lock().remove(id);
        self.partials.lock().retain(|v| v.peer != id);
        self.out.lock().remove(id);
        self.inbox.lock().retain(|e| e["peer"] != id);
        file_transfer::disconnect(self, id);
        self.note("Device removed");
        Ok(())
    }
    pub fn watching(&self) -> bool {
        let db = self.db.lock();
        db.settings.clipboard && (db.settings.history || db.peers.values().any(|p| p.clipboard))
    }
    pub fn local_clip(&self, text: String) {
        self.publish("text/plain", text)
    }
    pub fn publish(&self, mime: &str, text: String) {
        let mut db = self.db.lock();
        let png = mime == picture::MIME;
        if !db.settings.clipboard
            || (png && !db.settings.images)
            || (!png && !clipboard::allowed(&text, db.settings.filter))
        {
            self.out.lock().clear();
            return;
        }
        let t = now();
        let id = uid();
        if !self.clock.lock().accept(t, &id, &text) {
            return;
        }
        self.out.lock().clear();
        if db.remember(mime, &text).is_err() {
            self.note("Clipboard history unavailable")
        }
        let digest = hash(&text);
        for p in db.peers.values().filter(|p| {
            p.clipboard
                && p.caps
                    .iter()
                    .any(|s| s == if png { picture::CAP } else { "clipboard" })
        }) {
            let mut e = Event::new(
                &self.me.id,
                &p.id,
                "clipboard.updated",
                json!({"mimeType":mime,"content":text,"hash":digest}),
            );
            e.id = id.clone();
            e.timestamp = t;
            self.out.lock().insert(p.id.clone(), e.clone());
            self.dispatch(e);
        }
    }
    pub fn restore(&self, id: &str) -> Result<()> {
        let (mime, s) = self.db.lock().recall(id)?;
        self.restore_content(&mime, s)
    }
    pub fn restore_content(&self, mime: &str, s: String) -> Result<()> {
        let mut clock = self.clock.lock();
        if mime == picture::MIME {
            ensure!(platform::write_image(&decode(&s)?))
        } else {
            ensure!(self.write_clipboard(&s))
        }
        *clock = Default::default();
        clock.accept(now(), &uid(), &s);
        self.out.lock().clear();
        self.note("Copied from history");
        Ok(())
    }
    pub fn on_event(self: &Arc<Self>, p: &Peer, e: &Event) {
        let settings = self.db.lock().settings.clone();
        let id = &p.id;
        if p.caps.iter().any(|v| v == "phone.v1")
            && (e.kind.starts_with("screen.")
                || e.kind.starts_with("folder.")
                || e.kind.starts_with("call.")
                || e.kind.starts_with("phone."))
        {
            if e.kind != "phone.link" || settings.clipboard {
                self.phones
                    .lock()
                    .entry(id.clone())
                    .or_default()
                    .event(p, e);
                if e.kind == "phone.link" && p.clipboard {
                    self.notify("Link received", "Review it in Phone tools")
                }
            }
        }
        match e.kind.as_str() {
            "connection.ping" => {
                self.send(id, "connection.pong", json!({}));
            }
            "device.status" => {
                if let Some(v) = self.live.lock().get_mut(id) {
                    let battery = e.payload["battery"].as_u64().filter(|x| *x <= 100);
                    if let (Some(b), Some(old)) = (battery, v.status["battery"].as_u64()) {
                        if (b <= 15 && old > 15) || (b == 100 && old < 100) {
                            self.notify(&p.name, &format!("Battery at {b}%"));
                        }
                    }
                    v.status = json!({"battery":battery,"charging":e.payload["charging"].as_bool(),"network":e.get("network").chars().take(32).collect::<String>()});
                }
            }
            "clipboard.updated" if p.clipboard && settings.clipboard => {
                let s = e.get("content");
                let mime = e.get("mimeType");
                if e.get("hash") != hash(s) {
                    return;
                }
                let png = match mime {
                    "text/plain" if clipboard::allowed(s, settings.filter) => None,
                    picture::MIME
                        if settings.images
                            && p.caps.iter().any(|c| c == picture::CAP)
                            && s.len() <= picture::MAX_ENCODED =>
                    {
                        let Ok(bytes) = decode(s) else { return };
                        Some(bytes)
                    }
                    _ => return,
                };
                let mut db = self.db.lock();
                if !db.settings.clipboard
                    || !db.peers.get(id).is_some_and(|p| p.clipboard)
                    || (png.is_some() && !db.settings.images)
                {
                    return;
                }
                let mut clock = self.clock.lock();
                if clock.accept(e.timestamp, &e.id, s) {
                    let wrote = if let Some(bytes) = &png {
                        platform::write_image(bytes)
                    } else {
                        self.write_clipboard(s)
                    };
                    if !wrote {
                        *clock = Default::default();
                        self.note("Clipboard write denied or invalid");
                        return;
                    }
                    self.out.lock().clear();
                    if db.remember(mime, s).is_err() {
                        self.note("Clipboard history unavailable")
                    }
                    self.note(if png.is_some() {
                        "Received clipboard image"
                    } else {
                        "Received clipboard text"
                    });
                }
                drop(clock);
                drop(db);
                self.send(id, "clipboard.ack", json!({"eventId":e.id}));
            }
            "clipboard.ack" => {
                let mut out = self.out.lock();
                if out.get(id).is_some_and(|x| x.id == e.get("eventId")) {
                    out.remove(id);
                    self.note("Clipboard delivered")
                }
            }
            "notification.created" | "notification.updated" | "notification.dismissed"
                if p.alerts && settings.alerts =>
            {
                let key = e.get("key");
                if key.len() > 256 || key.is_empty() {
                    return;
                }
                let mut inbox = self.inbox.lock();
                inbox.retain(|v| v["peer"] != *id || v["key"] != key);
                if e.kind != "notification.dismissed" {
                    let title = e.get("app");
                    let body = e.get("body");
                    if title.len() > 128 || body.len() > 1500 || !clipboard::allowed(body, true) {
                        return;
                    }
                    inbox.push_front(json!({"peer":id,"key":key,"title":title,"body":body,"at":e.timestamp,"reply":e.payload["reply"]==true}));
                    inbox.truncate(40);
                    self.notify(title, body);
                }
            }
            "call.incoming" | "call.active" | "call.ended" if p.calls => {
                let msg = match e.kind.as_str() {
                    "call.incoming" => "Incoming call",
                    "call.active" => "Phone in use",
                    _ => "Call ended",
                };
                self.notify(&p.name, msg);
                self.note(msg);
            }
            k if k.starts_with("file.") && p.files => file_transfer::event(self, p, e),
            _ => {}
        }
    }
}
impl Hub {
    #[cfg(any(not(test), target_os = "macos"))]
    fn write_clipboard(&self, s: &str) -> bool {
        platform::write(s)
    }
    #[cfg(all(test, not(target_os = "macos")))]
    fn write_clipboard(&self, _: &str) -> bool {
        true
    }
}
