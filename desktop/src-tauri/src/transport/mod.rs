use crate::security::*;
use crate::*;
use clipboard::picture;
use futures_util::{SinkExt, StreamExt};
use std::net::{IpAddr, SocketAddr};
use tokio::{
    io::{AsyncRead, AsyncWrite},
    net::{TcpListener, TcpStream},
    sync::{mpsc, oneshot, Semaphore},
    time::{sleep, timeout},
};
use tokio_tungstenite::{
    accept_async_with_config, client_async_with_config,
    tungstenite::{protocol::WebSocketConfig, Message},
    WebSocketStream as Ws,
};

fn config() -> Option<WebSocketConfig> {
    Some(
        WebSocketConfig::default()
            .max_message_size(Some(MAX))
            .max_frame_size(Some(MAX)),
    )
}
async fn send<S: AsyncRead + AsyncWrite + Unpin>(ws: &mut Ws<S>, e: &Event) -> Result<()> {
    let text = serde_json::to_string(e)?;
    ensure!(text.len() <= MAX);
    timeout(Duration::from_secs(8), ws.send(Message::Text(text.into()))).await??;
    Ok(())
}
async fn read<S: AsyncRead + AsyncWrite + Unpin>(ws: &mut Ws<S>) -> Result<Event> {
    let Some(Ok(Message::Text(t))) = ws.next().await else {
        anyhow::bail!("closed")
    };
    Ok(serde_json::from_str(&t)?)
}
fn caps() -> Vec<String> {
    vec![
        "clipboard".into(),
        picture::CAP.into(),
        "files".into(),
        "phone.v1".into(),
        "status".into(),
        "notifications".into(),
        "calls".into(),
    ]
}
pub async fn listen(h: Arc<Hub>) {
    let permits = Arc::new(Semaphore::new(32));
    let mut last = now();
    let mut previous = vec![];
    loop {
        let vpn = h.db.lock().settings.vpn;
        let interfaces = discovery::interfaces(vpn);
        if previous != interfaces || now().abs_diff(last) > 18000 {
            previous = interfaces.clone();
            h.rescan();
        }
        last = now();
        let mut failed = vec![];
        {
            let mut bound = h.bound.lock();
            bound.retain(|ip, t| {
                if !interfaces.contains(ip) || t.is_finished() {
                    t.abort();
                    false
                } else {
                    true
                }
            });
        }
        for ip in interfaces {
            if h.bound.lock().contains_key(&ip) {
                continue;
            }
            if let (Ok(ws), Ok(http)) = (
                TcpListener::bind((ip, PORT)).await,
                TcpListener::bind((ip, PORT + 1)).await,
            ) {
                let state = h.clone();
                let limit = permits.clone();
                let task = tokio::spawn(async move {
                    let mut burst = 0;
                    let mut last = now();
                    loop {
                        let (conn, file) =
                            tokio::select! {s=ws.accept()=>(s,false),s=http.accept()=>(s,true)};
                        let Ok((tcp, remote)) = conn else { break };
                        if !discovery::local(remote.ip())
                            && !(state.db.lock().settings.vpn && discovery::vpn(remote.ip()))
                        {
                            continue;
                        }
                        if now() > last + 1000 {
                            burst = 0;
                            last = now()
                        }
                        burst += 1;
                        if burst > 20 {
                            continue;
                        }
                        let Ok(permit) = limit.clone().try_acquire_owned() else {
                            continue;
                        };
                        let hub = state.clone();
                        tokio::spawn(async move {
                            let _permit = permit;
                            if let Ok(Ok(stream)) =
                                timeout(Duration::from_secs(6), hub.me.tls.accept(tcp)).await
                            {
                                if file {
                                    let _ = file_transfer::serve(hub, stream).await;
                                } else {
                                    let _ = server(hub, stream).await;
                                }
                            }
                        });
                    }
                });
                h.bound.lock().insert(ip, task.abort_handle());
            } else {
                failed.push(ip.to_string());
            }
        }
        *h.bind_errors.lock() = failed;
        h.out.lock().retain(|_, e| e.timestamp + 60000 > now());
        file_transfer::expire(&h);
        sleep(Duration::from_secs(6)).await;
    }
}
async fn server<S: AsyncRead + AsyncWrite + Unpin>(h: Arc<Hub>, socket: S) -> Result<()> {
    let mut ws = timeout(
        Duration::from_secs(5),
        accept_async_with_config(socket, config()),
    )
    .await??;
    let nonce = uid();
    send(
        &mut ws,
        &Event::new(
            &h.me.id,
            "*",
            "device.hello",
            json!({"nonce":nonce,"versions":[1]}),
        ),
    )
    .await?;
    let req = timeout(Duration::from_secs(8), read(&mut ws)).await??;
    let id = &req.source_device_id;
    ensure!(
        req.valid(id, &h.me.id)
            && id != &h.me.id
            && matches!(req.kind.as_str(), "device.pair.request" | "device.hello")
    );
    verify(
        id,
        req.get("key"),
        &proof(&nonce, &h.me.id, id),
        req.get("signature"),
    )?;
    let known = h.db.lock().peers.get(id).cloned();
    let mut p = if let Some(p) = known {
        ensure!(req.kind == "device.hello" && p.key == req.get("key") && p.cert.is_empty());
        p
    } else {
        ensure!(
            req.kind == "device.pair.request"
                && req.get("name").len() <= 200
                && !req.get("name").trim().is_empty()
                && req.get("os").len() <= 32
        );
        let capabilities: Vec<String> = serde_json::from_value(req.payload["caps"].clone())?;
        let peer = Peer {
            id: id.clone(),
            name: req
                .get("name")
                .chars()
                .filter(|c| !c.is_control())
                .collect(),
            os: req.get("os").into(),
            key: req.get("key").into(),
            cert: String::new(),
            port: 0,
            host: String::new(),
            caps: caps()
                .into_iter()
                .filter(|c| capabilities.contains(c))
                .collect(),
            clipboard: true,
            files: true,
            alerts: false,
            calls: false,
            auto: false,
            seen: now(),
        };
        let (tx, rx) = oneshot::channel();
        {
            let mut pairing = h.pairing.lock();
            ensure!(pairing.pending.is_none() && pairing.consume(req.get("token")));
            pairing.pending = Some(Pending {
                peer: peer.clone(),
                expires: now() + 60000,
                answer: tx,
            });
        }
        h.notify("Pairing request", "Review the new device in Unify");
        let approved = matches!(timeout(Duration::from_secs(60), rx).await, Ok(Ok(true)));
        if !approved {
            {
                let mut pair = h.pairing.lock();
                if pair.pending.as_ref().is_some_and(|r| r.peer.id == *id) {
                    pair.pending = None;
                }
            }
            send(
                &mut ws,
                &Event::new(&h.me.id, id, "device.pair.reject", json!({})),
            )
            .await?;
            anyhow::bail!("pairing declined")
        }
        peer
    };
    {
        let mut db = h.db.lock();
        if req.kind == "device.hello" {
            p = db.peers.get(id).context("removed")?.clone();
            ensure!(p.key == req.get("key"));
        }
        if let Some(offers) = req.payload["caps"].as_array() {
            p.caps = caps()
                .into_iter()
                .filter(|c| offers.iter().any(|v| v == c))
                .collect();
        }
        p.seen = now();
        db.save(p.clone())?;
    }
    send(
        &mut ws,
        &Event::new(
            &h.me.id,
            id,
            "device.pair.accept",
            json!({"name":h.name,"os":std::env::consts::OS,"caps":p.caps}),
        ),
    )
    .await?;
    session(h, p, ws).await
}
pub async fn connect_tls(
    host: &str,
    port: u16,
    cert: &str,
) -> Result<tokio_rustls::client::TlsStream<TcpStream>> {
    let ip: IpAddr = host.parse()?;
    ensure!(discovery::local(ip));
    let tcp = timeout(
        Duration::from_secs(5),
        TcpStream::connect(SocketAddr::new(ip, port)),
    )
    .await??;
    let tls = timeout(
        Duration::from_secs(6),
        connector(cert)?.connect("unify.local".try_into()?, tcp),
    )
    .await??;
    ensure!(tls
        .get_ref()
        .1
        .peer_certificates()
        .and_then(|a| a.first())
        .is_some_and(|c| encode(c) == cert));
    Ok(tls)
}
pub async fn dial(h: Arc<Hub>, mut p: Peer, token: String) -> Result<()> {
    let tls = connect_tls(&p.host, p.port, &p.cert).await?;
    let (mut ws, _) = timeout(
        Duration::from_secs(6),
        client_async_with_config("wss://unify.local/ws", tls, config()),
    )
    .await??;
    let e = timeout(Duration::from_secs(7), read(&mut ws)).await??;
    ensure!(e.valid(&p.id, "*") && e.kind == "device.hello" && !e.get("nonce").is_empty());
    let signature = h.me.sign(&proof(e.get("nonce"), &p.id, &h.me.id))?;
    let kind = if token.is_empty() {
        "device.hello"
    } else {
        "device.pair.request"
    };
    send(&mut ws,&Event::new(&h.me.id,&p.id,kind,json!({"name":h.name,"os":std::env::consts::OS,"caps":caps(),"key":h.me.public,"signature":signature,"token":token}))).await?;
    let reply = timeout(Duration::from_secs(70), read(&mut ws)).await??;
    ensure!(reply.valid(&p.id, &h.me.id) && reply.kind == "device.pair.accept");
    p.caps = serde_json::from_value(reply.payload["caps"].clone())?;
    p.seen = now();
    {
        let mut db = h.db.lock();
        if kind == "device.hello" {
            let old = db.peers.get(&p.id).context("removed")?;
            ensure!(old.cert == p.cert);
            p = Peer {
                host: p.host,
                port: p.port,
                seen: p.seen,
                caps: p.caps,
                ..old.clone()
            };
        }
        db.save(p.clone())?;
    }
    session(h, p, ws).await
}
fn delay(fails: u32) -> u64 {
    (1u64 << fails.min(5)) * 1000 + rand::random_range(0..900)
}
pub async fn reconnect(h: Arc<Hub>) {
    let mut retry = HashMap::<String, (u32, u64)>::new();
    let mut epoch = h.epoch();
    loop {
        if epoch != h.epoch() {
            epoch = h.epoch();
            retry.clear()
        }
        let peers: Vec<_> =
            h.db.lock()
                .peers
                .values()
                .filter(|p| !p.cert.is_empty())
                .cloned()
                .collect();
        for mut p in peers {
            if h.live.lock().contains_key(&p.id) {
                retry.remove(&p.id);
                continue;
            }
            let entry = retry.entry(p.id.clone()).or_default();
            if now() < entry.1 || !h.dialing.lock().insert(p.id.clone()) {
                continue;
            }
            if entry.0 % 2 == 0 {
                if let Some((ip, port, _)) = h.found.lock().get(&p.id) {
                    p.host = ip.clone();
                    p.port = *port
                }
            }
            entry.1 = now() + delay(entry.0);
            entry.0 = entry.0.saturating_add(1);
            let hub = h.clone();
            tokio::spawn(async move {
                let id = p.id.clone();
                let _ = dial(hub.clone(), p, String::new()).await;
                hub.dialing.lock().remove(&id);
            });
        }
        sleep(Duration::from_secs(2)).await;
    }
}
async fn session<S: AsyncRead + AsyncWrite + Unpin>(
    h: Arc<Hub>,
    p: Peer,
    mut ws: Ws<S>,
) -> Result<()> {
    let id = &p.id;
    let serial = uid();
    let (tx, mut rx) = mpsc::channel(32);
    h.live.lock().insert(
        id.clone(),
        Live {
            serial: serial.clone(),
            sender: tx,
            status: json!({}),
            at: now(),
        },
    );
    h.note("Device connected");
    let mut interval = tokio::time::interval(Duration::from_secs(15));
    interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    let mut seen = VecDeque::new();
    let mut last_status = Value::Null;
    let mut picture = picture::Assembly::default();
    let mut last = now();
    let mut count = 0;
    loop {
        tokio::select! {
        _=interval.tick()=>{
        picture.expire();
        if !h.live.lock().get(id).is_some_and(|v|v.serial==serial&&now()<v.at+50000){break}
        h.send(id,"connection.ping",json!({}));let status=platform::status(); if status!=last_status && h.send(id,"device.status",status.clone()){last_status=status;}
        let clip=h.out.lock().get(id).cloned();if let Some(e)=clip{if e.timestamp+60000>now(){h.dispatch(e);}}
        },
        msg=rx.recv()=>{let Some(mut e)=msg else{break};
        if !h.live.lock().get(id).is_some_and(|v|v.serial==serial){break}
        if e.kind=="clipboard.updated"{
          let pending=h.out.lock();
          let Some(current)=pending.get(id).filter(|v|v.id==e.id && v.timestamp+60000>now()) else{continue};
          e=current.clone();
        }
        let image=e.kind=="clipboard.updated"&&e.get("mimeType")==picture::MIME;
        if e.kind=="clipboard.updated"{
          let db=h.db.lock();
          if !db.settings.clipboard||!db.peers.get(id).is_some_and(|p|p.clipboard)||
            (image&&(!db.settings.images||!p.caps.iter().any(|cap|cap==picture::CAP)))||
            (!image&&!clipboard::allowed(e.get("content"),db.settings.filter))||
            !h.out.lock().get(id).is_some_and(|pending|pending.id==e.id&&pending.timestamp+60000>now()){continue}
        }
        if image{
            let mut return_from_session=false;
            for part in picture::parts(&e){
                if !h.out.lock().get(id).is_some_and(|pending|pending.id==e.id && pending.timestamp+60000>now()){break}
                if send(&mut ws,&part).await.is_err(){return_from_session=true; break}
            }
            if return_from_session{break}
        }else if send(&mut ws,&e).await.is_err(){break}
        },
        msg=ws.next()=>{
        let Some(Ok(msg))=msg else{break};
        if matches!(msg,Message::Ping(_)|Message::Pong(_)){continue}
        let Message::Text(data)=msg else{break};let Ok(e)=serde_json::from_str::<Event>(&data) else{break};
        if !e.valid(id,&h.me.id){break}
        if now()>last+1000{count=0;last=now()}count+=1;if count>50{break}
        if !h.live.lock().get_mut(id).is_some_and(|v|{if v.serial!=serial{return false} v.at=now();true}){break}
        if seen.contains(&e.id)&&e.kind!="clipboard.updated"{continue}
        seen.push_front(e.id.clone());seen.truncate(512);
        let peer=h.db.lock().peers.get(id).cloned();let Some(peer)=peer else{break};
        if e.kind=="device.revoke"{let _=h.revoke(id);break}
        if e.kind=="clipboard.image"{
          let settings=h.db.lock().settings.clone();
          if peer.clipboard && peer.caps.iter().any(|c|c==picture::CAP) && settings.clipboard && settings.images {
            match picture.push(e){Ok(Some(clip))=>h.on_event(&peer,&clip),Ok(None)=>{},Err(_)=>picture=Default::default()}
          }else{picture=Default::default()}
        }else{h.on_event(&peer,&e);}
        }
        }
    }
    let current = {
        let mut live = h.live.lock();
        if live.get(id).is_some_and(|v| v.serial == serial) {
            live.remove(id);
            true
        } else {
            false
        }
    };
    if current {
        h.phones.lock().remove(id);
        file_transfer::disconnect(&h, id);
        h.note("Device disconnected");
        let mut db = h.db.lock();
        if let Some(mut p) = db.peers.get(id).cloned() {
            p.seen = now();
            let _ = db.save(p);
        }
    }
    Ok(())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn backoff() {
        assert!(delay(0) < 2000);
        assert!((32000..33000).contains(&delay(100)));
    }
}
#[cfg(test)]
mod network {
    use super::*;
    #[tokio::test]
    async fn pinned_tls_and_authenticated_session() -> Result<()> {
        let h = Arc::new(Hub::new(
            test_id(),
            Store::open(std::path::Path::new(":memory:"))?,
            None,
        ));
        let device = test_id();
        let listener = TcpListener::bind("127.0.0.1:0").await?;
        let addr = listener.local_addr()?;
        let hub = h.clone();
        let task = tokio::spawn(async move {
            for _ in 0..3 {
                let (conn, _) = listener.accept().await.unwrap();
                if let Ok(tls) = hub.me.tls.accept(conn).await {
                    let _ = server(hub.clone(), tls).await;
                }
            }
        });
        let tls = connector(&device.cert)?
            .connect("unify.local".try_into()?, TcpStream::connect(addr).await?)
            .await;
        assert!(tls.is_err());
        for paired in [false, true] {
            if paired {
                h.db.lock().save(Peer {
                    id: device.id.clone(),
                    name: "Test".into(),
                    os: "Android".into(),
                    key: device.public.clone(),
                    cert: String::new(),
                    host: String::new(),
                    port: 0,
                    caps: vec![],
                    clipboard: true,
                    files: true,
                    alerts: false,
                    calls: false,
                    auto: false,
                    seen: now(),
                })?;
            }
            let tls = connector(&h.me.cert)?
                .connect("unify.local".try_into()?, TcpStream::connect(addr).await?)
                .await?;
            let (mut ws, _) =
                client_async_with_config("wss://unify.local/ws", tls, config()).await?;
            let hello = read(&mut ws).await?;
            let sig = device.sign(&proof(hello.get("nonce"), &h.me.id, &device.id))?;
            send(
                &mut ws,
                &Event::new(
                    &device.id,
                    &h.me.id,
                    "device.hello",
                    json!({"key":device.public,"signature":sig}),
                ),
            )
            .await?;
            let reply = read(&mut ws).await;
            if paired {
                assert_eq!(reply?.kind, "device.pair.accept");
                ws.close(None).await?;
            } else {
                assert!(reply.is_err());
            }
        }
        timeout(Duration::from_secs(3), task).await??;
        assert!(h.live.lock().is_empty());
        Ok(())
    }
}

