//! A list that is not links but whole configs of another client: Xray's JSON,
//! one config or an array of them, sing-box's, or Clash's YAML. Each server in
//! it comes out as a share link, as the app's `ServerConfigs` makes it: the same servers,
//! names and links, held by `vectors/configs.json`. What a link cannot say (a
//! chain through another server, a disguise, mKCP) is left out.

use std::collections::{HashMap, HashSet};

use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use base64::Engine;
use serde_json::{Map, Value};

use crate::caption::{split_caption, written_caption};
use crate::masks::{
    fragment_link_value, fragment_of_freedom, fragment_of_mask, mask_list, noise_of_mask, UdpNoise,
};
use crate::share::Relay;
use crate::text::{percent_encode, MAX_MADE_LINKS};
use crate::{wgconf, yaml};

mod native;

use native::Native;

type Object = Map<String, Value>;

/// The obfuscations of Hysteria 2 a link can say, and none.
const OBFUSCATIONS: [&str; 3] = ["", "salamander", "gecko"];

/// The links of the servers in `text`, or none when it is not a list of configs.
pub fn links_of(text: &str) -> Option<Vec<String>> {
    let body = text.trim();
    // Told apart first: its lines are never links, and one is a private key.
    if let Some(links) = wgconf::links_of_conf(body, "") {
        return Some(links);
    }
    let framed = (body.starts_with('{') && body.ends_with('}'))
        || (body.starts_with('[') && body.ends_with(']'));
    if !framed {
        return clash_links(&yaml::entry(body, "proxies")?);
    }
    let bodies: Vec<Object> = match serde_json::from_str(body).ok()? {
        Value::Array(items) => items.into_iter().filter_map(into_object).collect(),
        other => {
            let object = into_object(other)?;
            // Clash reads its config written as JSON too.
            if !is_config(&object) {
                return clash_links(object.get("proxies")?);
            }
            vec![object]
        }
    };
    let configs: Vec<Config> = bodies
        .iter()
        .filter(|config| is_config(config))
        .map(read_config)
        .collect();
    if configs.is_empty() {
        return None;
    }
    Some(links(&configs))
}

/// An Xray or a sing-box config: it has outbounds, or sing-box's endpoints
/// with a WireGuard among them.
fn is_config(object: &Object) -> bool {
    matches!(object.get("outbounds"), Some(Value::Array(_)))
        || objects(object, "endpoints")
            .iter()
            .any(|endpoint| lower(endpoint, "type") == "wireguard")
}

fn into_object(value: Value) -> Option<Object> {
    match value {
        Value::Object(object) => Some(object),
        _ => None,
    }
}

/// A config of several servers is another client's group ("the fastest of
/// these"); its servers are listed one by one, without those the list also
/// names on their own.
fn links(configs: &[Config]) -> Vec<String> {
    // A name said once for a group stands in the link of each.
    let mut length = 0;
    let mut fits = |link: &String| {
        length += link.len();
        length <= MAX_MADE_LINKS
    };
    let mut taken: HashSet<String> = configs
        .iter()
        .filter_map(|config| match config.servers.as_slice() {
            [only] => Some(only.link("")),
            _ => None,
        })
        .collect();
    let mut out = Vec::new();
    for config in configs {
        if let [only] = config.servers.as_slice() {
            let name = if config.remarks.is_empty() {
                only.name()
            } else {
                &config.remarks
            };
            let link = only.link(&config.described(name, ""));
            if !fits(&link) {
                return out;
            }
            out.push(link);
            continue;
        }
        let mut numbered = 0;
        for server in &config.servers {
            if !taken.insert(server.link("")) {
                continue;
            }
            let named = if !server.name().is_empty() {
                config.described(server.name(), "")
            } else {
                numbered += 1;
                let number = if config.remarks.is_empty() || numbered == 1 {
                    String::new()
                } else {
                    format!(" {numbered}")
                };
                config.described(&config.remarks, &number)
            };
            let link = server.link(&named);
            if !fits(&link) {
                return out;
            }
            out.push(link);
        }
    }
    out
}

/// A server of a config, of either sort of link.
enum Found {
    Shared(Box<Server>),
    Native(Native),
}

impl Found {
    fn name(&self) -> &str {
        match self {
            Found::Shared(server) => &server.name,
            Found::Native(server) => &server.name,
        }
    }

    fn link(&self, name: &str) -> String {
        match self {
            Found::Shared(server) => server.link(name),
            Found::Native(server) => server.link(name),
        }
    }
}

fn shared(server: Option<Server>) -> Vec<Found> {
    server
        .into_iter()
        .map(|server| Found::Shared(Box::new(server)))
        .collect()
}

fn natives(servers: Vec<Native>) -> Vec<Found> {
    servers.into_iter().map(Found::Native).collect()
}

struct Config {
    remarks: String,
    servers: Vec<Found>,
    /// Happ's `meta.serverDescription`, the caption under the server's name.
    description: String,
}

impl Config {
    /// `name` and `number`, with the caption as links carry it:
    /// `?serverDescription=` and the base64 of its UTF-8. The config's own goes
    /// before one that `name` was written with.
    fn described(&self, name: &str, number: &str) -> String {
        let (name, written) = split_caption(name);
        let caption = if self.description.is_empty() {
            &written
        } else {
            &self.description
        };
        if caption.is_empty() {
            format!("{name}{number}")
        } else {
            format!("{name}{number}{}", written_caption(caption))
        }
    }
}

/// More than a caption shows, and no more of a stranger's text than that.
const MAX_DESCRIPTION: usize = 200;

