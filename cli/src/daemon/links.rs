//! The slice of the link parser the daemon needs: a line becomes an entry, a
//! selector becomes entries, and a list body becomes lines. This is the
//! daemon's own reading of the same grammar C2 ports and holds to Kotlin; it
//! keeps C3 free of a dependency on a branch that has not landed here yet.

use std::collections::BTreeMap;
use std::sync::{PoisonError, RwLock};

use base64::Engine as _;
use gl_links::{server_key_of, split_transport, NativeLine};
use sha2::{Digest as _, Sha256};

use crate::store::{self, Cache, Headers};

/// A machine as a list host sees it: its operating system and the id the
/// daemon reads from the engine's device-id file.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Device {
    pub id: String,
    pub os: String,
    pub os_version: String,
    pub model: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Unsupported,
    Olcrtc,
    Vless,
    Hysteria2,
    /// Hysteria 2 through a relay (`relay=`), a kind of its own.
    Relay,
    Tuic,
    AnyTls,
    WireGuard,
    /// WireGuard with AmneziaWG's values.
    AmneziaWg,
    Masque,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Unsupported => "unsupported",
            Kind::Olcrtc => "olcrtc",
            Kind::Vless => "vless",
            Kind::Hysteria2 => "hysteria2",
            Kind::Relay => "relay",
            Kind::Tuic => "tuic",
            Kind::AnyTls => "anytls",
            Kind::WireGuard => "wireguard",
            Kind::AmneziaWg => "amneziawg",
            Kind::Masque => "masque",
        }
    }

    fn of(line: &NativeLine) -> Kind {
        match line {
            NativeLine::Tuic(_) => Kind::Tuic,
            NativeLine::AnyTls(_) => Kind::AnyTls,
            NativeLine::WireGuard(line) if line.amnezia.is_some() => Kind::AmneziaWg,
            NativeLine::WireGuard(_) => Kind::WireGuard,
            NativeLine::Masque(_) => Kind::Masque,
        }
    }

    /// The kind a link of these schemes is shown as when it is not read.
    fn of_scheme(raw: &str) -> Kind {
        match raw.split("://").next().unwrap_or("") {
            "tuic" => Kind::Tuic,
            "anytls" => Kind::AnyTls,
            "awg" | "amneziawg" => Kind::AmneziaWg,
            "masque" => Kind::Masque,
            _ => Kind::WireGuard,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OlcrtcLine {
    pub provider: String,
    pub transport: String,
    pub room: String,
    pub key: String,
    /// The server's public key; empty when the line names none.
    pub server_key: String,
    pub label: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VlessLine {
    pub host: String,
    pub port: u16,
    pub transport: String,
    pub label: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Hy2Line {
    pub host: String,
    pub port: u16,
    pub label: String,
    pub relayed: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Entry {
    pub id: String,
    pub label: String,
    /// The words the list writes under the name, empty for none.
    pub caption: String,
    pub country: String,
    pub kind: Kind,
    pub raw: String,
    pub olcrtc: Option<OlcrtcLine>,
    pub vless: Option<VlessLine>,
    pub hy2: Option<Hy2Line>,
    /// A TUIC, AnyTLS, WireGuard or MASQUE line.
    pub native: Option<NativeLine>,
    pub problem: String,
}

impl Entry {
    pub fn connectable(&self) -> bool {
        self.problem.is_empty()
            && (self.olcrtc.is_some()
                || self.vless.is_some()
                || self.hy2.is_some()
                || self.native.is_some())
    }
}

pub const REFUSAL_NONE: &str = "";
pub const REFUSAL_LIMIT: &str = "limit";
pub const REFUSAL_NO_DEVICE: &str = "no-device";
pub const REFUSAL_BLOCKED: &str = "blocked";

/// The sentence a host's refusal carries, the announcement's where it sent
/// one: gl-links' words, a closed list's among them.
pub fn refusal_text(kind: &str, announce: &str) -> String {
    if kind.is_empty() {
        return String::new();
    }
    gl_links::refusal_text(kind, announce)
}

/// A fetch either answered or refused this device. A refusal is an answer:
/// the daemon keeps an empty record with the host's headers.
#[derive(Debug)]
pub enum FetchError {
    Refused {
        kind: String,
        announce: String,
        headers: Box<Headers>,
    },
    Other(String),
}

impl FetchError {
    pub fn other(error: impl std::fmt::Display) -> FetchError {
        FetchError::Other(error.to_string())
    }
}

impl std::fmt::Display for FetchError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            FetchError::Refused { kind, announce, .. } => {
                write!(f, "device refused: {}", refusal_text(kind, announce))
            }
            FetchError::Other(why) => f.write_str(why),
        }
    }
}

/// The decryptor a build has, borrowed for one body.
pub type DecryptRef<'a> = Option<&'a dyn Fn(&str) -> Option<Vec<u8>>>;

/// The lines of a list's body, which may be base64 as a whole, or encrypted
/// when the build has a key. A list's own `#` and `##` lines say things about
/// it and are no servers: they are not among them.
pub fn decode_body(body: &[u8], decrypt: DecryptRef<'_>) -> Vec<String> {
    let plain = decoded_text(body, decrypt);
    if let Some(links) = configs_of(&plain) {
        return gl_links::expand_vpn(links);
    }
    let lines = plain
        .replace("\r\n", "\n")
        .split('\n')
        .map(str::trim)
        .filter(|line| !line.is_empty() && !line.starts_with('#'))
        .filter(|line| !gl_links::says_of_the_list(line))
        .map(str::to_string)
        .collect();
    gl_links::expand_vpn(lines)
}

/// The links of a body that is whole configs of another client, as the app
/// reads it. JSON has no comments: the lines a seller writes above it go first.
fn configs_of(text: &str) -> Option<Vec<String>> {
    gl_links::configs::links_of(text).or_else(|| {
        let bare: Vec<&str> = text
            .lines()
            .filter(|line| !line.trim_start().starts_with('#'))
            .collect();
        gl_links::configs::links_of(&bare.join("\n"))
    })
}

/// Whether the body names a server, of a kind this version connects or not. An
/// error page, an empty body and a config without servers name none.
pub fn names_a_server(body: &[u8], decrypt: DecryptRef<'_>) -> bool {
    decode_body(body, decrypt).iter().any(|line| {
        line.split_once("://").is_some_and(|(scheme, _)| {
            scheme.starts_with(|c: char| c.is_ascii_alphabetic())
                && scheme
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || matches!(c, '+' | '-' | '.'))
                && !scheme.eq_ignore_ascii_case("http")
                && !scheme.eq_ignore_ascii_case("https")
        })
    })
}

/// The body as text: as it came, or out of its base64 or its encryption. The
/// mark some editors put before a text is no part of it.
pub fn decoded_text(body: &[u8], decrypt: DecryptRef<'_>) -> String {
    let text = opened_text(body, decrypt);
    match text.strip_prefix(gl_links::text::BYTE_ORDER_MARK) {
        Some(bare) => bare.to_string(),
        None => text,
    }
}

fn opened_text(body: &[u8], decrypt: DecryptRef<'_>) -> String {
    let text = String::from_utf8_lossy(body);
    let text = text
        .strip_prefix(gl_links::text::BYTE_ORDER_MARK)
        .unwrap_or(&text)
        .to_string();
    let compact: String = text
        .chars()
        .filter(|c| !matches!(c, '\n' | '\r' | ' ' | '\t'))
        .collect();
    if text.contains("://") {
        text
    } else if let Some(verified) = decrypt.and_then(|d| d(&compact)) {
        String::from_utf8_lossy(&verified).into_owned()
    } else if let Some(decoded) = base64_text(&compact) {
        decoded
    } else {
        text
    }
}

fn base64_text(text: &str) -> Option<String> {
    if text.is_empty() {
        return None;
    }
    for alphabet in [
        base64::engine::general_purpose::STANDARD,
        base64::engine::general_purpose::STANDARD_NO_PAD,
        base64::engine::general_purpose::URL_SAFE,
        base64::engine::general_purpose::URL_SAFE_NO_PAD,
    ] {
        if let Ok(bytes) = alphabet.decode(text) {
            if let Ok(decoded) = String::from_utf8(bytes) {
                if decoded.contains("://") {
                    return Some(decoded);
                }
            }
        }
    }
    None
}

/// The country a line serves, from its name: the code it leads with, behind a
/// flag or without one, or else the flag in it, as most lists write it. Empty
/// when it has neither: a country in words is not guessed at.
pub fn country_of(label: &str) -> String {
    let mut text = label.trim();
    while let Some(ch) = text.chars().next().filter(|&ch| indicator(ch).is_some()) {
        text = text[ch.len_utf8()..].trim_start();
    }
    let first = text.split([' ', '|']).next().unwrap_or("").trim();
    if first.len() == 2 && first.bytes().all(|b| b.is_ascii_uppercase()) {
        first.to_string()
    } else {
        flag_code_of(label).unwrap_or_default()
    }
}

/// Flags of no one country.
const NOT_COUNTRIES: [&str; 2] = ["EU", "UN"];

/// The code of a name's flag, the app's rule (TransportGroup.kt, `flagCodeOf`):
/// none for two different flags. That is a route, which end of it is the
/// country cannot be told, and `connect DE` must not leave through another one.
fn flag_code_of(label: &str) -> Option<String> {
    let mut code: Option<String> = None;
    let mut chars = label.chars().peekable();
    while let Some(ch) = chars.next() {
        let Some(first) = indicator(ch) else { continue };
        let Some(second) = chars.peek().copied().and_then(indicator) else {
            continue;
        };
        chars.next();
        let flag = String::from_iter([first, second]);
        if code.as_ref().is_some_and(|code| *code != flag) {
            return None;
        }
        code = Some(flag);
    }
    code.filter(|code| !NOT_COUNTRIES.contains(&code.as_str()))
}

/// The letter of a regional indicator: two of them are a flag.
fn indicator(ch: char) -> Option<char> {
    let at = u32::from(ch).checked_sub(0x1f1e6)?;
    (at < 26).then(|| char::from(b'A' + at as u8))
}

/// Every line gets an id stable across refreshes by (list, label), a repeated
/// label counted up.
fn entry_id(sub_url: &str, label: &str, ordinal: usize) -> String {
    let digest = Sha256::digest(format!("{sub_url}\0{label}\0{ordinal}").as_bytes());
    gocompat::text::hex(&digest[..6])
}

/// Parse the lines of one list. A line that cannot be connected keeps its
/// reason in `problem`, so the list can show it.
pub fn entries(sub_url: &str, lines: &[String]) -> Vec<Entry> {
    let mut seen: BTreeMap<String, usize> = BTreeMap::new();
    let mut out = Vec::with_capacity(lines.len());
    // A list's lines, not one the person typed, may not name this machine.
    let fetched = !sub_url.starts_with("inline:");
    for raw in lines.iter().take(gl_links::MAX_LIST_SERVERS) {
        let (kind, label, parsed, problem) = if let Some(room) = parse_olcrtc(raw) {
            let problem = no_way_into(&room).to_string();
            (
                Kind::Olcrtc,
                room.label.clone(),
                Parsed::Olcrtc(room),
                problem,
            )
        } else if raw.starts_with("olcrtc://crypt1/") {
            (
                Kind::Unsupported,
                fragment_label(raw),
                Parsed::None,
                "olcrtc://crypt1 lists need a build secret and are not supported by this version"
                    .to_string(),
            )
        } else if raw.starts_with("vless://") {
            match parse_vless(raw) {
                Ok(line) => (
                    Kind::Vless,
                    line.label.clone(),
                    Parsed::Vless(line),
                    String::new(),
                ),
                Err(why) => (Kind::Vless, fragment_label(raw), Parsed::None, why),
            }
        } else if raw.starts_with("hysteria2://") || raw.starts_with("hy2://") {
            match parse_hy2(raw) {
                Ok(line) => (
                    if line.relayed {
                        Kind::Relay
                    } else {
                        Kind::Hysteria2
                    },
                    line.label.clone(),
                    Parsed::Hy2(line),
                    String::new(),
                ),
                Err(why) => (Kind::Hysteria2, fragment_label(raw), Parsed::None, why),
            }
        } else if let Some(native) = gl_links::parse_native(raw) {
            match native {
                Ok(line) => (
                    Kind::of(&line),
                    line.label().to_string(),
                    Parsed::Native(line),
                    String::new(),
                ),
                Err(why) => (
                    Kind::of_scheme(raw),
                    fragment_label(raw),
                    Parsed::None,
                    why.text(),
                ),
            }
        } else {
            // A vpn:// line that is still one holds no config that is read.
            let vpn = raw
                .starts_with("vpn://")
                .then(|| gl_links::links_of_vpn(raw).err())
                .flatten();
            let problem = match raw.split_once("://") {
                _ if vpn.is_some() => vpn.unwrap_or_default().to_string(),
                Some((scheme, _)) => format!("{scheme}:// is not supported"),
                None => "not a link".to_string(),
            };
            (
                Kind::Unsupported,
                fragment_label(raw),
                Parsed::None,
                problem,
            )
        };
        let (name, caption) = gl_links::split_caption(&label);
        let host = match &parsed {
            Parsed::Vless(line) => Some(line.host.as_str()),
            Parsed::Hy2(line) => Some(line.host.as_str()),
            Parsed::Native(line) => Some(line.host()),
            _ => None,
        };
        let label = gl_links::plain_name(&name);
        // A line whose name is all caption is called as one with no name.
        let label = if !label.is_empty() {
            label
        } else if let Parsed::Olcrtc(line) = &parsed {
            line.room.clone()
        } else {
            host.map_or_else(
                || fragment_label(raw.split('#').next().unwrap_or(raw)),
                str::to_string,
            )
        };
        let second = second_server(raw).filter(|_| fetched);
        let here = [host, second.as_deref()]
            .into_iter()
            .flatten()
            .any(gl_links::is_this_device);
        let problem = if fetched && here {
            "a server on this machine is not taken from a list".to_string()
        } else {
            problem
        };
        let country = country_of(&label);
        let ordinal = seen.entry(label.clone()).or_default();
        *ordinal += 1;
        let (mut olcrtc, mut vless, mut hy2, mut native) = (None, None, None, None);
        match parsed {
            Parsed::Olcrtc(line) => olcrtc = Some(line),
            Parsed::Vless(line) => vless = Some(line),
            Parsed::Hy2(line) => hy2 = Some(line),
            Parsed::Native(line) => native = Some(line),
            Parsed::None => {}
        }
        out.push(Entry {
            id: entry_id(sub_url, &label, *ordinal),
            label,
            caption,
            country,
            kind,
            raw: raw.clone(),
            olcrtc,
            vless,
            hy2,
            native,
            problem,
        });
    }
    out
}

/// The address a VLESS line's answers come from, where that is not its own
/// server's: XHTTP's `downloadSettings`.
fn second_server(raw: &str) -> Option<String> {
    let line = gl_links::parse_vless(raw).ok()?;
    gl_links::xhttp::download_server(line.transport.extra.as_deref())
}

enum Parsed {
    None,
    Olcrtc(OlcrtcLine),
    Vless(VlessLine),
    Hy2(Hy2Line),
    Native(NativeLine),
}

/// Why a room that is read cannot be joined, or nothing. The engine has no way into these services nor
/// over this lane (the app's `RustCarriers` refuses the same). A sentence names the refused service and
/// no other: one named as the way out may close too.
fn no_way_into(room: &OlcrtcLine) -> &'static str {
    match (room.provider.as_str(), room.transport.as_str()) {
        ("telemost", _) => "Telemost rooms are no longer carried",
        ("wbstream", _) => "WB Stream rooms are no longer carried",
        (provider, "seichannel") if is_carried(provider) => "the SEI lane is no longer carried",
        _ => "",
    }
}

