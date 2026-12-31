//! What a share link says, as the app's link parser reads it
//! (`OutboundSpec`, `TransportSpec`, `TlsSpec` and `SocksLogin` in
//! sharedUI `net`), and how a core is to listen (`CoreInbound.Plan`).
//!
//! As JSON every field is written, null where the app's is null: the form
//! the vectors carry and the CLI keeps.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

/// A line, by its protocol. Ports are `i32`, as the app's `Int`: a port no
/// listener or server can have is one more thing a refusal names.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Spec {
    Vless(Vless),
    Hysteria2(Hysteria2),
    Trojan(Trojan),
    Shadowsocks(Shadowsocks),
    Vmess(Vmess),
    Socks(Socks),
    Tuic(Tuic),
    AnyTls(AnyTls),
    WireGuard(WireGuard),
    Masque(Masque),
}

impl Spec {
    /// The server, a name or an address as the link gives it.
    pub fn host(&self) -> &str {
        match self {
            Spec::Vless(s) => &s.host,
            Spec::Hysteria2(s) => &s.host,
            Spec::Trojan(s) => &s.host,
            Spec::Shadowsocks(s) => &s.host,
            Spec::Vmess(s) => &s.host,
            Spec::Socks(s) => &s.host,
            Spec::Tuic(s) => &s.host,
            Spec::AnyTls(s) => &s.host,
            Spec::WireGuard(s) => &s.host,
            Spec::Masque(s) => &s.host,
        }
    }

    pub fn port(&self) -> i32 {
        match self {
            Spec::Vless(s) => s.port,
            Spec::Hysteria2(s) => s.port,
            Spec::Trojan(s) => s.port,
            Spec::Shadowsocks(s) => s.port,
            Spec::Vmess(s) => s.port,
            Spec::Socks(s) => s.port,
            Spec::Tuic(s) => s.port,
            Spec::AnyTls(s) => s.port,
            Spec::WireGuard(s) => s.port,
            Spec::Masque(s) => s.port,
        }
    }

    /// The link's label.
    pub fn tag(&self) -> &str {
        match self {
            Spec::Vless(s) => &s.tag,
            Spec::Hysteria2(s) => &s.tag,
            Spec::Trojan(s) => &s.tag,
            Spec::Shadowsocks(s) => &s.tag,
            Spec::Vmess(s) => &s.tag,
            Spec::Socks(s) => &s.tag,
            Spec::Tuic(s) => &s.tag,
            Spec::AnyTls(s) => &s.tag,
            Spec::WireGuard(s) => &s.tag,
            Spec::Masque(s) => &s.tag,
        }
    }

    /// The protocol by the name of the app's class, as a refusal says it.
    pub fn protocol_name(&self) -> &'static str {
        match self {
            Spec::Vless(_) => "Vless",
            Spec::Hysteria2(_) => "Hysteria2",
            Spec::Trojan(_) => "Trojan",
            Spec::Shadowsocks(_) => "Shadowsocks",
            Spec::Vmess(_) => "Vmess",
            Spec::Socks(_) => "Socks",
            Spec::Tuic(_) => "Tuic",
            Spec::AnyTls(_) => "AnyTls",
            Spec::WireGuard(_) => "WireGuard",
            Spec::Masque(_) => "Masque",
        }
    }

    /// The same line with `address` where the connection goes.
    pub(crate) fn with_host(&self, address: &str) -> Spec {
        let mut out = self.clone();
        match &mut out {
            Spec::Vless(s) => s.host = address.to_string(),
            Spec::Hysteria2(s) => s.host = address.to_string(),
            Spec::Trojan(s) => s.host = address.to_string(),
            Spec::Shadowsocks(s) => s.host = address.to_string(),
            Spec::Vmess(s) => s.host = address.to_string(),
            Spec::Socks(s) => s.host = address.to_string(),
            Spec::Tuic(s) => s.host = address.to_string(),
            Spec::AnyTls(s) => s.host = address.to_string(),
            Spec::WireGuard(s) => s.host = address.to_string(),
            Spec::Masque(s) => s.host = address.to_string(),
        }
        out
    }
}

/// The transport a link names by `type`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(
    tag = "type",
    rename_all = "lowercase",
    rename_all_fields = "camelCase"
)]
pub enum Transport {
    Tcp,
    /// gRPC; `multi` is `mode=multi`, and `authority` is empty for the core's own.
    Grpc {
        service_name: String,
        #[serde(default, skip_serializing_if = "std::ops::Not::not")]
        multi: bool,
        #[serde(default, skip_serializing_if = "String::is_empty")]
        authority: String,
    },
    /// XHTTP; `extra` is the link's `extra` object as compact JSON.
    Xhttp {
        path: String,
        host: String,
        mode: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        extra: Option<String>,
    },
    /// WebSocket; `host` is the Host header, empty for the server's own name.
    Ws {
        path: String,
        host: String,
    },
    /// HTTP upgrade, the lighter WebSocket handshake.
    HttpUpgrade {
        path: String,
        host: String,
    },
    /// HTTP/2 (`type=http` or `h2`), which no kind writes: every kind refuses it.
    Http {
        path: String,
        hosts: Vec<String>,
    },
}