fn read_config(config: &Object) -> Config {
    let outbounds = objects(config, "outbounds");
    let direct = leaving_here(&outbounds);
    let hops: HashSet<String> = outbounds
        .iter()
        .map(|o| xray_hop(o))
        .filter(|hop| !hop.is_empty() && !direct.contains(hop))
        .collect();
    let fragments: HashMap<String, String> =
        outbounds.iter().filter_map(|o| fragmenting(o)).collect();
    let unchained = |o: &Object| {
        let detour = text(o, "detour");
        detour.is_empty() || direct.contains(&detour)
    };
    let mut servers: Vec<Found> = outbounds
        .iter()
        .flat_map(|o| {
            if o.contains_key("protocol") {
                if hops.contains(&xray_hop(o)) || hops.contains(&text(o, "tag")) {
                    Vec::new()
                } else if native::is_xray(o) {
                    natives(native::of_xray(o))
                } else {
                    shared(xray_server(o, fragments.get(&xray_hop(o))))
                }
            } else if !unchained(o) {
                Vec::new()
            } else if native::is_sing_box(o) {
                natives(native::of_sing_box(o))
            } else {
                shared(sing_box_server(o))
            }
        })
        .collect();
    servers.extend(
        objects(config, "endpoints")
            .into_iter()
            .filter(|o| lower(o, "type") == "wireguard" && unchained(o))
            .flat_map(|o| natives(native::of_sing_box(o))),
    );
    Config {
        remarks: text(config, "remarks"),
        servers,
        description: text(obj(config, "meta"), "serverDescription")
            .chars()
            .take(MAX_DESCRIPTION)
            .collect(),
    }
}

/// The tags of the outbounds that send straight out. One that dials through a
/// server itself is a link of a chain, as any server is.
fn leaving_here(outbounds: &[&Object]) -> HashSet<String> {
    let hops: HashMap<String, String> = outbounds
        .iter()
        .filter(|o| text(o, "protocol") == "freedom" || text(o, "type") == "direct")
        .map(|o| {
            let hop = Some(xray_hop(o)).filter(|hop| !hop.is_empty());
            (text(o, "tag"), hop.unwrap_or_else(|| text(o, "detour")))
        })
        .collect();
    // As many steps as there are such outbounds: a circle among them leaves nowhere.
    let leaves = |tag: &&String| {
        std::iter::successors(Some(*tag), |at| hops.get(*at))
            .take(hops.len())
            .any(|at| hops.get(at).is_some_and(String::is_empty))
    };
    hops.keys().filter(leaves).cloned().collect()
}

/// The tag and the fragment of a freedom outbound that only cuts what goes
/// through it: a server that dials through one is no chain, and the cutting is
/// that server's line's. One that sends elsewhere does more than cut, and one
/// with no tag is dialled through by nobody.
fn fragmenting(outbound: &Object) -> Option<(String, String)> {
    let settings = obj(outbound, "settings");
    if text(outbound, "protocol") != "freedom"
        || text(outbound, "tag").is_empty()
        || !xray_hop(outbound).is_empty()
        || !text(settings, "redirect").is_empty()
        || !matches!(text(settings, "proxyProtocol").as_str(), "" | "0")
    {
        return None;
    }
    let fragment = settings
        .get("fragment")
        .and_then(Value::as_object)
        .and_then(fragment_of_freedom)
        .or_else(|| {
            let finalmask = obj(obj(outbound, "streamSettings"), "finalmask");
            masks_of(finalmask, false, false)?.fragment
        })?;
    Some((text(outbound, "tag"), fragment))
}

/// The outbound an Xray outbound dials through, empty for none.
fn xray_hop(outbound: &Object) -> String {
    let dialer = text(
        obj(obj(outbound, "streamSettings"), "sockopt"),
        "dialerProxy",
    );
    if dialer.is_empty() {
        text(obj(outbound, "proxySettings"), "tag")
    } else {
        dialer
    }
}

/// What a VLESS user's `encryption` says: empty for a line without it, the value
/// of Xray's VLESS Encryption as it stands (its keys go by their case), and
/// nothing for one the client does not have.
fn vless_encryption(said: String) -> Option<String> {
    if said.is_empty() || said.eq_ignore_ascii_case("none") {
        Some(String::new())
    } else {
        said.starts_with("mlkem768x25519plus.").then_some(said)
    }
}

/// What a tag says of its server: nothing, when it is the word every config uses.
fn name_of(tag: String) -> String {
    let common = tag == "proxy"
        || ["proxy-", "proxy_", "bal-"]
            .iter()
            .any(|prefix| tag.starts_with(prefix));
    if common {
        String::new()
    } else {
        tag
    }
}

// Xray

