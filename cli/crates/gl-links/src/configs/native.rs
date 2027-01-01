//! The servers of TUIC, AnyTLS, WireGuard and MASQUE in the three forms of
//! config, each as the parts of its link. A server that lacks what the link
//! needs is left out; one the app cannot dial is kept, and says why when its
//! link is read.

use serde_json::Value;

use super::{
    filled, flag, lower, masks_of, name_of, obj, objects, port, text, texts, too_deep, Object,
};
use crate::native::{folded, host_and_port, write};
use crate::text::percent_encode;
use crate::wireguard::AMNEZIA_NAMES;

/// The peers of one outbound that are listed: as many as the core takes.
const MAX_PEERS: usize = 8;

pub(super) struct Native {
    scheme: &'static str,
    /// As it is written before the `@`.
    user: String,
    pub(super) name: String,
    host: String,
    port: u16,
    params: Vec<(&'static str, String)>,
}

impl Native {
    pub(super) fn link(&self, name: &str) -> String {
        let params: Vec<(&str, &str)> = self
            .params
            .iter()
            .map(|(key, value)| (*key, value.as_str()))
            .collect();
        write(
            self.scheme,
            &self.user,
            &self.host,
            self.port,
            &params,
            name,
        )
    }

    fn of(scheme: &'static str, user: String, host: String, port: u16) -> Option<Native> {
        (!host.is_empty()).then(|| Native {
            scheme,
            user,
            name: String::new(),
            host,
            port,
            params: Vec::new(),
        })
    }

    fn say(&mut self, key: &'static str, value: impl Into<String>) {
        self.params.push((key, value.into()));
    }
}

fn one(set: bool) -> &'static str {
    if set {
        "1"
    } else {
        ""
    }
}

fn joined(o: &Object, key: &str) -> String {
    texts(o, key).join(",")
}

/// `a` and `b` as a link's user part writes them.
fn pair(a: &str, b: &str) -> String {
    format!("{}:{}", percent_encode(a), percent_encode(b))
}

fn either(o: &Object, key: &str, other: &str) -> String {
    filled(text(o, key)).unwrap_or_else(|| text(o, other))
}

/// AmneziaWG's own, whichever way a client writes their names:
/// `headerProtectionKey`, `header-protection-key`.
fn say_amnezia(server: &mut Native, values: &Object) {
    for name in AMNEZIA_NAMES {
        if let Some(key) = values.keys().find(|key| folded(key) == name) {
            server.say(name, text(values, key));
        }
    }
}

// Xray's, and the core's own shapes

/// Whether the outbound's protocol is one of these kinds.
pub(super) fn is_xray(outbound: &Object) -> bool {
    matches!(
        lower(outbound, "protocol").as_str(),
        "tuic" | "anytls" | "wireguard" | "masque"
    )
}

pub(super) fn of_xray(outbound: &Object) -> Vec<Native> {
    let protocol = lower(outbound, "protocol");
    let settings = obj(outbound, "settings");
    let stream = obj(outbound, "streamSettings");
    // A mask the server has to share is one no link of these kinds can say.
    if protocol != "anytls" && masks_of(obj(stream, "finalmask"), false, true).is_none() {
        return Vec::new();
    }
    let mut servers: Vec<Native> = match protocol.as_str() {
        "tuic" => xray_tuic(settings, stream).into_iter().collect(),
        "anytls" => xray_anytls(settings, stream).into_iter().collect(),
        "wireguard" => xray_wireguard(settings),
        "masque" => xray_masque(settings, stream).into_iter().collect(),
        _ => Vec::new(),
    };
    for server in &mut servers {
        server.name = name_of(text(outbound, "tag"));
    }
    servers
}

fn xray_tuic(settings: &Object, stream: &Object) -> Option<Native> {
    if !matches!(lower(stream, "security").as_str(), "" | "tls") {
        return None;
    }
    let tls = obj(stream, "tlsSettings");
    let uuid = filled(text(settings, "uuid"))?;
    let mut server = Native::of(
        "tuic",
        pair(&uuid, &text(settings, "password")),
        text(settings, "address"),
        port(settings, "port")?,
    )?;
    server.say("congestion_control", text(settings, "congestion"));
    server.say("alpn", joined(tls, "alpn"));
    server.say("sni", text(tls, "serverName"));
    server.say("udp_relay_mode", text(settings, "udpRelayMode"));
    server.say("allow_insecure", one(flag(tls, "allowInsecure")));
    server.say("zero_rtt_handshake", one(flag(settings, "zeroRtt")));
    server.say("pcs", joined(tls, "pinnedPeerCertSha256"));
    server.say("vcn", joined(tls, "verifyPeerCertByName"));
    Some(server)
}

