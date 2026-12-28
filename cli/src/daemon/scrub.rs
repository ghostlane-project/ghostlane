//! What a daemon log may say. A list URL carries a token, a room's `#` part
//! carries its key and a VLESS line carries a UUID: none of them is a log.

/// Hide keys, VLESS UUIDs, list URLs and credentials in one line.
pub fn scrub(text: &str) -> String {
    let text = hide_hex(text);
    let text = hide_uuid(&text);
    let text = hide_urls(&text);
    let text = hide_sub_paths(&text);
    let text = hide_relay_masks(&text);
    hide_credentials(&text)
}

/// A relay line's room is as secret as a password. In a core config it is a
/// `"room"` text, and in a link's `fm=` it is percent-encoded JSON.
fn hide_relay_masks(text: &str) -> String {
    replace_matches(text, |bytes, at| {
        let rest = bytes.get(at..)?;
        if rest.len() >= 3 && rest[..3].eq_ignore_ascii_case(b"fm=") {
            let mut end = at + 3;
            while end < bytes.len() && !b"&# \t\n\r\"'<>".contains(&bytes[end]) {
                end += 1;
            }
            let value = String::from_utf8_lossy(&bytes[at + 3..end]).to_ascii_lowercase();
            return value.contains("relay").then(|| (end, "fm=…".to_string()));
        }
        let after = at + rest.starts_with(b"\"room\"").then_some(6)?;
        let skip = |from: usize| {
            from + bytes[from..]
                .iter()
                .take_while(|b| b.is_ascii_whitespace())
                .count()
        };
        let colon = skip(after);
        let quote = (bytes.get(colon) == Some(&b':')).then(|| skip(colon + 1))?;
        if bytes.get(quote) != Some(&b'"') {
            return None;
        }
        let mut end = quote + 1;
        while end < bytes.len() && bytes[end] != b'"' {
            end += if bytes[end] == b'\\' { 2 } else { 1 };
        }
        (end < bytes.len()).then(|| (end + 1, "\"room\":\"…\"".to_string()))
    })
}

fn is_hex(byte: u8) -> bool {
    byte.is_ascii_hexdigit()
}

fn hide_hex(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut out = String::with_capacity(text.len());
    let mut at = 0;
    while at < bytes.len() {
        if !is_hex(bytes[at]) {
            // a whole character: a byte of a longer one is no character, and
            // a name in Cyrillic or a flag came out as noise
            let ch = text[at..].chars().next().expect("a byte at the cursor");
            out.push(ch);
            at += ch.len_utf8();
            continue;
        }
        let start = at;
        while at < bytes.len() && is_hex(bytes[at]) {
            at += 1;
        }
        let mut run = start;
        while run + 64 <= at {
            out.push_str("<key>");
            run += 64;
        }
        for byte in &bytes[run..at] {
            out.push(*byte as char);
        }
    }
    out
}

fn hide_uuid(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut out = String::with_capacity(text.len());
    let mut at = 0;
    while at < bytes.len() {
        if let Some(end) = uuid_at(bytes, at) {
            out.push_str("<uuid>");
            at = end;
            continue;
        }
        let ch = text[at..].chars().next().expect("a byte at the cursor");
        out.push(ch);
        at += ch.len_utf8();
    }
    out
}

fn uuid_at(bytes: &[u8], at: usize) -> Option<usize> {
    let hex = |from: usize, count: usize| {
        bytes
            .get(from..from + count)
            .is_some_and(|part| part.iter().all(|b| is_hex(*b)))
    };
    if !hex(at, 8)
        || bytes.get(at + 8) != Some(&b'-')
        || !hex(at + 9, 4)
        || bytes.get(at + 13) != Some(&b'-')
        || !hex(at + 14, 4)
        || bytes.get(at + 18) != Some(&b'-')
        || !hex(at + 19, 4)
        || bytes.get(at + 23) != Some(&b'-')
        || !hex(at + 24, 12)
    {
        return None;
    }
    Some(at + 36)
}

