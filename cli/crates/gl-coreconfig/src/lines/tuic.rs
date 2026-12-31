//! TUIC version 5, over TLS on QUIC.

use super::{not_mine, Line};
use crate::json::Object;
use crate::spec::Spec;
use crate::support::{certificate_refusal, put_link_tls, TlsOut, FROM_MITM, NEEDS_MITM};
use crate::text::if_blank;

pub struct Tuic;

const SLUG: &str = "tuic";

const MAX_PASSWORD_BYTES: usize = 4096;

fn own(spec: &Spec) -> &crate::spec::Tuic {
    match spec {
        Spec::Tuic(s) => s,
        _ => not_mine("Tuic"),
    }
}

fn is_uuid(text: &str) -> bool {
    text.len() == 36
        && text.bytes().enumerate().all(|(at, b)| {
            if matches!(at, 8 | 13 | 18 | 23) {
                b == b'-'
            } else {
                b.is_ascii_hexdigit()
            }
        })
}

impl Line for Tuic {
    fn name(&self) -> &'static str {
        "Tuic"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[SLUG]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        matches!(spec, Spec::Tuic(_)).then_some(SLUG)
    }

    /// Refused: a user that is no UUID, a password the core does not send, a
    /// port it cannot dial, a congestion control or a UDP relay mode it does
    /// not have, `fromMitm`, and a broken pin.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        let not_of = |said: &Option<String>, names: &[&str]| {
            said.as_deref().is_some_and(|said| !names.contains(&said))
        };
        let why = if s.password.len() > MAX_PASSWORD_BYTES {
            "a TUIC password longer than the app sends"
        } else if !(1..=65535).contains(&s.port) {
            "the port is not one from 1 to 65535"
        } else if !is_uuid(&s.uuid) {
            "the link's TUIC user is not a UUID"
        } else if not_of(&s.congestion, &["bbr", "cubic", "newreno"]) {
            "a congestion control the core does not have"
        } else if not_of(&s.udp_relay_mode, &["native", "quic"]) {
            "a UDP relay mode the core does not have"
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
        Spec::Tuic(crate::spec::Tuic {
            host: address.to_string(),
            tls,
            ..s.clone()
        })
    }

    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "tuic");
        let mut settings = Object::new();
        settings.put("address", &s.host);
        settings.put("port", s.port);
        settings.put("uuid", &s.uuid);
        settings.put("password", &s.password);
        if let Some(name) = &s.congestion {
            settings.put("congestion", name);
        }
        if let Some(mode) = &s.udp_relay_mode {
            settings.put("udpRelayMode", mode);
        }
        if s.zero_rtt {
            settings.put("zeroRtt", true);
        }
        out.put("settings", settings);
        let mut stream = Object::new();
        stream.put("network", "tuic");
        // QUIC's hello is the core's own: no fingerprint.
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
        out.put("streamSettings", stream);
    }
}
