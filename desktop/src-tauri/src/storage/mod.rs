use crate::*;
use rusqlite::{params, Connection};
#[derive(Serialize, Deserialize, Clone)]
pub struct Peer {
    pub id: String,
    pub name: String,
    pub os: String,
    pub key: String,
    pub cert: String,
    pub host: String,
    pub port: u16,
    pub caps: Vec<String>,
    pub clipboard: bool,
    pub files: bool,
    pub alerts: bool,
    pub calls: bool,
    pub auto: bool,
    pub seen: u64,
}
#[derive(Serialize, Deserialize, Clone)]
pub struct Settings {
    pub clipboard: bool,
    pub alerts: bool,
    pub filter: bool,
    pub folder: String,
    #[serde(default)]
    pub history: bool,
    #[serde(default)]
    pub images: bool,
    #[serde(default)]
    pub shortcut: bool,
    #[serde(default)]
    pub updates: bool,
    #[serde(default)]
    pub dropzone: bool,
    #[serde(default)]
    pub previews: bool,
    #[serde(default)]
    pub vpn: bool,
    #[serde(default)]
    pub watch: HashMap<String, String>,
}
impl Default for Settings {
    fn default() -> Self {
        Self {
            clipboard: true,
            alerts: false,
            filter: true,
            folder: String::new(),
            images: false,
            shortcut: false,
            updates: false,
            dropzone: false,
            previews: false,
            vpn: false,
            watch: Default::default(),
            history: false,
        }
    }
}
pub struct Store {
    pub(crate) db: Connection,
    pub(crate) vault: Option<clipboard::vault::Vault>,
    pub revision: u64,
    pub peers: HashMap<String, Peer>,
    pub settings: Settings,
}
impl Store {
    pub fn open(path: &std::path::Path) -> Result<Self> {
        let db = Connection::open(path)?;
        db.execute_batch("PRAGMA secure_delete=ON; PRAGMA foreign_keys=ON; CREATE TABLE IF NOT EXISTS pins(id TEXT PRIMARY KEY REFERENCES clips(id) ON DELETE CASCADE); CREATE TABLE IF NOT EXISTS clips(id TEXT PRIMARY KEY,t INTEGER NOT NULL,body BLOB NOT NULL,preview BLOB); CREATE TABLE IF NOT EXISTS records(id TEXT PRIMARY KEY, data TEXT NOT NULL);CREATE TABLE IF NOT EXISTS history(t INTEGER, data TEXT NOT NULL);")?;
        let mut peers = HashMap::new();
        let mut settings = Settings::default();
        {
            let mut stmt = db.prepare("SELECT id,data FROM records")?;
            let mut rows = stmt.query([])?;
            while let Some(row) = rows.next()? {
                let id: String = row.get(0)?;
                let data: String = row.get(1)?;
                if id == "settings" {
                    settings = serde_json::from_str(&data)?
                } else {
                    peers.insert(id, serde_json::from_str(&data)?);
                }
            }
        }
        Ok(Self {
            db,
            vault: None,
            revision: 0,
            peers,
            settings,
        })
    }
    pub fn save(&mut self, p: Peer) -> Result<()> {
        self.db.execute(
            "INSERT OR REPLACE INTO records VALUES(?,?)",
            params![p.id, serde_json::to_string(&p)?],
        )?;
        self.peers.insert(p.id.clone(), p);
        Ok(())
    }
    pub fn configure(&mut self, s: Settings) -> Result<()> {
        if s.history {
            self.unlock()?;
        }
        if !s.history && self.settings.history {
            self.discard("")?;
            self.vault = None;
        }
        self.db.execute(
            "INSERT OR REPLACE INTO records VALUES('settings',?)",
            [serde_json::to_string(&s)?],
        )?;
        self.settings = s;
        Ok(())
    }
    pub fn remove(&mut self, id: &str) -> Result<()> {
        self.db.execute("DELETE FROM records WHERE id=?", [id])?;
        self.peers.remove(id);
        let mut s = self.settings.clone();
        if s.watch.remove(id).is_some() {
            self.configure(s)?;
        }
        Ok(())
    }
    pub fn record(&self, data: Value) -> Result<()> {
        self.db.execute(
            "INSERT INTO history VALUES(?,?)",
            params![now(), data.to_string()],
        )?;
        self.db.execute("DELETE FROM history WHERE rowid NOT IN (SELECT rowid FROM history ORDER BY rowid DESC LIMIT 50)",[])?;
        Ok(())
    }
    pub fn clear_history(&self) -> Result<()> {
        self.db.execute("DELETE FROM history", [])?;
        Ok(())
    }
    pub fn history(&self) -> Result<Vec<Value>> {
        let mut s = self
            .db
            .prepare("SELECT data FROM history ORDER BY rowid DESC")?;
        let rows = s.query_map([], |r| r.get::<_, String>(0))?;
        Ok(rows
            .flatten()
            .filter_map(|v| serde_json::from_str(&v).ok())
            .collect())
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn revoke() {
        let mut db = Store::open(std::path::Path::new(":memory:")).unwrap();
        let peer = Peer {
            id: uid(),
            name: "Test".into(),
            os: "Android".into(),
            key: String::new(),
            cert: String::new(),
            host: String::new(),
            port: 0,
            caps: vec![],
            clipboard: true,
            files: false,
            alerts: false,
            calls: false,
            auto: false,
            seen: 0,
        };
        db.save(peer.clone()).unwrap();
        db.remove(&peer.id).unwrap();
        assert!(db.peers.is_empty());
    }
}
