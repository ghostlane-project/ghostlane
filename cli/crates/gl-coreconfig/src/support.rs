//! What more than one kind of line reads or writes the same way: the app's
//! `CoreSupport` and `CoreStream`.

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;

use crate::json::{strings, Json, Object};
use crate::spec::{HttpDisguise, Spec, Transport, Vless};
use crate::text::{if_blank, trim};

/// The names [`hello_name`] answers as they are.
const HELLO_NAMES: [&str; 10] = [
    "chrome",
    "firefox",
    "edge",
    "safari",
    "360",
    "qq",
    "ios",
    "android",
    "random",
    "randomized",
];

const VISION_FLOWS: [&str; 2] = ["xtls-rprx-vision", "xtls-rprx-vision-udp443"];

/// A link's `fp` as the core is given it: the name itself when the core
/// knows it, a spelling of Xray's or sing-box's read as the nearest name,
/// and chrome for any other and for none.
pub fn hello_name(fp: Option<&str>) -> String {
    let name = trim(fp.unwrap_or("")).to_lowercase();
    let nearest = if name.is_empty() {
        "chrome"
    } else if HELLO_NAMES.contains(&name.as_str()) {
        return name;
    } else if name.starts_with("chrome") || name.starts_with("hellochrome") {
        "chrome"
    } else if name.starts_with("hellofirefox") {
        "firefox"
    } else if name.starts_with("hellosafari") {
        "safari"
    } else if name.starts_with("helloios") {
        "ios"
    } else if name.starts_with("helloedge") {
        "edge"
    } else if name.starts_with("hello360") {
        "360"
    } else if name.starts_with("helloqq") {
        "qq"
    } else if name.starts_with("helloandroid") {
        "android"
    } else if name.starts_with("randomized") {
        "randomized"
    } else {
        "chrome"
    };
    nearest.to_string()
}

/// A certificate pin as the core reads `pinnedPeerCertSha256`: compact
/// lower-case hex, colons dropped. None unless it is 32 bytes of hex.
pub fn pin(raw: &str) -> Option<String> {
    let hex = trim(raw).replace(':', "").to_lowercase();
    (hex.len() == 64 && hex.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))).then_some(hex)
}

/// The longest value of a certificate's that is read.
const MAX_CHECKED: usize = 2048;

/// Xray's name for a value taken from its MITM inbound, which the core refuses.
pub const FROM_MITM: &str = "frommitm";
pub const NEEDS_MITM: &str = "the link asks for fromMitm, which only Xray's MITM inbound gives";

const BROKEN_PIN: &str = "the certificate pin is not a SHA-256 in hex";
const BROKEN_MLDSA: &str = "the link's post-quantum server key (pqv) is not one the core reads";
pub const DISGUISE_WITH_VISION: &str =
    "the link asks for Vision with an HTTP header disguise (headerType=http), and Vision cannot run inside one";

/// The pins of `raw`, a comma separated list of them, as the core reads
/// `pinnedPeerCertSha256`; none when one of them is no SHA-256 in hex.
pub fn pins(raw: &str) -> Option<String> {
    if raw.encode_utf16().count() > MAX_CHECKED {
        return None;
    }
    let each: Option<Vec<String>> = raw
        .split(',')
        .map(trim)
        .filter(|one| !one.is_empty())
        .map(pin)
        .collect();
    each.filter(|each| !each.is_empty())
        .map(|each| each.join(","))
}

/// Why the core would refuse what a link says of the server's certificate.
pub fn certificate_refusal(pin: Option<&str>, verify_name: Option<&str>) -> Option<String> {
    let why = if pin.is_some_and(|pin| pins(pin).is_none()) {
        BROKEN_PIN
    } else if verify_name.is_some_and(|names| names.encode_utf16().count() > MAX_CHECKED) {
        "the certificate's names are longer than the app reads"
    } else if verify_name.is_some_and(|names| {
        names
            .split(',')
            .any(|name| trim(name).to_lowercase() == FROM_MITM)
    }) {
        NEEDS_MITM
    } else {
        return None;
    };
    Some(why.to_string())
}

/// Reality's `pqv`: an ML-DSA-65 public key, 1952 bytes in unpadded URL-safe base64.
pub fn mldsa_refusal(key: Option<&str>) -> Option<String> {
    let reads = |key: &str| {
        key.len() == 2603
            && URL_SAFE_NO_PAD
                .decode(key)
                .is_ok_and(|bytes| bytes.len() == 1952)
    };
    key.filter(|key| !reads(key))
        .map(|_| BROKEN_MLDSA.to_string())
}