fn xray_anytls(settings: &Object, stream: &Object) -> Option<Native> {
    if !matches!(lower(stream, "network").as_str(), "" | "tcp" | "raw") {
        return None;
    }
    let password = filled(text(settings, "password"))?;
    let mut server = Native::of(
        "anytls",
        percent_encode(&password),
        text(settings, "address"),
        port(settings, "port")?,
    )?;
    match lower(stream, "security").as_str() {
        "tls" => {
            let tls = obj(stream, "tlsSettings");
            server.say("sni", text(tls, "serverName"));
            server.say("insecure", one(flag(tls, "allowInsecure")));
            server.say("fp", text(tls, "fingerprint"));
            server.say("alpn", joined(tls, "alpn"));
            server.say("pcs", joined(tls, "pinnedPeerCertSha256"));
        }
        "reality" => {
            let keys = obj(stream, "realitySettings");
            server.say("sni", text(keys, "serverName"));
            server.say("fp", text(keys, "fingerprint"));
            server.say("security", "reality");
            server.say("pbk", filled(either(keys, "publicKey", "password"))?);
            server.say("sid", text(keys, "shortId"));
            server.say("spx", text(keys, "spiderX"));
            server.say("pqv", text(keys, "mldsa65Verify"));
        }
        _ => return None,
    }
    Some(server)
}

fn xray_wireguard(settings: &Object) -> Vec<Native> {
    let Some(private) = filled(text(settings, "secretKey")) else {
        return Vec::new();
    };
    objects(settings, "peers")
        .into_iter()
        .take(MAX_PEERS)
        .filter_map(|peer| {
            let (host, port) = host_and_port(&text(peer, "endpoint"))?;
            let mut server = Native::of("wireguard", percent_encode(&private), host, port?)?;
            server.say("publickey", text(peer, "publicKey"));
            server.say("presharedkey", text(peer, "preSharedKey"));
            server.say("address", joined(settings, "address"));
            server.say("dns", joined(settings, "remoteDNS"));
            server.say("mtu", text(settings, "mtu"));
            server.say("keepalive", text(peer, "keepAlive"));
            server.say("reserved", joined(settings, "reserved"));
            server.say("allowedips", joined(peer, "allowedIPs"));
            say_amnezia(&mut server, obj(settings, "amnezia"));
            Some(server)
        })
        .collect()
}

fn xray_masque(settings: &Object, stream: &Object) -> Option<Native> {
    if !matches!(lower(stream, "security").as_str(), "" | "tls") {
        return None;
    }
    let tls = obj(stream, "tlsSettings");
    let masque = obj(stream, "masqueSettings");
    let (user, pass) = (text(masque, "user"), text(masque, "pass"));
    let login = if user.is_empty() && pass.is_empty() {
        String::new()
    } else {
        pair(&user, &pass)
    };
    let mut server = Native::of(
        "masque",
        login,
        text(settings, "address"),
        port(settings, "port")?,
    )?;
    let warp = !matches!(
        masque.get("warp"),
        None | Some(Value::Null | Value::Bool(false))
    );
    server.say("security", if warp { "warp" } else { "tls" });
    server.say("alpn", joined(tls, "alpn"));
    server.say("sni", text(tls, "serverName"));
    server.say("path", text(masque, "path"));
    server.say("host", text(masque, "host"));
    let headers = obj(masque, "headers");
    // Headers are texts: an object among them is nothing a link says.
    let written = Value::Object(headers.clone());
    if !headers.is_empty() && !too_deep(&written, 2) {
        server.say("headers", written.to_string());
    }
    server.say("pcs", joined(tls, "pinnedPeerCertSha256"));
    server.say("allowInsecure", one(flag(tls, "allowInsecure")));
    Some(server)
}

// sing-box: its outbounds, and the WireGuard of its endpoints

/// Whether the outbound's or endpoint's type is one of these kinds.
pub(super) fn is_sing_box(outbound: &Object) -> bool {
    matches!(
        lower(outbound, "type").as_str(),
        "tuic" | "anytls" | "wireguard"
    )
}

