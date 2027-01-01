//! Share links: `vless://` (TCP or XHTTP) and `hysteria2://` / `hy2://`, as
//! the CLI's Go `share.go` reads them.

use std::fmt;

use serde::Serialize;
use serde_json::{Map, Value};

use crate::configs::{masks_of, Masks, PortHop};
use crate::masks::{fragment_of_link, noise_of_link, UdpNoise};
use crate::native::NativeLine;
use crate::text::{parse_query, percent_decode, query_value, truthy, url_decode};
use crate::xhttp;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Transport {
    pub kind: String,
    pub path: String,
    pub host: String,
    pub mode: String,
    /// XHTTP's `extra` object as compact JSON.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub extra: Option<String>,
}

impl Transport {
    fn tcp() -> Transport {
        Transport {
            kind: "tcp".to_string(),
            path: String::new(),
            host: String::new(),
            mode: String::new(),
            extra: None,
        }
    }
}

/// The HTTP header a TCP line is disguised as (`headerType=http`), the app's
/// `HttpDisguise`. Empty lists leave the core's own.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct HttpDisguise {
    pub hosts: Vec<String>,
    pub paths: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct VlessLine {
    pub uuid: String,
    pub host: String,
    pub port: i32,
    pub sni: String,
    #[serde(rename = "publicKey")]
    pub public_key: String,
    #[serde(rename = "shortID")]
    pub short_id: String,
    pub fingerprint: String,
    pub flow: String,
    pub transport: Transport,
    pub label: String,
    pub plain: bool,
    pub insecure: bool,
    /// Xray's VLESS Encryption as the link writes it, case kept; empty for a
    /// line without it. A value the core cannot read is kept too, so that the
    /// line is refused and never dialled without it.
    #[serde(skip_serializing_if = "String::is_empty")]
    pub encryption: String,
    /// The header of a TCP line.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub disguise: Option<HttpDisguise>,
    /// Reality's `spx`, an absolute path.
    #[serde(rename = "spiderX", skip_serializing_if = "Option::is_none")]
    pub spider_x: Option<String>,
    /// Reality's `pqv`, the server's ML-DSA-65 key.
    #[serde(rename = "mldsa65Verify", skip_serializing_if = "Option::is_none")]
    pub mldsa65_verify: Option<String>,
    /// `pcs` of an ordinary TLS line, as the link writes it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub pin: Option<String>,
    /// `vcn` of an ordinary TLS line.
    #[serde(rename = "verifyName", skip_serializing_if = "Option::is_none")]
    pub verify_name: Option<String>,
    /// The ALPN of an ordinary TLS line.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub alpn: Vec<String>,
    /// The mask that cuts the line's first bytes (`masks`).
    #[serde(skip_serializing_if = "Option::is_none")]
    pub fragment: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Hy2Line {
    pub password: String,
    pub host: String,
    pub port: i32,
    pub sni: String,
    #[serde(rename = "obfsPassword")]
    pub obfs_password: String,
    #[serde(rename = "pinSHA256")]
    pub pin_sha256: String,
    pub insecure: bool,
    pub label: String,
    /// The password is Gecko's and not Salamander's: `obfs=gecko`. A server of
    /// one does not understand a client of the other.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub gecko: bool,
    /// The server's ports to hop through; none for the one port.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub hop: Option<PortHop>,
    /// The relay the line goes through; none for one that goes straight to the server.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub relay: Option<Relay>,
    /// Datagrams of noise before the line's own.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub noise: Option<UdpNoise>,
    /// `vcn`: the names the server's certificate may be for, comma separated.
    #[serde(rename = "verifyName", skip_serializing_if = "Option::is_none")]
    pub verify_name: Option<String>,
}

/// The relay of a Hysteria 2 line, the app's `Relay`: the core asks `service`
/// for one at each dial, with `room`, as secret as the line's password.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Relay {
    pub service: String,
    pub room: String,
}

/// The services this version knows.
const RELAY_SERVICES: [&str; 1] = ["dion"];
const RELAY_ROOM_LENGTH: usize = 512;

