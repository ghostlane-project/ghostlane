//! Text helpers the share and list parsers need: form encoding that treats a
//! `+` as a space, UTF-8-safe percent decoding, and a one-line sanitizer for
//! the words a list host sends.

/// The most servers one list brings in; the rest are left out.
pub const MAX_LIST_SERVERS: usize = 2000;
/// The links made of a list's configs, files and keys are not longer than this
/// together: what one of them says once stands in the link of each server.
pub(crate) const MAX_MADE_LINKS: usize = 8 << 20;

/// What some editors put before a text to say how it is written.
pub const BYTE_ORDER_MARK: char = '\u{feff}';

/// A name from a list as it is kept: without the characters that turn a text
/// round, and with a space for every control character and line break, as the
/// app's `plainText`.
pub fn plain_name(text: &str) -> String {
    text.chars()
        .filter(|&c| !is_direction_mark(c))
        .map(|c| {
            if c.is_control() || matches!(c, '\u{2028}' | '\u{2029}') {
                ' '
            } else {
                c
            }
        })
        .collect()
}

/// A character that says which way a text runs and draws nothing.
pub fn is_direction_mark(c: char) -> bool {
    matches!(
        c,
        '\u{202a}'..='\u{202e}'
            | '\u{2066}'..='\u{2069}'
            | '\u{200e}'
            | '\u{200f}'
            | '\u{61c}'
            | '\u{feff}'
    )
}

/// Whether `host`, as written, is the machine itself: loopback, the
/// unspecified address or `localhost`. Nothing is looked up.
pub fn is_this_device(host: &str) -> bool {
    let name = host
        .trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.')
        .to_ascii_lowercase();
    if name == "localhost" || name.ends_with(".localhost") || name == "localhost.localdomain" {
        return true;
    }
    if let Some([first, ..]) = ipv4_octets(&name) {
        return first == 127 || first == 0;
    }
    match name
        .split('%')
        .next()
        .unwrap_or("")
        .parse::<std::net::Ipv6Addr>()
    {
        Ok(address) => {
            address.is_loopback()
                || address.is_unspecified()
                || address
                    .to_ipv4_mapped()
                    .is_some_and(|v4| v4.octets()[0] == 127 || v4.octets()[0] == 0)
        }
        Err(_) => false,
    }
}

/// Whether `host`, as written, means something only on the network around the
/// machine: a private or link-local address, a name with no dot or under a
/// suffix of home networks, as the app's `isLocalNetwork`. Nothing is looked up.
pub fn is_local_network(host: &str) -> bool {
    let name = host
        .trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.')
        .to_ascii_lowercase();
    let local_v4 = |octets: [u8; 4]| {
        let [a, b, ..] = octets;
        a == 10
            || (a == 172 && (16..=31).contains(&b))
            || (a == 192 && b == 168)
            || (a == 169 && b == 254)
            || (a == 100 && (64..=127).contains(&b))
    };
    if let Some(octets) = ipv4_octets(&name) {
        return local_v4(octets);
    }
    if let Ok(address) = name
        .split('%')
        .next()
        .unwrap_or("")
        .parse::<std::net::Ipv6Addr>()
    {
        if let Some(v4) = address.to_ipv4_mapped() {
            return local_v4(v4.octets());
        }
        let first = address.segments()[0];
        return first & 0xfe00 == 0xfc00 || first & 0xffc0 == 0xfe80;
    }
    if name.is_empty() || name.contains(':') {
        return false;
    }
    !name.contains('.')
        || [".local", ".lan", ".home.arpa", ".internal"]
            .iter()
            .any(|suffix| name.ends_with(suffix))
}

/// The octets of an IPv4 address in any form a resolver reads as a number: one
/// to four parts, decimal, octal or hexadecimal, the last filling the rest.
fn ipv4_octets(name: &str) -> Option<[u8; 4]> {
    let mut numbers = Vec::new();
    for part in name.split('.') {
        let number = if let Some(hex) = part.strip_prefix("0x") {
            u64::from_str_radix(hex, 16)
        } else if part.len() > 1 && part.starts_with('0') {
            u64::from_str_radix(part, 8)
        } else {
            part.parse()
        };
        numbers.push(number.ok()?);
    }
    let (last, lead) = numbers.split_last()?;
    if lead.len() > 3 || lead.iter().any(|&n| n > 255) {
        return None;
    }
    let rest = 32 - 8 * lead.len() as u32;
    if *last >= 1u64 << rest {
        return None;
    }
    let value = lead
        .iter()
        .enumerate()
        .fold(*last, |value, (at, &n)| value | n << (24 - 8 * at as u32));
    u32::try_from(value).ok().map(u32::to_be_bytes)
}

