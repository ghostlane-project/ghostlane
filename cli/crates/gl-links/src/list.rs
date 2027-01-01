//! Subscription lists: body decoding, entries, country groups, selection and
//! the headers a list host sends, as the CLI's Go `list.go` and `fetch.go`
//! read them.

use std::collections::HashMap;

use crate::caption::split_caption;
use crate::configs;
use crate::crypt1;
use crate::import::country_of;
use crate::native::{self, NativeLine};
use crate::olcrtc;
use crate::share;
use crate::text::{ascii_header, one_line, url_decode, BYTE_ORDER_MARK};
use crate::wgconf;
use crate::words::says_of_the_list;

#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    Unsupported,
    Olcrtc,
    Vless,
    Hysteria2,
    Tuic,
    AnyTls,
    /// AmneziaWG with it, as the app's one kind.
    WireGuard,
    Masque,
}

impl Kind {
    pub fn name(self) -> &'static str {
        match self {
            Kind::Unsupported => "unsupported",
            Kind::Olcrtc => "olcrtc",
            Kind::Vless => "vless",
            Kind::Hysteria2 => "hysteria2",
            Kind::Tuic => "tuic",
            Kind::AnyTls => "anytls",
            Kind::WireGuard => "wireguard",
            Kind::Masque => "masque",
        }
    }

    /// The kind of a line of these schemes that is not read.
    fn of_scheme(raw: &str) -> Kind {
        match raw.split("://").next().unwrap_or("") {
            "tuic" => Kind::Tuic,
            "anytls" => Kind::AnyTls,
            "masque" => Kind::Masque,
            _ => Kind::WireGuard,
        }
    }

    fn of(line: &NativeLine) -> Kind {
        match line {
            NativeLine::Tuic(_) => Kind::Tuic,
            NativeLine::AnyTls(_) => Kind::AnyTls,
            NativeLine::WireGuard(_) => Kind::WireGuard,
            NativeLine::Masque(_) => Kind::Masque,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    pub id: String,
    pub label: String,
    pub country: String,
    pub kind: Kind,
    pub raw: String,
    pub problem: String,
}

impl Entry {
    pub fn connectable(&self) -> bool {
        self.problem.is_empty() && self.kind != Kind::Unsupported
    }
}

/// A decryptor for crypt1 blobs, borrowed for one decode.
pub type Decryptor<'a> = &'a dyn Fn(&str) -> Option<Vec<u8>>;

/// A base64 body is decoded only when the decode names a scheme; base64-shaped
/// plaintext stays plaintext. A crypt1 blob is offered to the decryptor only
/// when the body has no scheme in it (its MAC, so a base64 list never passes).
/// A body that is whole configs of another client gives its servers as links.
pub fn decode_body(body: &[u8]) -> Vec<String> {
    decode_body_with(body, None)
}

pub fn decode_body_with(body: &[u8], decrypt: Option<Decryptor<'_>>) -> Vec<String> {
    let text = unmarked(&String::from_utf8_lossy(body));
    let compact: String = text
        .chars()
        .filter(|c| !matches!(c, '\n' | '\r' | ' ' | '\t'))
        .collect();
    let mut text = text;
    if !text.contains("://") {
        let mut decrypted = false;
        if let Some(dec) = decrypt {
            if let Some(plain) = dec(&compact) {
                text = String::from_utf8_lossy(&plain).into_owned();
                decrypted = true;
            }
        }
        if !decrypted {
            if let Some(decoded) = try_base64(&compact) {
                if decoded.contains("://") {
                    text = decoded;
                }
            }
        }
    }
    let text = unmarked(&text);
    if let Some(links) = configs::links_of(&text) {
        return wgconf::expand_vpn(links);
    }
    let lines = text
        .replace("\r\n", "\n")
        .split('\n')
        .map(str::trim)
        // a `#` line is a comment, or says something of the list
        .filter(|line| !line.is_empty() && !line.starts_with('#') && !says_of_the_list(line))
        .map(str::to_string)
        .collect();
    wgconf::expand_vpn(lines)
}

/// `text` without the mark some editors put before one.
fn unmarked(text: &str) -> String {
    text.strip_prefix(BYTE_ORDER_MARK)
        .unwrap_or(text)
        .to_string()
}

fn try_base64(s: &str) -> Option<String> {
    use base64::Engine;
    if s.is_empty() {
        return None;
    }
    for enc in [
        base64::engine::general_purpose::STANDARD,
        base64::engine::general_purpose::STANDARD_NO_PAD,
        base64::engine::general_purpose::URL_SAFE,
        base64::engine::general_purpose::URL_SAFE_NO_PAD,
    ] {
        if let Ok(b) = enc.decode(s) {
            if let Ok(decoded) = String::from_utf8(b) {
                return Some(decoded);
            }
        }
    }
    None
}

/// A decryptor for crypt1 blobs, built from a master key, for `decode_body_with`.
pub fn crypt1_decryptor(master: [u8; 32]) -> impl Fn(&str) -> Option<Vec<u8>> {
    move |blob| crypt1::decrypt(&master, blob)
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct UserInfo {
    pub upload: i64,
    pub download: i64,
    pub total: i64,
    pub expire: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Headers {
    pub title: String,
    pub update_interval_hours: i32,
    pub user_info: Option<UserInfo>,
    pub support_url: String,
    pub web_page_url: String,
    pub announce: String,
    pub refusal: String,
}

/// A list's headers, from the map the HTTP client read (lowercase names).
pub fn parse_headers(h: &[(&str, &str)]) -> Headers {
    let get = |key: &str| {
        h.iter()
            .find(|(k, _)| k.eq_ignore_ascii_case(key))
            .map(|(_, v)| v.trim().to_string())
            .unwrap_or_default()
    };
    let mut out = Headers {
        update_interval_hours: 24,
        title: one_line(&maybe_base64(&get("Profile-Title")), 200),
        announce: maybe_base64(&get("Announce")),
        support_url: get("Support-Url").trim().to_string(),
        web_page_url: get("Profile-Web-Page-Url").trim().to_string(),
        ..Default::default()
    };
    let flag = |name: &str| get(name).eq_ignore_ascii_case("true");
    if let Some(closed) = closed_kind(&get("Sub-Closed")) {
        out.refusal = closed.to_string();
    } else if flag("X-Hwid-Blocked") {
        out.refusal = REFUSAL_BLOCKED.to_string();
    } else if flag("X-Hwid-Max-Devices-Reached") {
        out.refusal = REFUSAL_LIMIT.to_string();
    } else if flag("X-Hwid-Not-Supported") {
        out.refusal = REFUSAL_NO_DEVICE.to_string();
    }
    if let Ok(n) = get("Profile-Update-Interval").parse::<i32>() {
        if n > 0 {
            out.update_interval_hours = n;
        }
    }
    let ui = get("Subscription-Userinfo");
    if !ui.is_empty() {
        let mut info = UserInfo::default();
        for part in ui.split(';') {
            let (k, v) = match part.split_once('=') {
                Some((k, v)) => (k.trim().to_lowercase(), v.trim()),
                None => continue,
            };
            let n = match v.parse::<i64>() {
                Ok(n) => n,
                Err(_) => continue,
            };
            match k.as_str() {
                "upload" => info.upload = n,
                "download" => info.download = n,
                "total" => info.total = n,
                "expire" => info.expire = n,
                _ => {}
            }
        }
        out.user_info = Some(info);
    }
    out
}

fn maybe_base64(v: &str) -> String {
    let v = v.trim();
    if let Some(rest) = v
        .strip_prefix("base64:")
        .or_else(|| v.strip_prefix("BASE64:"))
    {
        if let Some(decoded) = try_base64(rest.trim()) {
            return decoded.trim().to_string();
        }
    }
    // Mixed case, as the app reads it.
    if v.get(..7)
        .map(|p| p.eq_ignore_ascii_case("base64:"))
        .unwrap_or(false)
    {
        if let Some(decoded) = try_base64(v[7..].trim()) {
            return decoded.trim().to_string();
        }
    }
    v.to_string()
}

/// The block a seller puts above the list (`sub-info-*`). Every text is empty
/// when the seller sent none; no `text` is no block.
#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(default)]
pub struct InfoBlock {
    pub text: String,
    pub color: String,
    pub button_text: String,
    pub button_link: String,
}

/// `sub-expire` and the link of its button.
#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(default)]
pub struct Expire {
    pub on: bool,
    pub button_link: String,
}

/// What a seller's headers say, or what is kept of them. `None` is "this
/// answer said nothing": it leaves what was kept.
#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(default)]
pub struct SellerControls {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub info: Option<InfoBlock>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub expire: Option<Expire>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub expire_notifications: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub hide_settings: Option<bool>,
}

impl SellerControls {
    pub fn is_empty(&self) -> bool {
        *self == SellerControls::default()
    }

    /// This answer's controls over what was kept: what it said replaces, what
    /// it did not say stays.
    pub fn over(self, kept: &SellerControls) -> SellerControls {
        SellerControls {
            info: self.info.or_else(|| kept.info.clone()),
            expire: self.expire.or_else(|| kept.expire.clone()),
            expire_notifications: self.expire_notifications.or(kept.expire_notifications),
            hide_settings: self.hide_settings.or(kept.hide_settings),
        }
    }
}

/// What a seller's headers say, as Happ spells them; nothing from an answer
/// that did not come over https (the list itself loads either way).
///
/// A header that is absent says nothing. `sub-info-*` is one block: when
/// `sub-info-text` is there the block is this answer's whole (no colour or
/// button of an earlier answer survives a new text), and `0`, an empty value
/// or a text with nothing left in it takes the block down. `sub-expire` and the
/// two other flags are on for `true` or `1`, off for any other value, and say
/// nothing when empty; `sub-expire-button-link` is read only beside `sub-expire`.
/// A text is one line, cut by characters; a colour is `red`, `blue` or `green`
/// and nothing else; a link is kept only when it is https (`https_link`).
pub fn seller_controls(h: &[(&str, &str)], secure: bool) -> SellerControls {
    if !secure {
        return SellerControls::default();
    }
    let get = |key: &str| {
        h.iter()
            .find(|(k, _)| k.eq_ignore_ascii_case(key))
            .map(|(_, v)| v.trim())
    };
    let truth = |key: &str| match get(key) {
        None | Some("") => None,
        Some(v) => Some(v == "1" || v.eq_ignore_ascii_case("true")),
    };
    let info = get("sub-info-text").and_then(|raw| {
        if raw.is_empty() || raw == "0" {
            return Some(InfoBlock::default());
        }
        let text = seller_text(raw, INFO_TEXT_MAX)?;
        if text.is_empty() {
            return Some(InfoBlock::default());
        }
        let color = get("sub-info-color")
            .filter(|c| matches!(*c, "red" | "blue" | "green"))
            .unwrap_or("")
            .to_string();
        let button_text = get("sub-info-button-text")
            .and_then(|t| seller_text(t, INFO_BUTTON_MAX))
            .unwrap_or_default();
        let button_link = get("sub-info-button-link")
            .map(https_link)
            .unwrap_or_default();
        Some(InfoBlock {
            text,
            color,
            button_text,
            button_link,
        })
    });
    let expire = truth("sub-expire").map(|on| Expire {
        on,
        button_link: if on {
            get("sub-expire-button-link")
                .map(https_link)
                .unwrap_or_default()
        } else {
            String::new()
        },
    });
    SellerControls {
        info,
        expire,
        expire_notifications: truth("notification-subs-expire"),
        hide_settings: truth("hide-settings"),
    }
}

/// What Happ shows of the block: its text at most 200 characters, its button's
/// at most 25.
pub const INFO_TEXT_MAX: usize = 200;
pub const INFO_BUTTON_MAX: usize = 25;
/// A link longer than this is no link.
pub const LINK_MAX: usize = 2048;

/// A seller's words, plain or behind `base64:`, on one line and cut to `limit`
/// characters; `None` for a base64 that does not decode.
fn seller_text(raw: &str, limit: usize) -> Option<String> {
    let has_prefix = raw
        .get(..7)
        .is_some_and(|p| p.eq_ignore_ascii_case("base64:"));
    let text = if has_prefix {
        try_base64(raw[7..].trim())?
    } else {
        raw.to_string()
    };
    Some(one_line(&text, limit))
}

/// A link a seller's button may open: `https://` (any case), a host, no
/// credentials, no space or control character, ASCII only, at most `LINK_MAX`
/// characters. Kept as it was sent; empty when it is not such a link.
pub(crate) fn https_link(raw: &str) -> String {
    let raw = raw.trim();
    if raw.len() > LINK_MAX || raw.bytes().any(|b| b <= 0x20 || b >= 0x7f) {
        return String::new();
    }
    let Some(rest) = raw
        .get(..8)
        .filter(|p| p.eq_ignore_ascii_case("https://"))
        .map(|_| &raw[8..])
    else {
        return String::new();
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = authority.rsplit_once(':').map_or(authority, |(h, _)| h);
    if authority.contains('@') || host.is_empty() {
        return String::new();
    }
    raw.to_string()
}

/// A device refusal read from an answer: its kind (`limit`, `no-device` or
/// `blocked`) and the provider's reason, empty when it gave none.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AnswerRefusal {
    pub kind: String,
    pub reason: String,
}

/// The kinds a refusal is told by, in the order the flags are read.
pub const REFUSAL_BLOCKED: &str = "blocked";
pub const REFUSAL_LIMIT: &str = "limit";
pub const REFUSAL_NO_DEVICE: &str = "no-device";
/// The kinds of a list that is closed whatever the device, by `sub-closed`.
pub const CLOSED_ENDED: &str = "ended";
pub const CLOSED_TRAFFIC: &str = "traffic";
pub const CLOSED_PAUSED: &str = "paused";
pub const CLOSED_SUSPENDED: &str = "suspended";

/// What a `sub-closed` header says: nothing when it is absent or `0`, and
/// `suspended` for a word this version does not know.
fn closed_kind(header: &str) -> Option<&'static str> {
    match header.trim().to_lowercase().as_str() {
        "" | "0" | "false" => None,
        CLOSED_ENDED => Some(CLOSED_ENDED),
        CLOSED_TRAFFIC => Some(CLOSED_TRAFFIC),
        CLOSED_PAUSED => Some(CLOSED_PAUSED),
        _ => Some(CLOSED_SUSPENDED),
    }
}

/// A device refusal in a list host's answer, or none.
///
/// `sub-closed` is read first, on any status: the list is closed whatever the
/// device. A device's own refusal has two forms. The flags `x-hwid-blocked`, `x-hwid-max-devices-reached` and
/// `x-hwid-not-supported` say `true`: a refusal whatever the status (a panel
/// writes them on a 404 too), the reason in `announce`. Or, on a 2xx with
/// `x-hwid-active` true, a body that decodes as an import decodes it to exactly
/// one line that is a URI at a placeholder address (`0.0.0.0` or 192.0.2.0/24):
/// the reason is the `announce`, else the line's fragment, and its kind is read
/// from the reason. A body with a real server, or more lines, is a list.
///
/// Two more, of panels that have no flag: a 403 that speaks of the device
/// ([`refused_device_words`]), and a body of nothing but placeholder lines when
/// `subscription-userinfo` says that the time or the traffic has run out: the
/// list is closed, and the lines are the reason. Without those numbers such a
/// body is a list with no server in it.
pub fn answer_refusal(status: u16, headers: &[(&str, &str)], body: &[u8]) -> Option<AnswerRefusal> {
    let parsed = parse_headers(headers);
    if !parsed.refusal.is_empty() {
        return Some(AnswerRefusal {
            kind: parsed.refusal,
            reason: announce_reason(&parsed.announce),
        });
    }
    if status == 403 {
        return refused_device_words(body).map(|reason| AnswerRefusal {
            kind: REFUSAL_LIMIT.to_string(),
            reason,
        });
    }
    if !(200..=299).contains(&status) {
        return None;
    }
    if let Some(kind) = parsed.user_info.as_ref().and_then(run_out) {
        let lines = decode_body(body);
        if !lines.is_empty() && lines.iter().all(|line| is_placeholder_line(line)) {
            let words: Vec<String> = lines
                .iter()
                .map(|line| {
                    split_caption(&fragment_label_only(line))
                        .0
                        .trim()
                        .to_string()
                })
                .filter(|words| !words.is_empty())
                .collect();
            return Some(AnswerRefusal {
                kind: kind.to_string(),
                reason: one_line(&words.join(" · "), 200),
            });
        }
    }
    let active = headers.iter().any(|(k, v)| {
        k.eq_ignore_ascii_case("x-hwid-active") && v.trim().eq_ignore_ascii_case("true")
    });
    if !active {
        return None;
    }
    let lines = decode_body(body);
    let [line] = lines.as_slice() else {
        return None;
    };
    if !is_placeholder_line(line) {
        return None;
    }
    let mut reason = announce_reason(&parsed.announce);
    if reason.is_empty() {
        reason = one_line(split_caption(&fragment_label_only(line)).0.trim(), 200);
    }
    let kind = match reason.trim().to_lowercase().as_str() {
        "device blocked" => REFUSAL_BLOCKED,
        "hwid required" => REFUSAL_NO_DEVICE,
        _ => REFUSAL_LIMIT,
    };
    Some(AnswerRefusal {
        kind: kind.to_string(),
        reason,
    })
}

/// What has run out by a list's own numbers: its time, or its traffic.
fn run_out(info: &UserInfo) -> Option<&'static str> {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |since| since.as_secs() as i64);
    if info.expire > 0 && info.expire <= now {
        return Some(CLOSED_ENDED);
    }
    (info.total > 0 && info.upload.saturating_add(info.download) >= info.total)
        .then_some(CLOSED_TRAFFIC)
}

/// The most of a 403 that is read for its words; a longer one is a page.
const MAX_REFUSAL_BODY: usize = 4 * 1024;
const DEVICE_WORDS: [&str; 8] = [
    "device",
    "hwid",
    "устройств",
    "دستگاه",
    "设备",
    "設備",
    "جهاز",
    "أجهز",
];

/// What a host wrote for the person whose device it turned away with a 403, or
/// none: a sentence, or a JSON object with the sentence as its `detail`. It is
/// taken when it speaks of the device, in one of the languages panels write it
/// in. Any other 403 is a rejection, and may be a guard in front of the host.
fn refused_device_words(body: &[u8]) -> Option<String> {
    if body.len() > MAX_REFUSAL_BODY {
        return None;
    }
    let text = String::from_utf8_lossy(body);
    let text = text.trim();
    let said = if text.starts_with('{') {
        let answer: serde_json::Value = serde_json::from_str(text).ok()?;
        answer.get("detail")?.as_str()?.to_string()
    } else if text.contains('<') {
        return None;
    } else {
        text.to_string()
    };
    let lower = said.to_lowercase();
    DEVICE_WORDS
        .iter()
        .any(|word| lower.contains(word))
        .then(|| one_line(&said, 200))
}

/// The provider's sentence in an `announce`, as it may be shown: empty for
/// none, for `0` and for a base64 that did not decode.
fn announce_reason(announce: &str) -> String {
    let a = announce.trim();
    let has_prefix = a
        .get(..7)
        .map(|p| p.eq_ignore_ascii_case("base64:"))
        .unwrap_or(false);
    if a.is_empty() || a == "0" || has_prefix {
        return String::new();
    }
    one_line(a, 200)
}

/// The percent-decoded fragment of a line, empty when it has none.
fn fragment_label_only(raw: &str) -> String {
    raw.rsplit_once('#')
        .map(|(_, frag)| url_decode(frag))
        .unwrap_or_default()
}

/// Whether the line is `scheme://[user@]host[:port]...` with a placeholder host.
fn is_placeholder_line(line: &str) -> bool {
    let Some((scheme, rest)) = line.split_once("://") else {
        return false;
    };
    let mut chars = scheme.chars();
    let scheme_ok = chars.next().is_some_and(|c| c.is_ascii_alphabetic())
        && chars.all(|c| c.is_ascii_alphanumeric() || matches!(c, '+' | '-' | '.'));
    if !scheme_ok {
        return false;
    }
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let hostport = authority.rsplit('@').next().unwrap_or("");
    let host = hostport.rsplit_once(':').map_or(hostport, |(h, _)| h);
    if host == "0.0.0.0" {
        return true;
    }
    let parts: Vec<&str> = host.split('.').collect();
    parts.len() == 4
        && parts[..3] == ["192", "0", "2"]
        && !parts[3].is_empty()
        && parts[3].len() <= 3
        && parts[3].bytes().all(|b| b.is_ascii_digit())
        && parts[3].parse::<u8>().is_ok()
}

/// The words a device refusal is told with, in the app's words.
pub fn refusal_text(kind: &str, announce: &str) -> String {
    let a = announce.trim();
    let has_prefix = a
        .get(..7)
        .map(|p| p.eq_ignore_ascii_case("base64:"))
        .unwrap_or(false);
    if !a.is_empty() && a != "0" && !has_prefix {
        let one = one_line(a, 200);
        if !one.is_empty() {
            return one;
        }
    }
    if kind == "no-device" {
        return "The provider could not read this device's id. Refresh the list; if it stays so, ask your provider.".to_string();
    }
    if kind == REFUSAL_BLOCKED {
        return "Your provider has blocked this device. Ask your provider.".to_string();
    }
    match kind {
        CLOSED_ENDED => "This list has ended. Ask your provider.",
        CLOSED_TRAFFIC => "This list's traffic is used up. Ask your provider.",
        CLOSED_PAUSED => "Your provider has paused this list.",
        CLOSED_SUSPENDED => "Your provider has closed access to this list. Ask your provider.",
        _ => "This list has no place for this device. Ask your provider.",
    }
    .to_string()
}

fn fragment_label(raw: &str) -> String {
    if let Some((_, frag)) = raw.rsplit_once('#') {
        let decoded = url_decode(frag);
        let label = decoded.trim();
        if !label.is_empty() {
            return label.to_string();
        }
    }
    raw.to_string()
}

/// What a line whose name is all caption is called: its host, or itself.
fn unnamed(raw: &str) -> String {
    let bare = raw.split('#').next().unwrap_or(raw);
    if let Some(Ok(line)) = native::parse_native(bare) {
        return line.label().to_string();
    }
    share::parse_vless(bare)
        .map(|line| line.label)
        .or_else(|_| share::parse_hy2(bare).map(|line| line.label))
        .unwrap_or_else(|_| bare.to_string())
}

/// The name of a line that is not read and holds keys: what stands after `#`,
/// else its scheme alone.
fn name_only(raw: &str) -> String {
    let scheme = raw.split("://").next().unwrap_or("");
    raw.rsplit_once('#')
        .map(|(_, tag)| url_decode(tag).trim().to_string())
        .filter(|tag| !tag.is_empty())
        .unwrap_or_else(|| format!("{scheme}://\u{2026}"))
}

fn entry_id(sub_url: &str, label: &str, ordinal: usize) -> String {
    use sha2::{Digest, Sha256};
    let digest = Sha256::digest(format!("{sub_url}\0{label}\0{ordinal}").as_bytes());
    digest[..6].iter().map(|b| format!("{b:02x}")).collect()
}

pub fn entries(sub_url: &str, lines: &[String]) -> Vec<Entry> {
    let mut seen: HashMap<String, usize> = HashMap::new();
    let mut out = Vec::with_capacity(lines.len());
    for raw in lines.iter().take(crate::text::MAX_LIST_SERVERS) {
        let (kind, problem, label) = if raw.starts_with("olcrtc://") {
            match olcrtc::parse_olcrtc(raw) {
                Ok(l) => (Kind::Olcrtc, String::new(), l.label),
                Err(e) => (Kind::Unsupported, e.text(), raw.clone()),
            }
        } else if raw.starts_with("vless://") {
            let mut label = fragment_label(raw);
            match share::parse_vless(raw) {
                Ok(l) => {
                    label = l.label;
                    (Kind::Vless, String::new(), label)
                }
                Err(e) => (Kind::Vless, e.text(), label),
            }
        } else if raw.starts_with("hysteria2://") || raw.starts_with("hy2://") {
            let mut label = fragment_label(raw);
            match share::parse_hy2(raw) {
                Ok(l) => {
                    label = l.label;
                    (Kind::Hysteria2, String::new(), label)
                }
                Err(e) => (Kind::Hysteria2, e.text(), label),
            }
        } else if let Some(native) = native::parse_native(raw) {
            match native {
                Ok(line) => (Kind::of(&line), String::new(), line.label().to_string()),
                Err(e) => (Kind::of_scheme(raw), e.text(), name_only(raw)),
            }
        } else if let Some(Err(why)) = raw.starts_with("vpn://").then(|| wgconf::links_of_vpn(raw))
        {
            (Kind::Unsupported, why.to_string(), name_only(raw))
        } else {
            let scheme = raw.split_once("://").map(|(s, _)| s).unwrap_or(raw);
            (
                Kind::Unsupported,
                format!("{scheme}:// is not supported"),
                raw.clone(),
            )
        };
        let label = crate::text::plain_name(&split_caption(&label).0);
        // a line named by its caption alone is shown by its link
        let label = if label.is_empty() {
            unnamed(raw)
        } else {
            label
        };
        // The country is read from the label; an unsupported line's label is
        // the raw line, whose scheme gives no country.
        let country = country_of(&label);
        let ordinal = seen.entry(label.clone()).or_insert(0);
        *ordinal += 1;
        let id = entry_id(sub_url, &label, *ordinal);
        out.push(Entry {
            id,
            label,
            country,
            kind,
            raw: raw.clone(),
            problem,
        });
    }
    out
}

#[derive(Debug, Clone)]
pub struct Group {
    pub country: String,
    pub entries: Vec<Entry>,
}

pub fn group_by_country(entries: &[Entry]) -> Vec<Group> {
    let mut out: Vec<Group> = Vec::new();
    let mut index: HashMap<String, usize> = HashMap::new();
    for entry in entries {
        if entry.country.is_empty() {
            continue;
        }
        let i = match index.get(&entry.country) {
            Some(&i) => i,
            None => {
                let i = out.len();
                index.insert(entry.country.clone(), i);
                out.push(Group {
                    country: entry.country.clone(),
                    entries: Vec::new(),
                });
                i
            }
        };
        out[i].entries.push(entry.clone());
    }
    out
}

/// Select by country, exact label or 1-based index. Nothing is guessed.
pub fn select(entries: &[Entry], selector: &str) -> Result<Vec<Entry>, String> {
    let sel = selector.trim();
    if sel.is_empty() {
        return Err("no such location: empty selector".to_string());
    }
    if let Ok(n) = sel.parse::<usize>() {
        if n == 0 || n > entries.len() {
            return Err(format!(
                "no such location: index {n}, the list has {} entries",
                entries.len()
            ));
        }
        return Ok(vec![entries[n - 1].clone()]);
    }
    let by_label: Vec<Entry> = entries.iter().filter(|e| e.label == sel).cloned().collect();
    if by_label.len() == 1 {
        return Ok(by_label);
    }
    if by_label.len() > 1 {
        return Err(format!(
            "no such location: {} entries are named \"{sel}\", pick one by index",
            by_label.len()
        ));
    }
    let groups = group_by_country(entries);
    for g in &groups {
        if g.country.eq_ignore_ascii_case(sel) {
            return Ok(g.entries.clone());
        }
    }
    let countries: Vec<&str> = groups.iter().map(|g| g.country.as_str()).collect();
    Err(format!(
        "no such location: \"{sel}\"; countries: {}; or a label or an index from `ghostlane list`",
        countries.join(" ")
    ))
}

/// The device fields a fetch sends: printable ASCII, at most 64 characters.
pub fn device_headers(
    id: &str,
    os: &str,
    os_version: &str,
    model: &str,
) -> Vec<(&'static str, String)> {
    [
        ("x-hwid", id),
        ("x-device-os", os),
        ("x-ver-os", os_version),
        ("x-device-model", model),
    ]
    .into_iter()
    .filter_map(|(name, value)| {
        let v = ascii_header(value);
        if v.is_empty() {
            None
        } else {
            Some((name, v))
        }
    })
    .collect()
}

#[cfg(test)]
mod caption_and_words_tests {
    use super::*;

    #[test]
    fn a_caption_is_no_part_of_a_name() {
        let lines = [
            "vless://55555555-5555-5555-5555-555555555555@a.example:443?security=tls&type=tcp#DE%20one?serverDescription=Fast",
            "hy2://pw@a.example:443#NL?serverDescription=RmFzdA==",
            "hy2://pw@a.example:443#?serverDescription=Fast",
        ]
        .map(String::from);
        let labels: Vec<String> = entries("u", &lines).into_iter().map(|e| e.label).collect();
        assert_eq!(labels, ["DE one", "NL", "a.example"]);
    }

    #[test]
    fn what_a_list_says_of_itself_is_no_server() {
        let body = b"#profile-title: Acme\nhapp://routing/onadd/eyJ9\n#sub-expire: 1\nhy2://pw@a.example:443#DE\n";
        assert_eq!(decode_body(body), ["hy2://pw@a.example:443#DE"]);
    }
}