/// Why a link with a VLESS encryption the core cannot read is refused. It
/// names nothing of the value.
const BROKEN_ENCRYPTION: &str =
    "the link's VLESS encryption is malformed: a mode, a padding or a server key in it is not one the core reads";

/// Why the core would refuse a VLESS link's encryption, or None: a line
/// without one, or a value its reader takes. The rules are that reader's
/// (`xray-vless-encryption`, `Encryption::from_str` and `Padding::parse`):
/// `mlkem768x25519plus.<mode>.<round trip>[.<padding>…].<key>[.<key>…]`.
pub fn encryption_refusal(encryption: Option<&str>) -> Option<String> {
    encryption
        .filter(|value| !reads_encryption(value))
        .map(|_| BROKEN_ENCRYPTION.to_string())
}

fn reads_encryption(value: &str) -> bool {
    let parts: Vec<&str> = value.split('.').collect();
    if parts.len() < 4
        || parts[0] != "mlkem768x25519plus"
        || !["native", "xorpub", "random"].contains(&parts[1])
        || !["1rtt", "0rtt"].contains(&parts[2])
    {
        return false;
    }
    let rest = &parts[3..];
    // The keys begin at the first part too long to be a padding.
    let Some(first_key) = rest.iter().position(|part| part.len() >= 20) else {
        return false;
    };
    let (padding, keys) = rest.split_at(first_key);
    keys.len() <= 8 && reads_padding(padding) && keys.iter().all(|key| is_server_key(key))
}

/// `probability-from-to`, at most 32 of them: lengths and gaps in turn, the
/// first a length that is always sent and is at least 35.
fn reads_padding(parts: &[&str]) -> bool {
    if parts.len() > 32 {
        return false;
    }
    let (mut lengths, mut gaps) = (0u64, 0u64);
    for (index, part) in parts.iter().enumerate() {
        let fields: Vec<&str> = part.split('-').collect();
        let numbers: Vec<u32> = fields
            .iter()
            .filter(|field| field.bytes().all(|b| b.is_ascii_digit()))
            .filter_map(|field| field.parse().ok())
            .collect();
        let &[chance, one, other] = numbers.as_slice() else {
            return false;
        };
        let most = one.max(other);
        if fields.len() != 3
            || chance > 100
            || (index == 0 && (chance != 100 || one.min(other) < 35))
        {
            return false;
        }
        if index % 2 == 0 {
            lengths += u64::from(most);
        } else if most > 1000 {
            return false;
        } else {
            gaps += u64::from(most);
        }
    }
    lengths <= 65553 && gaps <= 5000
}

/// A server's public key as a link carries it, unpadded URL-safe base64:
/// X25519 (32 bytes) or ML-KEM-768 (1184). The decoder is the core's, so
/// padding and spare bits set in the last character are refused as there.
fn is_server_key(text: &str) -> bool {
    if text.len() != 43 && text.len() != 1579 {
        return false;
    }
    match URL_SAFE_NO_PAD.decode(text) {
        Ok(key) if key.len() == 32 => !is_small_order(&key),
        Ok(key) => is_ml_kem_key(&key),
        Err(_) => false,
    }
}

/// The X25519 points of small order, which no handshake can use.
const SMALL_ORDER: [&str; 7] = [
    "0000000000000000000000000000000000000000000000000000000000000000",
    "0100000000000000000000000000000000000000000000000000000000000000",
    "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
    "5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157",
    "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
    "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
    "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
];

/// Whether an X25519 key is a point of small order; its top bit does not count.
fn is_small_order(key: &[u8]) -> bool {
    let mut point = key.to_vec();
    point[31] &= 0x7f;
    let hex: String = point.iter().map(|byte| format!("{byte:02x}")).collect();
    SMALL_ORDER.contains(&hex.as_str())
}

/// Whether each 12-bit coefficient of an ML-KEM-768 key, the first 1152 of
/// its bytes, is under the modulus.
fn is_ml_kem_key(key: &[u8]) -> bool {
    key[..1152].chunks_exact(3).all(|three| {
        let (low, middle, high) = (
            u16::from(three[0]),
            u16::from(three[1]),
            u16::from(three[2]),
        );
        (low | (middle & 0x0f) << 8) < 3329 && (middle >> 4 | high << 4) < 3329
    })
}