/// Percent and `+` decoding, as the app's `urlDecode`: a `%XX` is a byte, a
/// run of escapes is decoded as UTF-8 together, and a stray `%` or a run that
/// is not valid UTF-8 yields replacement characters rather than a refusal.
pub fn url_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = String::new();
    let mut pending: Vec<u8> = Vec::new();
    let flush = |pending: &mut Vec<u8>, out: &mut String| {
        if !pending.is_empty() {
            out.push_str(&String::from_utf8_lossy(pending));
            pending.clear();
        }
    };
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'%' if i + 2 < bytes.len() => {
                let hi = hex(bytes[i + 1]);
                let lo = hex(bytes[i + 2]);
                if let (Some(hi), Some(lo)) = (hi, lo) {
                    pending.push((hi << 4) | lo);
                    i += 3;
                    continue;
                }
                flush(&mut pending, &mut out);
                out.push('%');
                i += 1;
            }
            b'+' => {
                flush(&mut pending, &mut out);
                out.push(' ');
                i += 1;
            }
            b if b < 0x80 => {
                flush(&mut pending, &mut out);
                out.push(b as char);
                i += 1;
            }
            _ => {
                flush(&mut pending, &mut out);
                let ch = s[i..].chars().next().unwrap();
                out.push(ch);
                i += ch.len_utf8();
            }
        }
    }
    flush(&mut pending, &mut out);
    out
}

/// Percent-decoding that leaves a stray `%` and a `+` alone, as the app's
/// `percentDecode`: outside a query a plus is a plus, and a password may hold one.
pub fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex(bytes[i + 1]), hex(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Every byte but a letter, a digit and `-._~` escaped, as the app's
/// `percentEncode`.
pub fn percent_encode(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.' | b'_' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

fn hex(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

/// A query as the app's `parseQuery` reads it: `k=v` pairs, percent decoded,
/// the last of a repeated key wins, a pair with no `=` is not a pair.
pub fn parse_query(q: &str) -> Vec<(String, String)> {
    let mut out: Vec<(String, String)> = Vec::new();
    for part in q.split('&') {
        let (k, v) = match part.split_once('=') {
            Some((k, v)) => (url_decode(k), url_decode(v)),
            None => continue,
        };
        if let Some(entry) = out.iter_mut().find(|(key, _)| *key == k) {
            entry.1 = v;
        } else {
            out.push((k, v));
        }
    }
    out
}

pub fn query_value<'a>(q: &'a [(String, String)], key: &str) -> &'a str {
    q.iter()
        .rev()
        .find(|(k, _)| k == key)
        .map(|(_, v)| v.as_str())
        .unwrap_or("")
}

/// Whether a link flag is set: `1` or `true`, exactly as the Go parser reads.
pub fn truthy(s: &str) -> bool {
    s == "1" || s == "true"
}

/// One line of at most `limit` characters: control and whitespace runs become
/// one space, direction-changing format characters are dropped, joiners stay.
pub fn one_line(s: &str, limit: usize) -> String {
    let mut out: Vec<char> = Vec::new();
    let mut gap = false;
    for ch in s.chars() {
        let cp = ch as u32;
        if (0x202A..=0x202E).contains(&cp)
            || (0x2066..=0x2069).contains(&cp)
            || matches!(cp, 0x200E | 0x200F | 0x061C | 0xFEFF)
        {
            continue;
        }
        if ch.is_whitespace() || ch.is_control() {
            gap = !out.is_empty();
            continue;
        }
        if gap {
            out.push(' ');
            gap = false;
        }
        if out.len() < limit {
            out.push(ch);
        }
    }
    while out.last() == Some(&' ') {
        out.pop();
    }
    out.into_iter().collect()
}

/// The device headers the CLI sends: printable ASCII, at most 64 characters,
/// trimmed at the edges, empty when nothing printable remains.
pub fn ascii_header(s: &str) -> String {
    let kept: String = s
        .bytes()
        .filter(|b| (b' '..=b'~').contains(b))
        .take(64)
        .map(|b| b as char)
        .collect();
    kept.trim().to_string()
}
