use super::picture;
use crate::*;
use ring::{
    aead::{Aad, LessSafeKey, Nonce, UnboundKey, AES_256_GCM},
    rand::{SecureRandom, SystemRandom},
};
use rusqlite::params;

pub struct Vault {
    key: LessSafeKey,
}
impl Vault {
    fn with_key(bytes: &[u8]) -> Result<Self> {
        let key = UnboundKey::new(&AES_256_GCM, bytes)
            .map_err(|_| anyhow::anyhow!("invalid history key"))?;
        Ok(Self {
            key: LessSafeKey::new(key),
        })
    }
    #[cfg(not(test))]
    pub fn open() -> Result<Self> {
        let entry = keyring::Entry::new("com.unify.continuity", "clipboard-v1")?;
        let bytes = match entry.get_secret() {
            Ok(value) => value,
            Err(keyring::Error::NoEntry) => {
                let mut key = vec![0; 32];
                SystemRandom::new()
                    .fill(&mut key)
                    .map_err(|_| anyhow::anyhow!("secure storage unavailable"))?;
                entry.set_secret(&key)?;
                key
            }
            Err(e) => return Err(e.into()),
        };
        Self::with_key(&bytes)
    }
    #[cfg(test)]
    pub fn open() -> Result<Self> {
        Self::with_key(&[12; 32])
    }
    fn seal(&self, id: &str, mut plain: Vec<u8>) -> Result<Vec<u8>> {
        let mut nonce = [0; 12];
        SystemRandom::new()
            .fill(&mut nonce)
            .map_err(|_| anyhow::anyhow!("nonce"))?;
        self.key
            .seal_in_place_append_tag(
                Nonce::assume_unique_for_key(nonce),
                Aad::from(id.as_bytes()),
                &mut plain,
            )
            .map_err(|_| anyhow::anyhow!("history encryption"))?;
        plain.extend(nonce);
        Ok(plain)
    }
    fn unseal(&self, id: &str, mut bytes: Vec<u8>) -> Result<Vec<u8>> {
        ensure!(bytes.len() >= 28);
        let n = bytes.split_off(bytes.len() - 12);
        let nonce = Nonce::try_assume_unique_for_key(&n).map_err(|_| anyhow::anyhow!("nonce"))?;
        Ok(self
            .key
            .open_in_place(nonce, Aad::from(id.as_bytes()), &mut bytes)
            .map_err(|_| anyhow::anyhow!("damaged history"))?
            .to_vec())
    }
}
impl Store {
    pub fn unlock(&mut self) -> Result<()> {
        if self.vault.is_none() {
            self.vault = Some(Vault::open()?)
        }
        Ok(())
    }
    pub fn remember(&mut self, mime: &str, content: &str) -> Result<()> {
        if !self.settings.history || (mime == "text/plain" && !clipboard::allowed(content, true)) {
            return Ok(());
        }
        self.unlock()?;
        let id = uid();
        let body = self
            .vault
            .as_ref()
            .unwrap()
            .seal(&id, serde_json::to_vec(&(mime, content))?)?;
        // Store a separate encrypted thumbnail to avoid decoding full-size images for each search.
        let preview = if mime == picture::MIME {
            Some(self.vault.as_ref().unwrap().seal(
                &format!("preview-{id}"),
                picture::thumbnail(content)?.into_bytes(),
            )?)
        } else {
            None
        };
        let tx = self.db.transaction()?;
        tx.execute(
            "INSERT INTO clips VALUES(?,?,?,?)",
            params![id, now(), body, preview],
        )?;
        tx.execute("DELETE FROM clips WHERE id NOT IN (SELECT id FROM pins) AND rowid NOT IN (SELECT rowid FROM clips WHERE id NOT IN (SELECT id FROM pins) ORDER BY rowid DESC LIMIT 20)",[])?;
        tx.commit()?;
        self.revision += 1;
        Ok(())
    }
    pub fn pin(&mut self, id: &str) -> Result<()> {
        ensure!(self.settings.history);
        if self.db.execute("DELETE FROM pins WHERE id=?", [id])? == 0 {
            ensure!(
                self.db
                    .query_row("SELECT COUNT(*) FROM pins", [], |r| r.get::<_, usize>(0))?
                    < 20
            );
            self.db.execute("INSERT INTO pins(id) VALUES(?)", [id])?;
        }
        self.revision += 1;
        Ok(())
    }
    pub fn discard(&mut self, id: &str) -> Result<()> {
        if id.is_empty() {
            self.db.execute("DELETE FROM clips", [])?;
        } else {
            self.db.execute("DELETE FROM clips WHERE id=?", [id])?;
        }
        self.revision += 1;
        Ok(())
    }
    pub fn recall(&mut self, id: &str) -> Result<(String, String)> {
        ensure!(self.settings.history);
        self.unlock()?;
        let bytes = self
            .db
            .query_row("SELECT body FROM clips WHERE id=?", [id], |r| {
                r.get::<_, Vec<u8>>(0)
            })?;
        Ok(serde_json::from_slice(
            &self.vault.as_ref().unwrap().unseal(id, bytes)?,
        )?)
    }
    pub fn menu_entries(&mut self) -> Result<Vec<(String, String)>> {
        if !self.settings.history {
            return Ok(vec![]);
        }
        let ids = self
            .db
            .prepare("SELECT id, preview IS NOT NULL FROM clips ORDER BY rowid DESC LIMIT 5")?
            .query_map([], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, bool>(1)?))
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        let mut items = vec![];
        for (n, (id, image)) in ids.into_iter().enumerate() {
            let text = if image {
                "Image".into()
            } else if self.settings.previews {
                self.recall(&id)?
                    .1
                    .split_whitespace()
                    .collect::<Vec<_>>()
                    .join(" ")
                    .chars()
                    .take(36)
                    .collect::<String>()
                    .replace('&', "&&")
            } else {
                "Text".into()
            };
            items.push((format!("restore-{id}"), format!("{}   {text}", n + 1)));
        }
        Ok(items)
    }
    pub fn entries(&mut self, query: &str) -> Result<Vec<Value>> {
        if !self.settings.history {
            return Ok(vec![]);
        }
        self.unlock()?;
        let ids = self
            .db
            .prepare("SELECT id,t,preview,id IN (SELECT id FROM pins) AS pinned FROM clips ORDER BY pinned DESC,rowid DESC LIMIT 40")?
            .query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, u64>(1)?,
                    r.get::<_, Option<Vec<u8>>>(2)?,r.get::<_,bool>(3)?,
                ))
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        let mut result = vec![];
        let query = query.to_lowercase();
        for (id, t, bytes, pinned) in ids {
            let title = if bytes.is_some() {
                "Image".to_string()
            } else {
                self.recall(&id)?.1
            };
            if !title.to_lowercase().contains(&query) {
                continue;
            }
            let preview = if let Some(bytes) = bytes {
                Some(String::from_utf8(
                    self.vault
                        .as_ref()
                        .unwrap()
                        .unseal(&format!("preview-{id}"), bytes)?,
                )?)
            } else {
                None
            };
            result.push(json!({"id":id,"at":t,"kind":smart::kind(&title),"text":title.chars().take(180).collect::<String>(),"preview":preview,"pinned":pinned}));
        }
        Ok(result)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn private_storage() -> Result<()> {
        let mut db = Store::open(std::path::Path::new(":memory:"))?;
        db.remember("text/plain", "example")?;
        db.settings.history = true;
        assert!(db.entries("")?.is_empty());
        db.remember("text/plain", "password 123456")?;
        assert!(db.entries("")?.is_empty());
        for i in 0..23 {
            db.remember("text/plain", &format!("Example line {i}"))?;
        }
        assert_eq!(db.entries("")?.len(), 20);
        assert_eq!(db.menu_entries()?.len(), 5);
        assert!(!db.menu_entries()?[0].1.contains("Example"));
        db.settings.previews = true;
        assert!(db.menu_entries()?[0].1.contains("Example line 22"));
        let items = db.entries("LINE 22")?;
        assert_eq!(items.len(), 1);
        let id = items[0]["id"].as_str().unwrap();
        let blob: Vec<u8> = db
            .db
            .query_row("SELECT body FROM clips WHERE id=?", [id], |r| r.get(0))?;
        assert!(!blob.windows(7).any(|b| b == b"Example"));
        assert!(db.vault.as_ref().unwrap().unseal("another", blob).is_err());
        db.pin(id)?;
        for i in 0..22 {
            db.remember("text/plain", &format!("New line {i}"))?;
        }
        assert_eq!(db.entries("")?[0]["id"], id);
        db.discard(id)?;
        assert!(db.recall(id).is_err());
        db.discard("")?;
        assert!(db.entries("")?.is_empty());
        let png = picture::fit(image::DynamicImage::new_rgba8(48, 32))?;
        db.remember(picture::MIME, &encode(&png))?;
        let result = db.entries("ima")?;
        assert!(result[0]["preview"]
            .as_str()
            .unwrap()
            .starts_with("data:image/png;base64,"));
        assert_eq!(
            decode(&db.recall(result[0]["id"].as_str().unwrap())?.1)?,
            png
        );
        Ok(())
    }
}