fn parse_olcrtc(raw: &str) -> Option<OlcrtcLine> {
    let body = raw.strip_prefix("olcrtc://")?;
    if body.starts_with("crypt1/") {
        return None;
    }
    let question = body.find('?')?;
    if question == 0 {
        return None;
    }
    let at = body[question + 1..].find('@')? + question + 1;
    let hash = body[at + 1..].find('#')? + at + 1;
    let provider = normalize_provider(&body[..question])?;
    let (name, options) = split_transport(&body[question + 1..at]);
    let transport = normalize_transport(name)?;
    let before_label = body.len();
    let percent = body[hash + 1..].find('%').map(|at| at + hash + 1);
    let dollar = body[hash + 1..].find('$').map(|at| at + hash + 1);
    let key_end = [Some(before_label), percent, dollar]
        .into_iter()
        .flatten()
        .min()?;
    let room = body[at + 1..hash].trim();
    let key = body[hash + 1..key_end].trim();
    let server_key = server_key_of(&body[hash + 1..], &options).unwrap_or_default();
    if room.is_empty() || !is_hex64(key) || !(server_key.is_empty() || is_hex64(server_key)) {
        return None;
    }
    let label = dollar
        .map(|at| body[at + 1..].trim())
        .filter(|label| !label.is_empty())
        .unwrap_or(room)
        .to_string();
    Some(OlcrtcLine {
        provider,
        transport,
        room: room.to_string(),
        key: key.to_string(),
        server_key: server_key.to_string(),
        label,
    })
}

