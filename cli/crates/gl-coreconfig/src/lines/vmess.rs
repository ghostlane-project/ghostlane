//! VMess AEAD, as v2rayN's share link gives it: over raw TCP, WebSocket,
//! gRPC or HTTP upgrade, each with ordinary TLS or with none.

use super::{not_mine, Line};
use crate::json::{Json, Object};
use crate::spec::{Spec, Transport};
use crate::support::{
    certificate_refusal, hello_name, put_fragment, put_link_tls, put_transport, upgrade_host_or,
    TlsOut,
};
use crate::text::{if_blank, trim};

pub struct Vmess;

const RAW: &str = "vmess-raw";
const WS: &str = "vmess-ws";
const GRPC: &str = "vmess-grpc";
const HTTP_UPGRADE: &str = "vmess-httpupgrade";
const RAW_TLS: &str = "vmess-raw-tls";
const WS_TLS: &str = "vmess-ws-tls";
const GRPC_TLS: &str = "vmess-grpc-tls";
const HTTP_UPGRADE_TLS: &str = "vmess-httpupgrade-tls";

/// The body ciphers written as a link says them.
const CIPHERS: [&str; 3] = ["auto", "aes-128-gcm", "chacha20-poly1305"];

const ID: &str =
    "a VMess id that is neither a UUID nor 1 to 30 bytes of text, which the core does not read";
const PORT: &str = "a port outside 1 to 65535";

fn own(spec: &Spec) -> &crate::spec::Vmess {
    match spec {
        Spec::Vmess(s) => s,
        _ => not_mine("Vmess"),
    }
}

/// The link's `scy` as a config is given it: trimmed and lower case, and any
/// word but [`CIPHERS`] as `auto`.
fn cipher(spec: &crate::spec::Vmess) -> String {
    let c = trim(&spec.security).to_lowercase();
    if CIPHERS.contains(&c.as_str()) {
        c
    } else {
        "auto".to_string()
    }
}

/// Whether the core reads `id` as a user id, as Xray-core's
/// `uuid.ParseString` does: 1 to 30 bytes of any text, or 32 to 36 bytes
/// that are hex digits in groups of 8, 4, 4, 4 and 12, each after at most
/// one `-`, with whatever follows the last group ignored.
fn reads_id(id: &str) -> bool {
    let bytes = id.as_bytes();
    if (1..=30).contains(&bytes.len()) {
        return true;
    }
    if !(32..=36).contains(&bytes.len()) {
        return false;
    }
    let mut at = 0;
    for group in [8usize, 4, 4, 4, 12] {
        if at < bytes.len() && bytes[at] == b'-' {
            at += 1;
        }
        if at + group > bytes.len() {
            return false;
        }
        if !bytes[at..at + group].iter().all(|b| b.is_ascii_hexdigit()) {
            return false;
        }
        at += group;
    }
    true
}

impl Line for Vmess {
    fn name(&self) -> &'static str {
        "Vmess"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[
            RAW,
            WS,
            GRPC,
            HTTP_UPGRADE,
            RAW_TLS,
            WS_TLS,
            GRPC_TLS,
            HTTP_UPGRADE_TLS,
        ]
    }

    /// By the transport and whether there is TLS; HTTP/2 and XHTTP are no shape of it.
    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        let Spec::Vmess(s) = spec else { return None };
        let tls = s.tls.is_some();
        match s.transport {
            Transport::Tcp => Some(if tls { RAW_TLS } else { RAW }),
            Transport::Ws { .. } => Some(if tls { WS_TLS } else { WS }),
            Transport::Grpc { .. } => Some(if tls { GRPC_TLS } else { GRPC }),
            Transport::HttpUpgrade { .. } => {
                Some(if tls { HTTP_UPGRADE_TLS } else { HTTP_UPGRADE })
            }
            _ => None,
        }
    }

    /// Refused: an id the core cannot read, and a port that is none. An
    /// alterId and an older cipher word are written as AEAD with `auto`.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        let why = if !reads_id(&s.uuid) {
            ID
        } else if !(1..=65535).contains(&s.port) {
            PORT
        } else {
            let tls = s.tls.as_ref()?;
            return certificate_refusal(tls.pin.as_deref(), tls.verify_name.as_deref());
        };
        Some(why.to_string())
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        let s = own(spec);
        let name = s.host.as_str();
        Spec::Vmess(crate::spec::Vmess {
            host: address.to_string(),
            tls: s.tls.as_ref().map(|t| {
                let mut t = t.clone();
                t.sni = if_blank(&t.sni, name);
                t
            }),
            transport: upgrade_host_or(&s.transport, name),
            ..s.clone()
        })
    }

    /// One server and one user, with no alterId and the link's cipher; TLS
    /// as the link gives it.
    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "vmess");
        let mut user = Object::new();
        user.put("id", &s.uuid);
        user.put("security", cipher(s));
        let mut server = Object::new();
        server.put("address", &s.host);
        server.put("port", s.port);
        server.put("users", Json::Array(vec![user.into()]));
        let mut settings = Object::new();
        settings.put("vnext", Json::Array(vec![server.into()]));
        out.put("settings", settings);
        let mut stream = Object::new();
        put_transport(&s.transport, s.disguise.as_ref(), &mut stream);
        if let Some(tls) = &s.tls {
            put_link_tls(
                TlsOut {
                    server_name: &tls.sni,
                    fingerprint: Some(hello_name(tls.fingerprint.as_deref())),
                    alpn: &tls.alpn,
                    insecure: tls.insecure,
                    verify_name: tls.verify_name.as_deref(),
                    ..TlsOut::default()
                },
                tls.pin.as_deref(),
                &mut stream,
            );
        }
        put_fragment(spec, &mut stream);
        out.put("streamSettings", stream);
    }
}

#[cfg(test)]
mod tests {
    use crate::spec::{Spec, Transport, Vmess};
    use crate::{build, refusal, SocksLogin};

    fn line(alter_id: i32, security: &str) -> Spec {
        Spec::Vmess(Vmess {
            uuid: "44444444-4444-4444-4444-444444444444".to_string(),
            host: "127.0.0.1".to_string(),
            port: 10086,
            alter_id,
            security: security.to_string(),
            tls: None,
            transport: Transport::Tcp,
            tag: "vm".to_string(),
            disguise: None,
            fragment: None,
        })
    }

    /// The app's rule: the old handshake's alterId and cipher words change
    /// nothing in what is written.
    #[test]
    fn an_old_alter_id_or_cipher_word_is_written_as_aead_with_auto() {
        let login = SocksLogin::new("u", "p");
        let written = |spec: &Spec| build(spec, &login, 10808, false).expect("a config");
        let modern = written(&line(0, "auto"));
        for (alter_id, security) in [
            (1, "auto"),
            (64, "none"),
            (0, "zero"),
            (2, "aes-128-cfb"),
            (0, "AES-256-GCM"),
        ] {
            let old = line(alter_id, security);
            assert_eq!(refusal(&old), None, "{alter_id} {security}");
            assert_eq!(written(&old), modern, "{alter_id} {security}");
        }
        assert!(written(&line(0, " AES-128-GCM ")).contains("\"security\":\"aes-128-gcm\""));
    }
}