fn xray_server(outbound: &Object, dialed_through: Option<&String>) -> Option<Server> {
    let settings = obj(outbound, "settings");
    let at = objects(settings, "vnext")
        .into_iter()
        .next()
        .or_else(|| objects(settings, "servers").into_iter().next())
        .unwrap_or(settings);
    let user = objects(at, "users").into_iter().next().unwrap_or(at);
    let stream = obj(outbound, "streamSettings");
    let hysteria = obj(stream, "hysteriaSettings");
    let protocol = match lower(outbound, "protocol").as_str() {
        "vless" => "vless",
        "vmess" => "vmess",
        "trojan" => "trojan",
        "shadowsocks" => "ss",
        "hysteria" | "hysteria2" => "hysteria2",
        _ => return None,
    };
    let encryption = match protocol {
        "vless" => vless_encryption(text(user, "encryption"))?,
        _ => String::new(),
    };
    if protocol == "hysteria2"
        && [settings, hysteria]
            .iter()
            .any(|o| !matches!(text(o, "version").as_str(), "" | "2"))
    {
        return None;
    }
    let tls = match lower(stream, "security").as_str() {
        "" | "none" => (protocol == "hysteria2").then(|| xray_tls(obj(stream, "tlsSettings"))),
        "tls" => Some(xray_tls(obj(stream, "tlsSettings"))),
        "reality" => {
            let keys = obj(stream, "realitySettings");
            Some(Tls {
                sni: text(keys, "serverName"),
                fingerprint: text(keys, "fingerprint"),
                public_key: filled(text(keys, "publicKey"))
                    .or_else(|| filled(text(keys, "password")))?,
                short_id: text(keys, "shortId"),
                spider_x: text(keys, "spiderX"),
                mldsa65_verify: text(keys, "mldsa65Verify"),
                ..Tls::default()
            })
        }
        _ => return None,
    };
    let transport = if protocol == "hysteria2" {
        Transport::of("tcp")
    } else {
        xray_transport(stream)?
    };
    let hysteria2 = protocol == "hysteria2";
    let over_quic = hysteria2
        || transport.kind == "xhttp"
            && tls
                .as_ref()
                .is_some_and(|tls| tls.public_key.is_empty() && tls.alpn == ["h3"]);
    let masks = masks_of(obj(stream, "finalmask"), hysteria2, over_quic)?;
    let credential = match protocol {
        "vless" | "vmess" => text(user, "id"),
        "hysteria2" => text(hysteria, "auth"),
        _ => text(user, "password"),
    };
    Server {
        protocol,
        name: name_of(text(outbound, "tag")),
        host: text(at, "address"),
        port: port(at, "port")?,
        credential: filled(credential)?,
        method: text(
            user,
            if protocol == "ss" {
                "method"
            } else {
                "security"
            },
        ),
        encryption,
        flow: text(user, "flow"),
        alter_id: text(user, "alterId"),
        obfs: masks.obfs,
        gecko: masks.gecko,
        hop: masks.hop,
        relay: masks.relay,
        fragment: masks
            .fragment
            .or_else(|| dialed_through.cloned())
            .filter(|_| protocol != "hysteria2"),
        noise: masks.noise,
        tls,
        transport,
    }
    .sayable()
}

fn xray_tls(tls: &Object) -> Tls {
    Tls {
        sni: text(tls, "serverName"),
        fingerprint: text(tls, "fingerprint"),
        alpn: texts(tls, "alpn"),
        insecure: flag(tls, "allowInsecure"),
        pin: texts(tls, "pinnedPeerCertSha256").join(","),
        verify_name: texts(tls, "verifyPeerCertByName").join(","),
        ..Tls::default()
    }
}

fn xray_transport(stream: &Object) -> Option<Transport> {
    let settings = |names: &[&str]| {
        names
            .iter()
            .map(|name| obj(stream, &format!("{name}Settings")))
            .find(|o| !o.is_empty())
            .unwrap_or(nothing())
    };
    Some(match lower(stream, "network").as_str() {
        // The core reads `rawSettings` over `tcpSettings`, its older name.
        "" | "tcp" | "raw" => raw_transport(obj(settings(&["raw", "tcp"]), "header"))?,
        "ws" | "websocket" => Transport::at("ws", settings(&["ws"])),
        "httpupgrade" => Transport::at("httpupgrade", settings(&["httpupgrade"])),
        "http" | "h2" => Transport::http(settings(&["http"])),
        "xhttp" | "splithttp" => {
            let by = settings(&["xhttp", "splithttp"]);
            if by
                .values()
                .any(|value| too_deep(value, MAX_XHTTP_DEPTH - 1))
            {
                return None;
            }
            Transport {
                extra: xhttp_extra(by)?,
                ..Transport::at("xhttp", by)
            }
        }
        "grpc" | "gun" => {
            let by = settings(&["grpc"]);
            Transport {
                mode: if flag(by, "multiMode") {
                    "multi".to_string()
                } else {
                    String::new()
                },
                service_name: text(by, "serviceName"),
                authority: text(by, "authority"),
                ..Transport::of("grpc")
            }
        }
        _ => return None,
    })
}

/// A TCP stream as its `header` has it: bare, or disguised as HTTP with the
/// names and paths of its request.
fn raw_transport(header: &Object) -> Option<Transport> {
    match lower(header, "type").as_str() {
        "" | "none" => Some(Transport::of("tcp")),
        "http" => {
            let request = obj(header, "request");
            let names = obj(request, "headers");
            let host = names
                .keys()
                .find(|key| key.eq_ignore_ascii_case("host"))
                .map(|key| texts(names, key))
                .unwrap_or_default();
            Some(Transport {
                host: host.join(","),
                path: texts(request, "path").join(","),
                header_type: "http",
                ..Transport::of("tcp")
            })
        }
        _ => None,
    }
}

/// The deepest XHTTP's settings are read: past the depth a link's `extra` is read at.
const MAX_XHTTP_DEPTH: u32 = 32;

/// XHTTP's settings beyond host, path and mode, as the JSON of a link's
/// `extra`, as the app's `xhttpExtra`: the config's own `extra` when it has
/// one, and otherwise the fields beside them. Empty for none, none for an
/// `extra` that is no object. The map keeps its keys sorted.
fn xhttp_extra(settings: &Object) -> Option<String> {
    let fields = match settings.get("extra") {
        Some(Value::Object(given)) => given.clone(),
        None | Some(Value::Null) => beside(settings),
        Some(_) => return None,
    };
    Some(if fields.is_empty() {
        String::new()
    } else {
        Value::Object(fields).to_string()
    })
}

