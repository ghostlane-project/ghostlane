//! What a seller writes behind the `#` of a list's address: the address to ask
//! when the list's own one does not answer.

use crate::list::https_link;
use crate::text::percent_decode;

/// The words behind `#` that are a client's own business. All but the first
/// are not read.
const WORDS: [&str; 4] = ["fallback-url", "insecure", "host", "resolve-address"];

/// The address to ask and keep, and the spare one, empty when there is none.
///
/// `https://sub.example/abc#Name?fallback-url=<percent-encoded address>`. That
/// part is never sent and never kept. A `#` that holds none of these words is
/// a name, and the address stays as it was written.
pub fn split_list_address(address: &str) -> (String, String) {
    let as_written = || (address.to_string(), String::new());
    let web = ["http://", "https://"].iter().any(|scheme| {
        address
            .get(..scheme.len())
            .is_some_and(|head| head.eq_ignore_ascii_case(scheme))
    });
    let Some((main, fragment)) = address.split_once('#') else {
        return as_written();
    };
    if !web || address.contains('\n') {
        return as_written();
    }
    let query = fragment.split_once('?').map_or("", |(_, query)| query);
    let words: Vec<(String, &str)> = query
        .split('&')
        .map(|pair| pair.split_once('=').unwrap_or((pair, "")))
        .map(|(key, value)| (key.to_ascii_lowercase(), value))
        .filter(|(key, _)| WORDS.contains(&key.as_str()))
        .collect();
    if words.is_empty() {
        return as_written();
    }
    let spare = words
        .iter()
        .find(|(key, _)| key == WORDS[0])
        .map(|(_, value)| percent_decode(value))
        .map(|spare| https_link(spare.split('#').next().unwrap_or("")))
        .filter(|spare| spare != main)
        .unwrap_or_default();
    (main.to_string(), spare)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn is(address: &str, main: &str, spare: &str) {
        assert_eq!(
            split_list_address(address),
            (main.to_string(), spare.to_string()),
            "{address}"
        );
    }

    #[test]
    fn a_name_behind_the_hash_stays_and_the_words_are_cut_off() {
        let main = "https://sub.example/abc?c=1";
        is(main, main, "");
        is(&format!("{main}#Acme"), &format!("{main}#Acme"), "");
        is(&format!("{main}#Acme?a=1"), &format!("{main}#Acme?a=1"), "");
        is(
            &format!("{main}#Acme?fallback-url=https%3A%2F%2Fspare.example%2Fa%3Fx%3D1%26y%3D2"),
            main,
            "https://spare.example/a?x=1&y=2",
        );
        is(
            &format!("{main}#?insecure=1&FALLBACK-URL=https://spare.example/a&host=h"),
            main,
            "https://spare.example/a",
        );
        // only an address of a list has such words
        let room = "olcrtc://jitsi?datachannel@room#key?fallback-url=https://spare.example/a";
        is(room, room, "");
    }

    #[test]
    fn a_spare_that_is_not_https_is_not_one() {
        for spare in [
            "http%3A%2F%2Fspare.example",
            "spare.example",
            "https%3A%2F%2F",
            "https%3A%2F%2Fme%3Apw%40spare.example%2Fa",
            "https%3A%2F%2Fspare.example%2Fa%20b",
            "https%3A%2F%2Fsub.example%2Fa",
            "",
        ] {
            is(
                &format!("https://sub.example/a#n?fallback-url={spare}"),
                "https://sub.example/a",
                "",
            );
        }
        let long = "a".repeat(5000);
        is(
            &format!("https://sub.example/a#?fallback-url=https://s.example/{long}"),
            "https://sub.example/a",
            "",
        );
    }
}