/// Why the core would refuse a VLESS link's flow: it knows Vision and no other.
pub fn flow_refusal(flow: Option<&str>) -> Option<String> {
    match flow {
        Some(f) if !VISION_FLOWS.contains(&trim(f).to_lowercase().as_str()) => {
            Some("the core knows no flow but Vision".to_string())
        }
        _ => None,
    }
}

/// WebSocket's and HTTP upgrade's Host left blank, given the server's name;
/// every other transport as it is.
pub fn upgrade_host_or(transport: &Transport, name: &str) -> Transport {
    match transport {
        Transport::Ws { path, host } => Transport::Ws {
            path: path.clone(),
            host: if_blank(host, name),
        },
        Transport::HttpUpgrade { path, host } => Transport::HttpUpgrade {
            path: path.clone(),
            host: if_blank(host, name),
        },
        other => other.clone(),
    }
}

/// A VLESS line written for `address`: the name stays the TLS server name
/// and the Host of the transport where the link left them to be the server's own.
pub fn pin_vless(spec: &Vless, address: &str) -> Vless {
    let name = spec.host.as_str();
    let transport = match &spec.transport {
        Transport::Xhttp {
            path,
            host,
            mode,
            extra,
        } => Transport::Xhttp {
            path: path.clone(),
            host: if_blank(host, name),
            mode: mode.clone(),
            extra: extra.clone(),
        },
        Transport::Http { path, hosts } => Transport::Http {
            path: path.clone(),
            hosts: if hosts.is_empty() {
                vec![name.to_string()]
            } else {
                hosts.clone()
            },
        },
        other => upgrade_host_or(other, name),
    };
    Vless {
        host: address.to_string(),
        sni: if_blank(&spec.sni, name),
        transport,
        ..spec.clone()
    }
}

/// The fragment `spec`'s config is written with: none for a line that has
/// none, and for one the core refuses it on, which is then dialled without it.
/// The core cuts no TLS hello where there is no TLS, and nothing of an XHTTP
/// line that runs over QUIC or downloads by a second connection.
pub fn fragment_for(spec: &Spec) -> Option<&str> {
    let (fragment, has_tls) = match spec {
        Spec::Vless(s) => {
            if splits_xhttp(s) {
                return None;
            }
            (
                &s.fragment,
                !(s.plain && crate::text::is_blank(&s.public_key)),
            )
        }
        Spec::Trojan(s) => (&s.fragment, true),
        Spec::Vmess(s) => (&s.fragment, s.tls.is_some()),
        Spec::Shadowsocks(s) => (&s.fragment, false),
        Spec::Socks(s) => (&s.fragment, false),
        // QUIC, UDP and HTTP/2's own framing have no first bytes to cut, and
        // no link of AnyTLS's says a fragment.
        Spec::Hysteria2(_)
        | Spec::Tuic(_)
        | Spec::AnyTls(_)
        | Spec::WireGuard(_)
        | Spec::Masque(_) => return None,
    };
    fragment
        .as_deref()
        .filter(|fragment| has_tls || !cuts_tls_hello(fragment))
}

fn json_of(text: &str) -> Option<serde_json::Value> {
    serde_json::from_str(text).ok()
}

fn cuts_tls_hello(fragment: &str) -> bool {
    json_of(fragment).is_some_and(|mask| mask["packets"] == "tlshello")
}

fn splits_xhttp(spec: &Vless) -> bool {
    let Transport::Xhttp { extra, .. } = &spec.transport else {
        return false;
    };
    let over_quic = crate::text::is_blank(&spec.public_key) && !spec.plain && spec.alpn == ["h3"];
    over_quic || extra.as_deref().and_then(second_server).is_some()
}

const DOWNLOAD: &str = "downloadSettings";

/// The address of the second server in XHTTP's `extra`; none where the answers
/// come from the line's own.
pub fn second_server(extra: &str) -> Option<String> {
    let extra = json_of(extra)?;
    let address = trim(extra[DOWNLOAD]["address"].as_str()?);
    (!address.is_empty()).then(|| address.to_string())
}