/// The fields beside host, path and mode. The Host header is the link's
/// `host`, and the core refuses it here.
fn beside(settings: &Object) -> Object {
    let mut rest = settings.clone();
    for key in ["host", "path", "mode", "extra", "headers"] {
        rest.remove(key);
    }
    let mut headers = obj(settings, "headers").clone();
    headers.retain(|name, _| !name.eq_ignore_ascii_case("host"));
    if !headers.is_empty() {
        rest.insert("headers".to_string(), Value::Object(headers));
    }
    rest
}

/// Whether objects and arrays stand more than `levels` inside one another; it
/// looks no further.
fn too_deep(value: &Value, levels: u32) -> bool {
    let mut inner: Box<dyn Iterator<Item = &Value>> = match value {
        Value::Object(object) => Box::new(object.values()),
        Value::Array(items) => Box::new(items.iter()),
        _ => return false,
    };
    levels == 0 || inner.any(|value| too_deep(value, levels - 1))
}

/// What a link can say of Xray's `finalmask`.
pub(crate) struct Masks {
    pub(crate) obfs: String,
    pub(crate) gecko: bool,
    pub(crate) hop: Option<PortHop>,
    pub(crate) relay: Option<Relay>,
    /// A TCP line's fragment, and a QUIC line's noise: the client's own, and
    /// never a reason to refuse.
    pub(crate) fragment: Option<String>,
    pub(crate) noise: Option<UdpNoise>,
}

/// The masks of an Xray `finalmask`, the app's `ServerConfigs.masksOf`; none
/// when one of them is something the server has to know and a link does not
/// say. For Hysteria 2 that is any UDP mask but Salamander, port hopping,
/// noise and a relay of a service that is known (no hop with it); for another
/// line over QUIC, which is XHTTP's over h3, any but hopping and noise. The
/// other lines run over TCP and never meet one.
pub(crate) fn masks_of(finalmask: &Object, hysteria: bool, quic: bool) -> Option<Masks> {
    let mut masks = Masks {
        obfs: String::new(),
        gecko: false,
        hop: None,
        relay: None,
        fragment: None,
        noise: None,
    };
    let mut hop_mask = false;
    let (mut salamander, mut noise_first) = (false, false);
    for mask in objects(finalmask, "udp") {
        let settings = obj(mask, "settings");
        match lower(mask, "type").as_str() {
            "salamander" if quic && !hysteria => return None,
            "salamander" => {
                salamander = true;
                masks.obfs = text(settings, "password");
                masks.gecko = says_sizes(&text(settings, "packetSize"));
            }
            // A mode of local hops alone keeps the port.
            "udphop" => {
                hop_mask = true;
                let mode = lower(settings, "mode");
                if masks.hop.is_none() && (mode.is_empty() || mode.contains("remote")) {
                    masks.hop =
                        PortHop::of(&text(settings, "remotePorts"), &text(settings, "interval"));
                }
            }
            "noise" => {
                if hysteria && masks.noise.is_none() {
                    masks.noise = noise_of_mask(settings);
                    noise_first = !salamander;
                }
            }
            // One relay, of a service that takes a room: `turn`, with its servers, is not carried.
            "relay" if hysteria => {
                if masks.relay.is_some() {
                    return None;
                }
                masks.relay = Some(Relay::of(
                    &text(settings, "service"),
                    &text(settings, "room"),
                )?);
            }
            _ if quic => return None,
            _ => {}
        }
    }
    // The older spelling of a hop, which the core still takes.
    if !hop_mask {
        let older = obj(obj(finalmask, "quicParams"), "udpHop");
        masks.hop = PortHop::of(&text(older, "ports"), &text(older, "interval"));
    }
    // A fragment is cut by the client alone; any other mask the server has to know.
    // A line over QUIC never meets a TCP one.
    if !quic
        && objects(finalmask, "tcp")
            .iter()
            .any(|mask| lower(mask, "type") != "fragment")
    {
        return None;
    }
    if masks.relay.is_some() {
        masks.hop = None;
    }
    if let Some(noise) = &mut masks.noise {
        noise.before_salamander = noise_first && salamander;
    }
    if !quic {
        masks.fragment = objects(finalmask, "tcp")
            .iter()
            .find(|mask| lower(mask, "type") == "fragment")
            .and_then(|mask| fragment_of_mask(obj(mask, "settings")));
    }
    Some(masks)
}

/// A Hysteria 2 server's ports to hop through, the app's `PortHop`.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize)]
pub struct PortHop {
    /// Ports and ranges of them, `443,8443-8445`.
    pub ports: String,
    /// Seconds, or a range of them; none for the core's own.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub interval: Option<String>,
}

impl PortHop {
    /// The first of the ports.
    fn first(&self) -> Option<u16> {
        self.ports.split([',', '-']).next()?.parse().ok()
    }

    pub(crate) fn of(ports: &str, interval: &str) -> Option<PortHop> {
        let mut count = 0u32;
        let mut written = Vec::new();
        for item in ports.split(',').map(str::trim).filter(|i| !i.is_empty()) {
            let ends = item
                .split('-')
                .map(|end| end.trim().parse::<u16>().ok().filter(|port| *port > 0))
                .collect::<Option<Vec<u16>>>()?;
            let (first, last) = (*ends.first()?, *ends.last()?);
            if ends.len() > 2 || first > last {
                return None;
            }
            count += u32::from(last - first) + 1;
            if count > 65_535 {
                return None;
            }
            let ends: Vec<String> = ends.iter().map(u16::to_string).collect();
            written.push(ends.join("-"));
        }
        (!written.is_empty()).then(|| PortHop {
            ports: written.join(","),
            interval: seconds(interval),
        })
    }
}