/// Whether a build's external module takes a provider the program does not
/// carry (the module's `check-config` says so). None is installed in a build
/// without the module, and then `accepts` answers no.
pub type ModuleProbe = Box<dyn Fn(&str) -> bool + Send + Sync>;

static MODULE: RwLock<Option<ModuleProbe>> = RwLock::new(None);

/// Installs the build's probe, or takes it away with `None`.
pub fn install_module_probe(probe: Option<ModuleProbe>) {
    *MODULE.write().unwrap_or_else(PoisonError::into_inner) = probe;
}

/// Whether the installed module takes `provider` (a name as a line writes it).
pub fn module_accepts(provider: &str) -> bool {
    let name = provider.trim().to_ascii_lowercase();
    !name.is_empty()
        && name
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
        && MODULE
            .read()
            .unwrap_or_else(PoisonError::into_inner)
            .as_ref()
            .is_some_and(|probe| probe(&name))
}

/// Whether `provider` is one the program itself knows, and not one that only the
/// external module takes. Of those it knows, it has no way into some ([`no_way_into`]).
pub fn is_carried(provider: &str) -> bool {
    carried_provider(provider).is_some()
}

fn normalize_provider(value: &str) -> Option<String> {
    carried_provider(value)
        .or_else(|| module_accepts(value).then(|| value.trim().to_ascii_lowercase()))
}

