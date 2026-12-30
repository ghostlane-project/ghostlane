//! WebTunnel: VLESS over WebSocket or over HTTP upgrade, with ordinary TLS.

use super::{not_mine, Line};
use crate::json::Object;
use crate::spec::{Spec, Transport, Vless};
use crate::support::{
    certificate_refusal, encryption_refusal, flow_refusal, hello_name, pin_vless, put_fragment,
    put_link_tls, put_transport, put_vless, TlsOut,
};
use crate::text::is_blank;

pub struct WebTunnel;

const WS: &str = "webtunnel-ws";
const HTTP_UPGRADE: &str = "webtunnel-httpupgrade";

fn own(spec: &Spec) -> &Vless {
    match spec {
        Spec::Vless(s) => s,
        _ => not_mine("WebTunnel"),
    }
}

impl Line for WebTunnel {
    fn name(&self) -> &'static str {
        "WebTunnel"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[WS, HTTP_UPGRADE]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        let Spec::Vless(s) = spec else { return None };
        if s.plain || !is_blank(&s.public_key) {
            return None;
        }
        match s.transport {
            Transport::Ws { .. } => Some(WS),
            Transport::HttpUpgrade { .. } => Some(HTTP_UPGRADE),
            _ => None,
        }
    }

    /// Refused: a flow other than Vision, and an encryption the core cannot
    /// read. A link that waives certificate
    /// checks (`allowInsecure`) is carried: the core honours the key only
    /// when the config sets it, and warns.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        flow_refusal(s.flow.as_deref())
            .or_else(|| encryption_refusal(s.encryption.as_deref()))
            .or_else(|| certificate_refusal(s.pin.as_deref(), s.verify_name.as_deref()))
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        Spec::Vless(pin_vless(own(spec), address))
    }

    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        put_vless(s, out);
        let mut stream = Object::new();
        put_transport(&s.transport, s.disguise.as_ref(), &mut stream);
        put_link_tls(
            TlsOut {
                server_name: &s.sni,
                fingerprint: Some(hello_name(Some(&s.fingerprint))),
                alpn: &s.alpn,
                insecure: s.insecure,
                verify_name: s.verify_name.as_deref(),
                ..TlsOut::default()
            },
            s.pin.as_deref(),
            &mut stream,
        );
        put_fragment(spec, &mut stream);
        out.put("streamSettings", stream);
    }
}
