//! A list's address as a seller writes it, with a spare one behind `#`:
//! `https://sub.example/abc#Name?fallback-url=<percent-encoded address>`.

use crate::text::percent_decode;

/// A spare address longer than this is none.
const SPARE_MAX: usize = 2048;

/// The address a list is asked at, and its spare one, empty for none. What
/// stands behind `#` is never sent and is no part of the address: it is a name
/// with `?key=value` parameters, of which only `fallback-url` is read.
pub fn split_list_address(address: &str) -> (String, String) {
    let Some((main, fragment)) = address.split_once('#') else {
        return (address.to_string(), String::new());
    };
    let spare = fragment
        .split_once('?')
        .and_then(|(_, query)| {
            query
                .split('&')
                .filter_map(|pair| pair.split_once('='))
                .find(|(key, _)| key.eq_ignore_ascii_case("fallback-url"))
        })
        .map(|(_, value)| percent_decode(value))
        .filter(|spare| is_https_address(spare))
        .unwrap_or_default();
    (main.to_string(), spare)
}

/// An https address with a host, of a length and of characters an address has.
fn is_https_address(address: &str) -> bool {
    let rest = address
        .get(..8)
        .filter(|head| head.eq_ignore_ascii_case("https://"))
        .map(|_| &address[8..]);
    let host = rest.and_then(|rest| rest.split(['/', '?', '#']).next());
    host.is_some_and(|host| !host.is_empty())
        && address.len() <= SPARE_MAX
        && !address.chars().any(|c| c.is_whitespace() || c.is_control())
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
    fn the_spare_is_read_from_behind_the_hash_and_the_hash_is_cut_off() {
        let main = "https://sub.example/abc?c=1";
        is(main, main, "");
        is(&format!("{main}#Acme"), main, "");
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
    }

    #[test]
    fn a_spare_that_is_not_https_is_not_one() {
        for spare in [
            "http%3A%2F%2Fspare.example",
            "spare.example",
            "https%3A%2F%2F",
            "https%3A%2F%2Fspare.example%2Fa%20b",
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