fn carried_provider(value: &str) -> Option<String> {
    let name = match value.trim().to_ascii_lowercase().as_str() {
        "telemost" | "yandex" | "yandex_telemost" => "telemost",
        "wbstream" | "wb-stream" | "wb_stream" | "wildberries" => "wbstream",
        "jitsi" | "jitsi-meet" | "jitsi_meet" | "meet" => "jitsi",
        "salutejazz" | "jazz" | "sberjazz" | "sber_jazz" => "salutejazz",
        "vkcalls" | "vk" | "vkcall" | "vk_calls" | "vk-calls" => "vkcalls",
        "mtslink" | "mts" | "mts-link" | "mts_link" => "mtslink",
        "dion" => "dion",
        "ktalk" => "ktalk",
        "vkteams" | "myteam" => "vkteams",
        "bitrix24" => "bitrix24",
        _ => return None,
    };
    Some(name.to_string())
}

fn normalize_transport(value: &str) -> Option<String> {
    let name = match value.trim().to_ascii_lowercase().as_str() {
        "datachannel" | "data" | "dc" => "datachannel",
        "vp8channel" | "vp8" | "video_vp8" | "video-vp8" => "vp8channel",
        "seichannel" | "sei" => "seichannel",
        "videochannel" | "video" => "videochannel",
        _ => return None,
    };
    Some(name.to_string())
}

fn is_hex64(text: &str) -> bool {
    text.len() == 64 && text.bytes().all(|b| b.is_ascii_hexdigit())
}

struct Share {
    user: String,
    host: String,
    port: u16,
    query: BTreeMap<String, String>,
    label: String,
}

fn split_share(raw: &str, scheme: &str, hysteria: bool) -> Result<Share, String> {
    let mut body = &raw[scheme.len()..];
    let mut label = String::new();
    if let Some(at) = body.find('#') {
        label = form_unescape(&body[at + 1..]).trim().to_string();
        body = &body[..at];
    }
    let mut query = BTreeMap::new();
    if let Some(at) = body.find('?') {
        for pair in body[at + 1..].split('&') {
            let (key, value) = pair.split_once('=').unwrap_or((pair, ""));
            // Keys in any case, as the core reads them.
            query.insert(form_unescape(key).to_lowercase(), form_unescape(value));
        }
        body = &body[..at];
    }
    let at = body.rfind('@').ok_or("no credentials before @")?;
    let user = &body[..at];
    let host_port = &body[at + 1..];
    let (host, port) = gl_links::share::cut_host_port(host_port, hysteria).ok_or("no host:port")?;
    if host.is_empty() || user.is_empty() {
        return Err("empty host or credentials".to_string());
    }
    let port: u16 = port.parse().map_err(|_| "bad port".to_string())?;
    let host = host.trim_matches(['[', ']']).to_string();
    if host.is_empty() {
        return Err("empty host or credentials".to_string());
    }
    Ok(Share {
        user: user.to_string(),
        host,
        port,
        query,
        label,
    })
}

