use crate::*;
use sha2::{Digest, Sha256};
use std::path::PathBuf;
use tokio::{
    fs::File,
    io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt},
    time::timeout,
};

pub struct Partial {
    pub peer: String,
    sha: String,
    size: u64,
    name: String,
    folder: PathBuf,
    bytes: u64,
    expires: u64,
    file: tempfile::NamedTempFile,
}
fn destination(h: &Hub) -> Result<PathBuf> {
    let location = h.db.lock().settings.folder.clone();
    if location.is_empty() {
        Ok(h.app
            .as_ref()
            .context("app")?
            .path()
            .download_dir()?
            .join("Unify"))
    } else {
        Ok(PathBuf::from(location))
    }
}
impl Partial {
    fn matches(&self, j: &Job, folder: &std::path::Path) -> bool {
        self.expires > now()
            && self.folder == folder
            && self.peer == j.peer
            && self.name == j.name
            && self.size == j.size
            && self.sha == j.sha
            && self.bytes > 0
            && self.bytes < j.size
    }
}
#[derive(Clone, Serialize)]
pub struct Job {
    pub id: String,
    pub peer: String,
    pub name: String,
    pub size: u64,
    pub done: u64,
    pub incoming: bool,
    pub state: String,
    pub started: u64,
    #[serde(skip)]
    pub sha: String,
    #[serde(skip)]
    path: PathBuf,
    #[serde(skip)]
    ticket: String,
    #[serde(skip)]
    updated: u64,
}
fn safe(name: &str) -> bool {
    let base = name.split('.').next().unwrap_or("").trim().to_uppercase();
    !name.trim().is_empty()
        && name.len() <= 200
        && !name.starts_with('.')
        && !name.ends_with([' ', '.'])
        && !name.contains(['/', '\\', ':', '?', '*', '<', '>', '|', '"'])
        && !name.contains(char::is_control)
        && !matches!(base.as_str(), "CON" | "AUX" | "PRN" | "NUL")
        && !((base.starts_with("COM") || base.starts_with("LPT"))
            && base.len() == 4
            && base.ends_with(|c: char| c.is_ascii_digit()))
}
fn finish(h: &Hub, id: &str, state: &str) {
    let job = h.jobs.lock().remove(id);
    if let Some(mut j) = job {
        j.state = state.into();
        let _ = h.db.lock().record(json!(j));
        if state == "Complete" {
            h.note("File transfer complete")
        }
    }
}
pub fn cancel(h: &Hub, id: &str) {
    let peer = h.jobs.lock().get(id).map(|j| j.peer.clone());
    if let Some(peer) = peer {
        finish(h, id, "Canceled");
        h.send(&peer, "file.cancel", json!({"id":id}));
    }
}
pub fn disconnect(h: &Hub, peer: &str) {
    let ids: Vec<_> = h
        .jobs
        .lock()
        .values()
        .filter(|j| j.peer == peer)
        .map(|j| j.id.clone())
        .collect();
    for id in ids {
        finish(h, &id, "Interrupted")
    }
}
pub fn expire(h: &Hub) {
    h.partials.lock().retain(|v| v.expires > now());
    let ids: Vec<_> = h
        .jobs
        .lock()
        .values()
        .filter(|j| j.updated + 180000 < now())
        .map(|j| j.id.clone())
        .collect();
    for id in ids {
        cancel(h, &id)
    }
}
fn insert(h: &Hub, j: &Job) -> Result<()> {
    let mut jobs = h.jobs.lock();
    ensure!(jobs.len() < 24 && !jobs.contains_key(&j.id));
    jobs.insert(j.id.clone(), j.clone());
    Ok(())
}
pub async fn offer(h: Arc<Hub>, peer: String, path: PathBuf) -> Result<()> {
    offer_checked(h, peer, path, None).await
}
pub async fn offer_checked(
    h: Arc<Hub>,
    peer: String,
    path: PathBuf,
    watch: Option<&String>,
) -> Result<()> {
    if watch.is_some() {
        ensure!(tokio::fs::symlink_metadata(&path).await?.is_file());
    }
    let name = path
        .file_name()
        .context("missing filename")?
        .to_string_lossy()
        .to_string();
    ensure!(safe(&name) && path.is_file());
    let mut f = File::open(&path).await?;
    let size = f.metadata().await?.len();
    ensure!(size <= 20 << 30);
    let mut sha = Sha256::new();
    let mut buf = vec![0; 131072];
    loop {
        let n = f.read(&mut buf).await?;
        if n == 0 {
            break;
        }
        sha.update(&buf[..n]);
    }
    let j = Job {
        id: uid(),
        name,
        size,
        peer,
        sha: encode(sha.finalize()),
        path,
        incoming: false,
        state: "Offered".into(),
        done: 0,
        ticket: String::new(),
        started: now(),
        updated: now(),
    };
    ensure!(h.db.lock().peers.get(&j.peer).is_some_and(|p| p.files));
    if let Some(dir) = watch {
        ensure!(
            h.db.lock().settings.watch.get(&j.peer) == Some(dir)
                && h.live.lock().contains_key(&j.peer)
        );
    }
    insert(&h, &j)?;
    if !h.send(
        &j.peer,
        "file.offer",
        json!({"id":j.id,"name":j.name,"size":size,"sha":j.sha}),
    ) {
        finish(&h, &j.id, "Offline");
        anyhow::bail!("offline")
    }
    Ok(())
}
pub fn accept(h: &Hub, id: &str) -> Result<()> {
    let j = h.jobs.lock().get(id).cloned().context("unknown file")?;
    let p =
        h.db.lock()
            .peers
            .get(&j.peer)
            .filter(|p| p.files)
            .context("not allowed")?
            .clone();
    let server = p.cert.is_empty();
    let offset = if j.incoming && p.caps.iter().any(|c| c == "phone.v1") {
        let dir = destination(h)?;
        h.partials
            .lock()
            .iter()
            .find(|v| v.matches(&j, &dir))
            .map_or(0, |p| p.bytes)
    } else {
        j.done
    };
    let mut jobs = h.jobs.lock();
    let j = jobs.get_mut(id).context("ended")?;
    ensure!(j.state == "Offered" || j.state == "Review");
    j.state = "Accepted".into();
    j.done = offset;
    j.updated = now();
    if server {
        j.ticket = uid() + &uid();
    }
    let payload = json!({"id":id,"ticket":j.ticket,"offset":offset});
    let peer = j.peer.clone();
    drop(jobs);
    ensure!(h.send(&peer, "file.accept", payload));
    Ok(())
}
pub fn event(h: &Arc<Hub>, p: &Peer, e: &Event) {
    let id = e.get("id");
    if uuid::Uuid::parse_str(id).is_err() || id.len() != 36 {
        return;
    }
    if e.kind == "file.offer" {
        let name = e.get("name");
        let Some(size) = e.payload["size"].as_u64() else {
            return;
        };
        if size > 20 << 30 || !safe(name) || !decode(e.get("sha")).is_ok_and(|v| v.len() == 32) {
            return;
        }
        let j = Job {
            id: id.into(),
            peer: p.id.clone(),
            name: name.into(),
            size,
            done: 0,
            sha: e.get("sha").into(),
            path: PathBuf::new(),
            incoming: true,
            state: "Review".into(),
            ticket: String::new(),
            started: now(),
            updated: now(),
        };
        if insert(h, &j).is_err() {
            return;
        }
        let requested = h
            .phones
            .lock()
            .get_mut(&p.id)
            .is_some_and(|v| v.requested(e));
        if p.auto || requested {
            let _ = accept(h, id);
        } else {
            h.notify("Incoming file", "Review the file in Unify");
        }
        return;
    }
    let job = h.jobs.lock().get(id).cloned();
    let Some(mut j) = job else { return };
    if j.peer != p.id {
        return;
    }
    match e.kind.as_str() {
        "file.cancel" | "file.reject" => finish(h, id, "Canceled"),
        "file.complete" if !j.incoming && j.done == j.size && j.state == "Transferring" => {
            finish(h, id, "Complete")
        }
        "file.accept" if p.cert.is_empty() && !j.incoming && j.state == "Offered" => {
            let offset = e.payload["offset"].as_u64().unwrap_or(0);
            if offset > j.size {
                return;
            }
            if let Some(job) = h.jobs.lock().get_mut(id) {
                job.done = offset;
            }
            let _ = accept(h, id);
        }
        "file.accept"
            if !p.cert.is_empty()
                && e.get("ticket").len() == 72
                && ((j.incoming && j.state == "Accepted")
                    || (!j.incoming && j.state == "Offered")) =>
        {
            let offset = e.payload["offset"].as_u64().unwrap_or(0);
            if offset > j.size || (j.incoming && offset != j.done) {
                return;
            }
            j.done = offset;
            j.ticket = e.get("ticket").into();
            if !j.ticket.chars().all(|c| c.is_ascii_hexdigit() || c == '-') {
                return;
            }
            if !begin(h, &j.id) {
                return;
            }
            let hub = h.clone();
            let peer = p.clone();
            tokio::spawn(async move {
                if client(&hub, &peer, &j).await.is_err() {
                    cancel(&hub, &j.id);
                }
            });
        }
        _ => {}
    }
}
fn begin(h: &Hub, id: &str) -> bool {
    h.jobs.lock().get_mut(id).is_some_and(|j| {
        if j.state != "Accepted" && j.state != "Offered" {
            return false;
        }
        j.state = "Transferring".into();
        j.started = now();
        j.ticket.clear();
        true
    })
}
fn update(h: &Hub, j: &Job, n: u64) -> Result<()> {
    let mut jobs = h.jobs.lock();
    let job = jobs.get_mut(&j.id).context("canceled")?;
    job.done = n;
    job.updated = now();
    Ok(())
}
async fn headers<R: AsyncRead + Unpin>(s: &mut R) -> Result<String> {
    let mut bytes = vec![];
    while bytes.len() < 8192 {
        bytes.push(s.read_u8().await?);
        if bytes.ends_with(b"\r\n\r\n") {
            return Ok(String::from_utf8(bytes)?);
        }
    }
    anyhow::bail!("header limit")
}
fn length(header: &str) -> Option<u64> {
    header.lines().find_map(|l| {
        let (k, v) = l.split_once(':')?;
        if k.eq_ignore_ascii_case("content-length") {
            v.trim().parse().ok()
        } else {
            None
        }
    })
}
pub async fn serve<S: AsyncRead + AsyncWrite + Unpin>(h: Arc<Hub>, mut s: S) -> Result<()> {
    let header = timeout(Duration::from_secs(8), headers(&mut s)).await??;
    let mut fields = header.lines().next().context("missing")?.split_whitespace();
    let verb = fields.next().context("method")?;
    let id = fields
        .next()
        .context("path")?
        .strip_prefix("/file/")
        .context("path")?;
    let ticket = header
        .lines()
        .find_map(|l| l.strip_prefix("Authorization: Bearer "))
        .context("unauthorized")?;
    let j = h.jobs.lock().get(id).cloned().context("unknown")?;
    ensure!(
        h.db.lock().peers.get(&j.peer).is_some_and(|p| p.files)
            && !j.ticket.is_empty()
            && j.ticket == ticket
            && ((j.incoming && verb == "PUT" && length(&header) == Some(j.size - j.done))
                || (!j.incoming && verb == "GET"))
            && begin(&h, id)
    );
    let res:Result<()>=async{if j.incoming{
 receive(&h,&j,&mut s).await?;
 s.write_all(b"HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n").await?;
 Ok(())
 }else{
 s.write_all(format!("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",j.size-j.done).as_bytes()).await?;
 transmit(&h,&j,&mut s).await
 }}.await;
    if res.is_err() {
        cancel(&h, id)
    }
    let _ = s.shutdown().await;
    res
}
async fn client(h: &Hub, p: &Peer, j: &Job) -> Result<()> {
    let mut s =
        transport::connect_tls(&p.host, p.port.checked_add(1).context("port")?, &p.cert).await?;
    let verb = if j.incoming { "GET" } else { "PUT" };
    let size = if j.incoming { 0 } else { j.size - j.done };
    s.write_all(format!("{verb} /file/{} HTTP/1.1\r\nHost: unify.local\r\nAuthorization: Bearer {}\r\nContent-Length: {size}\r\nConnection: close\r\n\r\n",j.id,j.ticket).as_bytes()).await?;
    if !j.incoming {
        transmit(h, j, &mut s).await?
    }
    let header = timeout(Duration::from_secs(30), headers(&mut s)).await??;
    if j.incoming {
        ensure!(header.starts_with("HTTP/1.1 200 ") && length(&header) == Some(j.size - j.done));
        receive(h, j, &mut s).await?
    } else {
        ensure!(header.starts_with("HTTP/1.1 204 "));
        finish(h, &j.id, "Complete")
    }
    Ok(())
}
async fn transmit<W: AsyncWrite + Unpin>(h: &Hub, j: &Job, s: &mut W) -> Result<()> {
    let mut file = File::open(&j.path).await?;
    let mut digest = Sha256::new();
    prefix(&mut file, j.done, &mut digest).await?;
    pump_from(h, j, &mut file, s, digest).await?;
    s.flush().await?;
    Ok(())
}
async fn prefix<R: AsyncRead + Unpin>(input: &mut R, mut n: u64, sha: &mut Sha256) -> Result<()> {
    let mut buf = vec![0; 131072];
    while n > 0 {
        let len = n.min(buf.len() as u64) as usize;
        input.read_exact(&mut buf[..len]).await?;
        sha.update(&buf[..len]);
        n -= len as u64;
    }
    Ok(())
}
#[cfg(test)]
async fn pump<R: AsyncRead + Unpin, W: AsyncWrite + Unpin>(
    h: &Hub,
    j: &Job,
    r: &mut R,
    w: &mut W,
) -> Result<()> {
    pump_from(h, j, r, w, Sha256::new()).await
}
async fn pump_from<R: AsyncRead + Unpin, W: AsyncWrite + Unpin>(
    h: &Hub,
    j: &Job,
    r: &mut R,
    w: &mut W,
    mut digest: Sha256,
) -> Result<()> {
    let mut buf = vec![0; 131072];
    let mut pos = j.done;
    while pos < j.size {
        update(h, j, pos)?;
        let len = (j.size - pos).min(buf.len() as u64) as usize;
        let n = timeout(Duration::from_secs(30), r.read(&mut buf[..len])).await??;
        ensure!(n > 0);
        digest.update(&buf[..n]);
        timeout(Duration::from_secs(30), w.write_all(&buf[..n])).await??;
        pos += n as u64;
    }
    ensure!(encode(digest.finalize()) == j.sha);
    update(h, j, pos)
}
async fn receive<R: AsyncRead + Unpin>(h: &Hub, j: &Job, s: &mut R) -> Result<()> {
    let folder = destination(h)?;
    tokio::fs::create_dir_all(&folder).await?;
    let tmp = if j.done > 0 {
        let mut parts = h.partials.lock();
        let index = parts
            .iter()
            .position(|v| v.matches(j, &folder) && v.bytes == j.done)
            .context("expired partial")?;
        parts.remove(index).file
    } else {
        tempfile::Builder::new()
            .prefix(".unify-")
            .suffix(".part")
            .tempfile_in(&folder)?
    };
    let mut file = File::from_std(tmp.reopen()?);
    ensure!(file.metadata().await?.len() == j.done);
    let mut digest = Sha256::new();
    prefix(&mut file, j.done, &mut digest).await?;
    let res = pump_from(h, j, s, &mut file, digest).await;
    file.flush().await?;
    let bytes = file.metadata().await?.len();
    drop(file);
    if res.is_err() || !h.jobs.lock().contains_key(&j.id) {
        let permitted =
            h.db.lock()
                .peers
                .get(&j.peer)
                .is_some_and(|p| p.files && p.caps.iter().any(|c| c == "phone.v1"));
        if permitted && bytes > 0 && bytes < j.size {
            let mut cache = h.partials.lock();
            cache.retain(|p| !p.matches(j, &folder));
            if cache.len() >= 8 {
                cache.remove(0);
            }
            cache.push(Partial {
                peer: j.peer.clone(),
                name: j.name.clone(),
                size: j.size,
                sha: j.sha.clone(),
                folder,
                bytes,
                file: tmp,
                expires: now() + 900000,
            });
            h.note("Transfer interrupted. Send the same file within 15 minutes to resume.")
        }
        anyhow::bail!("transfer interrupted")
    }
    tmp.persist_noclobber(folder.join(&j.name))?;
    finish(h, &j.id, "Complete");
    h.send(&j.peer, "file.complete", json!({"id":j.id}));
    Ok(())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn traversal() {
        for n in ["../a", "..", "a\\b", "C:x", "nul.txt", "abc."] {
            assert!(!safe(n))
        }
        assert!(safe("বাংলা.txt"));
        assert!(safe("company.pdf"));
        assert!(!safe("com1.txt"))
    }
    #[tokio::test]
    async fn receive_resumes_verified_prefix() -> Result<()> {
        let dir = tempfile::tempdir()?;
        let mut db = Store::open(std::path::Path::new(":memory:"))?;
        db.settings.folder = dir.path().to_string_lossy().into();
        let peer = Peer {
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
        db.save(peer.clone())?;
        let h = Hub::new(security::test_id(), db, None);
        let mut j = Job {
            id: uid(),
            peer: peer.id,
            name: "sample".into(),
            size: 6,
            done: 0,
            incoming: true,
            state: "Transferring".into(),
            started: now(),
            sha: hash("abcdef"),
            path: PathBuf::new(),
            ticket: String::new(),
            updated: now(),
        };
        insert(&h, &j)?;
        assert!(receive(&h, &j, &mut &b"abc"[..]).await.is_err());
        assert!(!dir.path().join("sample").exists());
        j.done = h.partials.lock()[0].bytes;
        assert_eq!(j.done, 3);
        receive(&h, &j, &mut &b"def"[..]).await?;
        assert_eq!(std::fs::read(dir.path().join("sample"))?, b"abcdef");
        assert!(h.partials.lock().is_empty());
        Ok(())
    }
    #[tokio::test]
    async fn integrity_and_cancel() {
        let h = Hub::new(
            security::test_id(),
            Store::open(std::path::Path::new(":memory:")).unwrap(),
            None,
        );
        let j = Job {
            id: uid(),
            name: "test".into(),
            peer: uid(),
            size: 3,
            done: 0,
            sha: hash("abc"),
            path: Default::default(),
            incoming: true,
            state: "Accepted".into(),
            ticket: String::new(),
            started: now(),
            updated: now(),
        };
        insert(&h, &j).unwrap();
        assert!(begin(&h, &j.id));
        assert!(!begin(&h, &j.id));
        assert!(pump(&h, &j, &mut &b"abc"[..], &mut tokio::io::sink())
            .await
            .is_ok());
        assert!(pump(&h, &j, &mut &b"bad"[..], &mut tokio::io::sink())
            .await
            .is_err());
        cancel(&h, &j.id);
        assert!(update(&h, &j, 0).is_err());
    }
}