impl Relay {
    /// `service` by its name in any case and `room` as it is written; none for a
    /// service not known, and for a room that is empty, longer than 512
    /// characters or holds a space or a control character.
    pub(crate) fn of(service: &str, room: &str) -> Option<Relay> {
        let service = service.to_lowercase();
        let carried = RELAY_SERVICES.contains(&service.as_str())
            && !room.is_empty()
            && room.chars().count() <= RELAY_ROOM_LENGTH
            && !room.chars().any(|c| c.is_whitespace() || c.is_control());
        carried.then(|| Relay {
            service,
            room: room.to_string(),
        })
    }
}

/// The app's words for a line that asks for a relay it cannot be given.
pub const UNCARRIED_RELAY: &str =
    "the link asks for a relay the app does not know, or names no room for it, and a line that went past the relay is not dialled";

/// A link's relay: its own `relay=service:room`, else the one `fm=` asks for.
/// An error is the refusal of the line.
pub fn link_relay(asked: Option<&str>, fm: &str) -> Result<Option<Relay>, &'static str> {
    let Some(asked) = asked else {
        return Ok(link_masks(fm, true, true).and_then(|masks| masks.relay));
    };
    let (service, room) = asked.split_once(':').unwrap_or((asked, ""));
    Relay::of(service, room).map(Some).ok_or(UNCARRIED_RELAY)
}

/// The app's words for a line whose server asks for a mask nobody here carries.
pub const UNCARRIED_MASK: &str =
    "the link asks for a disguise (finalmask) the app does not carry, and the server would not understand a line without it";

/// The app's words for a line whose XHTTP `extra` cannot be read.
pub const UNREADABLE_EXTRA: &str =
    "the link's XHTTP settings (extra) are not a JSON object the app can read, and the server would not understand a line without them";

/// The app's words for a line disguised in a way nobody here carries.
pub const UNCARRIED_HEADER: &str =
    "the link asks for a header disguise (headerType) the app does not carry, and the server would not understand a line without it";

/// The longest value of a link that is read into a config, the longest `extra`
/// object, and how deep one may go: the app's bounds.
const MAX_VALUE: usize = 2048;
const MAX_EXTRA: usize = 16_384;
const MAX_EXTRA_DEPTH: i32 = 16;

/// A length as the app counts it, in UTF-16 units.
fn length(text: &str) -> usize {
    text.encode_utf16().count()
}

/// XHTTP's `extra` as the core takes it: none for none and for one with
/// nothing in it, an error when it is no object or cannot be carried. Some
/// links percent-encode it twice.
fn xhttp_extra(written: &str, mode: &str, plain: bool) -> Result<Option<String>, &'static str> {
    if written.trim().is_empty() {
        return Ok(None);
    }
    let said = object_of(written)
        .or_else(|| object_of(&percent_decode(written)))
        .ok_or(UNREADABLE_EXTRA)?;
    xhttp::held(&said, mode, plain)
}

/// `text` as a JSON object; none when it is none, too long or too deep.
fn object_of(text: &str) -> Option<Map<String, Value>> {
    if length(text) > MAX_EXTRA || depth_of(text) > MAX_EXTRA_DEPTH {
        return None;
    }
    match serde_json::from_str(text) {
        Ok(Value::Object(object)) => Some(object),
        _ => None,
    }
}

/// How many objects and arrays stand inside one another at most.
fn depth_of(text: &str) -> i32 {
    let (mut depth, mut deepest) = (0i32, 0i32);
    let (mut quoted, mut escaped) = (false, false);
    for c in text.chars() {
        match c {
            _ if escaped => escaped = false,
            '\\' if quoted => escaped = true,
            '"' => quoted = !quoted,
            _ if quoted => {}
            '{' | '[' => {
                depth += 1;
                deepest = deepest.max(depth);
            }
            '}' | ']' => depth -= 1,
            _ => {}
        }
    }
    deepest
}

fn comma_list(text: &str) -> Vec<String> {
    text.split(',')
        .map(str::trim)
        .filter(|part| !part.is_empty())
        .map(str::to_string)
        .collect()
}

/// What a link's `headerType` asks of a TCP line.
fn header_of(kind: &str, host: &str, path: &str) -> Result<Option<HttpDisguise>, &'static str> {
    match kind.trim().to_lowercase().as_str() {
        "" | "none" => Ok(None),
        // The core refuses a line break in a head, and a head of any length is no head.
        "http"
            if [host, path]
                .iter()
                .all(|text| length(text) <= MAX_VALUE && !text.chars().any(char::is_control)) =>
        {
            Ok(Some(HttpDisguise {
                hosts: comma_list(host),
                paths: comma_list(path),
            }))
        }
        _ => Err(UNCARRIED_HEADER),
    }
}