/// `extra` with `address` for its second server. The name it had is the
/// server's on the wire where nothing else was given: as the TLS server name,
/// and as the Host where there is none of those either. A Host that is not said
/// is the server name, as Xray has it: the site behind a CDN's name.
pub fn pin_second_server(extra: &str, address: &str) -> Option<String> {
    let mut name = second_server(extra)?;
    let mut whole = json_of(extra)?;
    let second = whole[DOWNLOAD].as_object_mut()?;
    for (settings, field) in [
        ("tlsSettings", "serverName"),
        ("realitySettings", "serverName"),
        ("xhttpSettings", "host"),
    ] {
        if let Some(by) = second.get_mut(settings).and_then(|by| by.as_object_mut()) {
            match by.get(field).and_then(|said| said.as_str()).map(trim) {
                Some(said) if !said.is_empty() => name = said.to_string(),
                _ => {
                    by.insert(field.to_string(), name.clone().into());
                }
            }
        }
    }
    second.insert("address".to_string(), address.into());
    Some(whole.to_string())
}

/// `finalmask` with the one TCP mask, last under `streamSettings`; nothing
/// without a fragment.
pub fn put_fragment(spec: &Spec, stream: &mut Object) {
    let Some(fragment) = fragment_for(spec) else {
        return;
    };
    let mut mask = Object::new();
    mask.put("type", "fragment");
    mask.put("settings", Json::Raw(fragment.to_string()));
    let mut finalmask = Object::new();
    finalmask.put("tcp", Json::Array(vec![mask.into()]));
    stream.put("finalmask", finalmask);
}

/// A VLESS outbound's `protocol` and `settings`: one server, one user.
/// Vision is written as its -udp443 variant: the server is sent plain
/// Vision either way, and QUIC to port 443 passes.
pub fn put_vless(spec: &Vless, out: &mut Object) {
    out.put("protocol", "vless");
    let mut user = Object::new();
    user.put("id", &spec.uuid);
    user.put("encryption", spec.encryption.as_deref().unwrap_or("none"));
    if spec.flow.is_some() {
        user.put("flow", "xtls-rprx-vision-udp443");
    }
    let mut server = Object::new();
    server.put("address", &spec.host);
    server.put("port", spec.port);
    server.put("users", Json::Array(vec![user.into()]));
    let mut settings = Object::new();
    settings.put("vnext", Json::Array(vec![server.into()]));
    out.put("settings", settings);
}

/// `network` and the transport's own settings. `disguise` is the header a TCP
/// line starts with.
pub fn put_transport(transport: &Transport, disguise: Option<&HttpDisguise>, out: &mut Object) {
    match transport {
        Transport::Tcp => {
            out.put("network", "raw");
            if let Some(disguise) = disguise {
                put_raw_header(disguise, out);
            }
        }
        Transport::Grpc {
            service_name,
            multi,
            authority,
        } => {
            out.put("network", "grpc");
            let mut s = Object::new();
            s.put("serviceName", service_name);
            if !crate::text::is_blank(authority) {
                s.put("authority", authority);
            }
            if *multi {
                s.put("multiMode", true);
            }
            out.put("grpcSettings", s);
        }
        Transport::Ws { path, host } => {
            out.put("network", "ws");
            out.put("wsSettings", path_and_host(path, host));
        }
        Transport::HttpUpgrade { path, host } => {
            out.put("network", "httpupgrade");
            out.put("httpupgradeSettings", path_and_host(path, host));
        }
        Transport::Xhttp {
            path,
            host,
            mode,
            extra,
        } => {
            out.put("network", "xhttp");
            let mut s = Object::new();
            s.put("path", path);
            s.put("host", host);
            s.put("mode", mode);
            // The link's own object, which the parser has read as one.
            if let Some(extra) = extra {
                s.put("extra", Json::Raw(extra.clone()));
            }
            // No size of ours. Without `scMaxEachPostBytes` the transport sizes its own upload
            // pipe; without `h2StreamReceiveWindow` it opens the window its host can hold. A
            // written window is the most a download moves in one round trip.
            out.put("xhttpSettings", s);
        }
        // Every kind refuses HTTP/2, and nothing is written for a refused line.
        Transport::Http { .. } => {
            unreachable!("no kind of line writes HTTP/2 (type=http) for the core")
        }
    }
}

