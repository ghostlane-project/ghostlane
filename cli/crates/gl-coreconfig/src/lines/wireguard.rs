//! WireGuard, and AmneziaWG where the link has its values. The core's outbound
//! has no transport of its own, so no `streamSettings` are written.

use std::net::IpAddr;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;

use super::{not_mine, Line};
use crate::json::{strings, Json, Object};
use crate::spec::{Amnezia, Keepalive, Spec};

pub struct WireGuard;

const PLAIN: &str = "wireguard";
const AMNEZIA: &str = "amneziawg";

/// The core's bounds.
const MTU: std::ops::RangeInclusive<i32> = 1280..=1420;
const MAX_ALLOWED_IPS: usize = 256;
const MAX_DNS: usize = 8;

fn own(spec: &Spec) -> &crate::spec::WireGuard {
    match spec {
        Spec::WireGuard(s) => s,
        _ => not_mine("WireGuard"),
    }
}

fn is_key(text: &str) -> bool {
    text.len() == 44 && STANDARD.decode(text).is_ok_and(|key| key.len() == 32)
}

/// One address of a family at most.
fn one_of_a_family(addresses: &[String]) -> bool {
    let family = |text: &String| {
        let ip = text.split('/').next().unwrap_or("");
        ip.parse::<IpAddr>().ok().map(|ip| ip.is_ipv4())
    };
    let families: Vec<Option<bool>> = addresses.iter().map(family).collect();
    families.iter().all(Option::is_some)
        && families.len() <= 2
        && (families.len() < 2 || families[0] != families[1])
}

/// The name is as the core reads an endpoint's: letters, digits and `-._`, or
/// an address.
fn is_endpoint_host(host: &str) -> bool {
    host.parse::<IpAddr>().is_ok()
        || !host.is_empty()
            && host
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"-._".contains(&b))
}

/// Whether a tunnel with these differs from plain WireGuard: junk packets,
/// padding, a message type other than WireGuard's own, a packet before the
/// handshake, or anything of the third version. `jmin` and `jmax` without a
/// `jc` change nothing.
fn obfuscated(values: &Amnezia) -> bool {
    let positive = |number: &Option<u32>| number.is_some_and(|n| n > 0);
    [&values.jc, &values.s1, &values.s2, &values.s3, &values.s4]
        .into_iter()
        .any(positive)
        || [&values.h1, &values.h2, &values.h3, &values.h4]
            .into_iter()
            .zip(["1", "2", "3", "4"])
            .any(|(said, own)| said.as_deref().is_some_and(|said| said != own))
        || [&values.i1, &values.i2, &values.i3, &values.i4, &values.i5]
            .into_iter()
            .any(|packet| packet.as_ref().is_some_and(|p| !p.trim().is_empty()))
        || later(values).iter().any(|(_, value)| value.is_some())
        || values.random_trailers
        || values.disable_cookies
}