/// The interval as the core reads it, or none: none given, none read, or one
/// under 5 seconds.
fn seconds(interval: &str) -> Option<String> {
    // The app's bound on a stranger's text, and the core's on the number (i32).
    if interval.len() > 32 {
        return None;
    }
    let mut bounds = interval
        .trim()
        .split('-')
        .map(|bound| duration(bound.trim()))
        .collect::<Option<Vec<u32>>>()?;
    let carried = 5..=i32::MAX as u32;
    if bounds.len() > 2 || bounds.iter().any(|bound| !carried.contains(bound)) {
        return None;
    }
    bounds.sort_unstable();
    bounds.dedup();
    let bounds: Vec<String> = bounds.iter().map(u32::to_string).collect();
    Some(bounds.join("-"))
}

/// `30`, or a duration as sing-box writes one (`30s`, `1m30s`), in whole seconds.
fn duration(text: &str) -> Option<u32> {
    if let Ok(seconds) = text.parse() {
        return Some(seconds);
    }
    let mut total = 0u32;
    let mut number = String::new();
    for c in text.chars() {
        let unit = match c {
            '0'..='9' => {
                number.push(c);
                continue;
            }
            'h' => 3600,
            'm' => 60,
            's' => 1,
            _ => return None,
        };
        let part = number.parse::<u32>().ok()?.checked_mul(unit)?;
        total = total.checked_add(part)?;
        number.clear();
    }
    (!text.is_empty() && number.is_empty()).then_some(total)
}

// sing-box

fn sing_box_server(outbound: &Object) -> Option<Server> {
    let protocol = match lower(outbound, "type").as_str() {
        "vless" => "vless",
        "vmess" => "vmess",
        "trojan" => "trojan",
        "shadowsocks" => "ss",
        "hysteria2" => "hysteria2",
        _ => return None,
    };
    if !text(outbound, "plugin").is_empty() {
        return None;
    }
    let obfs = obj(outbound, "obfs");
    if !OBFUSCATIONS.contains(&lower(obfs, "type").as_str()) {
        return None;
    }
    let tls = obj(outbound, "tls");
    let tls = if flag(tls, "enabled") {
        let utls = obj(tls, "utls");
        let keys = obj(tls, "reality");
        let reality = flag(keys, "enabled");
        let mut out = Tls {
            sni: text(tls, "server_name"),
            fingerprint: if flag(utls, "enabled") {
                text(utls, "fingerprint")
            } else {
                String::new()
            },
            ..Tls::default()
        };
        if reality {
            out.public_key = filled(text(keys, "public_key"))?;
            out.short_id = text(keys, "short_id");
        } else {
            out.alpn = texts(tls, "alpn");
            out.insecure = flag(tls, "insecure");
        }
        Some(out)
    } else {
        None
    };
    let by = obj(outbound, "transport");
    let transport = match lower(by, "type").as_str() {
        "" => Transport::of("tcp"),
        "ws" => Transport::at("ws", by),
        "httpupgrade" => Transport::at("httpupgrade", by),
        "xhttp" => Transport::at("xhttp", by),
        "http" => Transport::http(by),
        "grpc" => Transport {
            service_name: text(by, "service_name"),
            ..Transport::of("grpc")
        },
        _ => return None,
    };
    let has_id = matches!(protocol, "vless" | "vmess");
    Server {
        protocol,
        name: name_of(text(outbound, "tag")),
        host: text(outbound, "server"),
        port: port(outbound, "server_port").or_else(|| port(outbound, "server_ports"))?,
        credential: filled(text(outbound, if has_id { "uuid" } else { "password" }))?,
        method: text(
            outbound,
            if protocol == "ss" {
                "method"
            } else {
                "security"
            },
        ),
        encryption: String::new(),
        flow: text(outbound, "flow"),
        alter_id: text(outbound, "alter_id"),
        obfs: text(obfs, "password"),
        gecko: lower(obfs, "type") == "gecko",
        hop: (protocol == "hysteria2")
            .then(|| {
                let ports = texts(outbound, "server_ports").join(",").replace(':', "-");
                PortHop::of(&ports, &text(outbound, "hop_interval"))
            })
            .flatten(),
        relay: None,
        fragment: None,
        noise: None,
        tls,
        transport,
    }
    .sayable()
}

// Clash, as Mihomo reads it

/// The links of a Clash config's `proxies`, or none when they are no list.
fn clash_links(proxies: &Value) -> Option<Vec<String>> {
    let links = proxies
        .as_array()?
        .iter()
        .filter_map(Value::as_object)
        .flat_map(clash_found)
        .map(|server| server.link(server.name()));
    Some(links.collect())
}

/// Whether a proxy goes through another, or wears a disguise or a key that no
/// link says.
fn clash_unsayable(proxy: &Object) -> bool {
    !matches!(text(proxy, "dialer-proxy").as_str(), "" | "DIRECT")
        || CLASH_DISGUISES
            .iter()
            .any(|name| !obj(proxy, name).is_empty())
        || flag(obj(proxy, "ech-opts"), "enable")
        || flag(obj(proxy, "ss-opts"), "enabled")
        || flag(obj(proxy, "realm-opts"), "enable")
        || ["plugin", "certificate"]
            .iter()
            .any(|name| !text(proxy, name).is_empty())
}

fn clash_found(proxy: &Object) -> Vec<Found> {
    if clash_unsayable(proxy) {
        Vec::new()
    } else if native::is_clash(proxy) {
        natives(native::of_clash(proxy))
    } else {
        shared(clash_server(proxy))
    }
}

/// Disguises the server has to know of and a link does not say.
const CLASH_DISGUISES: [&str; 4] = [
    "shadow-tls-opts",
    "restls-opts",
    "jls-opts",
    "tlsmirror-opts",
];