fn form_unescape(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut at = 0;
    while at < bytes.len() {
        match bytes[at] {
            b'%' if at + 2 < bytes.len() => {
                let hex = |b: u8| char::from(b).to_digit(16);
                if let (Some(high), Some(low)) = (hex(bytes[at + 1]), hex(bytes[at + 2])) {
                    out.push((high * 16 + low) as u8);
                    at += 3;
                    continue;
                }
                out.push(bytes[at]);
            }
            b'+' => out.push(b' '),
            byte => out.push(byte),
        }
        at += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// The name of a line this version does not read: what its link says after
/// `#`, else the link's kind. Never the link itself, which `list` would print:
/// it holds the password or the id the line is used with.
fn fragment_label(raw: &str) -> String {
    let Some((scheme, rest)) = raw.split_once("://") else {
        return raw.chars().take(40).collect();
    };
    rest.rsplit_once('#')
        // an olcrtc:// line has its key there, and its name after `$`
        .filter(|_| scheme != "olcrtc")
        .map(|(_, tag)| form_unescape(tag).trim().to_string())
        .or_else(|| {
            rest.rsplit_once('$')
                .map(|(_, tag)| tag.trim().to_string())
                .filter(|_| scheme == "olcrtc")
        })
        .filter(|tag| !tag.is_empty())
        .unwrap_or_else(|| format!("{scheme}://\u{2026}"))
}

fn parse_vless(raw: &str) -> Result<VlessLine, String> {
    let share = split_share(raw, "vless://", false).map_err(|why| format!("vless line: {why}"))?;
    let transport =
        gl_links::share::transport_name(share.query.get("type").map_or("tcp", String::as_str));
    let transport = match transport.as_str() {
        "" | "tcp" | "raw" => "tcp".to_string(),
        "xhttp" => "xhttp".to_string(),
        other => return Err(format!("transport not supported: vless over {other}")),
    };
    let value = |key: &str| share.query.get(key).map_or("", String::as_str);
    if let Some(why) = gl_links::share::params_refusal(&transport, value) {
        return Err(format!("vless line: {why}"));
    }
    let label = if share.label.is_empty() {
        share.host.clone()
    } else {
        share.label
    };
    let _ = share.user;
    Ok(VlessLine {
        host: share.host,
        port: share.port,
        transport,
        label,
    })
}

fn parse_hy2(raw: &str) -> Result<Hy2Line, String> {
    let scheme = if raw.starts_with("hysteria2://") {
        "hysteria2://"
    } else {
        "hy2://"
    };
    let share = split_share(raw, scheme, true).map_err(|why| format!("hysteria2 line: {why}"))?;
    if gl_links::share::uncarried_mask(share.query.get("fm").map_or("", String::as_str)) {
        return Err(format!(
            "hysteria2 line: {}",
            gl_links::share::UNCARRIED_MASK
        ));
    }
    let relay = gl_links::share::link_relay(
        share.query.get("relay").map(String::as_str),
        share.query.get("fm").map_or("", String::as_str),
    )
    .map_err(|why| format!("hysteria2 line: {why}"))?;
    let label = if share.label.is_empty() {
        share.host.clone()
    } else {
        share.label
    };
    let _ = share.user;
    Ok(Hy2Line {
        host: share.host,
        port: share.port,
        label,
        relayed: relay.is_some(),
    })
}

/// Countries keep first-appearance order; a line with no country is reachable
/// by its label or index but is in no group.
pub fn group_by_country(entries: &[Entry]) -> Vec<(String, Vec<&Entry>)> {
    let mut groups: Vec<(String, Vec<&Entry>)> = Vec::new();
    for entry in entries {
        if entry.country.is_empty() {
            continue;
        }
        if let Some(group) = groups.iter_mut().find(|(name, _)| *name == entry.country) {
            group.1.push(entry);
        } else {
            groups.push((entry.country.clone(), vec![entry]));
        }
    }
    groups
}

/// The countries that can be connected, in the list's order.
pub fn countries(entries: &[Entry]) -> Vec<String> {
    group_by_country(entries)
        .into_iter()
        .filter(|(_, group)| group.iter().any(|entry| entry.connectable()))
        .map(|(country, _)| country)
        .collect()
}

/// A country's lines with the relay ones after every direct line, and so
/// before a room that follows them; the list's own order otherwise.
fn relays_after_direct(group: Vec<&Entry>) -> Vec<&Entry> {
    let (relays, mut ordered): (Vec<&Entry>, Vec<&Entry>) = group
        .into_iter()
        .partition(|entry| entry.kind == Kind::Relay);
    let after = ordered
        .iter()
        .rposition(|entry| !matches!(entry.kind, Kind::Unsupported | Kind::Olcrtc | Kind::Relay))
        .map_or(0, |at| at + 1);
    ordered.splice(after..after, relays);
    ordered
}

/// A selector is an index, an exact label or a country. Nothing is guessed.
pub fn select<'a>(entries: &'a [Entry], selector: &str) -> Result<Vec<&'a Entry>, String> {
    let selector = selector.trim();
    if selector.is_empty() {
        return Err("no such location: empty selector".to_string());
    }
    if entries.is_empty() {
        return Err(format!(
            "no such location: {selector:?}; the lists have no lines now"
        ));
    }
    if let Ok(index) = selector.parse::<usize>() {
        return entries
            .get(index.wrapping_sub(1))
            .map(|entry| vec![entry])
            .ok_or_else(|| {
                format!(
                    "no such location: number {index}; the last line of `ghostlane list` is {}",
                    entries.len()
                )
            });
    }
    let labels: Vec<&Entry> = entries.iter().filter(|e| e.label == selector).collect();
    if labels.len() == 1 {
        return Ok(labels);
    }
    if labels.len() > 1 {
        return Err(format!(
            "no such location: {} lines are named {selector:?}, pick one by its number in `ghostlane list`",
            labels.len()
        ));
    }
    for (country, group) in group_by_country(entries) {
        if country.eq_ignore_ascii_case(selector) {
            return Ok(relays_after_direct(group));
        }
    }
    if selector.contains("://") {
        return Err(
            "no such location: this is a link; add it first with `ghostlane add`, then connect it by its name"
                .to_string(),
        );
    }
    let countries = countries(entries);
    Err(if countries.is_empty() {
        // no name here says a country, so there is none to offer
        format!(
            "no such location: {selector:?}; pick a line by its name or its number in `ghostlane list`"
        )
    } else {
        format!(
            "no such location: {selector:?}; countries: {}; or a name or a number from `ghostlane list`",
            countries.join(" ")
        )
    })
}

/// The app's deep links, `ghostlane://add?url=…` and `ghostlane://add/<raw>`,
/// and the buttons pages write for other apps around a list's address.
pub fn import_payload(source: &str) -> String {
    let text = source.trim();
    let ours = text
        .get(.."ghostlane://".len())
        .is_some_and(|scheme| scheme.eq_ignore_ascii_case("ghostlane://"));
    if !ours {
        return gl_links::list_address_of(text).unwrap_or_else(|| text.to_string());
    }
    let rest = &text["ghostlane://".len()..];
    for host in ["add", "import"] {
        if let Some(asked) = behind(rest, &format!("{host}?")) {
            for pair in asked.split('&') {
                if let Some((key, value)) = pair.split_once('=') {
                    if key.eq_ignore_ascii_case("url") {
                        return form_unescape(value);
                    }
                }
            }
            return text.to_string();
        }
        if let Some(added) = behind(rest, &format!("{host}/")) {
            return gl_links::added_address(added);
        }
    }
    text.to_string()
}

/// What stands behind `prefix` in `text`, the prefix in any case.
fn behind<'a>(text: &'a str, prefix: &str) -> Option<&'a str> {
    text.get(..prefix.len())
        .filter(|head| head.eq_ignore_ascii_case(prefix))
        .map(|_| &text[prefix.len()..])
}

/// A refusal is kept as a cache with no body and the host's headers.
pub fn refused_cache(headers: Headers) -> Cache {
    Cache {
        body: None,
        headers,
        fetched_at: gocompat::time::Timestamp::now(),
    }
}

pub fn first_non_empty(first: &str, second: &str) -> String {
    if first.is_empty() {
        second.to_string()
    } else {
        first.to_string()
    }
}

pub fn mask(url: &str) -> String {
    store::mask_url(url)
}

