use crate::*;
use image::{DynamicImage, GenericImageView, ImageFormat, ImageReader};
use std::io::Cursor;

pub const MIME: &str = "image/png";
pub const CAP: &str = "clipboard.png";
const LIMIT: usize = 3 * 1024 * 1024;
const CHUNK: usize = 256 * 1024;
pub const MAX_ENCODED: usize = 4 * 1024 * 1024;

pub fn parse(bytes: &[u8]) -> Result<DynamicImage> {
    ensure!(!bytes.is_empty() && bytes.len() <= LIMIT);
    let (w, h) =
        ImageReader::with_format(Cursor::new(bytes), ImageFormat::Png).into_dimensions()?;
    ensure!(w > 0 && h > 0 && w <= 4096 && h <= 4096 && w * h <= 8_388_608);
    let mut reader = ImageReader::with_format(Cursor::new(bytes), ImageFormat::Png);
    let mut limits = image::Limits::default();
    limits.max_alloc = Some(96 * 1024 * 1024);
    reader.limits(limits);
    Ok(reader.decode()?)
}
pub fn fit(mut img: DynamicImage) -> Result<Vec<u8>> {
    loop {
        let (w, h) = img.dimensions();
        if w.max(h) <= 4096 && u64::from(w) * u64::from(h) <= 8_388_608 {
            let mut buf = Cursor::new(Vec::new());
            img.write_to(&mut buf, ImageFormat::Png)?;
            if buf.get_ref().len() <= LIMIT {
                return Ok(buf.into_inner());
            }
        }
        ensure!(w.max(h) > 1);
        img = img.thumbnail((w * 3 / 4).max(1), (h * 3 / 4).max(1));
    }
}
pub fn thumbnail(content: &str) -> Result<String> {
    let img = parse(&decode(content)?)?.thumbnail(132, 92);
    Ok(format!("data:image/png;base64,{}", encode(fit(img)?)))
}

pub fn parts(e: &Event) -> impl Iterator<Item = Event> + '_ {
    let text = e.get("content");
    let total = text.len().div_ceil(CHUNK);
    text.as_bytes().chunks(CHUNK).enumerate().map(move |(index,s)|{
 let mut part=Event::new(&e.source_device_id,&e.target_device_id,"clipboard.image",json!({
 "clipId":e.id,"hash":e.get("hash"),"index":index,"total":total,"data":std::str::from_utf8(s).unwrap_or("")
 }));
 part.timestamp=e.timestamp;
 part
 })
}

// A session owns one in-order, bounded assembly. An interrupted transfer restarts at zero.
#[derive(Default)]
pub struct Assembly {
    id: String,
    digest: String,
    at: u64,
    next: u64,
    total: u64,
    encoded: String,
}
impl Assembly {
    pub fn expire(&mut self) {
        if now().saturating_sub(self.at) >= 60000 {
            *self = Self::default()
        }
    }
    pub fn push(&mut self, mut part: Event) -> Result<Option<Event>> {
        self.expire();
        let index = part.payload["index"].as_u64().context("index")?;
        let total = part.payload["total"].as_u64().context("count")?;
        let data = part.get("data");
        let id = part.get("clipId");
        let digest = part.get("hash");
        ensure!(uuid::Uuid::parse_str(id).is_ok() && digest.len() == 44);
        ensure!(
            (1..=16).contains(&total)
                && index < total
                && data.is_ascii()
                && !data.is_empty()
                && data.len() <= CHUNK
        );
        ensure!(now().saturating_sub(part.timestamp) < 60000);
        if index == 0 {
            *self = Self {
                id: id.into(),
                digest: digest.into(),
                at: part.timestamp,
                total,
                ..Default::default()
            };
        }
        ensure!(
            id == self.id
                && digest == self.digest
                && self.at == part.timestamp
                && self.total == total
                && self.next == index
        );
        self.next += 1;
        self.encoded.push_str(data);
        if self.next < total {
            return Ok(None);
        }
        let completed = std::mem::take(self);
        ensure!(hash(&completed.encoded) == completed.digest);
        part.kind = "clipboard.updated".into();
        part.id = completed.id;
        part.payload = json!({"content":completed.encoded,"hash":completed.digest,"mimeType":MIME});
        Ok(Some(part))
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn bounded_roundtrip() {
        let content = encode(vec![99; 450_000]);
        let e = Event::new(
            "a",
            "b",
            "clipboard.updated",
            json!({"content":content,"hash":hash(&content)}),
        );
        let chunks = parts(&e).collect::<Vec<_>>();
        assert!(chunks.len() >= 2);
        let mut a = Assembly::default();
        assert!(a.push(chunks[1].clone()).is_err());
        let mut last = None;
        for part in chunks.clone() {
            assert!(serde_json::to_vec(&part).unwrap().len() < MAX);
            last = a.push(part).unwrap();
        }
        let result = last.unwrap();
        assert_eq!(result.id, e.id);
        assert_eq!(result.get("content"), content);
        let mut bad = chunks[0].clone();
        bad.payload["total"] = json!(17);
        assert!(a.push(bad).is_err());
        assert!(parse(&[1, 2, 3]).is_err());
        let png = fit(DynamicImage::new_rgba8(40, 25)).unwrap();
        assert_eq!(parse(&png).unwrap().dimensions(), (40, 25));
    }
}
