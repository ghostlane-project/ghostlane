//! A plain SOCKS5 proxy over TCP, with a login or without. No TLS, no other
//! transport.

use super::{not_mine, Line};
use crate::json::Object;
use crate::spec::Spec;
use crate::support::{fragment_for, put_fragment};

pub struct Socks;

const SLUG: &str = "socks";

/// RFC 1929 gives each half of the login one byte for its length.
const MAX_BYTES: usize = 255;

fn own(spec: &Spec) -> &crate::spec::Socks {
    match spec {
        Spec::Socks(s) => s,
        _ => not_mine("Socks"),
    }
}

impl Line for Socks {
    fn name(&self) -> &'static str {
        "Socks"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[SLUG]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        matches!(spec, Spec::Socks(_)).then_some(SLUG)
    }

    /// Refused: a login longer than the protocol can say, and a port that is
    /// none. Neither is quoted.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        if let Some(login) = &s.login {
            let fits = |half: &str| (1..=MAX_BYTES).contains(&half.len());
            if !fits(&login.username) || !fits(&login.password) {
                return Some(format!(
                    "a SOCKS5 login the core does not send: each half is 1 to {MAX_BYTES} bytes"
                ));
            }
        }
        (!(1..=65535).contains(&s.port))
            .then(|| "a SOCKS5 port that is none: 1 to 65535".to_string())
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        own(spec);
        spec.with_host(address)
    }

    /// The core's `socks` protocol with one flattened server, over its
    /// default stream.
    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "socks");
        let mut settings = Object::new();
        settings.put("address", &s.host);
        settings.put("port", s.port);
        if let Some(login) = &s.login {
            settings.put("user", &login.username);
            settings.put("pass", &login.password);
        }
        out.put("settings", settings);
        let mut stream = Object::new();
        put_fragment(spec, &mut stream);
        if fragment_for(spec).is_some() {
            out.put("streamSettings", stream);
        }
    }
}