#[cfg(test)]
mod country_tests {
    use super::*;

    #[test]
    fn the_country_is_the_leading_code_or_else_the_one_flag() {
        for (label, want) in [
            // the code, behind a flag or without one, as before
            ("DE \u{b7} VP8", "DE"),
            ("\u{1f1e9}\u{1f1ea} DE \u{b7} VP8", "DE"),
            ("US|0.13TON/GB", "US"),
            // no code: the flag, wherever it stands
            ("\u{1f1e9}\u{1f1ea} Germany", "DE"),
            ("Germany \u{1f1e9}\u{1f1ea}", "DE"),
            ("\u{26a1}\u{1f1f3}\u{1f1f1}Netherlands", "NL"),
            ("\u{1f1e9}\u{1f1ea} Berlin \u{1f1e9}\u{1f1ea}", "DE"),
            // two different flags are a route, and some flags are no country's
            (
                "\u{1f1f7}\u{1f1fa} EKB \u{b7} Hy2 \u{2192} \u{1f1ea}\u{1f1fa}",
                "",
            ),
            ("\u{1f1f7}\u{1f1fa} \u{2192} \u{1f1e9}\u{1f1ea} Fast", ""),
            ("\u{1f1ea}\u{1f1fa} Europe", ""),
            // half a flag, words and nothing
            ("\u{1f1e9} Germany", ""),
            ("Germany", ""),
            ("de", ""),
            ("", ""),
        ] {
            assert_eq!(country_of(label), want, "{label:?}");
        }
    }

    fn named(names: &[&str]) -> Vec<Entry> {
        let lines: Vec<String> = names
            .iter()
            .map(|name| format!("hy2://pw@203.0.113.9:443#{name}"))
            .collect();
        entries("u", &lines)
    }

    #[test]
    fn a_line_named_by_its_flag_is_connected_by_its_country() {
        let all = named(&[
            "\u{1f1e9}\u{1f1ea} Germany",
            "\u{1f1f3}\u{1f1f1} Netherlands",
        ]);
        let found = select(&all, "de").expect("the line of Germany");
        assert_eq!(found.len(), 1);
        assert_eq!(found[0].label, "\u{1f1e9}\u{1f1ea} Germany");
        assert_eq!(
            select(&all, "XX").expect_err("no XX"),
            "no such location: \"XX\"; countries: DE NL; or a name or a number from `ghostlane list`"
        );
    }

    #[test]
    fn no_empty_list_of_countries_is_offered() {
        let why = select(&named(&["one", "two"]), "DE").expect_err("no DE");
        assert_eq!(
            why,
            "no such location: \"DE\"; pick a line by its name or its number in `ghostlane list`"
        );
        // a link is a credential, and is not printed back
        let why = select(&named(&["one"]), "hy2://pw@203.0.113.9:443").expect_err("a link");
        assert!(
            why.contains("ghostlane add") && !why.contains("pw@"),
            "{why}"
        );
        // a country whose lines this version cannot connect is not offered
        let lines = vec!["trojan://pw@203.0.113.9:443#DE x".to_string()];
        assert!(countries(&entries("u", &lines)).is_empty());
    }

    /// `list` prints the name: the link of a line this version does not read
    /// was printed whole there, password and all.
    #[test]
    fn a_line_that_is_not_read_has_a_name_and_never_its_link() {
        let secret = "s3cret";
        for (raw, want) in [
            (
                format!("trojan://{secret}@203.0.113.9:443#DE%20fast"),
                "DE fast",
            ),
            (format!("ss://{secret}@203.0.113.9:443"), "ss://\u{2026}"),
            (
                format!("vless://{secret}@203.0.113.9:443?type=grpc"),
                "vless://\u{2026}",
            ),
            (format!("olcrtc://crypt1/{secret}"), "olcrtc://\u{2026}"),
            (
                format!("olcrtc://nobody?dc@room#{secret}$DE \u{b7} x"),
                "DE \u{b7} x",
            ),
            (
                "a note of the provider".to_string(),
                "a note of the provider",
            ),
        ] {
            let entry = entries("u", &[raw]).remove(0);
            assert!(!entry.connectable());
            assert_eq!(entry.label, want);
        }
        assert_eq!(
            entries("u", &["a note".to_string()])[0].problem,
            "not a link"
        );
    }
}

#[cfg(test)]
mod envelope_tests {
    use super::*;

    #[test]
    fn a_button_made_for_another_app_gives_its_lists_address() {
        let list = "https://sub.example/s/Abc?format=raw";
        for link in [
            format!("happ://add/{list}"),
            "clash://install-config?url=https%3A%2F%2Fsub.example%2Fs%2FAbc%3Fformat%3Draw&name=x"
                .to_string(),
            format!("ghostlane://add/{list}"),
        ] {
            assert_eq!(import_payload(&link), list, "{link}");
        }
        assert_eq!(import_payload("happ://crypt5/abc"), "happ://crypt5/abc");
    }
}

#[cfg(test)]
mod blocked_tests {
    use super::*;

    #[test]
    fn a_blocked_device_has_words_of_its_own() {
        assert_eq!(
            refusal_text(REFUSAL_BLOCKED, ""),
            "Your provider has blocked this device. Ask your provider."
        );
        assert_eq!(refusal_text(REFUSAL_BLOCKED, "Lab: no"), "Lab: no");
    }
}

#[cfg(test)]
mod dion_tests {
    use super::*;

    #[test]
    fn a_dion_line_keeps_its_room_slug_or_link() {
        let key = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        for room in ["abc-def-ghi", "https://dion.vc/event/abc-def-ghi"] {
            let raw = format!("olcrtc://dion?vp8channel@{room}#{key}$DE · olcRTC · DION");
            let line = parse_olcrtc(&raw).expect("a DION line");
            assert_eq!(line.provider, "dion");
            assert_eq!(line.transport, "vp8channel");
            assert_eq!(line.room, room);
        }
        assert!(normalize_provider("zoom").is_none());
    }
}

#[cfg(test)]
mod ktalk_tests {
    use super::*;

