//! One-tap import links: `ghostlane://add?url=…` and `ghostlane://add/<raw
//! list URL>`, as the CLI's Go `import.go` reads them, and the buttons pages
//! write for other apps around the same address.

use base64::Engine;

use crate::address::split_list_address;
use crate::text::{parse_query, percent_decode, percent_encode};

pub fn import_payload(s: &str) -> String {
    let s = s.trim();
    let lower = s.to_lowercase();
    let rest = match lower.strip_prefix("ghostlane://") {
        Some(_) => &s["ghostlane://".len()..],
        None => return list_address_of(s).unwrap_or_else(|| s.to_string()),
    };
    let lower_rest = lower.strip_prefix("ghostlane://").unwrap_or("");
    for host in ["add", "import"] {
        if lower_rest.starts_with(&format!("{host}?")) {
            let q = parse_query(&rest[host.len() + 1..]);
            let v = q
                .iter()
                .rev()
                .find(|(k, _)| k == "url")
                .map(|(_, v)| v.as_str())
                .unwrap_or("");
            return if v.is_empty() {
                s.to_string()
            } else {
                v.to_string()
            };
        }
        if lower_rest.starts_with(&format!("{host}/")) {
            return added_address(&rest[host.len() + 1..]);
        }
    }
    s.to_string()
}

/// What `add/` holds: the address as pages write it, whose escapes are the
/// list's own, or percent-encoded whole.
pub fn added_address(rest: &str) -> String {
    if rest.contains("://") {
        rest.to_string()
    } else {
        percent_decode(rest)
    }
}

/// The list's address in a link written for another app, the app's
/// `ImportLink.listAddressOf`: `happ://add/<address>`,
/// `clash://install-config?url=<address>`, Shadowrocket's
/// `sub://<base64 of the address>` and their kin. What the link asks for is
/// read, not whose it is. None when it holds no http or https address, as a
/// hidden link, a routing profile or a server does not; the address comes
/// without its fragment, a name the other app reads, but for a spare address.
pub fn list_address_of(text: &str) -> Option<String> {
    let link = text.trim();
    let (scheme, rest) = link.split_once("://")?;
    let scheme = scheme.to_ascii_lowercase();
    let named = !scheme.is_empty()
        && scheme.bytes().all(|b| {
            b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'+' | b'-' | b'.')
        });
    if !named || scheme == "http" || scheme == "https" || link.contains(['\n', '\r']) {
        return None;
    }
    if scheme == "sub" {
        return encoded_address(rest);
    }
    let end = rest.find(['/', '?', '#']).unwrap_or(rest.len());
    let action = rest[..end].to_ascii_lowercase();
    let after = &rest[end..];
    let in_path = matches!(action.as_str(), "add" | "import");
    let in_query = matches!(
        action.as_str(),
        "install-config" | "install-sub" | "import-remote-profile"
    );
    if let Some(query) = after.strip_prefix('/').unwrap_or(after).strip_prefix('?') {
        if in_path || in_query {
            return http_address(&url_parameter(query)?);
        }
    }
    if !in_path {
        return None;
    }
    let value = after.strip_prefix('/')?;
    let address = if value.contains("://") {
        value.to_string()
    } else {
        percent_decode(value)
    };
    match address.get(..6) {
        Some(sub) if sub.eq_ignore_ascii_case("sub://") => encoded_address(&address[6..]),
        _ => http_address(&address),
    }
}

/// The `url` of a query. Pages write it encoded, and as often raw: a raw
/// address keeps its own parameters, up to the name the page adds behind them.
fn url_parameter(query: &str) -> Option<String> {
    let mut start = 0;
    let found = query.split('&').find(|pair| {
        let hit = pair
            .get(..4)
            .is_some_and(|key| key.eq_ignore_ascii_case("url="));
        if !hit {
            start += pair.len() + 1;
        }
        hit
    });
    found?;
    let value = &query[start + 4..];
    let first = value.split('&').next().unwrap_or("");
    if !first.contains("://") {
        return Some(percent_decode(first.split('#').next().unwrap_or("")));
    }
    if first.contains('?') {
        return Some(value.split("&name=").next().unwrap_or("").to_string());
    }
    Some(first.to_string())
}

fn encoded_address(value: &str) -> Option<String> {
    let end = value.find(['?', '#']).unwrap_or(value.len());
    let body = value[..end]
        .trim_end_matches('=')
        .replace('-', "+")
        .replace('_', "/");
    let bytes = base64::engine::general_purpose::STANDARD_NO_PAD
        .decode(body)
        .ok()?;
    http_address(&String::from_utf8(bytes).ok()?)
}

/// An http or https address with a host, without its fragment, but for the
/// spare address a list writes there (`split_list_address`).
fn http_address(value: &str) -> Option<String> {
    let address = value.trim().split('#').next().unwrap_or("");
    let rest = ["https://", "http://"].iter().find_map(|scheme| {
        address
            .get(..scheme.len())
            .filter(|head| head.eq_ignore_ascii_case(scheme))
            .map(|_| &address[scheme.len()..])
    })?;
    let authority = rest.split(['/', '?']).next().unwrap_or("");
    let host = authority.rsplit('@').next().unwrap_or("");
    if host.is_empty() || address.contains(char::is_whitespace) {
        return None;
    }
    let (_, spare) = split_list_address(value.trim());
    if spare.is_empty() {
        return Some(address.to_string());
    }
    Some(format!(
        "{address}#?fallback-url={}",
        percent_encode(&spare)
    ))
}

/// The country a label names, as the CLI's Go `country.go` reads it: a leading
/// flag is stripped first, then one uppercase two-letter token.
pub fn country_of(label: &str) -> String {
    let mut s = label.trim();
    while let Some(ch) = s.chars().next() {
        if ('\u{1F1E6}'..='\u{1F1FF}').contains(&ch) {
            s = s[ch.len_utf8()..].trim();
        } else {
            break;
        }
    }
    let first = s
        .split(' ')
        .next()
        .unwrap_or("")
        .split('|')
        .next()
        .unwrap_or("")
        .trim();
    if first.len() == 2 && first.bytes().all(|b| b.is_ascii_uppercase()) {
        first.to_string()
    } else {
        String::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_add_link_may_hold_its_address_percent_encoded() {
        let list = "https://sub.example/s/a?c=1";
        for link in [
            "ghostlane://add/https%3A%2F%2Fsub.example%2Fs%2Fa%3Fc%3D1",
            "ghostlane://add/https://sub.example/s/a?c=1",
        ] {
            assert_eq!(import_payload(link), list, "{link}");
        }
        // an escape of a raw address is the list's own
        let raw = "ghostlane://add/https://sub.example/s/a%20b";
        assert_eq!(import_payload(raw), "https://sub.example/s/a%20b");
    }
}