fn hide_urls(text: &str) -> String {
    replace_matches(text, |bytes, at| {
        let rest = bytes.get(at..)?;
        let after = if rest.starts_with(b"https://") {
            at + 8
        } else if rest.starts_with(b"http://") {
            at + 7
        } else {
            return None;
        };
        let mut end = after;
        while end < bytes.len() && !b" \t\n\r\"'<>".contains(&bytes[end]) {
            end += 1;
        }
        if end == after {
            return None;
        }
        let url = std::str::from_utf8(&bytes[at..end]).ok()?;
        Some((end, crate::store::mask_url(url)))
    })
}

fn hide_sub_paths(text: &str) -> String {
    replace_matches(text, |bytes, at| {
        if !bytes[at..].starts_with(b"/sub/") {
            return None;
        }
        let mut end = at + 5;
        while end < bytes.len() && !b"/ \t\n\r?#\"'".contains(&bytes[end]) {
            end += 1;
        }
        if end == at + 5 {
            return None;
        }
        if bytes.get(end) == Some(&b'/') {
            let mut second = end + 1;
            while second < bytes.len() && !b"/ \t\n\r?#\"'".contains(&bytes[second]) {
                second += 1;
            }
            if second > end + 1 {
                end = second;
            }
        }
        let path = std::str::from_utf8(&bytes[at..end]).ok()?;
        let masked = crate::store::mask_url(&format!("x://h{path}"));
        Some((end, masked.trim_start_matches("x://h").to_string()))
    })
}

fn hide_credentials(text: &str) -> String {
    replace_matches(text, |bytes, at| {
        let rest = bytes.get(at..)?;
        let names: [&[u8]; 5] = [b"token=", b"key=", b"password=", b"pass=", b"relay="];
        let name = names.iter().find(|name| {
            rest.len() >= name.len() && rest[..name.len()].eq_ignore_ascii_case(name)
        })?;
        let mut end = at + name.len();
        while end < bytes.len() && !b"&\t\n\r \"'".contains(&bytes[end]) {
            end += 1;
        }
        if end == at + name.len() {
            return None;
        }
        let word = String::from_utf8_lossy(name).to_ascii_lowercase();
        Some((end, format!("{word}=…")))
    })
}

/// Walk a string byte by byte; a match replaces its span and moves the cursor.
fn replace_matches(text: &str, find: impl Fn(&[u8], usize) -> Option<(usize, String)>) -> String {
    let bytes = text.as_bytes();
    let mut out = String::with_capacity(text.len());
    let mut at = 0;
    while at < bytes.len() {
        if let Some((end, replacement)) = find(bytes, at) {
            out.push_str(&replacement);
            at = end;
            continue;
        }
        let ch = text[at..].chars().next().expect("a byte at the cursor");
        out.push(ch);
        at += ch.len_utf8();
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_relays_room_is_hidden_in_a_link_and_a_config() {
        for line in [
            "hy2://pw@192.0.2.1:443?relay=dion:zzsecretzz#DE",
            "hy2://pw@192.0.2.1:443?sni=s&RELAY=dion%3Azzsecretzz",
            "hy2://pw@192.0.2.1:443?fm=%7B%22type%22%3A%22relay%22%2C%22room%22%3A%22zzsecretzz%22%7D",
            r#"{"service":"dion","room":"zzsecretzz"}"#,
            r#"{"room" : "zz\"secretzz"}"#,
        ] {
            let out = scrub(line);
            assert!(!out.contains("secretzz"), "{out}");
        }
    }

    #[test]
    fn a_name_that_is_not_ascii_comes_out_as_it_went_in() {
        for text in [
            "no connectable line matches \u{1f1e9}\u{1f1ea} Germany",
            "device refused: \u{42d}\u{442}\u{430} \u{441}\u{441}\u{44b}\u{43b}\u{43a}\u{430}",
            "Telemost \u{b7} DE",
        ] {
            assert_eq!(scrub(text), text);
        }
        let key = "ab".repeat(32);
        assert_eq!(
            scrub(&format!("\u{1f1e9}\u{1f1ea} {key}")),
            "\u{1f1e9}\u{1f1ea} <key>"
        );
    }
}