    #[test]
    fn a_ktalk_line_keeps_its_room_with_or_without_the_scheme() {
        let key = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        for room in [
            "acme.ktalk.ru/abcdefghijkl",
            "https://acme.ktalk.ru/abcdefghijkl",
        ] {
            let raw = format!("olcrtc://ktalk?datachannel@{room}#{key}$DE · olcRTC · Talk");
            let line = parse_olcrtc(&raw).expect("a Kontur Talk line");
            assert_eq!(line.provider, "ktalk");
            assert_eq!(line.transport, "datachannel");
            assert_eq!(line.room, room);
        }
        assert_eq!(normalize_provider("ktalk").as_deref(), Some("ktalk"));
        assert!(normalize_provider("kontur").is_none());
    }
}

#[cfg(test)]
mod vkteams_tests {
    use super::*;

    #[test]
    fn a_vkteams_line_keeps_its_room() {
        let key = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        for room in [
            "https://calls.myteam.mail.ru/join/abcdefghijkl",
            "abcdefghijkl",
        ] {
            let raw = format!("olcrtc://vkteams?vp8channel@{room}#{key}$DE · olcRTC · Teams");
            let line = parse_olcrtc(&raw).expect("a VK Teams line");
            assert_eq!(line.provider, "vkteams");
            assert_eq!(line.transport, "vp8channel");
            assert_eq!(line.room, room);
        }
        assert_eq!(normalize_provider("vkteams").as_deref(), Some("vkteams"));
        assert_eq!(normalize_provider(" MyTeam ").as_deref(), Some("vkteams"));
        assert!(normalize_provider("vkt").is_none());
    }
}

#[cfg(test)]
mod module_tests {
    use super::*;

    const KEY: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn a_room_the_engine_has_no_way_into_is_listed_and_not_offered() {
        for (line, name, problem) in [
            (
                "telemost?vp8channel@1",
                "telemost",
                "Telemost rooms are no longer carried",
            ),
            (
                "yandex?vp8channel@1",
                "telemost",
                "Telemost rooms are no longer carried",
            ),
            (
                "wbstream?datachannel@r",
                "wbstream",
                "WB Stream rooms are no longer carried",
            ),
            (
                "mtslink?seichannel@r",
                "mtslink",
                "the SEI lane is no longer carried",
            ),
        ] {
            let entry = entries("u", &[format!("olcrtc://{line}#{KEY}$DE \u{b7} x")]).remove(0);
            assert_eq!(entry.kind, Kind::Olcrtc, "{line}");
            assert_eq!(entry.label, "DE \u{b7} x", "{line}");
            assert_eq!(
                entry.olcrtc.as_ref().map(|l| l.provider.as_str()),
                Some(name),
                "{line}"
            );
            assert_eq!(entry.problem, problem, "{line}");
            assert!(!entry.connectable(), "{line}");
        }
        for name in [
            "jitsi",
            "salutejazz",
            "vkcalls",
            "mtslink",
            "dion",
            "ktalk",
            "vkteams",
            "bitrix24",
        ] {
            let entry = entries("u", &[format!("olcrtc://{name}?vp8channel@r#{KEY}$DE")]).remove(0);
            assert!(entry.connectable(), "{name}: {}", entry.problem);
        }
    }

    /// One test holds the slot from start to end: it is the process's.
    #[test]
    fn a_line_of_a_provider_the_module_takes_is_a_room_and_without_one_it_is_refused_as_before() {
        let raw = format!("olcrtc://example?datachannel@room-1#{KEY}$DE · Example");
        install_module_probe(None);
        let lines = vec![raw.clone()];
        let refused = entries("u", &lines);
        assert_eq!(refused[0].kind, Kind::Unsupported);
        assert_eq!(refused[0].problem, "olcrtc:// is not supported");
        assert!(!is_carried("example"));
        assert!(is_carried("dion"));

        install_module_probe(Some(Box::new(|name| name == "example")));
        let taken = entries("u", &lines);
        assert_eq!(taken[0].kind, Kind::Olcrtc);
        let line = taken[0].olcrtc.as_ref().expect("a room");
        assert_eq!(line.provider, "example");
        assert_eq!(line.transport, "datachannel");
        assert_eq!(line.room, "room-1");
        assert!(!is_carried("example"), "still not the program's own");
        // The probe is asked about a plain name only, and only the names it takes.
        let other = format!("olcrtc://other?datachannel@r#{KEY}");
        assert_eq!(entries("u", &[other])[0].kind, Kind::Unsupported);
        assert!(!module_accepts("../example"));
        assert!(!module_accepts(""));
        install_module_probe(None);
    }
}

#[cfg(test)]
mod bitrix24_tests {
    use super::*;

    #[test]
    fn a_bitrix24_line_keeps_its_room() {
        let key = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        for room in [
            "acme.bitrix24.ru/abcd1234",
            "https://acme.bitrix24.ru/video/abcd1234",
        ] {
            let raw = format!("olcrtc://bitrix24?datachannel@{room}#{key}$DE · olcRTC · Bitrix24");
            let line = parse_olcrtc(&raw).expect("a Bitrix24 line");
            assert_eq!(line.provider, "bitrix24");
            assert_eq!(line.transport, "datachannel");
            assert_eq!(line.room, room);
        }
        assert_eq!(normalize_provider("bitrix24").as_deref(), Some("bitrix24"));
        assert_eq!(
            normalize_provider(" Bitrix24 ").as_deref(),
            Some("bitrix24")
        );
        assert!(normalize_provider("bitrix").is_none());
    }
}

#[cfg(test)]
mod address_tests {
    use super::*;