/// The third version's texts, by the names the core has for them.
fn later(values: &Amnezia) -> [(&'static str, &Option<String>); 7] {
    [
        ("headerProtectionKey", &values.header_protection_key),
        ("contentPaddingAddition", &values.content_padding_addition),
        ("rekeyAfterTime", &values.rekey_after_time),
        ("rekeyTimeout", &values.rekey_timeout),
        ("rejectAfterTime", &values.reject_after_time),
        ("keepaliveTimeout", &values.keepalive_timeout),
        ("maxHandshakeAttempts", &values.max_handshake_attempts),
    ]
}

fn put_amnezia(values: &Amnezia) -> Object {
    let mut out = Object::new();
    for (name, value) in [
        ("jc", values.jc),
        ("jmin", values.jmin),
        ("jmax", values.jmax),
        ("s1", values.s1),
        ("s2", values.s2),
        ("s3", values.s3),
        ("s4", values.s4),
    ] {
        if let Some(value) = value {
            out.put(name, i64::from(value));
        }
    }
    for (name, value) in [
        ("h1", &values.h1),
        ("h2", &values.h2),
        ("h3", &values.h3),
        ("h4", &values.h4),
        ("i1", &values.i1),
        ("i2", &values.i2),
        ("i3", &values.i3),
        ("i4", &values.i4),
        ("i5", &values.i5),
    ]
    .into_iter()
    .chain(later(values))
    {
        if let Some(value) = value {
            out.put(name, value);
        }
    }
    for (name, on) in [
        ("randomTrailers", values.random_trailers),
        ("disableCookies", values.disable_cookies),
    ] {
        if on {
            out.put(name, true);
        }
    }
    out
}

impl Line for WireGuard {
    fn name(&self) -> &'static str {
        "WireGuard"
    }

    fn shapes(&self) -> &'static [&'static str] {
        &[PLAIN, AMNEZIA]
    }

    fn shape(&self, spec: &Spec) -> Option<&'static str> {
        let Spec::WireGuard(s) = spec else {
            return None;
        };
        Some(if s.amnezia.as_ref().is_some_and(obfuscated) {
            AMNEZIA
        } else {
            PLAIN
        })
    }

    /// Refused: keys that are not 32 bytes, a port or a name the core cannot
    /// dial, and addresses, ranges, an MTU, reserved bytes or resolvers
    /// outside what it takes.
    fn refusal(&self, spec: &Spec) -> Option<String> {
        let s = own(spec);
        let keys = [Some(&s.secret_key), Some(&s.public_key)];
        let why =
            if !keys
                .into_iter()
                .chain([s.preshared_key.as_ref()])
                .flatten()
                .all(|key| is_key(key))
            {
                "a WireGuard key is not 32 bytes"
            } else if !(1..=65535).contains(&s.port) {
                "the port is not one from 1 to 65535"
            } else if !is_endpoint_host(&s.host) {
                "the server's name is not one the core dials"
            } else if !one_of_a_family(&s.addresses) {
                "the tunnel's addresses are more than one of IPv4 and one of IPv6"
            } else if s.allowed_ips.len() > MAX_ALLOWED_IPS {
                "more allowed address ranges than the core takes"
            } else if s.mtu.is_some_and(|mtu| !MTU.contains(&mtu)) {
                "an MTU outside 1280 to 1420"
            } else if s.reserved.as_ref().is_some_and(|bytes| {
                bytes.len() != 3 || bytes.iter().any(|b| !(0..=255).contains(b))
            }) {
                "reserved is not three bytes"
            } else if s.dns.len() > MAX_DNS {
                "more resolvers than the core takes"
            } else {
                return None;
            };
        Some(why.to_string())
    }

    fn pin_host(&self, spec: &Spec, address: &str) -> Spec {
        spec.with_host(address)
    }

    fn put_outbound(&self, spec: &Spec, out: &mut Object) {
        let s = own(spec);
        out.put("protocol", "wireguard");
        let mut peer = Object::new();
        peer.put("publicKey", &s.public_key);
        if let Some(key) = &s.preshared_key {
            peer.put("preSharedKey", key);
        }
        let endpoint = if s.host.contains(':') {
            format!("[{}]:{}", s.host, s.port)
        } else {
            format!("{}:{}", s.host, s.port)
        };
        peer.put("endpoint", endpoint);
        match &s.keepalive {
            Some(Keepalive::Seconds(seconds)) => peer.put("keepAlive", i32::from(*seconds)),
            Some(Keepalive::Range(range)) => peer.put("keepAlive", range),
            None => {}
        }
        if !s.allowed_ips.is_empty() {
            peer.put("allowedIPs", strings(&s.allowed_ips));
        }
        let mut settings = Object::new();
        settings.put("secretKey", &s.secret_key);
        if !s.addresses.is_empty() {
            settings.put("address", strings(&s.addresses));
        }
        settings.put("peers", Json::Array(vec![peer.into()]));
        if let Some(mtu) = s.mtu {
            settings.put("mtu", mtu);
        }
        if let Some(bytes) = &s.reserved {
            let bytes = bytes.iter().map(|b| Json::from(*b)).collect::<Vec<_>>();
            settings.put("reserved", bytes);
        }
        if !s.dns.is_empty() {
            settings.put("remoteDNS", strings(&s.dns));
        }
        if let Some(values) = s.amnezia.as_ref().filter(|values| obfuscated(values)) {
            settings.put("amnezia", put_amnezia(values));
        }
        out.put("settings", settings);
    }
}