/// Whether a VLESS link asks for no protection at all: neither Reality's key
/// nor TLS.
fn is_plain<'a>(value: impl Fn(&str) -> &'a str) -> bool {
    value("pbk").is_empty() && value("security").trim().eq_ignore_ascii_case("none")
}

/// Whether a VLESS link over `transport` runs over QUIC: XHTTP does where h3 is
/// all its TLS offers.
fn over_quic<'a>(transport: &str, value: impl Fn(&str) -> &'a str) -> bool {
    transport == "xhttp"
        && value("pbk").is_empty()
        && !is_plain(&value)
        && comma_list(value("alpn")) == ["h3"]
}

/// Why a VLESS link over `transport` (`tcp` or `xhttp`) is not dialled for its
/// masks, its XHTTP settings or its header, or nothing. `value` reads the
/// link's query by a lower-case key.
pub fn params_refusal<'a>(
    transport: &str,
    value: impl Fn(&str) -> &'a str,
) -> Option<&'static str> {
    if link_masks(value("fm"), false, over_quic(transport, &value)).is_none() {
        return Some(UNCARRIED_MASK);
    }
    match transport {
        "xhttp" => xhttp_extra(value("extra"), value("mode"), is_plain(&value)).err(),
        "tcp" => header_of(value("headertype"), value("host"), value("path")).err(),
        _ => None,
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Refusal {
    NotVless,
    NotHy2,
    UnsupportedTransport(String),
    Line(String),
}

impl Refusal {
    /// The stable words a refusal is written with in the vectors.
    pub fn text(&self) -> String {
        match self {
            Refusal::NotVless => "not a vless:// line".to_string(),
            Refusal::NotHy2 => "not a hysteria2:// line".to_string(),
            Refusal::UnsupportedTransport(t) => format!("transport not supported: {t}"),
            Refusal::Line(why) => why.clone(),
        }
    }
}

struct Parts {
    userinfo: String,
    host: String,
    port: i32,
    query: Vec<(String, String)>,
    tag: String,
    /// Hysteria 2's list of ports as the authority writes it; none for one port.
    port_list: Option<String>,
}

/// A transport's name as the app writes it: Xray and sing-box each take a
/// second name for three of them.
pub fn transport_name(written: &str) -> String {
    match written.trim().to_lowercase().as_str() {
        "websocket" => "ws".to_string(),
        "splithttp" => "xhttp".to_string(),
        "gun" => "grpc".to_string(),
        other => other.to_string(),
    }
}

/// The masks of the link's `fm=`, the `finalmask` of Xray as JSON, read as a
/// config's are; text that is no JSON object asks for none. None when the
/// server asks for one that is not carried.
fn link_masks(fm: &str, hysteria: bool, quic: bool) -> Option<Masks> {
    let finalmask = match serde_json::from_str(fm) {
        Ok(Value::Object(finalmask)) => finalmask,
        _ => Map::new(),
    };
    masks_of(&finalmask, hysteria, quic)
}

/// Whether a Hysteria 2 link's `fm=` asks for a mask that is not carried
/// ([`params_refusal`] says it of VLESS).
pub fn uncarried_mask(fm: &str) -> bool {
    link_masks(fm, true, true).is_none()
}

/// host:port as a link writes it, cut into the host and the port's text; none
/// where there is no port. One `/` after it is the path a link writer puts
/// before `?`, and no part of the address. Hysteria 2's own scheme lets the
/// port be left out, for 443, or be a list to hop through, of which the first
/// is the line's port.
pub fn cut_host_port(authority: &str, hysteria: bool) -> Option<(&str, &str)> {
    let text = authority.strip_suffix('/').unwrap_or(authority);
    let colon = text.rfind(':');
    // The colons inside an IPv6 address's brackets are not the port's.
    if hysteria && colon <= text.rfind(']') {
        let bare = !text.contains('/') && (!text.contains(']') || text.ends_with(']'));
        return bare.then_some((text, "443"));
    }
    let colon = colon?;
    let port = &text[colon + 1..];
    let port = if hysteria { first_port(port) } else { port };
    Some((&text[..colon], port))
}

/// The first port of a list such as `443,20000-50000`; text that is no such
/// list comes back as it is.
fn first_port(ports: &str) -> &str {
    let list = ports.split(',').all(|item| {
        item.split('-').count() <= 2
            && item
                .split('-')
                .all(|port| port.parse::<u16>().is_ok_and(|port| port > 0))
    });
    match ports.split([',', '-']).next() {
        Some(first) if list => first,
        _ => ports,
    }
}

/// `scheme://userinfo@host:port?query#tag`, the app's `LinkParser.splitLink`.
fn split_link(s: &str, scheme: &str, hysteria: bool) -> Result<Parts, String> {
    let body = s.strip_prefix(scheme).unwrap_or(s);
    let (body, tag) = match body.split_once('#') {
        Some((before, tag)) => (before, url_decode(tag).trim().to_string()),
        None => (body, String::new()),
    };
    // Keys in any case, as the core reads them.
    let (body, query) = match body.split_once('?') {
        Some((before, q)) => (
            before,
            parse_query(q)
                .into_iter()
                .map(|(key, value)| (key.to_lowercase(), value))
                .collect(),
        ),
        None => (body, Vec::new()),
    };
    let at = body.rfind('@').ok_or("no credentials before @")?;
    let (userinfo, host_port) = (&body[..at], &body[at + 1..]);
    let (host, port) = cut_host_port(host_port, hysteria).ok_or("no host:port")?;
    if host.is_empty() {
        return Err("no host:port".to_string());
    }
    let written = host_port.strip_suffix('/').unwrap_or(host_port);
    let port_list = written
        .rsplit_once(':')
        .map(|(_, list)| list)
        .filter(|list| hysteria && !list.contains(']') && list.contains([',', '-']))
        .map(str::to_string);
    let port: i32 = port.parse().map_err(|_| "bad port".to_string())?;
    if !(1..=65535).contains(&port) {
        return Err("bad port".to_string());
    }
    let host = host.trim_matches(['[', ']']);
    if host.is_empty() || userinfo.is_empty() {
        return Err("empty host or credentials".to_string());
    }
    Ok(Parts {
        userinfo: userinfo.to_string(),
        host: host.to_string(),
        port,
        query,
        tag,
        port_list,
    })
}

/// What a connection to a line stands on: the server and its port, who dials,
/// and by which protocol. None for a link that is not read.
///
/// The rest shapes the next connection and leaves this one as it is. Some
/// panels write a part of it anew into every answer: a path for `spx`, and one
/// of several `sni` and `sid`, which is XHTTP's Host too where the link has none.
pub fn connection_of(line: &str) -> Option<String> {
    if let Ok(line) = parse_vless(line) {
        return Some(format!(
            "{:?}",
            (
                (&line.uuid, &line.host, line.port),
                (&line.public_key, line.plain, &line.encryption, &line.flow),
                (&line.transport.kind, &line.transport.path),
                &line.transport.mode,
                xhttp::download_server(line.transport.extra.as_deref()),
            )
        ));
    }
    if let Some(native) = crate::native::parse_native(line) {
        return Some(match native.ok()? {
            NativeLine::Tuic(line) => {
                format!("{:?}", (&line.uuid, &line.password, &line.host, line.port))
            }
            NativeLine::AnyTls(line) => format!(
                "{:?}",
                (&line.password, &line.host, line.port, &line.public_key)
            ),
            NativeLine::WireGuard(line) => format!(
                "{:?}",
                (
                    (&line.private_key, &line.public_key, &line.preshared_key),
                    (&line.host, line.port, &line.addresses),
                    (&line.reserved, &line.amnezia),
                )
            ),
            NativeLine::Masque(line) => format!(
                "{:?}",
                (
                    (&line.user, &line.password, &line.host, line.port),
                    (&line.path, &line.authority, &line.headers, &line.alpn),
                )
            ),
        });
    }
    let line = parse_hy2(line).ok()?;
    Some(format!(
        "{:?}",
        (
            (&line.password, &line.host, line.port),
            (&line.obfs_password, line.gecko),
            (&line.hop, &line.relay),
        )
    ))
}

impl fmt::Display for Refusal {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.text())
    }
}