#[cfg(test)]
mod emulator {
    use super::*;
    // Android Emulator routes 10.0.2.2 to host loopback. Never bind this test to the LAN.
    #[tokio::test]
    #[ignore = "run with Android InteropTest on an isolated emulator"]
    async fn android_loopback() -> Result<()> {
        let h = Arc::new(Hub::new(
            test_id(),
            Store::open(std::path::Path::new(":memory:"))?,
            None,
        ));
        let listener = TcpListener::bind("127.0.0.1:46191").await?;
        let http = TcpListener::bind("127.0.0.1:46192").await?;
        let file_hub = h.clone();
        let mut file_task = tokio::spawn(async move {
            let bodies = match std::env::var("UNIFY_PHONE_TEST").as_deref() {
                Ok("1") => 4,
                Ok("2") => 3,
                _ => 2,
            };
            for _ in 0..bodies {
                let (conn, _) = http.accept().await?;
                let tls = file_hub.me.tls.accept(conn).await?;
                file_transfer::serve(file_hub.clone(), tls).await?;
            }
            Ok::<(), anyhow::Error>(())
        });
        let folder = std::path::PathBuf::from("target").join(uid());
        let received = folder.join("received");
        std::fs::create_dir_all(&folder)?;
        h.db.lock().configure(Settings {
            folder: received.to_string_lossy().to_string(),
            images: true,
            history: true,
            ..Default::default()
        })?;
        let invite = Invite {
            version: 1,
            id: h.me.id.clone(),
            name: "Interop".into(),
            os: "macos".into(),
            host: "10.0.2.2".into(),
            port: 46191,
            cert: h.me.cert.clone(),
            token: uid().replace('-', "") + &uid().replace('-', ""),
            expires: now() + 120000,
        };
        h.pairing.lock().offer = Some(invite.clone());
        let path = std::path::Path::new("target/android-test.unify");
        std::fs::write(path, serde_json::to_vec(&invite)?)?;
        let hub = h.clone();
        let task = tokio::spawn(async move {
            let (conn, _) = listener.accept().await?;
            let tls = hub.me.tls.accept(conn).await?;
            let mut first = tokio::spawn(server(hub.clone(), tls));
            loop {
                if first.is_finished() {
                    return first.await?;
                }
                if hub
                    .phones
                    .lock()
                    .values()
                    .any(|p| p.link == "https://example.org/reconnect")
                {
                    first.abort();
                    let _ = (&mut first).await;
                    hub.live.lock().clear();
                    hub.phones.lock().clear();
                    break;
                }
                sleep(Duration::from_millis(50)).await;
            }
            let (conn, _) = listener.accept().await?;
            let tls = hub.me.tls.accept(conn).await?;
            server(hub, tls).await
        });
        let folders_only = std::env::var("UNIFY_PHONE_TEST").as_deref() == Ok("2");
        let interactive = folders_only || std::env::var("UNIFY_PHONE_TEST").as_deref() == Ok("1");
        let result = timeout(Duration::from_secs(if interactive{480}else{130}), async {
            loop {
                if let Some(p) = h.pairing.lock().pending.take() {
                    let _ = p.answer.send(true);
                    break;
                }
                if task.is_finished() {
                    anyhow::bail!("connection ended during pairing")
                }
                sleep(Duration::from_millis(100)).await;
            }
            loop {
                ensure!(
                    !task.is_finished(),
                    "phone disconnected before sending its clipboard"
                );
                if h.phones.lock().values().any(|p|p.link=="https://example.org/unify"){
                    let id=h.live.lock().keys().next().unwrap().clone();
                    phone::command(&h,&id,&json!({"op":"phone.link","data":{"value":"https://example.org/phone"}}))?;
                    h.phones.lock().get_mut(&id).unwrap().link.clear();
                }
                if h.clock.lock().matches("Android বাংলা 🟢") {
                    break;
                }
                sleep(Duration::from_millis(100)).await;
            }
            h.local_clip("Desktop বাংলা 🟢".into());
            loop {
                if h.out.lock().is_empty() {
                    break;
                }
                sleep(Duration::from_millis(100)).await;
            }
            let dest = h.live.lock().keys().next().unwrap().clone();
            let name = format!("unify-test-{}.bin", uid());
            let sample = vec![73u8; 1_300_033];
            std::fs::write(folder.join(&name), &sample)?;
            file_transfer::offer(h.clone(), dest, folder.join(&name)).await?;
            loop {
                let offer = h.jobs.lock().values().find(|j| j.incoming).cloned();
                if let Some(j) = offer {
                    file_transfer::accept(&h, &j.id)?;
                    break;
                }
                sleep(Duration::from_millis(100)).await;
            }
            if !interactive{(&mut file_task).await??;}else{
              while !received.join(&name).exists()||!h.jobs.lock().is_empty(){
                ensure!(!task.is_finished()&&!file_task.is_finished(),"lost connection during transfer");
                sleep(Duration::from_millis(80)).await;
              }
            }
            ensure!(std::fs::read(received.join(&name))? == sample);
            ensure!(
                h.db.lock()
                    .history()?
                    .iter()
                    .filter(|r| r["state"] == "Complete")
                    .count()
                    == 2
            );
            loop {
                ensure!(!task.is_finished(), "disconnected before image copy");
                if h.db.lock().revision >= 3 {
                    break;
                }
                sleep(Duration::from_millis(100)).await;
            }
            let entry = h.db.lock().entries("Image")?.remove(0);
            let id = entry["id"].as_str().unwrap();
            let image = h.db.lock().recall(id)?.1;
            ensure!(image.len() > 256 * 1024);
            let png = picture::parse(&decode(&image)?)?;
            ensure!(png.width() == 512 && png.height() == 512);
            h.restore(id)?;
            let mut rng = rand::rng();
            let mut bytes = image::RgbaImage::from_fn(600, 420, |_, _| {
                image::Rgba([
                    rand::Rng::random(&mut rng),
                    rand::Rng::random(&mut rng),
                    rand::Rng::random(&mut rng),
                    255,
                ])
            });
            bytes.put_pixel(0, 0, image::Rgba([21, 58, 123, 255]));
            let encoded = encode(picture::fit(bytes.into())?);
            ensure!(encoded.len() > 256 * 1024);
            h.publish(picture::MIME, encoded);
            while !h.out.lock().is_empty() {
                ensure!(!task.is_finished(), "missing image ack");
                sleep(Duration::from_millis(100)).await;
            }
            if interactive{
               let peer=h.live.lock().keys().next().unwrap().clone();
               let mut video=[false,false];let mut listed=false;let mut shots=false;
               let mut tick=0;
               eprintln!("Phone tools ready");
               while !(listed&&(folders_only||video[0]&&video[1]&&shots)){
                  ensure!(!task.is_finished(),"disconnected");
                  let state=phone::command(&h,&peer,&json!({"op":"state"}))?;
                  if let Some(session)=state["session"].as_str().filter(|v|!v.is_empty()){
                     let camera=state["camera"]==true;
                     if state["jpeg"].is_string(){
                         if !video[camera as usize]{eprintln!("Received live JPEG, camera={camera}");video[camera as usize]=true;}
                         phone::command(&h,&peer,&json!({"op":"screen.stop","data":{"session":session}}))?;
                     }else{phone::command(&h,&peer,&json!({"op":"screen.watch","data":{"session":session}}))?;}
                  }
                  if !listed{
                     if let Some(entry)=state["folder"]["entries"].as_array().and_then(|a|a.iter().find(|r|r["name"]=="Unify-demo.txt")){
                        #[cfg(target_os="macos")]{
                          let volume=finder::start(&h,&peer)?;
                          let url=tauri::Url::parse(&volume.url)?;
                          h.phones.lock().get_mut(&peer).unwrap().finder=Some(volume);
                          let body=finder::tests::http(&url,"GET",&format!("{}Unify-demo.txt",url.path())).await?;
                          ensure!(body.ends_with("test-folder\n"),"Finder read failed");
                          eprintln!("Verified phone document over WebDAV");
                        }
                        phone::command(&h,&peer,&json!({"op":"folder.get","data":{"token":entry["token"]}}))?;
                        listed=true;eprintln!("Requested synthetic file from shared folder");
                     }else if tick%8==0 {phone::command(&h,&peer,&json!({"op":"folder.list","data":{"token":""}}))?;}
                  }
                  let pending=h.jobs.lock().values().find(|j|j.state=="Review"&&j.name.starts_with("Screenshot")).cloned();
                  if let Some(j)=pending{file_transfer::accept(&h,&j.id)?;eprintln!("Screenshot offered");}
                  if received.join("Screenshot_Unify.png").exists(){shots=true;}
                  tick+=1;sleep(Duration::from_millis(400)).await;
               }
               file_task.await??;
               ensure!(std::fs::read_to_string(received.join("Unify-demo.txt"))?.trim()=="test-folder");
               h.send(&peer,"phone.link",json!({"value":"https://example.org/finished"}));
            }
            Ok::<(), anyhow::Error>(())
        })
        .await;
        let _ = std::fs::remove_file(path);
        result??;
        sleep(Duration::from_secs(2)).await;
        Ok(())
    }
}