/// `rawSettings.header`: the HTTP request the core sends before the line's
/// first bytes. What a link leaves unsaid is the core's own.
fn put_raw_header(disguise: &HttpDisguise, out: &mut Object) {
    let mut header = Object::new();
    header.put("type", "http");
    if !disguise.hosts.is_empty() || !disguise.paths.is_empty() {
        let mut request = Object::new();
        if !disguise.paths.is_empty() {
            request.put("path", strings(&disguise.paths));
        }
        if !disguise.hosts.is_empty() {
            let mut headers = Object::new();
            headers.put("Host", strings(&disguise.hosts));
            request.put("headers", headers);
        }
        header.put("request", request);
    }
    let mut settings = Object::new();
    settings.put("header", header);
    out.put("rawSettings", settings);
}

fn path_and_host(path: &str, host: &str) -> Object {
    let mut s = Object::new();
    s.put("path", path);
    if !crate::text::is_blank(host) {
        s.put("host", host);
    }
    s
}

/// Ordinary TLS as a kind hands it on: `security: tls` and `tlsSettings`.
#[derive(Default)]
pub struct TlsOut<'a> {
    /// Blank for the server's own name.
    pub server_name: &'a str,
    /// The hello's name; None where the core takes none.
    pub fingerprint: Option<String>,
    pub alpn: &'a [String],
    /// A certificate's SHA-256 as [`pin`] spells it.
    pub pin: Option<String>,
    /// The names the certificate may be for, comma separated.
    pub verify_name: Option<&'a str>,
    /// The link's own wish to waive certificate checks, written only when true.
    pub insecure: bool,
}

/// Ordinary TLS as a link asks for it: its pins as the core reads them, and
/// `allowInsecure` only where no pin and no name check the certificate
/// instead, the core ignoring it beside either. A pin the kind has not refused
/// is read.
pub fn put_link_tls(mut tls: TlsOut<'_>, link_pin: Option<&str>, out: &mut Object) {
    tls.insecure = tls.insecure && link_pin.is_none() && tls.verify_name.is_none();
    tls.pin = link_pin.and_then(pins);
    put_tls(tls, out);
}

pub fn put_tls(tls: TlsOut<'_>, out: &mut Object) {
    out.put("security", "tls");
    let mut s = Object::new();
    if !crate::text::is_blank(tls.server_name) {
        s.put("serverName", tls.server_name);
    }
    if tls.insecure {
        s.put("allowInsecure", true);
    }
    if let Some(fp) = tls.fingerprint {
        s.put("fingerprint", fp);
    }
    if !tls.alpn.is_empty() {
        s.put("alpn", strings(tls.alpn));
    }
    if let Some(pin) = tls.pin {
        s.put("pinnedPeerCertSha256", pin);
    }
    if let Some(names) = tls.verify_name {
        s.put("verifyPeerCertByName", names);
    }
    out.put("tlsSettings", s);
}

