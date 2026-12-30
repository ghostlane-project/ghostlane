//! What a list says of itself in its own lines, for a seller whose server
//! cannot set headers: `#name: value`, and a bare routing link.

/// The names a list may write in its lines. `sub-info-` and `fragmentation-`
/// stand for every name that begins so. A device's refusal is not among them:
/// it is read from headers only.
const NAMES: [&str; 15] = [
    "profile-title",
    "profile-update-interval",
    "subscription-userinfo",
    "support-url",
    "profile-web-page-url",
    "announce",
    "sub-expire",
    "sub-expire-button-link",
    "notification-subs-expire",
    "hide-settings",
    "routing",
    "routing-enable",
    "new-url",
    "new-domain",
    "fallback-url",
];
const FAMILIES: [&str; 2] = ["sub-info-", "fragmentation-"];

/// The most of these lines that are read, and the most bytes of them: a
/// stranger's text. A comment nobody reads is not counted.
const LINES_MAX: usize = 200;
const LINES_MAX_BYTES: usize = 64 * 1024;

/// The schemes of a server's line, as the app's `LinkParser` and its rooms.
const SERVERS: [&str; 9] = [
    "vless://",
    "hysteria2://",
    "hy2://",
    "trojan://",
    "ss://",
    "vmess://",
    "socks://",
    "socks5://",
    "olcrtc://",
];

/// The name and the value of one line that says something of the list.
fn word(line: &str) -> Option<(String, &str)> {
    let line = line.trim();
    if is_routing_line(line) {
        return Some(("routing".to_string(), line));
    }
    let (name, value) = line.strip_prefix('#')?.split_once(':')?;
    let name = name.trim().to_ascii_lowercase();
    let known =
        NAMES.contains(&name.as_str()) || FAMILIES.iter().any(|family| name.starts_with(family));
    known.then(|| (name, value.trim()))
}

fn is_routing_line(line: &str) -> bool {
    ["happ://routing/", "incy://routing/"].iter().any(|start| {
        line.get(..start.len())
            .is_some_and(|head| head.eq_ignore_ascii_case(start))
    })
}

/// What `text`, a list as it is read, says of itself: the names in lower case,
/// the first line of a name. Only a list of links has such lines: in a config
/// of another client a `#` is that client's comment.
pub fn list_words(text: &str) -> Vec<(String, String)> {
    let mut said: Vec<(String, String)> = Vec::new();
    if !text
        .lines()
        .any(|line| SERVERS.iter().any(|s| line.trim().starts_with(s)))
    {
        return said;
    }
    let mut bytes = 0;
    let known = text
        .lines()
        .filter_map(|line| Some((line.trim().len(), word(line)?)));
    for (size, (name, value)) in known.take(LINES_MAX) {
        bytes += size;
        if bytes > LINES_MAX_BYTES {
            break;
        }
        if said.iter().all(|(n, _)| *n != name) {
            said.push((name, value.to_string()));
        }
    }
    said
}

/// `headers` with what the list's own lines say beside them. A header wins
/// over a line of its name.
pub fn said_with(headers: &[(&str, &str)], text: &str) -> Vec<(String, String)> {
    let mut said: Vec<(String, String)> = headers
        .iter()
        .map(|(name, value)| (name.to_string(), value.to_string()))
        .collect();
    said.extend(
        list_words(text)
            .into_iter()
            .filter(|(name, _)| !headers.iter().any(|(n, _)| n.eq_ignore_ascii_case(name))),
    );
    said
}

/// Whether a line of a list speaks of the list and is no server.
pub fn says_of_the_list(line: &str) -> bool {
    word(line).is_some()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pairs(text: &str) -> Vec<(String, String)> {
        list_words(&format!("{text}\ntrojan://a@b:1#x"))
    }

    #[test]
    fn a_known_name_is_read_and_the_first_one_wins() {
        let text = "#profile-title: Acme\r\n  #Profile-Update-Interval : 6\nvless://a@b:1#x\n\
                    #profile-title: Other\n#sub-info-text: base64:UmVuZXc=\n#announce:\n";
        let want = [
            ("profile-title", "Acme"),
            ("profile-update-interval", "6"),
            ("sub-info-text", "base64:UmVuZXc="),
            ("announce", ""),
        ]
        .map(|(n, v)| (n.to_string(), v.to_string()));
        assert_eq!(pairs(text), want);
    }

    #[test]
    fn a_name_nobody_knows_and_a_device_refusal_are_comments() {
        let text = "# note: x\n## profile-title: no\n#x-hwid-blocked: true\n#sub-closed: 1\n\
                    #profile-title\nprofile-title: no";
        assert!(pairs(text).is_empty(), "{:?}", pairs(text));
        let long = format!("#profile-title: {}", "a".repeat(100_000));
        assert!(pairs(&long).is_empty());
        // the same line in a config of another client is that client's comment
        assert!(list_words("#profile-title: Acme\nproxies: []").is_empty());
    }

    #[test]
    fn a_routing_line_is_the_routing_header_and_no_server() {
        for line in ["happ://routing/onadd/eyJ9", "INCY://routing/off"] {
            assert!(says_of_the_list(line), "{line}");
            assert_eq!(pairs(line), [("routing".to_string(), line.to_string())]);
        }
        assert!(says_of_the_list("#profile-title: Acme"));
        assert!(!says_of_the_list("happ://add/https://x"));
        assert!(!says_of_the_list("#a note"));
    }
}
