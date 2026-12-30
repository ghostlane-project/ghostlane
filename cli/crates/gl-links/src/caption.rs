//! The words under a server's name, as other clients' lists write them:
//! `#Name?serverDescription=<base64 or plain>`.

use base64::engine::general_purpose::{STANDARD_NO_PAD, URL_SAFE_NO_PAD};
use base64::Engine;

use crate::text::one_line;

/// The longest caption, in characters.
pub const CAPTION_MAX: usize = 60;

/// What stands behind a `?` for it to end the name, in any case.
const KEY: &str = "serverDescription=";

/// No caption worth showing is written longer: a stranger's text is not all
/// decoded to keep sixty characters of it.
const WRITTEN_MAX: usize = 1024;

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
    let mut end = value.len().min(WRITTEN_MAX);
    while !value.is_char_boundary(end) {
        end -= 1;
    }
    &value[..end]
}

/// The words of a value written in base64 or plain. It is base64 when it reads
/// as text: a plain word that happens to decode gives bytes that are none.
fn decoded(value: &str) -> String {
    let value = value.trim();
    let marked = value
        .get(..7)
        .is_some_and(|mark| mark.eq_ignore_ascii_case("base64:"));
    let written = if marked { &value[7..] } else { value };
    // the link's own decoding turns a `+` of base64 into a space
    let encoded = written.trim().replace(' ', "+");
    let encoded = encoded.trim_end_matches('=');
    [STANDARD_NO_PAD, URL_SAFE_NO_PAD]
        .iter()
        .filter_map(|alphabet| alphabet.decode(encoded).ok())
        .filter_map(|bytes| String::from_utf8(bytes).ok())
        .find(|text| {
            text.chars()
                .all(|c| !c.is_control() || c.is_whitespace() || c == '\u{7}')
        })
        .unwrap_or_else(|| value.to_string())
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
