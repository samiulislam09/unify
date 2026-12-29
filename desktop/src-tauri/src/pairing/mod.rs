use crate::*;
#[derive(Serialize, Deserialize, Clone)]
pub struct Invite {
    pub version: u8,
    pub id: String,
    pub name: String,
    pub os: String,
    pub host: String,
    pub port: u16,
    pub cert: String,
    pub token: String,
    pub expires: u64,
}
impl Invite {
    pub fn validate(&self) -> Result<()> {
        ensure!(
            self.version == 1
                && self.expires > now()
                && self.expires <= now() + 140000
                && self.port > 0
                && discovery::local(self.host.parse()?)
                && self.cert.len() <= 2048
                && self.token.len() == 64
                && decode(&self.id)?.len() == 32
                && self.name.len() <= 200
        );
        Ok(())
    }
}
pub struct Pending {
    pub peer: Peer,
    pub expires: u64,
    pub answer: tokio::sync::oneshot::Sender<bool>,
}
#[derive(Default)]
pub struct Pairing {
    pub offer: Option<Invite>,
    pub pending: Option<Pending>,
}
impl Pairing {
    pub fn consume(&mut self, token: &str) -> bool {
        if !self
            .offer
            .as_ref()
            .is_some_and(|o| o.token == token && o.expires > now())
        {
            return false;
        }
        self.offer = None;
        true
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn single_use() {
        let mut p = Pairing::default();
        p.offer = Some(Invite {
            version: 1,
            id: uid(),
            name: "test".into(),
            os: "test".into(),
            host: "192.168.0.2".into(),
            port: 1,
            cert: String::new(),
            token: "secret".into(),
            expires: now() + 500,
        });
        assert!(!p.consume("bad"));
        assert!(p.consume("secret"));
        assert!(!p.consume("secret"));
    }
}