pub fn parse_vless(line: &str) -> Result<VlessLine, Refusal> {
    let line = line.trim();
    if !line.starts_with("vless://") {
        return Err(Refusal::NotVless);
    }
    let p = split_link(line, "vless://", false)
        .map_err(|why| Refusal::Line(format!("vless line: {why}")))?;
    let q = &p.query;
    let value = |key: &str| query_value(q, key);
    let typ = transport_name(query_value(q, "type"));
    let typ = if typ.is_empty() { "tcp" } else { &typ };
    let mut fingerprint = query_value(q, "fp").to_string();
    if fingerprint.is_empty() {
        fingerprint = "chrome".to_string();
    }
    let mut label = p.tag.clone();
    if label.is_empty() {
        label = p.host.clone();
    }
    let public_key = value("pbk").to_string();
    let (plain, insecure) = if public_key.is_empty() {
        (
            is_plain(value),
            truthy(value("allowinsecure")) || truthy(value("insecure")),
        )
    } else {
        (false, false)
    };
    let mut transport = match typ {
        "tcp" | "raw" => Transport::tcp(),
        "xhttp" => {
            let host = {
                let h = query_value(q, "host");
                if h.is_empty() {
                    query_value(q, "sni").to_string()
                } else {
                    h.to_string()
                }
            };
            let path = {
                let p = query_value(q, "path");
                if p.is_empty() { "/" } else { p }.to_string()
            };
            let mode = {
                let m = query_value(q, "mode");
                if m.is_empty() { "auto" } else { m }.to_string()
            };
            Transport {
                kind: "xhttp".to_string(),
                path,
                host,
                mode,
                extra: None,
            }
        }
        other => return Err(Refusal::UnsupportedTransport(other.to_string())),
    };
    let refused = |why: &str| Refusal::Line(why.to_string());
    let quic = over_quic(&transport.kind, value);
    let masks = link_masks(value("fm"), false, quic).ok_or_else(|| refused(UNCARRIED_MASK))?;
    let mut disguise = None;
    if transport.kind == "xhttp" {
        transport.extra = xhttp_extra(value("extra"), value("mode"), plain).map_err(refused)?;
    } else {
        disguise = header_of(value("headertype"), value("host"), value("path")).map_err(refused)?;
    }
    // What is said of a certificate matters only where there is one to check.
    let certificate = public_key.is_empty() && !plain;
    let reality = !public_key.is_empty();
    let said = |text: &str| Some(text.trim().to_string()).filter(|t| certificate && !t.is_empty());
    let pin = said(
        Some(value("pcs"))
            .filter(|text| !text.trim().is_empty())
            .unwrap_or_else(|| value("pinsha256")),
    );
    let verify_name = said(value("vcn"));
    let alpn = if certificate {
        comma_list(value("alpn"))
    } else {
        Vec::new()
    };
    let spider_x = Some(value("spx"))
        .filter(|path| reality && path.starts_with('/') && length(path) <= MAX_VALUE)
        .map(str::to_string);
    let mldsa65_verify = Some(value("pqv"))
        .filter(|key| reality && !key.trim().is_empty())
        .map(str::to_string);
    // VLESS Encryption is known by its own scheme, and its keys by their case;
    // any other word means a line without it.
    let encryption = Some(query_value(q, "encryption"))
        .filter(|value| value.starts_with("mlkem768x25519plus."))
        .unwrap_or_default()
        .to_string();
    // Vision runs on raw TCP, and an encrypted line carries it on XHTTP too.
    let flow = if transport.kind == "tcp" || !encryption.is_empty() {
        query_value(q, "flow").trim().to_string()
    } else {
        String::new()
    };
    // The link's own word, or else the one `fm=` asks for.
    let fragment = if q.iter().any(|(key, _)| key == "fragment") {
        fragment_of_link(value("fragment"))
    } else {
        masks.fragment
    };
    Ok(VlessLine {
        uuid: p.userinfo,
        host: p.host,
        port: p.port,
        sni: query_value(q, "sni").to_string(),
        public_key,
        short_id: query_value(q, "sid").to_string(),
        fingerprint,
        flow,
        transport,
        label,
        plain,
        insecure,
        encryption,
        disguise,
        spider_x,
        mldsa65_verify,
        pin,
        verify_name,
        alpn,
        fragment,
    })
}

