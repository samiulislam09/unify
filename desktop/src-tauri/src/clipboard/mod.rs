pub mod picture;
pub mod vault;
use crate::protocol::*;
use regex::Regex;
use std::sync::LazyLock;
static SECRET: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)(?:\b\d{4,8}\b|pass(?:word|code)|one.time|verification|otp\b|private key|bearer |api[_ -]?key|secret|token|[a-z0-9_+/=-]{32,})").unwrap()
});
pub fn allowed(s: &str, filter: bool) -> bool {
    if s.trim().is_empty() || s.len() > 65536 || s.contains('\0') {
        return false;
    }
    let password = (8..=128).contains(&s.len())
        && !s.contains(char::is_whitespace)
        && !s.starts_with("https://")
        && !s.starts_with("http://")
        && s.contains(|c: char| c.is_ascii_alphabetic())
        && s.contains(|c: char| c.is_ascii_digit());
    !filter || (!SECRET.is_match(s) && !password)
}
#[derive(Default)]
pub struct Clock {
    pub stamp: (u64, String),
    last: String,
}
impl Clock {
    #[cfg(test)]
    pub fn matches(&self, text: &str) -> bool {
        self.last == hash(text)
    }

    pub fn accept(&mut self, t: u64, id: &str, text: &str) -> bool {
        let next = (t, id.to_owned());
        if next <= self.stamp || now().saturating_sub(t) > 60000 || t > now() + 10000 {
            return false;
        }
        let digest = hash(text);
        if self.last == digest && t.saturating_sub(self.stamp.0) < 3000 {
            return false;
        }
        self.last = digest;
        self.stamp = next;
        true
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn filters() {
        for s in [
            "332445",
            "Access token: xyz",
            "Pw!a812xyz",
            "-----BEGIN PRIVATE KEY-----",
            "",
        ] {
            assert!(!allowed(s, true))
        }
        for s in ["বাংলা\\nHello 🌊", "https://example.com", "let a = 3;"] {
            assert!(allowed(s, true))
        }
    }
    #[test]
    fn loop_and_conflict() {
        let mut c = Clock::default();
        let t = now();
        assert!(c.accept(t, "b", "a"));
        assert!(!c.accept(t, "b", "a"));
        assert!(!c.accept(t + 2, "c", "a"));
        assert!(!c.accept(t - 1, "c", "b"));
        assert!(c.accept(t + 3, "d", "b"));
    }
}