/// The HTTP header a TCP line is disguised as, the app's `HttpDisguise`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct HttpDisguise {
    pub hosts: Vec<String>,
    pub paths: Vec<String>,
}

/// Ordinary TLS as a Trojan or VMess link spells it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Tls {
    pub sni: String,
    pub insecure: bool,
    /// The hello's name as the link gives it; null leaves the core's own.
    pub fingerprint: Option<String>,
    pub alpn: Vec<String>,
    /// `pcs`, the pinned certificates.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub pin: Option<String>,
    /// `vcn`, the names the certificate may be for.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub verify_name: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Vless {
    pub uuid: String,
    pub host: String,
    pub port: i32,
    pub sni: String,
    /// Reality's `pbk`, blank for ordinary TLS or none.
    pub public_key: String,
    /// Reality's `sid`.
    pub short_id: String,
    /// `fp` as the link gives it, `chrome` when it gives none.
    pub fingerprint: String,
    pub flow: Option<String>,
    pub transport: Transport,
    pub tag: String,
    /// `security=none`: no TLS at all.
    pub plain: bool,
    /// `allowInsecure=1` on ordinary TLS.
    pub insecure: bool,
    /// The link's `alpn`, read for WebSocket and HTTP upgrade over ordinary TLS only.
    pub alpn: Vec<String>,
    /// Xray's VLESS Encryption as the link writes it (`mlkem768x25519plus.…`);
    /// absent for a line without it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub encryption: Option<String>,
    /// The header of a TCP line.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub disguise: Option<HttpDisguise>,
    /// Reality's `spx`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub spider_x: Option<String>,
    /// Reality's `pqv`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mldsa65_verify: Option<String>,
    /// `pcs` of an ordinary TLS line.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub pin: Option<String>,
    /// `vcn` of an ordinary TLS line.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub verify_name: Option<String>,
    /// The settings of the mask that cuts the line's first bytes.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fragment: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Hysteria2 {
    pub password: String,
    pub host: String,
    pub port: i32,
    pub sni: String,
    /// Salamander's password, or Gecko's.
    pub obfs_password: Option<String>,
    pub insecure: bool,
    pub tag: String,
    /// The certificate's SHA-256 the operator published, in the link's spelling.
    pub cert_pin_sha256: Option<String>,
    /// The obfuscation is Gecko: Salamander, and under it the packets of the
    /// handshake cut into pieces of random sizes. Absent for any other line.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub gecko: bool,
    /// The server's ports to hop through; absent for a line on one port.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub hop: Option<PortHop>,
    /// The relay the line goes through; absent for a line that goes straight to the server.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub relay: Option<Relay>,
    /// Datagrams of noise before the line's own.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub noise: Option<Noise>,
    /// The names the server's certificate may be for (`vcn`).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub verify_name: Option<String>,
}

/// The app's `UdpNoise`: the settings of the core's `noise` mask.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Noise {
    pub settings: String,
    /// It stands before Salamander among the masks.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub before_salamander: bool,
}

/// The app's `Relay`, as the core's `relay` mask takes it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Relay {
    pub service: String,
    pub room: String,
    /// Who is asked for the names on the way to the relay; none for the system's resolver.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub resolvers: Vec<String>,
}

/// The app's `PortHop`, as the core's `udphop` mask takes it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PortHop {
    /// Ports and ranges of them, `443,8443-8445`.
    pub ports: String,
    /// Seconds, or a range of them; none for the core's own 30.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub interval: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Trojan {
    pub password: String,
    pub host: String,
    pub port: i32,
    pub tls: Tls,
    pub transport: Transport,
    pub tag: String,
    /// The header of a TCP line.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub disguise: Option<HttpDisguise>,
    /// The settings of the mask that cuts the line's first bytes.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fragment: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Shadowsocks {
    pub method: String,
    pub password: String,
    pub host: String,
    pub port: i32,
    pub tag: String,
    /// The settings of the mask that cuts the line's first bytes.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fragment: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Vmess {
    pub uuid: String,
    pub host: String,
    pub port: i32,
    pub alter_id: i32,
    /// The body cipher, `scy`.
    pub security: String,
    /// Null for no TLS.
    pub tls: Option<Tls>,
    pub transport: Transport,
    pub tag: String,
    /// The header of a TCP line.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub disguise: Option<HttpDisguise>,
    /// The settings of the mask that cuts the line's first bytes.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fragment: Option<String>,
}

/// A plain SOCKS5 proxy, reached over TCP with no TLS.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Socks {
    /// Null for none.
    pub login: Option<SocksLogin>,
    pub host: String,
    pub port: i32,
    pub tag: String,
    /// The settings of the mask that cuts the line's first bytes.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fragment: Option<String>,
}

