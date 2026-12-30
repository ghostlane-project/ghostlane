//! olcRTC room links, as the CLI's Go `olcrtc.go` reads them:
//! `olcrtc://<provider>?<transport>[&k=v…]@<room>#<key>[%<client>][$<label>]`,
//! the options also as the apps write them, `<transport><k=v&…>`.
//!
//! `server-key`, the server's public key (64 hex digits), is written behind the
//! room key, `#<key>%server-key=<key>`, where an earlier release reads past it,
//! and is read from the options too. With it the room takes only the holder of
//! that key for the server; a line that names one badly is refused.

use std::fmt;

use serde::Serialize;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct OlcrtcLine {
    pub provider: String,
    pub transport: String,
    pub room: String,
    pub key: String,
    pub label: String,
    #[serde(rename = "vp8FPS")]
    pub vp8_fps: i32,
    #[serde(rename = "vp8Batch")]
    pub vp8_batch: i32,
    /// The server's public key; empty when the line names none.
    #[serde(rename = "serverKey", skip_serializing_if = "String::is_empty")]
    pub server_key: String,
}

/// A transport token's name and its options, in either form:
/// `name&k=v&…` or `name<k=v&…>`.
pub fn split_transport(token: &str) -> (&str, Vec<&str>) {
    if let (Some(open), Some(close)) = (token.find('<'), token.rfind('>')) {
        if close > open {
            return (&token[..open], token[open + 1..close].split('&').collect());
        }
    }
    let mut parts = token.split('&');
    let name = parts.next().unwrap_or_default();
    (name, parts.collect())
}

/// The value of a `server-key=value` option, when `part` is one.
fn server_key_option(part: &str) -> Option<&str> {
    let (name, value) = part.split_once('=')?;
    let value = value.trim();
    (name.trim().eq_ignore_ascii_case("server-key") && !value.is_empty()).then_some(value)
}

/// The server key a line names, as written: behind the room key (`after_key`
/// is the text after `#`), else among the transport's options.
pub fn server_key_of<'a>(after_key: &'a str, options: &[&'a str]) -> Option<&'a str> {
    let before_label = after_key.split('$').next().unwrap_or_default();
    before_label
        .split('%')
        .skip(1)
        .chain(options.iter().copied())
        .find_map(server_key_option)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Refusal {
    NotOlcrtc,
    Crypt1,
    Malformed(&'static str),
    UnknownCarrier(String),
    UnknownTransport(String),
}

impl Refusal {
    pub fn text(&self) -> String {
        match self {
            Refusal::NotOlcrtc => "not an olcrtc:// line".to_string(),
            Refusal::Crypt1 => {
                "olcrtc://crypt1 lists need a build secret and are not supported by this version"
                    .to_string()
            }
            Refusal::Malformed(why) => format!("olcrtc line: {why}"),
            Refusal::UnknownCarrier(c) => format!("olcrtc line: unknown carrier \"{c}\""),
            Refusal::UnknownTransport(t) => format!("olcrtc line: unknown transport \"{t}\""),
        }
    }
}

impl fmt::Display for Refusal {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.text())
    }
}

pub fn normalize_provider(s: &str) -> Option<&'static str> {
    match s.trim().to_lowercase().as_str() {
        "telemost" | "yandex" | "yandex_telemost" => Some("telemost"),
        "wbstream" | "wb-stream" | "wb_stream" | "wildberries" => Some("wbstream"),
        "jitsi" | "jitsi-meet" | "jitsi_meet" | "meet" => Some("jitsi"),
        "salutejazz" | "jazz" | "sberjazz" | "sber_jazz" => Some("salutejazz"),
        "vkcalls" | "vk" | "vkcall" | "vk_calls" | "vk-calls" => Some("vkcalls"),
        "mtslink" | "mts" | "mts-link" | "mts_link" => Some("mtslink"),
        "dion" => Some("dion"),
        "ktalk" => Some("ktalk"),
        "vkteams" | "myteam" => Some("vkteams"),
        "bitrix24" => Some("bitrix24"),
        _ => None,
    }
}

pub fn normalize_transport(s: &str) -> Option<&'static str> {
    match s.trim().to_lowercase().as_str() {
        "datachannel" | "data" | "dc" => Some("datachannel"),
        "vp8channel" | "vp8" | "video_vp8" | "video-vp8" => Some("vp8channel"),
        "seichannel" | "sei" => Some("seichannel"),
        "videochannel" | "video" => Some("videochannel"),
        _ => None,
    }
}

