use base64::{engine::general_purpose::STANDARD, Engine};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};
use uuid::Uuid;
pub const MAX: usize = 512 * 1024;
pub fn now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}
pub fn uid() -> String {
    Uuid::new_v4().to_string()
}
pub fn encode(v: impl AsRef<[u8]>) -> String {
    STANDARD.encode(v)
}
pub fn decode(s: &str) -> anyhow::Result<Vec<u8>> {
    Ok(STANDARD.decode(s)?)
}
pub fn hash(v: impl AsRef<[u8]>) -> String {
    encode(Sha256::digest(v))
}
#[derive(Clone, Serialize, Deserialize, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Event {
    pub version: u8,
    pub id: String,
    #[serde(rename = "type")]
    pub kind: String,
    pub source_device_id: String,
    pub target_device_id: String,
    pub timestamp: u64,
    pub payload: Value,
}
impl Event {
    pub fn new(src: &str, dst: &str, kind: &str, payload: Value) -> Self {
        Self {
            version: 1,
            id: uid(),
            kind: kind.into(),
            source_device_id: src.into(),
            target_device_id: dst.into(),
            timestamp: now(),
            payload,
        }
    }
    pub fn get(&self, k: &str) -> &str {
        self.payload[k].as_str().unwrap_or("")
    }
    pub fn valid(&self, src: &str, dst: &str) -> bool {
        self.version == 1
            && Uuid::parse_str(&self.id).is_ok()
            && self.source_device_id == src
            && self.target_device_id == dst
            && self.payload.is_object()
            && self.timestamp <= now() + 15000
            && now().saturating_sub(self.timestamp) < 90000
            && self.kind.len() <= 64
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn envelope() {
        let e = Event::new("a", "b", "connection.ping", serde_json::json!({}));
        let mut e: Event = serde_json::from_slice(&serde_json::to_vec(&e).unwrap()).unwrap();
        assert!(e.valid("a", "b"));
        assert!(!e.valid("x", "b"));
        e.version = 2;
        assert!(!e.valid("a", "b"));
        e.version = 1;
        e.timestamp = 1;
        assert!(!e.valid("a", "b"));
        assert!(serde_json::from_str::<Event>("{}").is_err())
    }
}