pub fn parse_hy2(line: &str) -> Result<Hy2Line, Refusal> {
    let line = line.trim();
    let scheme = if line.starts_with("hysteria2://") {
        "hysteria2://"
    } else if line.starts_with("hy2://") {
        "hy2://"
    } else {
        return Err(Refusal::NotHy2);
    };
    let p = split_link(line, scheme, true)
        .map_err(|why| Refusal::Line(format!("hysteria2 line: {why}")))?;
    let q = &p.query;
    let label = if p.tag.is_empty() {
        p.host.clone()
    } else {
        p.tag.clone()
    };
    let masks = link_masks(query_value(q, "fm"), true, true)
        .ok_or_else(|| Refusal::Line(UNCARRIED_MASK.to_string()))?;
    // The link's own password goes first, then fm's.
    let link_obfs = Some(query_value(q, "obfs-password")).filter(|o| !o.trim().is_empty());
    let obfs_password = link_obfs.unwrap_or(&masks.obfs).to_string();
    let sni = Some(query_value(q, "sni"))
        .filter(|sni| !sni.is_empty())
        .unwrap_or_else(|| query_value(q, "peer"))
        .to_string();
    // Xray's own share links say it as `pcs`, as on every other line.
    let pin_sha256 = Some(query_value(q, "pinsha256"))
        .filter(|pin| !pin.trim().is_empty())
        .unwrap_or_else(|| query_value(q, "pcs"))
        .to_string();
    let insecure = ["insecure", "allowinsecure", "allow_insecure"]
        .iter()
        .any(|key| truthy(query_value(q, key)));
    // The link's own word, and fm's sizes where it speaks of the same password.
    let said = link_obfs.is_some() && query_value(q, "obfs").trim().eq_ignore_ascii_case("gecko");
    let gecko = !obfs_password.is_empty() && (said || masks.gecko && obfs_password == masks.obfs);
    let asked = q
        .iter()
        .any(|(key, _)| key == "relay")
        .then(|| query_value(q, "relay"));
    let relay =
        link_relay(asked, query_value(q, "fm")).map_err(|why| Refusal::Line(why.to_string()))?;
    // A relay line goes to one port: the relay is asked to reach no other.
    let hop = masks
        .hop
        .or_else(|| PortHop::of(query_value(q, "mport"), ""))
        .or_else(|| {
            p.port_list
                .as_deref()
                .and_then(|list| PortHop::of(list, ""))
        })
        .filter(|_| relay.is_none());
    let noise = if q.iter().any(|(key, _)| key == "noises") {
        noise_of_link(query_value(q, "noises"))
    } else {
        masks.noise
    };
    Ok(Hy2Line {
        password: percent_decode(&p.userinfo),
        host: p.host,
        port: p.port,
        sni,
        obfs_password,
        gecko,
        hop,
        relay,
        noise,
        pin_sha256,
        verify_name: Some(query_value(q, "vcn").trim().to_string()).filter(|name| !name.is_empty()),
        insecure,
        label,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const ENCRYPTION: &str =
        "mlkem768x25519plus.native.0rtt.QJSw0V3u70mgqRGsIpGLfre2psc4D7dLYtWY94D3SVI";

    fn read(query: &str) -> VlessLine {
        parse_vless(&format!("vless://u@192.0.2.1:443?security=none&{query}#E")).expect("a line")
    }

    #[test]
    fn vless_encryption_is_kept_as_the_link_writes_it() {
        assert_eq!(
            read(&format!("encryption={ENCRYPTION}")).encryption,
            ENCRYPTION
        );
        let broken = read("encryption=mlkem768x25519plus.what");
        assert_eq!(broken.encryption, "mlkem768x25519plus.what");
        for other in [
            "",
            "none",
            "auto",
            "aes-128-gcm",
            "mlkem768x25519plus",
            "MLKEM768X25519PLUS.native",
        ] {
            assert_eq!(
                read(&format!("encryption={other}")).encryption,
                "",
                "{other}"
            );
        }
    }

    #[test]
    fn an_encrypted_line_keeps_its_flow_on_xhttp() {
        let flow = |query: String| read(&query).flow;
        for transport in ["tcp", "xhttp"] {
            let query = format!("flow=xtls-rprx-vision&type={transport}&encryption={ENCRYPTION}");
            assert_eq!(flow(query), "xtls-rprx-vision", "{transport}");
        }
        let query = "flow=xtls-rprx-vision&type=xhttp&encryption=none";
        assert_eq!(flow(query.to_string()), "");
    }
}