fn index_from(s: &str, needle: char, from: usize) -> Option<usize> {
    if from > s.len() {
        return None;
    }
    s[from..].find(needle).map(|i| from + i)
}

fn is_hex64(s: &str) -> bool {
    s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit())
}

pub fn parse_olcrtc(line: &str) -> Result<OlcrtcLine, Refusal> {
    let line = line.trim();
    let payload = line.strip_prefix("olcrtc://").ok_or(Refusal::NotOlcrtc)?;
    if payload.starts_with("crypt1/") {
        return Err(Refusal::Crypt1);
    }
    let t = payload.find('?');
    let r = t.and_then(|t| index_from(payload, '@', t + 1));
    let k = r.and_then(|r| index_from(payload, '#', r + 1));
    let (t, r, k) = match (t, r, k) {
        (Some(t), Some(r), Some(k)) if t > 0 && r > t && k > r => (t, r, k),
        _ => return Err(Refusal::Malformed("expected provider?transport@room#key")),
    };
    let mut key_end = payload.len();
    let label_at = index_from(payload, '$', k + 1);
    if let Some(i) = index_from(payload, '%', k + 1) {
        key_end = key_end.min(i);
    }
    if let Some(i) = label_at {
        key_end = key_end.min(i);
    }
    let provider = normalize_provider(&payload[..t])
        .ok_or_else(|| Refusal::UnknownCarrier(payload[..t].to_string()))?
        .to_string();
    let (name, options) = split_transport(&payload[t + 1..r]);
    let transport = normalize_transport(name)
        .ok_or_else(|| Refusal::UnknownTransport(name.to_string()))?
        .to_string();
    let mut vp8_fps = 0;
    let mut vp8_batch = 0;
    for kv in &options {
        let (name, value) = match kv.split_once('=') {
            Some((name, value)) => (name, value),
            None => continue,
        };
        let n = match value.trim().parse::<i32>() {
            Ok(n) if n > 0 => n,
            _ => continue,
        };
        match name.trim().to_lowercase().as_str() {
            "fps" | "vp8-fps" => vp8_fps = n,
            "batch" | "vp8-batch" => vp8_batch = n,
            _ => {}
        }
    }
    let room = payload[r + 1..k].trim();
    if room.is_empty() {
        return Err(Refusal::Malformed("empty room"));
    }
    let key = payload[k + 1..key_end].trim();
    if !is_hex64(key) {
        return Err(Refusal::Malformed("key must be 64 hex characters"));
    }
    let server_key = server_key_of(&payload[k + 1..], &options).unwrap_or_default();
    if !server_key.is_empty() && !is_hex64(server_key) {
        return Err(Refusal::Malformed("server-key must be 64 hex characters"));
    }
    let mut label = label_at
        .map(|i| payload[i + 1..].trim().to_string())
        .unwrap_or_default();
    if label.is_empty() {
        label = room.to_string();
    }
    Ok(OlcrtcLine {
        provider,
        transport,
        room: room.to_string(),
        key: key.to_string(),
        label,
        vp8_fps,
        vp8_batch,
        server_key: server_key.to_string(),
    })
}

#[cfg(test)]
mod server_key_tests {
    use super::*;

    const KEY: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn a_server_key_is_read_from_behind_the_room_key_and_from_either_options_form() {
        let pin = "a1".repeat(32);
        for line in [
            format!("olcrtc://jitsi?datachannel@room#{KEY}%server-key={pin}$DE"),
            format!("olcrtc://jitsi?datachannel@room#{KEY}%client%SERVER-KEY={pin}"),
            format!("olcrtc://jitsi?datachannel&server-key={pin}@room#{KEY}$DE"),
            format!("olcrtc://jitsi?datachannel<server-key={pin}>@room#{KEY}$DE"),
        ] {
            let parsed = parse_olcrtc(&line).expect("a line with a server key");
            assert_eq!(parsed.server_key, pin, "{line}");
            assert_eq!(parsed.key, KEY);
            assert_eq!(parsed.transport, "datachannel");
        }
        let plain = format!("olcrtc://jitsi?datachannel@room#{KEY}$100%server-key={pin}");
        assert_eq!(parse_olcrtc(&plain).expect("a line").server_key, "");
    }

    #[test]
    fn a_server_key_that_is_none_refuses_the_line() {
        let line = format!("olcrtc://jitsi?datachannel@room#{KEY}%server-key=abc$DE");
        assert_eq!(
            parse_olcrtc(&line).unwrap_err(),
            Refusal::Malformed("server-key must be 64 hex characters")
        );
    }

