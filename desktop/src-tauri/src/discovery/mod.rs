use crate::*;
use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};
use std::net::IpAddr;
const SERVICE: &str = "_unify._tcp.local.";
pub fn local(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v) => v.is_private() || v.is_link_local(),
        IpAddr::V6(v) => v.is_unique_local(),
    }
}
pub fn interfaces() -> Vec<IpAddr> {
    let mut ips: Vec<_> = if_addrs::get_if_addrs()
        .unwrap_or_default()
        .into_iter()
        .filter(|i| !i.name.starts_with("utun"))
        .map(|i| i.ip())
        .filter(|i| local(*i))
        .collect();
    ips.sort_by_key(|a| a.is_ipv6());
    ips.dedup();
    ips
}
pub async fn advertise(h: Arc<Hub>) -> Result<()> {
    let daemon = ServiceDaemon::new()?;
    let tag = format!("Unify-{}", &hash(&h.me.id).replace(['+', '/'], "x")[..12]);
    let mut previous = vec![];
    let mut service = String::new();
    let rx = daemon.browse(SERVICE)?;
    loop {
        while let Ok(event) = rx.try_recv() {
            if let ServiceEvent::ServiceResolved(info) = event {
                if let Some(id) = info.get_property_val_str("id") {
                    if let Some(ip) = info.get_addresses_v4().iter().find(|v| v.is_private()) {
                        if id.len() == 44 && id != h.me.id && h.found.lock().len() < 64 {
                            h.found
                                .lock()
                                .insert(id.to_string(), (ip.to_string(), info.get_port(), now()));
                        }
                    }
                }
            }
        }
        let ips: Vec<_> = h.bound.lock().keys().copied().collect();
        if ips != previous {
            if !service.is_empty() {
                let _ = daemon.unregister(&service);
            }
            if !ips.is_empty() {
                let info = ServiceInfo::new(
                    SERVICE,
                    &tag,
                    &format!("{tag}.local."),
                    &ips[..],
                    PORT,
                    &[("id", h.me.id.as_str()), ("v", "1")][..],
                )?;
                service = info.get_fullname().to_owned();
                daemon.register(info)?;
            }
            previous = ips;
        }
        h.found.lock().retain(|_, v| v.2 + 180000 > now());
        tokio::time::sleep(Duration::from_secs(4)).await;
    }
}