pub(super) fn of_sing_box(outbound: &Object) -> Vec<Native> {
    let mut servers: Vec<Native> = match lower(outbound, "type").as_str() {
        "tuic" => sing_box_tuic(outbound).into_iter().collect(),
        "anytls" => sing_box_anytls(outbound).into_iter().collect(),
        "wireguard" => sing_box_wireguard(outbound),
        _ => Vec::new(),
    };
    for server in &mut servers {
        server.name = name_of(text(outbound, "tag"));
    }
    servers
}

fn sing_box_tuic(outbound: &Object) -> Option<Native> {
    let tls = obj(outbound, "tls");
    let uuid = filled(text(outbound, "uuid")).filter(|_| flag(tls, "enabled"))?;
    let mut server = Native::of(
        "tuic",
        pair(&uuid, &text(outbound, "password")),
        text(outbound, "server"),
        port(outbound, "server_port")?,
    )?;
    server.say("congestion_control", text(outbound, "congestion_control"));
    server.say("alpn", joined(tls, "alpn"));
    server.say("sni", text(tls, "server_name"));
    server.say("udp_relay_mode", text(outbound, "udp_relay_mode"));
    server.say("allow_insecure", one(flag(tls, "insecure")));
    server.say(
        "zero_rtt_handshake",
        one(flag(outbound, "zero_rtt_handshake")),
    );
    Some(server)
}

fn sing_box_anytls(outbound: &Object) -> Option<Native> {
    let tls = obj(outbound, "tls");
    let password = filled(text(outbound, "password")).filter(|_| flag(tls, "enabled"))?;
    let mut server = Native::of(
        "anytls",
        percent_encode(&password),
        text(outbound, "server"),
        port(outbound, "server_port")?,
    )?;
    let utls = obj(tls, "utls");
    let keys = obj(tls, "reality");
    let reality = flag(keys, "enabled");
    server.say("sni", text(tls, "server_name"));
    server.say("insecure", one(!reality && flag(tls, "insecure")));
    if flag(utls, "enabled") {
        server.say("fp", text(utls, "fingerprint"));
    }
    if reality {
        server.say("security", "reality");
        server.say("pbk", filled(text(keys, "public_key"))?);
        server.say("sid", text(keys, "short_id"));
    } else {
        server.say("alpn", joined(tls, "alpn"));
    }
    Some(server)
}

/// The older outbound names one peer in itself, or several in `peers`; an
/// endpoint always has `peers`.
fn sing_box_wireguard(outbound: &Object) -> Vec<Native> {
    let Some(private) = filled(text(outbound, "private_key")) else {
        return Vec::new();
    };
    let address =
        filled(joined(outbound, "local_address")).unwrap_or_else(|| joined(outbound, "address"));
    let mut peers = objects(outbound, "peers");
    let alone = peers.is_empty();
    if alone {
        peers.push(outbound);
    }
    peers
        .into_iter()
        .take(MAX_PEERS)
        .filter_map(|peer| {
            let host = if alone {
                text(peer, "server")
            } else {
                either(peer, "address", "server")
            };
            let port = port(peer, "port").or_else(|| port(peer, "server_port"))?;
            let mut server = Native::of("wireguard", percent_encode(&private), host, port)?;
            let public = if alone {
                "peer_public_key"
            } else {
                "public_key"
            };
            server.say("publickey", text(peer, public));
            server.say("presharedkey", text(peer, "pre_shared_key"));
            server.say("address", address.as_str());
            server.say("mtu", text(outbound, "mtu"));
            server.say("keepalive", text(peer, "persistent_keepalive_interval"));
            let reserved =
                filled(joined(peer, "reserved")).unwrap_or_else(|| joined(outbound, "reserved"));
            server.say("reserved", reserved);
            server.say("allowedips", joined(peer, "allowed_ips"));
            Some(server)
        })
        .collect()
}

// Clash, as Mihomo reads it

/// Whether the proxy's type is one of these kinds.
pub(super) fn is_clash(proxy: &Object) -> bool {
    matches!(
        lower(proxy, "type").as_str(),
        "tuic" | "anytls" | "wireguard" | "masque"
    )
}

pub(super) fn of_clash(proxy: &Object) -> Vec<Native> {
    let mut servers: Vec<Native> = match lower(proxy, "type").as_str() {
        "tuic" => clash_tuic(proxy).into_iter().collect(),
        "anytls" => clash_anytls(proxy).into_iter().collect(),
        "wireguard" => clash_wireguard(proxy),
        "masque" => clash_masque(proxy).into_iter().collect(),
        _ => Vec::new(),
    };
    for server in &mut servers {
        server.name = text(proxy, "name");
    }
    servers
}