/// XHTTP's settings a server has to share.
const CLASH_XHTTP_UNSAID: [&str; 11] = [
    "x-padding-key",
    "x-padding-header",
    "x-padding-placement",
    "x-padding-method",
    "uplink-http-method",
    "session-placement",
    "session-key",
    "seq-placement",
    "seq-key",
    "uplink-data-placement",
    "uplink-data-key",
];

fn clash_server(proxy: &Object) -> Option<Server> {
    let protocol = match lower(proxy, "type").as_str() {
        "vless" => "vless",
        "vmess" => "vmess",
        "trojan" => "trojan",
        "ss" => "ss",
        "hysteria2" => "hysteria2",
        _ => return None,
    };
    let encryption = match protocol {
        "vless" => vless_encryption(text(proxy, "encryption"))?,
        _ => String::new(),
    };
    if protocol == "hysteria2" && !OBFUSCATIONS.contains(&lower(proxy, "obfs").as_str()) {
        return None;
    }
    let transport = match protocol {
        "ss" | "hysteria2" => Transport::of("tcp"),
        _ => clash_transport(proxy)?,
    };
    let always = matches!(protocol, "trojan" | "hysteria2");
    let tls = if protocol == "ss" || !(always || flag(proxy, "tls")) {
        None
    } else {
        let keys = obj(proxy, "reality-opts");
        // Without a name of its own a WebSocket server is asked for by its Host.
        let by_host = protocol != "trojan" && lower(proxy, "network") == "ws";
        let mut out = Tls {
            sni: filled(text(proxy, "servername"))
                .or_else(|| filled(text(proxy, "sni")))
                .or_else(|| by_host.then(|| transport.host.clone()))
                .unwrap_or_default(),
            fingerprint: text(proxy, "client-fingerprint"),
            pin: text(proxy, "fingerprint"),
            ..Tls::default()
        };
        if keys.is_empty() {
            out.alpn = texts(proxy, "alpn");
            out.insecure = flag(proxy, "skip-cert-verify");
        } else {
            out.public_key = filled(text(keys, "public-key"))?;
            out.short_id = text(keys, "short-id");
        }
        Some(out)
    };
    // Mihomo takes `/` between the ports as it takes a comma.
    let hop = (protocol == "hysteria2")
        .then(|| {
            let ports = texts(proxy, "ports").join(",").replace('/', ",");
            PortHop::of(&ports, &text(proxy, "hop-interval"))
        })
        .flatten();
    let has_id = matches!(protocol, "vless" | "vmess");
    Server {
        protocol,
        name: text(proxy, "name"),
        host: text(proxy, "server"),
        port: port(proxy, "port")
            .or_else(|| hop.as_ref().and_then(PortHop::first))
            .or_else(|| port(proxy, "ports"))?,
        credential: filled(text(proxy, if has_id { "uuid" } else { "password" }))?,
        method: text(proxy, "cipher"),
        encryption,
        flow: text(proxy, "flow"),
        alter_id: text(proxy, "alterId"),
        obfs: if text(proxy, "obfs").is_empty() {
            String::new()
        } else {
            text(proxy, "obfs-password")
        },
        gecko: lower(proxy, "obfs") == "gecko",
        hop,
        relay: None,
        fragment: None,
        noise: None,
        tls,
        transport,
    }
    .sayable()
}

fn clash_transport(proxy: &Object) -> Option<Transport> {
    Some(match lower(proxy, "network").as_str() {
        "" | "tcp" => Transport::of("tcp"),
        "ws" => {
            let by = obj(proxy, "ws-opts");
            let upgrade = flag(by, "v2ray-http-upgrade");
            Transport::at(if upgrade { "httpupgrade" } else { "ws" }, by)
        }
        "h2" => Transport::http(obj(proxy, "h2-opts")),
        "grpc" => Transport {
            service_name: text(obj(proxy, "grpc-opts"), "grpc-service-name"),
            ..Transport::of("grpc")
        },
        "xhttp" => {
            let by = obj(proxy, "xhttp-opts");
            // A second server to download from, or settings both ends share.
            if !obj(by, "download-settings").is_empty()
                || flag(by, "x-padding-obfs-mode")
                || CLASH_XHTTP_UNSAID
                    .iter()
                    .any(|name| !text(by, name).is_empty())
            {
                return None;
            }
            Transport::at("xhttp", by)
        }
        _ => return None,
    })
}

// A server, and its link

#[derive(Default)]
struct Tls {
    sni: String,
    fingerprint: String,
    alpn: Vec<String>,
    insecure: bool,
    pin: String,
    /// With a key it is Reality, without one ordinary TLS.
    public_key: String,
    short_id: String,
    spider_x: String,
    mldsa65_verify: String,
    /// The names the certificate may be for, comma separated.
    verify_name: String,
}

#[derive(Default)]
struct Transport {
    kind: &'static str,
    host: String,
    path: String,
    mode: String,
    service_name: String,
    authority: String,
    /// `http` for a TCP stream disguised as it.
    header_type: &'static str,
    /// XHTTP's further settings, as JSON.
    extra: String,
}

impl Transport {
    fn of(kind: &'static str) -> Transport {
        Transport {
            kind,
            ..Transport::default()
        }
    }

    fn at(kind: &'static str, settings: &Object) -> Transport {
        Transport {
            host: host_header(settings),
            path: text(settings, "path"),
            mode: if kind == "xhttp" {
                text(settings, "mode")
            } else {
                String::new()
            },
            ..Transport::of(kind)
        }
    }

    fn http(settings: &Object) -> Transport {
        Transport {
            host: texts(settings, "host").join(","),
            path: text(settings, "path"),
            ..Transport::of("http")
        }
    }
}

