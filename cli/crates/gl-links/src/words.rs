//! What a list says of itself in its own lines, for a seller whose server
//! cannot set headers: `#name: value`, and a bare routing link.

use std::collections::HashSet;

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

/// No header of a list is longer; a longer line says nothing.
const VALUE_MAX: usize = 32 * 1024;
/// The families' names have no end: no list means more words than these.
const WORDS_MAX: usize = 64;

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

/// The headers these words stand for, as `(name, value)`, the first line of a
/// name winning. The list's own headers go before them.
pub fn list_words(text: &str) -> Vec<(String, String)> {
    let mut seen = HashSet::new();
    text.lines()
        .filter_map(word)
        .filter(|(_, value)| value.len() <= VALUE_MAX)
        .filter(|(name, _)| seen.insert(name.clone()))
        .take(WORDS_MAX)
        .map(|(name, value)| (name, value.to_string()))
        .collect()
}

/// Whether a line of a list speaks of the list and is no server.
pub fn says_of_the_list(line: &str) -> bool {
    word(line).is_some()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pairs(text: &str) -> Vec<(String, String)> {
        list_words(text)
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