    #[test]
    fn a_relay_line_is_shown_as_one_and_tried_after_the_direct_ones() {
        let lines = [
            "hy2://pw@192.0.2.1:443?relay=dion:room-abc#DE relay",
            "hy2://pw@192.0.2.1:443#DE hy2",
            "vless://u@192.0.2.1:443?security=none#DE vless",
            "olcrtc://dion?vp8channel@room-1#0000000000000000000000000000000000000000000000000000000000000000$DE room",
            "hy2://pw@192.0.2.1:443?relay=other:room-abc#FR",
        ]
        .map(String::from);
        let entries = entries("u", &lines);
        assert_eq!(entries[0].kind.as_str(), "relay");
        assert!(entries[0].connectable(), "{}", entries[0].problem);
        assert!(!entries[4].connectable());
        assert!(
            entries[4].problem.contains("relay"),
            "{}",
            entries[4].problem
        );
        assert!(entries[3].connectable(), "{}", entries[3].problem);
        let picked: Vec<&str> = select(&entries, "DE")
            .expect("a country")
            .iter()
            .map(|entry| entry.label.as_str())
            .collect();
        assert_eq!(picked, ["DE hy2", "DE vless", "DE relay", "DE room"]);
    }

    fn one(raw: &str) -> Entry {
        entries("u", &[raw.to_string()]).remove(0)
    }

    /// This list's own parser, not `gl-links`': what `list` shows and `connect`
    /// takes.
    #[test]
    fn a_line_is_listed_as_it_can_be_connected() {
        let base = "vless://u@192.0.2.1:443?security=tls&sni=s";
        let mask = "fm=%7B%22tcp%22%3A%5B%7B%22type%22%3A%22sudoku%22%7D%5D%7D";
        let listed = |raw: String| entries("u", &[raw]).remove(0);
        assert!(listed(format!("{base}&type=splithttp")).connectable());
        assert!(listed(format!("{base}&{mask}"))
            .problem
            .contains("finalmask"));
        let udp = "fm=%7B%22udp%22%3A%5B%7B%22type%22%3A%22sudoku%22%7D%5D%7D";
        let hysteria = listed(format!("hy2://pw@192.0.2.1:443?{udp}"));
        assert!(
            hysteria.problem.contains("finalmask"),
            "{}",
            hysteria.problem
        );
    }

    #[test]
    fn a_slash_or_hysteria2s_own_port_forms_are_read() {
        for (raw, host, port) in [
            (
                "vless://u@example.com:443/?security=reality",
                "example.com",
                443,
            ),
            ("hysteria2://pw@example.com:443/?sni=s", "example.com", 443),
            ("hy2://pw@example.com", "example.com", 443),
            ("hy2://pw@example.com/?sni=s", "example.com", 443),
            ("hy2://pw@192.0.2.1:8443,20000-50000/", "192.0.2.1", 8443),
            ("hy2://pw@192.0.2.1:20000-50000", "192.0.2.1", 20000),
            ("hy2://pw@[2001:db8::1]", "2001:db8::1", 443),
            ("hy2://pw@[2001:db8::1]:8443/", "2001:db8::1", 8443),
        ] {
            let entry = one(raw);
            assert!(entry.connectable(), "{raw}: {}", entry.problem);
            let got = entry
                .vless
                .map(|line| (line.host, line.port))
                .or(entry.hy2.map(|line| (line.host, line.port)));
            assert_eq!(got, Some((host.to_string(), port)), "{raw}");
        }
    }

    #[test]
    fn a_path_or_a_missing_port_is_still_refused() {
        for raw in [
            "vless://u@example.com:443/path",
            "vless://u@example.com:443//",
            "vless://u@example.com/",
            "vless://u@example.com:443,8443",
            "hy2://pw@example.com:443/path",
            "hy2://pw@example.com/path",
            "hy2://pw@example.com:443,x",
            "hy2://pw@example.com:",
            "hy2://pw@[2001:db8::1]x",
            "hy2://pw@",
        ] {
            assert!(!one(raw).connectable(), "{raw}");
        }
    }
}

#[cfg(test)]
mod server_key_tests {
    use super::*;

    #[test]
    fn a_line_keeps_its_server_key_and_a_bad_one_is_no_line() {
        let (key, pin) = ("0a".repeat(32), "a1".repeat(32));
        let line = |tail: &str| format!("olcrtc://jitsi?datachannel@room#{key}{tail}$DE");
        let read = |tail: &str| parse_olcrtc(&line(tail)).map(|l| l.server_key);
        assert_eq!(read(""), Some(String::new()));
        assert_eq!(read(&format!("%server-key={pin}")), Some(pin.clone()));
        assert_eq!(read("%server-key=abc"), None);
        let shared = format!("olcrtc://jitsi?vp8channel<vp8-fps=30>@room#{key}");
        assert!(parse_olcrtc(&shared).is_some(), "as the apps share it");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "55555555-5555-5555-5555-555555555555";

    fn line(host: &str) -> String {
        format!("vless://{ID}@{host}:443?security=tls&type=tcp&encryption=none#a%E2%80%AEb")
    }

    #[test]
    fn a_fetched_line_may_not_name_this_machine_and_a_typed_one_may() {
        let lines = vec![line("127.0.0.1")];
        let fetched = entries("https://lists.example.test/a", &lines);
        assert!(!fetched[0].problem.is_empty());
        assert_eq!(fetched[0].label, "ab");
        let typed = entries("inline:x", &lines);
        assert!(typed[0].problem.is_empty(), "{}", typed[0].problem);
    }
}

#[cfg(test)]
mod list_words_tests {
    use super::*;

    #[test]
    fn a_lists_comment_lines_are_no_servers() {
        let body =
            b"#profile-title: Example\n  ## name: DE\nvless://a@203.0.113.9:443#DE\n# note\n";
        assert_eq!(decode_body(body, None), ["vless://a@203.0.113.9:443#DE"]);
    }

    #[test]
    fn a_closed_list_is_told_in_the_words_of_gl_links() {
        for (kind, said) in [
            ("ended", "This list has ended. Ask your provider."),
            (
                "traffic",
                "This list's traffic is used up. Ask your provider.",
            ),
            ("paused", "Your provider has paused this list."),
            (
                "suspended",
                "Your provider has closed access to this list. Ask your provider.",
            ),
        ] {
            assert_eq!(refusal_text(kind, ""), said);
        }
        assert_eq!(refusal_text(REFUSAL_NONE, ""), "");
    }
}