fn clash_tuic(proxy: &Object) -> Option<Native> {
    // A token is version 4's, which the link's reader refuses in words.
    let token = text(proxy, "token");
    let user = if token.is_empty() {
        pair(&filled(text(proxy, "uuid"))?, &text(proxy, "password"))
    } else {
        percent_encode(&token)
    };
    let mut server = Native::of("tuic", user, text(proxy, "server"), port(proxy, "port")?)?;
    if !token.is_empty() {
        server.say("version", "4");
    }
    server.say("congestion_control", text(proxy, "congestion-controller"));
    server.say("alpn", joined(proxy, "alpn"));
    server.say("sni", text(proxy, "sni"));
    server.say("udp_relay_mode", text(proxy, "udp-relay-mode"));
    server.say("allow_insecure", one(flag(proxy, "skip-cert-verify")));
    server.say("zero_rtt_handshake", one(flag(proxy, "reduce-rtt")));
    server.say("pcs", text(proxy, "fingerprint"));
    Some(server)
}

fn clash_anytls(proxy: &Object) -> Option<Native> {
    let password = filled(text(proxy, "password"))?;
    let mut server = Native::of(
        "anytls",
        percent_encode(&password),
        text(proxy, "server"),
        port(proxy, "port")?,
    )?;
    let keys = obj(proxy, "reality-opts");
    server.say("sni", either(proxy, "sni", "servername"));
    server.say("fp", text(proxy, "client-fingerprint"));
    if keys.is_empty() {
        server.say("insecure", one(flag(proxy, "skip-cert-verify")));
        server.say("alpn", joined(proxy, "alpn"));
        server.say("pcs", text(proxy, "fingerprint"));
    } else {
        server.say("security", "reality");
        server.say("pbk", filled(text(keys, "public-key"))?);
        server.say("sid", text(keys, "short-id"));
    }
    Some(server)
}

fn clash_wireguard(proxy: &Object) -> Vec<Native> {
    let Some(private) = filled(text(proxy, "private-key")) else {
        return Vec::new();
    };
    let address: Vec<String> = [text(proxy, "ip"), text(proxy, "ipv6")]
        .into_iter()
        .filter(|ip| !ip.is_empty())
        .collect();
    let mut peers = objects(proxy, "peers");
    if peers.is_empty() {
        peers.push(proxy);
    }
    peers
        .into_iter()
        .take(MAX_PEERS)
        .filter_map(|peer| {
            let mut server = Native::of(
                "wireguard",
                percent_encode(&private),
                text(peer, "server"),
                port(peer, "port")?,
            )?;
            server.say("publickey", text(peer, "public-key"));
            server.say(
                "presharedkey",
                either(peer, "pre-shared-key", "preshared-key"),
            );
            server.say("address", address.join(","));
            server.say("dns", joined(proxy, "dns"));
            server.say("mtu", text(proxy, "mtu"));
            server.say("keepalive", text(proxy, "persistent-keepalive"));
            let reserved =
                filled(joined(peer, "reserved")).unwrap_or_else(|| joined(proxy, "reserved"));
            server.say("reserved", reserved);
            server.say("allowedips", joined(peer, "allowed-ips"));
            say_amnezia(&mut server, obj(proxy, "amnezia-wg-option"));
            Some(server)
        })
        .collect()
}

/// Mihomo's MASQUE with a key of its own is Cloudflare WARP's.
fn clash_masque(proxy: &Object) -> Option<Native> {
    let (user, pass) = (text(proxy, "username"), text(proxy, "password"));
    let login = if user.is_empty() && pass.is_empty() {
        String::new()
    } else {
        pair(&user, &pass)
    };
    let mut server = Native::of("masque", login, text(proxy, "server"), port(proxy, "port")?)?;
    let warp = !text(proxy, "private-key").is_empty();
    server.say("security", if warp { "warp" } else { "tls" });
    let alpn = filled(joined(proxy, "alpn")).unwrap_or_else(|| {
        Some(lower(proxy, "network"))
            .filter(|n| n == "h2")
            .unwrap_or_default()
    });
    server.say("alpn", alpn);
    server.say("sni", either(proxy, "sni", "servername"));
    server.say("path", text(proxy, "path"));
    server.say("pcs", text(proxy, "fingerprint"));
    server.say("allowInsecure", one(flag(proxy, "skip-cert-verify")));
    Some(server)
}
