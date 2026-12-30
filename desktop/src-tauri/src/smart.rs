use crate::*;
use regex::Regex;
use std::sync::LazyLock;
static PHONE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^\+?[0-9(][0-9(). -]{7,24}[0-9]$").unwrap());
static ADDRESS: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)^\d{1,6}[\s,]+[^\n]{1,100}\b(street|st|lane|ln|avenue|ave|road|rd|boulevard|blvd|drive|dr|way|place|court|ct)\b[^\n]{0,90}$").unwrap()
});
static CODE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?m)^\s*(?:\x60\x60\x60|def |function |fn |const |let |import |class |public |SELECT |#include )").unwrap()
});
pub fn kind(text: &str) -> &'static str {
    let s = text.trim();
    if s == text && phone::web(s) && !s.contains(char::is_whitespace) {
        "link"
    } else if PHONE.is_match(s)
        && (9..=15).contains(&s.chars().filter(char::is_ascii_digit).count())
    {
        "phone"
    } else if ADDRESS.is_match(s) {
        "address"
    } else if CODE.is_match(s)
        || (s.starts_with(['{', '[']) && serde_json::from_str::<Value>(s).is_ok())
    {
        "code"
    } else {
        ""
    }
}
pub fn clean(s: &str) -> String {
    let s = s.trim();
    if let Some((first, body)) = s.split_once('\n') {
        if first.starts_with("\x60\x60\x60") && body.ends_with("\x60\x60\x60") {
            return body[..body.len() - 3].trim_end().into();
        }
    }
    if s.starts_with(['{', '[']) {
        if let Ok(v) = serde_json::from_str::<Value>(s) {
            if let Ok(formatted) = serde_json::to_string_pretty(&v) {
                if formatted.len() <= 65536 {
                    return formatted;
                }
            }
        }
    }
    s.to_string()
}
pub fn action(h: &Arc<Hub>, id: &str, action: &str, target: &str) -> Result<()> {
    let (mime, text) = h.db.lock().recall(id)?;
    ensure!(mime == "text/plain" && kind(&text) == action);
    match action {
        "link" => open::that_detached(tauri::Url::parse(&text)?.as_str())?,
        "address" => {
            let mut url = tauri::Url::parse("https://www.google.com/maps/search/")?;
            url.query_pairs_mut()
                .append_pair("api", "1")
                .append_pair("query", text.trim());
            open::that_detached(url.as_str())?
        }
        "code" => h.restore_content(&mime, clean(&text))?,
        "phone" => {
            let value: String = text
                .chars()
                .filter(|c| c.is_ascii_digit() || *c == '+')
                .collect();
            phone::command(
                h,
                target,
                &json!({"op":"phone.call","data":{"action":"dial","value":value}}),
            )?;
        }
        _ => anyhow::bail!("unknown clip action"),
    }
    Ok(())
}
#[test]
fn classify() {
    for (s, k) in [
        ("https://example.org/a", "link"),
        ("file:///tmp", ""),
        ("https://user@example.org/", ""),
        ("+8801712345678", "phone"),
        ("123456", ""),
        ("12 Main Street, Leeds", "address"),
        ("fn main() {}", "code"),
        ("ordinary text", ""),
    ] {
        assert_eq!(kind(s), k);
    }
    assert_eq!(
        clean("\x60\x60\x60ts\nlet x = 1;\n\x60\x60\x60"),
        "let x = 1;"
    );
}
