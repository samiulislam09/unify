use crate::*;
use tauri_plugin_notification::NotificationExt;
use tokio::sync::mpsc::Sender;
pub struct Live {
    pub serial: String,
    pub sender: Sender<Event>,
    pub status: Value,
    pub at: u64,
}
pub struct Hub {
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
    pub fn dispatch(&self, e: Event) -> bool {
        self.live
            .lock()
            .get(&e.target_device_id)
            .is_some_and(|v| v.sender.try_send(e).is_ok())
    }
    pub fn revoke(&self, id: &str) -> Result<()> {
        self.db.lock().remove(id)?;
        self.live.lock().remove(id);
        self.out.lock().remove(id);
        self.inbox.lock().retain(|e| e["peer"] != id);
        file_transfer::disconnect(self, id);
        self.note("Device removed");
        Ok(())
    }
    pub fn watching(&self) -> bool {
        let db = self.db.lock();
        db.settings.clipboard && db.peers.values().any(|p| p.clipboard)
    }
    pub fn local_clip(&self, text: String) {
        let db = self.db.lock();
        if !db.settings.clipboard || !clipboard::allowed(&text, db.settings.filter) {
            self.out.lock().clear();
            return;
        }
        let t = now();
        let id = uid();
        if !self.clock.lock().accept(t, &id, &text) {
            return;
        }
        for p in db
            .peers
            .values()
            .filter(|p| p.clipboard && p.caps.iter().any(|s| s == "clipboard"))
        {
            let mut e = Event::new(
                &self.me.id,
                &p.id,
                "clipboard.updated",
                json!({"mimeType":"text/plain","content":text,"hash":hash(&text)}),
            );
            e.id = id.clone();
            e.timestamp = t;
            self.out.lock().insert(p.id.clone(), e.clone());
            self.dispatch(e);
        }
    }
    pub fn on_event(self: &Arc<Self>, p: &Peer, e: &Event) {
        let settings = self.db.lock().settings.clone();
        let id = &p.id;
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
                if e.get("mimeType") != "text/plain"
                    || !clipboard::allowed(s, settings.filter)
                    || e.get("hash") != hash(s)
                {
                    return;
                }
                let mut clock = self.clock.lock();
                if clock.accept(e.timestamp, &e.id, s) {
                    if !self.write_clipboard(s) {
                        *clock = Default::default();
                        self.note("Clipboard write denied");
                        return;
                    }
                    self.out.lock().clear();
                    self.note("Received clipboard text");
                }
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
