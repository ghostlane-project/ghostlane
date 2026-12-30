//! The words under a server's name, as other clients' lists write them:
//! `#Name?serverDescription=<base64 or plain>`.

use base64::engine::general_purpose::{STANDARD, STANDARD_NO_PAD, URL_SAFE_NO_PAD};
use base64::Engine;

use crate::text::one_line;

/// The longest caption, in characters.
pub const CAPTION_MAX: usize = 60;

/// What stands behind a `?` for it to end the name, in any case.
const KEY: &str = "serverDescription=";

/// A stranger's text: no more characters of it are read than a caption could
/// ever need, the app's bound.
const READ_MAX: usize = 4096;

/// From this length on a plain word does not decode to text by chance.
const SURE_BASE64: usize = 8;

/// The name and the caption in what a line says after `#`, already percent
/// decoded. The caption is empty when the line has none. A `?` that no known
/// parameter follows is part of the name, as in "Why?".
pub fn split_caption(label: &str) -> (String, String) {
    let found = label.match_indices('?').find(|(at, _)| {
        label[at + 1..]
            .get(..KEY.len())
            .is_some_and(|key| key.eq_ignore_ascii_case(KEY))
    });
    let Some((at, _)) = found else {
        return (label.to_string(), String::new());
    };
    let value = value_of(&label[at + 1 + KEY.len()..]);
    let name = label[..at].trim_end().to_string();
    (name, one_line(&decoded(value), CAPTION_MAX))
}

/// The value without the parameters behind it. A `&` of a plain sentence
/// stays: only one with a `key=` after it starts the next parameter.
fn value_of(text: &str) -> &str {
    let next = text.match_indices('&').find(|(at, _)| {
        text[at + 1..].split_once('=').is_some_and(|(key, _)| {
            !key.is_empty()
                && key
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
        })
    });
    let value = next.map_or(text, |(at, _)| &text[..at]);
    let end = value.char_indices().nth(READ_MAX).map(|(at, _)| at);
    &value[..end.unwrap_or(value.len())]
}

/// `caption` as a link carries it behind the server's name: the base64 of its
/// UTF-8. One so short that it would be read as the word it is written with
/// ("5G+", which is `NUcr`) is marked for what it is.
pub(crate) fn written_caption(caption: &str) -> String {
    let encoded = STANDARD.encode(caption);
    let mark = if decoded(&encoded) == caption {
        ""
    } else {
        "base64:"
    };
    format!("?{KEY}{mark}{encoded}")
}

/// The words of a value written in base64 or plain, and none for one that says
/// it is base64 and is not. It is base64 when it decodes to text. A short word
/// may do so by chance ("LTE" to "-1", "WiFi" to "Z!b"), so what a short value
/// decodes to has to be letters and digits.
fn decoded(value: &str) -> String {
    let value = value.trim();
    let marked = value
        .get(..7)
        .is_some_and(|mark| mark.eq_ignore_ascii_case("base64:"));
    let written = if marked { &value[7..] } else { value };
    // the link's own decoding turns a `+` of base64 into a space
    let encoded = written.trim().replace(' ', "+");
    let sure = marked || encoded.len() >= SURE_BASE64 || encoded.ends_with('=');
    let encoded = encoded.trim_end_matches('=');
    [STANDARD_NO_PAD, URL_SAFE_NO_PAD]
        .iter()
        .filter_map(|alphabet| alphabet.decode(encoded).ok())
        .filter_map(|bytes| String::from_utf8(bytes).ok())
        .find(|text| {
            text.chars()
                .all(|c| !c.is_control() || c.is_whitespace() || c == '\u{7}')
        })
        .filter(|text| sure || !encoded.is_empty() && !is_word(encoded) && is_words(text))
        .unwrap_or_else(|| {
            if marked {
                String::new()
            } else {
                value.to_string()
            }
        })
}

/// How words are written and base64 is not: small letters, behind a capital or
/// none.
fn is_word(encoded: &str) -> bool {
    let rest = encoded
        .strip_prefix(|c: char| c.is_ascii_uppercase())
        .unwrap_or(encoded);
    !rest.is_empty() && rest.bytes().all(|b| b.is_ascii_lowercase())
}

fn is_words(text: &str) -> bool {
    text.chars()
        .all(|c| c.is_ascii_alphanumeric() || c == ' ' || !c.is_ascii())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn split(label: &str) -> (String, String) {
        split_caption(label)
    }

    fn is(label: &str, name: &str, caption: &str) {
        assert_eq!(
            split(label),
            (name.to_string(), caption.to_string()),
            "{label:?}"
        );
    }

    #[test]
    fn a_caption_stands_behind_the_name_plain_or_in_base64() {
        is(
            "DE one?serverDescription=Fast and cheap",
            "DE one",
            "Fast and cheap",
        );
        is(
            "DE?serverDescription=RmFzdCBhbmQgY2hlYXA=",
            "DE",
            "Fast and cheap",
        );
        is(
            "DE?serverDescription=RmFzdCBhbmQgY2hlYXA",
            "DE",
            "Fast and cheap",
        );
        is("DE?serverDescription=base64:RmFzdA==", "DE", "Fast");
        // a `+` of base64 comes through the link's own decoding as a space
        is(
            "DE?serverDescription=PyA 0L/RgNC4",
            "DE",
            "? >\u{43f}\u{440}\u{438}",
        );
        is("DE ?SERVERDESCRIPTION=Fast", "DE", "Fast");
        // a plain word that is also base64 of bytes that are no text stays
        is("DE?serverDescription=Game", "DE", "Game");
        is("DE?serverDescription=Work", "DE", "Work");
    }

    #[test]
    fn what_follows_the_caption_is_dropped_with_it() {
        is("DE?serverDescription=Fast&sni=x", "DE", "Fast");
        is("DE?serverDescription=Games & video", "DE", "Games & video");
        is("DE?serverDescription=", "DE", "");
    }

    #[test]
    fn a_question_mark_of_the_name_stays() {
        is("Why DE?", "Why DE?", "");
        is("DE?x=1", "DE?x=1", "");
        is("DE? serverDescription", "DE? serverDescription", "");
        is("Why?serverDescription=ok", "Why", "ok");
        is("Why??serverDescription=ok", "Why?", "ok");
        is("", "", "");
    }

    #[test]
    fn a_caption_is_one_line_of_at_most_sixty_characters() {
        is("DE?serverDescription=a\u{202e}b\n\tc", "DE", "ab c");
        let long = "\u{44f}".repeat(500);
        let (_, caption) = split(&format!("DE?serverDescription={long}"));
        assert_eq!(caption.chars().count(), 60);
    }
}