/// `security: reality` and `realitySettings`.
pub fn put_reality(
    server_name: &str,
    fingerprint: &str,
    public_key: &str,
    short_id: &str,
    spider_x: Option<&str>,
    mldsa65_verify: Option<&str>,
    out: &mut Object,
) {
    out.put("security", "reality");
    let mut s = Object::new();
    s.put("serverName", server_name);
    s.put("fingerprint", fingerprint);
    s.put("publicKey", public_key);
    s.put("shortId", short_id);
    if let Some(path) = spider_x {
        s.put("spiderX", path);
    }
    if let Some(key) = mldsa65_verify {
        s.put("mldsa65Verify", key);
    }
    out.put("realitySettings", s);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_pin_is_compact_lower_case_hex_of_32_bytes() {
        let openssl = "9B:D5:34:57:E3:0A:CF:B2:35:6C:8E:A2:8E:DB:9F:95:2E:06:01:F5:6A:1A:A3:70:1A:5B:4E:A2:78:A1:11:F8";
        assert_eq!(
            pin(openssl).as_deref(),
            Some("9bd53457e30acfb2356c8ea28edb9f952e0601f56a1aa3701a5b4ea278a111f8")
        );
        assert_eq!(pin(&openssl[..openssl.len() - 3]), None);
        assert_eq!(pin("zz"), None);
    }

    /// The app's lists (`VlessShapesTest`), so that both readers take and
    /// refuse the same values.
    #[test]
    fn an_encryption_is_read_as_the_core_reads_it() {
        const KEY: &str = "QJSw0V3u70mgqRGsIpGLfre2psc4D7dLYtWY94D3SVI";
        let mlkem = "A".repeat(1579);
        let paddings = "100-111-1111.75-0-111.50-0-3333";
        let read = |value: &str| encryption_refusal(Some(&format!("mlkem768x25519plus.{value}")));

        assert_eq!(encryption_refusal(None), None);
        for value in [
            format!("native.0rtt.{KEY}"),
            format!("xorpub.1rtt.{KEY}"),
            format!("random.0rtt.{mlkem}"),
            format!("native.1rtt.{KEY}.{mlkem}"),
            format!("native.0rtt.{paddings}.{KEY}"),
            format!("native.0rtt.100-35-35.{KEY}"),
            format!("native.0rtt.100-000000000035-35.{KEY}"),
            format!("native.0rtt.100-65553-35.{KEY}"),
            format!("native.0rtt.100-35-35.100-1000-0.{KEY}"),
            format!("native.0rtt.{}", [KEY; 8].join(".")),
            format!("native.0rtt.100-35-35.{}{KEY}", "0-0-0.".repeat(31)),
        ] {
            assert_eq!(read(&value), None, "{value}");
        }

        let mut malformed: Vec<String> = ["", "native", "native.0rtt", "native.0rtt.tooshort"]
            .map(String::from)
            .to_vec();
        malformed.extend([
            format!("Native.0rtt.{KEY}"),
            format!("plain.0rtt.{KEY}"),
            format!("native.2rtt.{KEY}"),
            format!("native.0RTT.{KEY}"),
            // Keys: the wrong length, padded, the standard alphabet, spare bits set, one too many, something after.
            format!("native.0rtt.{}", &KEY[..42]),
            format!("native.0rtt.{KEY}A"),
            format!("native.0rtt.{KEY}="),
            format!("native.0rtt./{}", &KEY[1..]),
            format!("native.0rtt.{}J", &KEY[..42]),
            format!("native.0rtt.{}", [KEY; 9].join(".")),
            format!("native.0rtt.{KEY}.100-35-35"),
            format!("native.0rtt.{KEY}."),
            format!("native.0rtt.{}8", "_".repeat(1578)),
            format!("native.0rtt.{}\u{e9}", &KEY[..41]),
            // Paddings: the shape, the first one's floor, the sizes, the gaps and their count.
            format!("native.0rtt..{KEY}"),
            format!("native.0rtt.100-35.{KEY}"),
            format!("native.0rtt.100-35-35-1.{KEY}"),
            format!("native.0rtt.100--35.{KEY}"),
            format!("native.0rtt.100-+35-35.{KEY}"),
            format!("native.0rtt.101-35-35.{KEY}"),
            format!("native.0rtt.100-0000000000035-35.{KEY}"),
            format!("native.0rtt.99-35-35.{KEY}"),
            format!("native.0rtt.100-34-99.{KEY}"),
            format!("native.0rtt.100-35-65554.{KEY}"),
            format!("native.0rtt.100-35-4294967296.{KEY}"),
            format!("native.0rtt.100-35-35.100-0-1001.{KEY}"),
            format!(
                "native.0rtt.100-35-35.{}{KEY}",
                "100-1000-1000.0-0-0.".repeat(6)
            ),
            format!("native.0rtt.100-35-35.{}{KEY}", "0-0-0.".repeat(32)),
        ]);
        // Points of small order: 0, 1, the two of order eight, p - 1, p and p + 1.
        for point in [
            "A".repeat(43),
            format!("AQ{}", "A".repeat(41)),
            "4Ot6fDtBuK4WVuP68Z_EatoJjeucMrH9hmIFFl9JuAA".to_string(),
            "X5yVvKNQjCSx0LFVnIPvWwREXMRYHI6G2CJO3dCfEVc".to_string(),
            "7P_______________________________________38".to_string(),
            "7f_______________________________________38".to_string(),
            "7v_______________________________________38".to_string(),
        ] {
            malformed.push(format!("native.0rtt.{point}"));
        }
        for value in malformed {
            assert_eq!(read(&value).as_deref(), Some(BROKEN_ENCRYPTION), "{value}");
        }
        for value in ["", "none", "mlkem768x25519"] {
            assert!(encryption_refusal(Some(value)).is_some(), "{value}");
        }
    }

    #[test]
    fn only_vision_is_a_flow() {
        assert_eq!(flow_refusal(None), None);
        assert_eq!(flow_refusal(Some(" XTLS-RPRX-VISION-UDP443 ")), None);
        assert!(flow_refusal(Some("")).is_some());
        assert!(flow_refusal(Some("xtls-rprx-direct")).is_some());
    }
}
