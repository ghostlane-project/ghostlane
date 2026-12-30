//! Hysteria2, with or without Salamander or Gecko, on one port or hopping among
//! several, straight to the server or through a relay.

use super::{not_mine, Line};
use crate::json::{Json, Object};
use crate::spec::Spec;
use crate::support::{certificate_refusal, pin, put_tls, TlsOut};
use crate::text::if_blank;

pub struct Hysteria2;

const SLUG: &str = "hysteria2";

/// What a client of Hysteria's own sends Gecko's pieces in when it is told no
/// sizes, and a link has no place for them. Whatever sizes a server was given,
/// it reads these: they are the sender's business.
const GECKO_SIZES: &str = "512-1200";

fn own(spec: &Spec) -> &crate::spec::Hysteria2 {
    match spec {
        Spec::Hysteria2(s) => s,
        _ => not_mine("Hysteria2"),
    }
}

impl Line for Hysteria2 {
    fn name(&self) -> &'static str {
        "Hysteria2"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[SLUG]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        matches!(spec, Spec::Hysteria2(_)).then_some(SLUG)
    }

    /// Refused: a pin that is not a SHA-256 in hex, a password the core will
    /// not send, and an obfuscation's password outside 4 to 4096 bytes. A link
    /// asked to skip verification with no pin is carried.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        let auth = &s.password;
        let named = certificate_refusal(None, s.verify_name.as_deref());
        let why = if s
            .cert_pin_sha256
            .as_deref()
            .is_some_and(|p| pin(p).is_none())
        {
            "the certificate pin is not a SHA-256 in hex"
        } else if named.is_some() {
            return named;
        } else if auth.is_empty()
            || auth.len() > 4096
            || auth.chars().any(|c| c < ' ' || c == '\u{7f}')
        {
            "a Hysteria2 password the core does not send"
        } else if s
            .obfs_password
            .as_ref()
            .is_some_and(|o| !(4..=4096).contains(&o.len()))
        {
            "a Salamander password outside 4 to 4096 bytes"
        } else {
            return None;
        };
        Some(why.to_string())
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        let s = own(spec);
        Spec::Hysteria2(crate::spec::Hysteria2 {
            host: address.to_string(),
            sni: if_blank(&s.sni, &s.host),
            ..s.clone()
        })
    }

    /// The core's `hysteria` protocol at version 2 over its QUIC transport
    /// with TLS: no fingerprint, no ALPN, a published pin or name verified and
    /// `insecure=1` written only when there is neither. Under Salamander the
    /// Chrome parrot is off. Gecko is Salamander's mask with sizes for the
    /// pieces the handshake is cut into: the core knows it by `packetSize`.
    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "hysteria");
        let mut settings = Object::new();
        settings.put("version", 2);
        settings.put("address", &s.host);
        settings.put("port", s.port);
        out.put("settings", settings);

        let mut stream = Object::new();
        stream.put("network", "hysteria");
        put_tls(
            TlsOut {
                server_name: &s.sni,
                pin: s
                    .cert_pin_sha256
                    .as_deref()
                    .map(|p| pin(p).expect("a refused pin is never written")),
                insecure: s.insecure && s.cert_pin_sha256.is_none() && s.verify_name.is_none(),
                verify_name: s.verify_name.as_deref(),
                ..TlsOut::default()
            },
            &mut stream,
        );
        let mut hysteria = Object::new();
        hysteria.put("version", 2);
        hysteria.put("auth", &s.password);
        stream.put("hysteriaSettings", hysteria);
        if s.obfs_password.is_some() || s.hop.is_some() || s.relay.is_some() || s.noise.is_some() {
            let mut udp: Vec<Json> = Vec::new();
            // Noise keeps the place it had beside Salamander.
            let noise = s.noise.as_ref().map(noise_mask);
            let first = s
                .noise
                .as_ref()
                .is_some_and(|noise| noise.before_salamander);
            if first {
                udp.extend(noise.clone());
            }
            if let Some(obfs) = &s.obfs_password {
                let mut salamander_settings = Object::new();
                salamander_settings.put("password", obfs);
                if s.gecko {
                    salamander_settings.put("packetSize", GECKO_SIZES);
                }
                let mut salamander = Object::new();
                salamander.put("type", "salamander");
                salamander.put("settings", salamander_settings);
                udp.push(salamander.into());
            }
            if !first {
                udp.extend(noise);
            }
            // Last of the UDP masks: the core dials only an outermost one.
            if let Some(hop) = &s.hop {
                let mut hop_settings = Object::new();
                hop_settings.put("mode", "intervalRemote");
                hop_settings.put("remotePorts", &hop.ports);
                if let Some(interval) = &hop.interval {
                    hop_settings.put("interval", interval);
                }
                let mut udphop = Object::new();
                udphop.put("type", "udphop");
                udphop.put("settings", hop_settings);
                udp.push(udphop.into());
            }
            // The core's own mask, last: it stands for the socket.
            if let Some(relay) = &s.relay {
                let mut relay_settings = Object::new();
                relay_settings.put("service", &relay.service);
                relay_settings.put("room", &relay.room);
                if !relay.resolvers.is_empty() {
                    relay_settings.put(
                        "resolvers",
                        relay.resolvers.iter().map(Json::from).collect::<Vec<_>>(),
                    );
                }
                let mut mask = Object::new();
                mask.put("type", "relay");
                mask.put("settings", relay_settings);
                udp.push(mask.into());
            }
            let mut mask = Object::new();
            mask.put("udp", Json::Array(udp));
            if s.obfs_password.is_some() {
                let mut quic = Object::new();
                quic.put("disableChromeParrot", true);
                mask.put("quicParams", quic);
            }
            stream.put("finalmask", mask);
        }
        out.put("streamSettings", stream);
    }
}

fn noise_mask(noise: &crate::spec::Noise) -> Json {
    let mut mask = Object::new();
    mask.put("type", "noise");
    mask.put("settings", Json::Raw(noise.settings.clone()));
    mask.into()
}
