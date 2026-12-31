//! AnyTLS over ordinary TLS or REALITY.

use super::{not_mine, reality, Line};
use crate::json::Object;
use crate::spec::Spec;
use crate::support::{
    certificate_refusal, hello_name, mldsa_refusal, put_link_tls, put_reality, TlsOut, FROM_MITM,
    NEEDS_MITM,
};
use crate::text::{if_blank, is_blank};

pub struct AnyTls;

const TLS: &str = "anytls";
const REALITY: &str = "anytls-reality";

const MAX_PASSWORD_BYTES: usize = 4096;

fn own(spec: &Spec) -> &crate::spec::AnyTls {
    match spec {
        Spec::AnyTls(s) => s,
        _ => not_mine("AnyTls"),
    }
}

impl Line for AnyTls {
    fn name(&self) -> &'static str {
        "AnyTls"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[TLS, REALITY]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        let Spec::AnyTls(s) = spec else { return None };
        Some(if s.reality.is_some() { REALITY } else { TLS })
    }

    /// Refused: a password the core does not send, a port it cannot dial, and
    /// what a REALITY or a TLS line of another kind is refused for.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        let why = if s.password.is_empty() || s.password.len() > MAX_PASSWORD_BYTES {
            "an AnyTLS password the core does not send (it sends 1 to 4096 bytes)"
        } else if !(1..=65535).contains(&s.port) {
            "the port is not one from 1 to 65535"
        } else if s.tls.sni.to_lowercase() == FROM_MITM {
            NEEDS_MITM
        } else if let Some(keys) = &s.reality {
            if s.tls.insecure {
                crate::WAIVED_CHECKS
            } else if is_blank(&keys.public_key) {
                "a Reality line with no public key"
            } else if is_blank(&s.tls.sni) {
                "a Reality line with no server name"
            } else {
                return mldsa_refusal(keys.mldsa65_verify.as_deref());
            }
        } else if let Some(why) =
            certificate_refusal(s.tls.pin.as_deref(), s.tls.verify_name.as_deref())
        {
            return Some(why);
        } else if s.tls.alpn.iter().any(|a| a.to_lowercase() == FROM_MITM) {
            NEEDS_MITM
        } else {
            return None;
        };
        Some(why.to_string())
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        let s = own(spec);
        let mut tls = s.tls.clone();
        tls.sni = if_blank(&s.tls.sni, &s.host);
        Spec::AnyTls(crate::spec::AnyTls {
            host: address.to_string(),
            tls,
            ..s.clone()
        })
    }

    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "anytls");
        let mut settings = Object::new();
        settings.put("address", &s.host);
        settings.put("port", s.port);
        settings.put("password", &s.password);
        out.put("settings", settings);
        let mut stream = Object::new();
        stream.put("network", "raw");
        match &s.reality {
            Some(keys) => put_reality(
                &s.tls.sni,
                &reality::hello(s.tls.fingerprint.as_deref()),
                &keys.public_key,
                &keys.short_id,
                keys.spider_x.as_deref(),
                keys.mldsa65_verify.as_deref(),
                &mut stream,
            ),
            None => put_link_tls(
                TlsOut {
                    server_name: &s.tls.sni,
                    fingerprint: Some(hello_name(s.tls.fingerprint.as_deref())),
                    alpn: &s.tls.alpn,
                    insecure: s.tls.insecure,
                    verify_name: s.tls.verify_name.as_deref(),
                    ..TlsOut::default()
                },
                s.tls.pin.as_deref(),
                &mut stream,
            ),
        }
        out.put("streamSettings", stream);
    }
}