/// A SOCKS5 login: a username and a password.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SocksLogin {
    pub username: String,
    pub password: String,
}

impl SocksLogin {
    pub fn new(username: &str, password: &str) -> Self {
        SocksLogin {
            username: username.to_string(),
            password: password.to_string(),
        }
    }
}

/// TUIC version 5, always over TLS on QUIC.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Tuic {
    pub uuid: String,
    pub password: String,
    pub host: String,
    pub port: i32,
    pub tls: Tls,
    /// `bbr`, `cubic` or `newreno`; absent for the core's own.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub congestion: Option<String>,
    /// `native` or `quic`; absent for the core's own.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub udp_relay_mode: Option<String>,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub zero_rtt: bool,
    pub tag: String,
}

/// AnyTLS over ordinary TLS or REALITY. The server name and the hello of
/// either are [`Tls`]'s.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct AnyTls {
    pub password: String,
    pub host: String,
    pub port: i32,
    pub tls: Tls,
    /// Absent for a line over ordinary TLS.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reality: Option<RealityKeys>,
    pub tag: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RealityKeys {
    pub public_key: String,
    pub short_id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub spider_x: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mldsa65_verify: Option<String>,
}

/// WireGuard, and AmneziaWG where `amnezia` is there.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct WireGuard {
    /// The keys are base64.
    pub secret_key: String,
    pub host: String,
    pub port: i32,
    pub public_key: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub preshared_key: Option<String>,
    /// The tunnel's own addresses; none for the core's own.
    pub addresses: Vec<String>,
    /// None of them for everything.
    pub allowed_ips: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub keepalive: Option<Keepalive>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mtu: Option<i32>,
    /// Three bytes.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reserved: Option<Vec<i32>>,
    /// The resolvers reached through the tunnel; none for the core's own.
    pub dns: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub amnezia: Option<Amnezia>,
    pub tag: String,
}

/// Seconds between WireGuard's keepalives: a number, or a range `from-to` to
/// pick from each time.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(untagged)]
pub enum Keepalive {
    Seconds(u16),
    Range(String),
}

impl From<(u16, u16)> for Keepalive {
    fn from((from, to): (u16, u16)) -> Self {
        match from == to {
            true => Self::Seconds(from),
            false => Self::Range(format!("{from}-{to}")),
        }
    }
}

fn is_off(switch: &bool) -> bool {
    !switch
}

/// AmneziaWG's values, as the core's `amnezia` object takes them.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Amnezia {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub jc: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub jmin: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub jmax: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub s1: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub s2: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub s3: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub s4: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub h1: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub h2: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub h3: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub h4: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub i1: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub i2: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub i3: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub i4: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub i5: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub header_protection_key: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub content_padding_addition: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rekey_after_time: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rekey_timeout: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reject_after_time: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub keepalive_timeout: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_handshake_attempts: Option<String>,
    #[serde(default, skip_serializing_if = "is_off")]
    pub random_trailers: bool,
    #[serde(default, skip_serializing_if = "is_off")]
    pub disable_cookies: bool,
}

/// A MASQUE proxy (CONNECT-IP) over HTTP/3, or HTTP/2 where the ALPN says so.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Masque {
    pub host: String,
    pub port: i32,
    pub tls: Tls,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub path: Option<String>,
    /// The request's authority, the link's `host`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub authority: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub user: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub password: Option<String>,
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub headers: BTreeMap<String, String>,
    pub tag: String,
}

/// What a core listens on: its own inbound and, while the tunnel is shared
/// with the local network, the LAN's.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Plan {
    pub own: Own,
    pub lan: Option<Lan>,
}

/// The core's own inbound, the one the session's traffic comes in by.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Own {
    /// The tun's (hev's): SOCKS5 on 127.0.0.1 demanding the session's login.
    Tunnel { port: i32, login: SocksLogin },
    /// The system's tunnel, which the core serves itself, and beside it the
    /// port the program asks the line by: SOCKS5 on 127.0.0.1 demanding the
    /// session's login.
    System { port: i32, login: SocksLogin },
    /// Proxy mode's: SOCKS5 on a loopback address, demanding a login when
    /// there is one and open to the machine's programs when there is none.
    Proxy {
        port: i32,
        login: Option<SocksLogin>,
        listen: String,
    },
}

impl Own {
    pub fn port(&self) -> i32 {
        match self {
            Own::Tunnel { port, .. } | Own::System { port, .. } | Own::Proxy { port, .. } => *port,
        }
    }
}

/// LAN sharing's inbound: SOCKS5 on one private IPv4 address of this
/// machine, demanding the login the devices there are given.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Lan {
    pub address: String,
    pub port: i32,
    pub login: SocksLogin,
}