struct Server {
    protocol: &'static str,
    name: String,
    host: String,
    port: u16,
    credential: String,
    method: String,
    /// VLESS Encryption as the server gave it, empty for a line without.
    encryption: String,
    flow: String,
    alter_id: String,
    obfs: String,
    /// `obfs` is the password of Gecko, not of Salamander.
    gecko: bool,
    /// Hysteria 2's ports to hop through.
    hop: Option<PortHop>,
    /// The relay a Hysteria 2 line goes through.
    relay: Option<Relay>,
    /// The line's fragment.
    fragment: Option<String>,
    /// A Hysteria 2 line's noise.
    noise: Option<UdpNoise>,
    tls: Option<Tls>,
    transport: Transport,
}

impl Server {
    fn is_reality(&self) -> bool {
        self.tls
            .as_ref()
            .is_some_and(|tls| !tls.public_key.is_empty())
    }

    /// A Shadowsocks link says neither a transport nor TLS, a VMess link no Reality.
    fn sayable(self) -> Option<Server> {
        let can = !self.host.is_empty()
            && match self.protocol {
                "ss" => {
                    !self.method.is_empty()
                        && self.tls.is_none()
                        && self.transport.kind == "tcp"
                        && self.transport.header_type.is_empty()
                }
                "vmess" => !self.is_reality(),
                _ => true,
            };
        can.then_some(self)
    }

    fn link(&self, name: &str) -> String {
        if self.protocol == "vmess" {
            return self.vmess_link(name);
        }
        let user = if self.protocol == "ss" {
            URL_SAFE_NO_PAD.encode(format!("{}:{}", self.method, self.credential))
        } else {
            percent_encode(&self.credential)
        };
        let at = if self.host.contains(':') && !self.host.starts_with('[') {
            format!("[{}]", self.host)
        } else {
            self.host.clone()
        };
        let bare = Tls::default();
        let tls = self.tls.as_ref().unwrap_or(&bare);
        let one = |set: bool| if set { "1" } else { "" };
        let alpn = tls.alpn.join(",");
        // A Hysteria 2 link names one pin.
        let first_pin = tls.pin.split(',').next().unwrap_or("");
        let mport = self.hop.as_ref().map_or("", |hop| hop.ports.as_str());
        // `mport` has no place for the interval, nor the link for noise: they go as masks.
        let fm = self.udp_masks();
        // `fragment=` where it can say the mask, else the mask itself.
        let said = self.fragment.as_deref().and_then(fragment_link_value);
        let as_mask = self
            .fragment
            .as_deref()
            .filter(|_| said.is_none())
            .map(|fragment| mask_list("tcp", &[("fragment", fragment.to_string())]))
            .unwrap_or_default();
        let said = said.unwrap_or_default();
        let relay = self
            .relay
            .as_ref()
            .map(|relay| format!("{}:{}", relay.service, relay.room))
            .unwrap_or_default();
        let mut fields: Vec<(&str, &str)> = match self.protocol {
            "ss" => Vec::new(),
            "hysteria2" => vec![
                ("sni", &tls.sni),
                (
                    "obfs",
                    match (self.obfs.is_empty(), self.gecko) {
                        (true, _) => "",
                        (false, true) => "gecko",
                        (false, false) => "salamander",
                    },
                ),
                ("obfs-password", &self.obfs),
                ("insecure", one(tls.insecure)),
                ("pinSHA256", first_pin),
                ("vcn", &tls.verify_name),
                ("mport", mport),
                ("fm", &fm),
                ("relay", &relay),
            ],
            _ => vec![
                (
                    "encryption",
                    match (self.protocol, self.encryption.is_empty()) {
                        ("vless", false) => &self.encryption,
                        ("vless", true) => "none",
                        _ => "",
                    },
                ),
                (
                    "security",
                    match (&self.tls, self.is_reality()) {
                        (None, _) => "none",
                        (_, true) => "reality",
                        (_, false) => "tls",
                    },
                ),
                ("sni", &tls.sni),
                ("fp", &tls.fingerprint),
                ("alpn", &alpn),
                ("allowInsecure", one(tls.insecure)),
                ("pbk", &tls.public_key),
                ("sid", &tls.short_id),
                ("spx", &tls.spider_x),
                ("pqv", &tls.mldsa65_verify),
                ("pcs", if self.is_reality() { "" } else { &tls.pin }),
                ("vcn", &tls.verify_name),
                (
                    "flow",
                    if self.protocol == "vless" {
                        &self.flow
                    } else {
                        ""
                    },
                ),
                ("type", self.transport.kind),
                ("headerType", self.transport.header_type),
                ("host", &self.transport.host),
                ("path", &self.transport.path),
                ("mode", &self.transport.mode),
                ("serviceName", &self.transport.service_name),
                ("authority", &self.transport.authority),
                ("extra", &self.transport.extra),
            ],
        };
        if self.protocol != "hysteria2" {
            fields.extend([("fragment", said.as_str()), ("fm", as_mask.as_str())]);
        }
        let query: Vec<String> = fields
            .iter()
            .filter(|(_, value)| !value.is_empty())
            .map(|(key, value)| format!("{key}={}", percent_encode(value)))
            .collect();
        let mut link = format!("{}://{user}@{at}:{}", self.protocol, self.port);
        if !query.is_empty() {
            link.push('?');
            link.push_str(&query.join("&"));
        }
        if !name.is_empty() {
            link.push('#');
            link.push_str(&percent_encode(name));
        }
        link
    }

