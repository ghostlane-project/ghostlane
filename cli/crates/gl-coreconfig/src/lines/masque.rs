//! A MASQUE proxy (CONNECT-IP) over TLS: HTTP/3, or HTTP/2 where the ALPN
//! says so.

use super::{not_mine, Line};
use crate::json::Object;
use crate::spec::Spec;
use crate::support::{certificate_refusal, put_link_tls, TlsOut, FROM_MITM, NEEDS_MITM};
use crate::text::if_blank;

pub struct Masque;

const SLUG: &str = "masque";

/// The core's bounds on the headers, and the characters a name takes beside
/// letters and digits.
const MAX_HEADERS: usize = 64;
const MAX_HEADER_VALUE: usize = 8 * 1024;
const TOKEN: &[u8] = b"!#$%&'*+-.^_`|~";

/// What the core fills in a path before it looks for other braces, as Xray does.
const PATH_VARIABLES: [&str; 6] = [
    "{target}",
    "{ipproto}",
    "{?target,ipproto}",
    "{?ipproto,target}",
    "{&target,ipproto}",
    "{&ipproto,target}",
];

fn own(spec: &Spec) -> &crate::spec::Masque {
    match spec {
        Spec::Masque(s) => s,
        _ => not_mine("Masque"),
    }
}

fn reads_path(path: &str) -> bool {
    let filled = PATH_VARIABLES
        .iter()
        .fold(path.to_string(), |path, variable| {
            path.replace(variable, "*")
        });
    filled.starts_with('/') && !filled.contains(['{', '}'])
}

/// A name, an IPv4 address or a bracketed IPv6 one, each with a port or without.
fn is_host(text: &str) -> bool {
    if text
        .chars()
        .any(|c| c <= ' ' || c == '\u{7f}' || "/?#@%{}\\^`|".contains(c))
    {
        return false;
    }
    let digits = |port: &str| port.bytes().all(|b| b.is_ascii_digit());
    if let Some(inner) = text.strip_prefix('[') {
        return inner.split_once(']').is_some_and(|(address, rest)| {
            address.contains(':') && (rest.is_empty() || rest.strip_prefix(':').is_some_and(digits))
        });
    }
    !text.contains('[') && text.split_once(':').is_none_or(|(_, port)| digits(port))
}

/// Token names and values without control characters; no `Host` or
/// `Capsule-Protocol`, no `Authorization` beside a user or a password, and over
/// HTTP/2 no `TE` but `trailers`.
fn sends_headers(s: &crate::spec::Masque) -> bool {
    let said = |value: &Option<String>| value.as_deref().is_some_and(|v| !v.is_empty());
    let login = said(&s.user) || said(&s.password);
    let h2 = |name: &str| s.tls.alpn.iter().any(|a| a.eq_ignore_ascii_case(name));
    let over_tcp = h2("h2") && !h2("h3");
    let sent = |name: &str, value: &str| {
        let lower = name.to_ascii_lowercase();
        !name.is_empty()
            && name
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || TOKEN.contains(&b))
            && value.len() <= MAX_HEADER_VALUE
            && value
                .chars()
                .all(|c| c == '\t' || c >= ' ' && c != '\u{7f}')
            && lower != "host"
            && lower != "capsule-protocol"
            && !(lower == "authorization" && login)
            && !(lower == "te" && over_tcp && !value.eq_ignore_ascii_case("trailers"))
    };
    s.headers.len() <= MAX_HEADERS && s.headers.iter().all(|(name, value)| sent(name, value))
}

impl Line for Masque {
    fn name(&self) -> &'static str {
        "Masque"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[SLUG]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        matches!(spec, Spec::Masque(_)).then_some(SLUG)
    }

    /// Refused: a port the core cannot dial, a user name with a `:`, a path or
    /// headers it does not send, `fromMitm`, and a broken pin.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        let said = |value: &Option<String>| value.clone().filter(|v| !v.is_empty());
        let why = if !(1..=65535).contains(&s.port) {
            "the port is not one from 1 to 65535"
        } else if s.user.as_deref().is_some_and(|user| user.contains(':')) {
            "a MASQUE user name cannot hold a ':'"
        } else if said(&s.path).is_some_and(|path| !reads_path(&path)) {
            "the MASQUE path does not start with / or names a variable the core does not fill"
        } else if said(&s.authority).is_some_and(|host| !is_host(&host)) {
            "the MASQUE host is not a host name"
        } else if !sends_headers(s) {
            "the headers are not ones the core sends"
        } else if s.tls.sni.to_lowercase() == FROM_MITM
            || s.tls.alpn.iter().any(|a| a.to_lowercase() == FROM_MITM)
        {
            NEEDS_MITM
        } else {
            return certificate_refusal(s.tls.pin.as_deref(), s.tls.verify_name.as_deref());
        };
        Some(why.to_string())
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        let s = own(spec);
        let mut tls = s.tls.clone();
        tls.sni = if_blank(&s.tls.sni, &s.host);
        Spec::Masque(crate::spec::Masque {
            host: address.to_string(),
            tls,
            ..s.clone()
        })
    }

    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "masque");
        let mut settings = Object::new();
        settings.put("address", &s.host);
        settings.put("port", s.port);
        out.put("settings", settings);
        let mut stream = Object::new();
        stream.put("network", "masque");
        put_link_tls(
            TlsOut {
                server_name: &s.tls.sni,
                alpn: &s.tls.alpn,
                insecure: s.tls.insecure,
                verify_name: s.tls.verify_name.as_deref(),
                ..TlsOut::default()
            },
            s.tls.pin.as_deref(),
            &mut stream,
        );
        // Without settings of its own the core keeps one tunnel open.
        let mut masque = Object::new();
        for (key, value) in [
            ("path", &s.path),
            ("host", &s.authority),
            ("user", &s.user),
            ("pass", &s.password),
        ] {
            if let Some(value) = value.as_ref().filter(|value| !value.is_empty()) {
                masque.put(key, value);
            }
        }
        if !s.headers.is_empty() {
            let mut headers = Object::new();
            for (name, value) in &s.headers {
                headers.put(name, value);
            }
            masque.put("headers", headers);
        }
        if masque.keys().next().is_some() {
            stream.put("masqueSettings", masque);
        }
        out.put("streamSettings", stream);
    }
}
