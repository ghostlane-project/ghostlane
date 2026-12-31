//! A MASQUE proxy (CONNECT-IP) over TLS: HTTP/3, or HTTP/2 where the ALPN
//! says so.

use super::{not_mine, Line};
use crate::json::Object;
use crate::spec::Spec;
use crate::support::{certificate_refusal, put_link_tls, TlsOut, FROM_MITM, NEEDS_MITM};
use crate::text::if_blank;

pub struct Masque;

const SLUG: &str = "masque";

/// The core's bounds on the headers.
const MAX_HEADERS: usize = 64;
const MAX_HEADER_VALUE: usize = 8 * 1024;

fn own(spec: &Spec) -> &crate::spec::Masque {
    match spec {
        Spec::Masque(s) => s,
        _ => not_mine("Masque"),
    }
}

fn takes_headers(s: &crate::spec::Masque) -> bool {
    let login = s.user.is_some() || s.password.is_some();
    let refused = |name: &str, value: &str| {
        let name = name.to_ascii_lowercase();
        name.is_empty()
            || matches!(name.as_str(), "host" | "capsule-protocol")
            || login && name == "authorization"
            || value.len() > MAX_HEADER_VALUE
    };
    s.headers.len() <= MAX_HEADERS && !s.headers.iter().any(|(name, value)| refused(name, value))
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
        let why = if !(1..=65535).contains(&s.port) {
            "the port is not one from 1 to 65535"
        } else if s.user.as_deref().is_some_and(|user| user.contains(':')) {
            "a MASQUE user name cannot hold a ':'"
        } else if s.path.as_deref().is_some_and(|path| !path.starts_with('/')) {
            "the path does not begin with a '/'"
        } else if !takes_headers(s) {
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
            if let Some(value) = value {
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