    /// A Hysteria 2 link's `fm=`: its noise, in its place beside Salamander,
    /// and a hop with an interval.
    fn udp_masks(&self) -> String {
        let mut masks: Vec<(&str, String)> = Vec::new();
        if let Some(noise) = &self.noise {
            masks.push(("noise", noise.settings.clone()));
            if noise.before_salamander && !self.obfs.is_empty() {
                let password = Value::from(self.obfs.as_str());
                masks.push(("salamander", format!(r#"{{"password":{password}}}"#)));
            }
        }
        if let Some(hop) = &self.hop {
            if let Some(interval) = &hop.interval {
                masks.push((
                    "udphop",
                    format!(
                        r#"{{"mode":"intervalRemote","remotePorts":"{}","interval":"{interval}"}}"#,
                        hop.ports
                    ),
                ));
            }
        }
        if masks.is_empty() {
            String::new()
        } else {
            mask_list("udp", &masks)
        }
    }

    /// v2rayN's link: base64 of a JSON object, its keys in this order.
    fn vmess_link(&self, name: &str) -> String {
        let bare = Tls::default();
        let tls = self.tls.as_ref().unwrap_or(&bare);
        let or = |value: &str, other: &str| {
            if value.is_empty() {
                other.to_string()
            } else {
                value.to_string()
            }
        };
        // v2rayN keeps a TCP line's header in `type`, and a gRPC one's mode
        // and authority in `type` and `host`.
        let grpc_mode = if self.transport.kind == "grpc" {
            self.transport.mode.as_str()
        } else {
            ""
        };
        let header = or(self.transport.header_type, &or(grpc_mode, "none"));
        let mut fields = vec![
            ("v", "2".to_string()),
            ("ps", name.to_string()),
            ("add", self.host.clone()),
            ("port", self.port.to_string()),
            ("id", self.credential.clone()),
            ("aid", or(&self.alter_id, "0")),
            ("scy", or(&self.method, "auto")),
            ("net", self.transport.kind.to_string()),
            ("type", header),
            ("host", or(&self.transport.host, &self.transport.authority)),
            (
                "path",
                or(&self.transport.path, &self.transport.service_name),
            ),
            ("tls", or("", if self.tls.is_some() { "tls" } else { "" })),
            ("sni", tls.sni.clone()),
            ("alpn", tls.alpn.join(",")),
            ("fp", tls.fingerprint.clone()),
        ];
        let said = self.fragment.as_deref().and_then(fragment_link_value);
        let as_mask = self
            .fragment
            .as_deref()
            .filter(|_| said.is_none())
            .map(|fragment| mask_list("tcp", &[("fragment", fragment.to_string())]));
        let further = [
            ("allowInsecure", or("", if tls.insecure { "1" } else { "" })),
            ("pcs", tls.pin.clone()),
            ("vcn", tls.verify_name.clone()),
            ("fragment", said.unwrap_or_default()),
            ("fm", as_mask.unwrap_or_default()),
        ];
        fields.extend(further.into_iter().filter(|(_, value)| !value.is_empty()));
        let json: Vec<String> = fields
            .iter()
            .map(|(key, value)| format!("\"{key}\":{}", Value::from(value.as_str())))
            .collect();
        format!(
            "vmess://{}",
            STANDARD.encode(format!("{{{}}}", json.join(",")))
        )
    }
}

// JSON, read leniently: a value of another kind than asked for is no value

fn nothing() -> &'static Object {
    static NOTHING: std::sync::OnceLock<Object> = std::sync::OnceLock::new();
    NOTHING.get_or_init(Object::new)
}

pub(crate) fn obj<'a>(o: &'a Object, key: &str) -> &'a Object {
    o.get(key).and_then(Value::as_object).unwrap_or(nothing())
}

fn objects<'a>(o: &'a Object, key: &str) -> Vec<&'a Object> {
    o.get(key)
        .and_then(Value::as_array)
        .map(|items| items.iter().filter_map(Value::as_object).collect())
        .unwrap_or_default()
}

fn scalar(value: &Value) -> String {
    match value {
        Value::String(s) => s.trim().to_string(),
        Value::Number(n) => n.to_string(),
        Value::Bool(b) => b.to_string(),
        _ => String::new(),
    }
}

pub(crate) fn text(o: &Object, key: &str) -> String {
    o.get(key).map(scalar).unwrap_or_default()
}

pub(crate) fn lower(o: &Object, key: &str) -> String {
    text(o, key).to_lowercase()
}

fn filled(value: String) -> Option<String> {
    (!value.is_empty()).then_some(value)
}

fn flag(o: &Object, key: &str) -> bool {
    lower(o, key) == "true"
}

/// A list, or one text with commas in it.
pub(crate) fn texts(o: &Object, key: &str) -> Vec<String> {
    let all: Vec<String> = match o.get(key) {
        Some(Value::Array(items)) => items.iter().map(scalar).collect(),
        Some(value) => scalar(value)
            .split(',')
            .map(|part| part.trim().to_string())
            .collect(),
        None => Vec::new(),
    };
    all.into_iter().filter(|part| !part.is_empty()).collect()
}

/// A port, or the first one of a range of them (`20000:30000`, `20000-30000`).
fn port(o: &Object, key: &str) -> Option<u16> {
    let first = texts(o, key).into_iter().next()?;
    let digits = first.split([':', '-']).next()?;
    digits.parse().ok().filter(|port| *port != 0)
}

/// Salamander's `packetSize`: a size or a range of them, and Gecko where its
/// upper bound is above 0.
fn says_sizes(size: &str) -> bool {
    size.split('-')
        .any(|end| end.trim().parse::<i32>().is_ok_and(|end| end > 0))
}

/// The Host a transport asks for, in a field of its own or among its headers.
fn host_header(o: &Object) -> String {
    let headers = obj(o, "headers");
    texts(o, "host")
        .into_iter()
        .next()
        .or_else(|| {
            let key = headers
                .keys()
                .find(|key| key.eq_ignore_ascii_case("host"))?;
            texts(headers, key).into_iter().next()
        })
        .unwrap_or_default()
}