    #[test]
    fn the_apps_form_of_the_options_is_read() {
        let line = format!("olcrtc://mtslink?vp8channel<vp8-fps=30&vp8-batch=8>@room#{KEY}");
        let parsed = parse_olcrtc(&line).expect("a line as an app shares it");
        assert_eq!((parsed.vp8_fps, parsed.vp8_batch), (30, 8));
    }
}

#[cfg(test)]
mod dion_tests {
    use super::*;

    const KEY: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn dion_is_a_carrier_and_an_unknown_name_is_not() {
        assert_eq!(normalize_provider("dion"), Some("dion"));
        assert_eq!(normalize_provider(" DION "), Some("dion"));
        assert_eq!(normalize_provider("zoom"), None);
    }

    #[test]
    fn a_dion_room_is_kept_as_written_slug_or_link() {
        for room in [
            "abc-def-ghi",
            "https://dion.vc/event/abc-def-ghi",
            "dion://abc-def-ghi",
        ] {
            let line = format!("olcrtc://dion?vp8channel@{room}#{KEY}$DE · olcRTC · DION");
            let parsed = parse_olcrtc(&line).expect("a DION line");
            assert_eq!(parsed.provider, "dion");
            assert_eq!(parsed.transport, "vp8channel");
            assert_eq!(parsed.room, room);
            assert_eq!(parsed.label, "DE · olcRTC · DION");
        }
    }
}

#[cfg(test)]
mod ktalk_tests {
    use super::*;

    const KEY: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn ktalk_is_a_carrier_and_a_near_name_is_not() {
        assert_eq!(normalize_provider("ktalk"), Some("ktalk"));
        assert_eq!(normalize_provider(" KTALK "), Some("ktalk"));
        assert_eq!(normalize_provider("kontur"), None);
    }

    #[test]
    fn a_ktalk_room_is_kept_as_written_with_or_without_the_scheme() {
        for room in [
            "acme.ktalk.ru/abcdefghijkl",
            "https://acme.ktalk.ru/abcdefghijkl",
        ] {
            let line = format!("olcrtc://ktalk?datachannel@{room}#{KEY}$DE · olcRTC · Talk");
            let parsed = parse_olcrtc(&line).expect("a Kontur Talk line");
            assert_eq!(parsed.provider, "ktalk");
            assert_eq!(parsed.transport, "datachannel");
            assert_eq!(parsed.room, room);
            assert_eq!(parsed.label, "DE · olcRTC · Talk");
        }
    }
}

#[cfg(test)]
mod vkteams_tests {
    use super::*;

    const KEY: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn vkteams_is_a_carrier_and_myteam_is_its_other_name() {
        assert_eq!(normalize_provider("vkteams"), Some("vkteams"));
        assert_eq!(normalize_provider(" MyTeam "), Some("vkteams"));
        assert_eq!(normalize_provider("vkt"), None);
    }

    #[test]
    fn a_vkteams_room_is_kept_as_written() {
        for room in [
            "https://calls.myteam.mail.ru/join/abcdefghijkl",
            "abcdefghijkl",
        ] {
            let line = format!("olcrtc://vkteams?vp8channel@{room}#{KEY}$DE · olcRTC · Teams");
            let parsed = parse_olcrtc(&line).expect("a VK Teams line");
            assert_eq!(parsed.provider, "vkteams");
            assert_eq!(parsed.transport, "vp8channel");
            assert_eq!(parsed.room, room);
            assert_eq!(parsed.label, "DE · olcRTC · Teams");
        }
    }
}

#[cfg(test)]
mod bitrix24_tests {
    use super::*;

    const KEY: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn bitrix24_is_a_carrier_and_a_near_name_is_not() {
        assert_eq!(normalize_provider("bitrix24"), Some("bitrix24"));
        assert_eq!(normalize_provider(" Bitrix24 "), Some("bitrix24"));
        assert_eq!(normalize_provider("bitrix"), None);
    }

    #[test]
    fn a_bitrix24_room_is_kept_as_written_id_or_link() {
        for room in [
            "acme.bitrix24.ru/abcd1234",
            "https://acme.bitrix24.ru/video/abcd1234",
        ] {
            let line = format!("olcrtc://bitrix24?datachannel@{room}#{KEY}$DE · olcRTC · Bitrix24");
            let parsed = parse_olcrtc(&line).expect("a Bitrix24 line");
            assert_eq!(parsed.provider, "bitrix24");
            assert_eq!(parsed.transport, "datachannel");
            assert_eq!(parsed.room, room);
            assert_eq!(parsed.label, "DE · olcRTC · Bitrix24");
        }
    }
}
