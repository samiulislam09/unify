//! A short-lived, loopback-only WebDAV view over the phone's granted tree.
use crate::*;
use dav_server::{davpath::DavPath, fs::*, DavHandler, DavMethodSet};
use hyper::{server::conn::http1, service::service_fn};
use hyper_util::rt::TokioIo;
use std::{
    io::SeekFrom,
    sync::Weak,
    time::{SystemTime, UNIX_EPOCH},
};
use tokio::{net::TcpListener, sync::oneshot, time::timeout};

pub struct Share {
    pub url: String,
    stop: tokio::task::AbortHandle,
    request: Arc<Mutex<Option<(String, oneshot::Sender<Value>)>>>,
}
impl Drop for Share {
    fn drop(&mut self) {
        self.stop.abort();
    }
}
impl Share {
    pub fn reply(&self, e: &Event) -> bool {
        let mut pending = self.request.lock();
        if pending
            .as_ref()
            .is_some_and(|(id, _)| id == e.get("request"))
        {
            let _ = pending.take().unwrap().1.send(e.payload.clone());
            return true;
        }
        false
    }
}
#[derive(Clone)]
struct Tree {
    hub: Weak<Hub>,
    peer: String,
    pending: Arc<Mutex<Option<(String, oneshot::Sender<Value>)>>>,
    gate: Arc<tokio::sync::Mutex<()>>,
    cache: Arc<Mutex<HashMap<String, (u64, Vec<Node>)>>>,
}
#[derive(Clone, Debug, Deserialize)]
struct Node {
    name: String,
    token: String,
    directory: bool,
    size: i64,
    modified: u64,
}
impl DavMetaData for Node {
    fn len(&self) -> u64 {
        self.size.max(0) as u64
    }
    fn is_dir(&self) -> bool {
        self.directory
    }
    fn modified(&self) -> FsResult<SystemTime> {
        UNIX_EPOCH
            .checked_add(Duration::from_millis(self.modified.min(now())))
            .ok_or(FsError::GeneralFailure)
    }
}
impl DavDirEntry for Node {
    fn name(&self) -> Vec<u8> {
        self.name.as_bytes().to_vec()
    }
    fn metadata(&self) -> FsFuture<'_, Box<dyn DavMetaData>> {
        Box::pin(async { Ok(Box::new(self.clone()) as _) })
    }
}
impl Tree {
    async fn query(&self, kind: &str, mut payload: Value) -> FsResult<Value> {
        let _guard = self.gate.lock().await;
        tokio::time::sleep(Duration::from_millis(38)).await;
        let h = self.hub.upgrade().ok_or(FsError::Forbidden)?;
        let key = uid();
        payload["request"] = json!(key);
        let (tx, rx) = oneshot::channel();
        {
            if !h.db.lock().peers.get(&self.peer).is_some_and(|p| p.files) {
                return Err(FsError::Forbidden);
            }
            let phones = h.phones.lock();
            if !phones
                .get(&self.peer)
                .and_then(|p| p.finder.as_ref())
                .is_some_and(|s| Arc::ptr_eq(&s.request, &self.pending))
            {
                return Err(FsError::Forbidden);
            }
            *self.pending.lock() = Some((key, tx));
        }
        if !h.send(&self.peer, kind, payload) {
            return Err(FsError::Forbidden);
        }
        let v = timeout(Duration::from_secs(12), rx)
            .await
            .map_err(|_| FsError::GeneralFailure)?
            .map_err(|_| FsError::GeneralFailure)?;
        if v["error"].is_string() {
            return Err(FsError::NotFound);
        }
        Ok(v)
    }
    async fn children(&self, dir: &Node) -> FsResult<Vec<Node>> {
        if !dir.directory {
            return Err(FsError::NotFound);
        }
        if let Some((_, v)) = self
            .cache
            .lock()
            .get(&dir.token)
            .filter(|(t, _)| now() < *t + 8000)
        {
            return Ok(v.clone());
        }
        let mut all = vec![];
        for offset in (0..1600).step_by(80) {
            let mut result = self
                .query("folder.list", json!({"token":dir.token,"offset":offset}))
                .await?;
            let page: Vec<Node> = serde_json::from_value(result["entries"].take())
                .map_err(|_| FsError::GeneralFailure)?;
            if page.len() > 80 {
                return Err(FsError::GeneralFailure);
            }
            all.extend(page.into_iter().filter(|n| {
                !n.name.is_empty()
                    && !n.name.starts_with('.')
                    && !n.name.contains(['/', '\\', '\0'])
                    && n.name.len() <= 255
                    && uuid::Uuid::parse_str(&n.token).is_ok()
                    && (n.directory || n.size >= 0)
            }));
            if result["more"] != true {
                break;
            }
        }
        let mut cache = self.cache.lock();
        cache.retain(|_, (time, _)| now() < *time + 8000);
        if cache.len() > 20 {
            cache.clear()
        }
        cache.insert(dir.token.clone(), (now(), all.clone()));
        Ok(all)
    }
    async fn resolve(&self, path: &DavPath) -> FsResult<Node> {
        let mut node = Node {
            name: String::new(),
            token: String::new(),
            directory: true,
            size: 0,
            modified: 0,
        };
        let path = std::str::from_utf8(path.as_bytes()).map_err(|_| FsError::NotFound)?;
        for (depth, name) in path.split('/').filter(|s| !s.is_empty()).enumerate() {
            if depth >= 32 || name.starts_with('.') {
                return Err(FsError::NotFound);
            }
            node = self
                .children(&node)
                .await?
                .into_iter()
                .find(|n| n.name == name)
                .ok_or(FsError::NotFound)?;
        }
        Ok(node)
    }
}
impl DavFileSystem for Tree {
    fn metadata<'a>(&'a self, path: &'a DavPath) -> FsFuture<'a, Box<dyn DavMetaData>> {
        Box::pin(async move { Ok(Box::new(self.resolve(path).await?) as _) })
    }
    fn read_dir<'a>(
        &'a self,
        path: &'a DavPath,
        _: ReadDirMeta,
    ) -> FsFuture<'a, FsStream<Box<dyn DavDirEntry>>> {
        Box::pin(async move {
            let rows = self.children(&self.resolve(path).await?).await?;
            Ok(Box::pin(futures_util::stream::iter(
                rows.into_iter()
                    .map(|r| Ok(Box::new(r) as Box<dyn DavDirEntry>)),
            )) as _)
        })
    }
    fn open<'a>(&'a self, path: &'a DavPath, opts: OpenOptions) -> FsFuture<'a, Box<dyn DavFile>> {
        Box::pin(async move {
            if opts.write || opts.append || opts.truncate || opts.create || opts.create_new {
                return Err(FsError::Forbidden);
            }
            let entry = self.resolve(path).await?;
            if entry.directory {
                return Err(FsError::Forbidden);
            }
            Ok(Box::new(Reader {
                tree: self.clone(),
                entry,
                at: 0,
            }) as _)
        })
    }
}
struct Reader {
    tree: Tree,
    entry: Node,
    at: u64,
}
impl std::fmt::Debug for Reader {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str("Phone document")
    }
}
impl DavFile for Reader {
    fn metadata(&mut self) -> FsFuture<'_, Box<dyn DavMetaData>> {
        Box::pin(async { Ok(Box::new(self.entry.clone()) as _) })
    }
    fn write_buf(&mut self, _: Box<dyn bytes::Buf + Send>) -> FsFuture<'_, ()> {
        Box::pin(async { Err(FsError::Forbidden) })
    }
    fn write_bytes(&mut self, _: bytes::Bytes) -> FsFuture<'_, ()> {
        Box::pin(async { Err(FsError::Forbidden) })
    }
    fn flush(&mut self) -> FsFuture<'_, ()> {
        Box::pin(async { Ok(()) })
    }
    fn seek(&mut self, pos: SeekFrom) -> FsFuture<'_, u64> {
        Box::pin(async move {
            self.at = match pos {
                SeekFrom::Start(n) => Some(n),
                SeekFrom::Current(n) => self.at.checked_add_signed(n),
                SeekFrom::End(n) => self.entry.len().checked_add_signed(n),
            }
            .ok_or(FsError::GeneralFailure)?;
            Ok(self.at)
        })
    }
    fn read_bytes(&mut self, count: usize) -> FsFuture<'_, bytes::Bytes> {
        Box::pin(async move {
            if self.at >= self.entry.len() || count == 0 {
                return Ok(bytes::Bytes::new());
            }
            let n = count.min(196608).min((self.entry.len() - self.at) as usize);
            let v = self
                .tree
                .query(
                    "folder.read",
                    json!({"token":self.entry.token,"offset":self.at,"length":n}),
                )
                .await?;
            let raw =
                decode(v["content"].as_str().unwrap_or("")).map_err(|_| FsError::GeneralFailure)?;
            if raw.is_empty() || raw.len() > n {
                return Err(FsError::GeneralFailure);
            }
            self.at += raw.len() as u64;
            Ok(raw.into())
        })
    }
}
pub fn start(h: &Arc<Hub>, peer: &str) -> Result<Share> {
    let tcp = std::net::TcpListener::bind(("127.0.0.1", 0))?;
    tcp.set_nonblocking(true)?;
    let port = tcp.local_addr()?.port();
    let path = format!("/{}", uid());
    let url = format!("http://127.0.0.1:{port}{path}/");
    let tree = Tree {
        peer: peer.into(),
        hub: Arc::downgrade(h),
        gate: Default::default(),
        pending: Default::default(),
        cache: Default::default(),
    };
    let request = tree.pending.clone();
    let handler = DavHandler::builder()
        .strip_prefix(path.clone())
        .methods(DavMethodSet::WEBDAV_RO)
        .read_buf_size(196608)
        .filesystem(Box::new(tree))
        .build_handler();
    let listener = TcpListener::from_std(tcp)?;
    let stop = tokio::spawn(async move {
        let mut tasks = tokio::task::JoinSet::new();
        while let Ok((socket, _)) = listener.accept().await {
            while tasks.try_join_next().is_some() {}
            if tasks.len() >= 12 {
                continue;
            }
            let handler = handler.clone();
            let path = path.clone();
            tasks.spawn(async move {
                let service = service_fn(move |r: hyper::Request<hyper::body::Incoming>| {
                    let handler = handler.clone();
                    let ok =
                        r.uri().path() == path || r.uri().path().starts_with(&format!("{path}/"));
                    async move {
                        let response = if ok {
                            handler.handle(r).await
                        } else {
                            hyper::Response::builder()
                                .status(404)
                                .body(dav_server::body::Body::from("Missing"))
                                .unwrap()
                        };
                        Ok::<_, std::convert::Infallible>(response)
                    }
                });
                let _ = http1::Builder::new()
                    .serve_connection(TokioIo::new(socket), service)
                    .await;
            });
        }
    })
    .abort_handle();
    Ok(Share { url, request, stop })
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    pub(crate) async fn http(url: &tauri::Url, method: &str, path: &str) -> Result<String> {
        let mut tcp = tokio::net::TcpStream::connect(("127.0.0.1", url.port().unwrap())).await?;
        let req=format!("{method} {path} HTTP/1.1\r\nHost: 127.0.0.1:{}\r\nDepth: 1\r\nConnection: close\r\nContent-Length: 0\r\n\r\n",url.port().unwrap());
        tcp.write_all(req.as_bytes()).await?;
        let mut text = String::new();
        timeout(Duration::from_secs(5), tcp.read_to_string(&mut text)).await??;
        Ok(text)
    }
    #[tokio::test]
    async fn browse_local_volume() -> Result<()> {
        let h = Arc::new(Hub::new(
            security::test_id(),
            Store::open(std::path::Path::new(":memory:"))?,
            None,
        ));
        let p = Peer {
            id: uid(),
            name: "Test".into(),
            os: "Android".into(),
            key: uid(),
            cert: String::new(),
            host: String::new(),
            port: 0,
            caps: vec!["phone.v1".into()],
            clipboard: false,
            files: true,
            alerts: false,
            calls: false,
            auto: false,
            seen: now(),
        };
        h.db.lock().save(p.clone())?;
        let (sender, mut rx) = tokio::sync::mpsc::channel(3);
        h.live.lock().insert(
            p.id.clone(),
            Live {
                sender,
                serial: uid(),
                status: Value::Null,
                at: now(),
            },
        );
        let share = start(&h, &p.id)?;
        let url = tauri::Url::parse(&share.url)?;
        let id = p.id.clone();
        h.phones.lock().entry(id.clone()).or_default().finder = Some(share);
        let hub = h.clone();
        let responder = tokio::spawn(async move {
            let token = uid();
            while let Some(e) = rx.recv().await {
                let payload = if e.kind == "folder.list" {
                    json!({"request":e.get("request"),"entries":[{"name":"sample.txt","token":token,"size":5,"directory":false,"modified":now()}],"more":false})
                } else {
                    assert_eq!(e.kind, "folder.read");
                    assert_eq!(e.get("token"), token);
                    json!({"request":e.get("request"),"content":encode("hello")})
                };
                hub.on_event(&p, &Event::new(&p.id, &hub.me.id, "folder.result", payload));
            }
        });
        assert!(http(&url, "GET", "/").await?.starts_with("HTTP/1.1 404"));
        let list = http(&url, "PROPFIND", url.path()).await?;
        assert!(
            list.starts_with("HTTP/1.1 207") && list.contains("sample.txt"),
            "{list}"
        );
        let path = format!("{}sample.txt", url.path());
        assert!(http(&url, "PUT", &path).await?.starts_with("HTTP/1.1 4"));
        let body = http(&url, "GET", &path).await?;
        assert!(body.ends_with("hello"), "{body}");
        h.phones.lock().get_mut(&id).unwrap().close_folder();
        responder.abort();
        Ok(())
    }
}
