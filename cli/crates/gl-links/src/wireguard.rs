//! `wireguard://<private key>@<host>:<port>`, and `wg://`, `awg://` and
//! `amneziawg://` for the same: WireGuard, and AmneziaWG where the link has
//! its values.

use std::net::IpAddr;

use base64::alphabet::STANDARD as STANDARD_ALPHABET;
use base64::engine::general_purpose::{GeneralPurpose, GeneralPurposeConfig, STANDARD};
use base64::engine::DecodePaddingMode;
use base64::Engine;
use serde::Serialize;

use crate::native::{comma_list, cut, Params};
use crate::share::Refusal;
use crate::text::percent_decode;
use crate::wgconf::links_of_file_link;

/// What a WireGuard link begins with, before `://`.
pub(crate) const SCHEMES: [&str; 4] = ["wireguard", "wg", "awg", "amneziawg"];

/// The names AmneziaWG's values go by in a link, a `.conf` and a Clash list, in
/// the order they are written: a `.conf`'s in lower case.
pub const AMNEZIA_NAMES: [&str; 25] = [
    "jc",
    "jmin",
    "jmax",
    "s1",
    "s2",
    "s3",
    "s4",
    "h1",
    "h2",
    "h3",
    "h4",
    "i1",
    "i2",
    "i3",
    "i4",
    "i5",
    "headerprotectionkey",
    "contentpaddingaddition",
    "rekeyaftertime",
    "rekeytimeout",
    "rejectaftertime",
    "keepalivetimeout",
    "maxhandshakeattempts",
    "randomtrailers",
    "disablecookies",
];

const NO_PRIVATE_KEY: &str = "the link's WireGuard private key is not one (32 bytes)";
const NO_PUBLIC_KEY: &str = "the link's WireGuard server key (publickey) is missing or not one";
const BAD_PRESHARED_KEY: &str = "the link's preshared key is not one";
const BAD_ADDRESS: &str = "the link's tunnel address is not one";
const BAD_ALLOWED_IPS: &str = "the link's allowedips are not address ranges";
const BAD_RESERVED: &str = "the link's reserved is not three bytes";
const BAD_SIGNATURE: &str = "the link's AmneziaWG signature packet is too long or not text";
const BAD_HEADER_KEY: &str = "the link's AmneziaWG header protection key is not one";
const NO_ROOM_FOR_HEADER_KEY: &str =
    "the link's AmneziaWG header protection needs s1, s2, s3 and s4 of 12 or more";

/// The most ranges of `allowedips` the core takes, and addresses of `dns`.
const MAX_ALLOWED_IPS: usize = 256;
const MAX_DNS: usize = 8;
/// What the core takes for an MTU; another is brought to the nearer of the two.
const MTU: (i32, i32) = (1280, 1420);
const MAX_SIGNATURE: usize = 16 * 1024;
/// The key of the messages' heads is used with the padding before each message,
/// which has to be this long.
const PROTECTED_PADDING: u32 = 12;

/// AmneziaWG's values: numbers, the four message types (a number or a range
/// `from-to`), the signature packets in AmneziaWG's own notation, and what its
/// third version added: a key in base64, ranges, and two switches.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Amnezia {
    pub jc: Option<u32>,
    pub jmin: Option<u32>,
    pub jmax: Option<u32>,
    pub s1: Option<u32>,
    pub s2: Option<u32>,
    pub s3: Option<u32>,
    pub s4: Option<u32>,
    pub h1: Option<String>,
    pub h2: Option<String>,
    pub h3: Option<String>,
    pub h4: Option<String>,
    pub i1: Option<String>,
    pub i2: Option<String>,
    pub i3: Option<String>,
    pub i4: Option<String>,
    pub i5: Option<String>,
    pub header_protection_key: Option<String>,
    pub content_padding_addition: Option<String>,
    pub rekey_after_time: Option<String>,
    pub rekey_timeout: Option<String>,
    pub reject_after_time: Option<String>,
    pub keepalive_timeout: Option<String>,
    pub max_handshake_attempts: Option<String>,
    pub random_trailers: bool,
    pub disable_cookies: bool,
}

impl Amnezia {
    /// Whether a tunnel with these differs from plain WireGuard: junk before the
    /// handshake, padding, a message type of its own, a signature packet, or
    /// anything of the third version.
    pub fn changes_anything(&self) -> bool {
        let sizes = [self.jc, self.s1, self.s2, self.s3, self.s4];
        let types = [&self.h1, &self.h2, &self.h3, &self.h4];
        let texts = [
            &self.i1,
            &self.i2,
            &self.i3,
            &self.i4,
            &self.i5,
            &self.header_protection_key,
            &self.content_padding_addition,
            &self.rekey_after_time,
            &self.rekey_timeout,
            &self.reject_after_time,
            &self.keepalive_timeout,
            &self.max_handshake_attempts,
        ];
        sizes.iter().any(|size| size.is_some_and(|size| size > 0))
            || types.iter().zip(1u32..).any(|(said, plain)| {
                said.as_deref()
                    .is_some_and(|said| range(said) != Some((plain, plain)))
            })
            || texts.iter().any(|text| text.is_some())
            || self.random_trailers
            || self.disable_cookies
    }

    /// The values without the ones that say what is so anyway, so that two ways
    /// of writing one server compare equal.
    fn on_the_wire(mut self) -> Amnezia {
        let junk = self.jc.is_some_and(|count| count > 0);
        for size in [
            &mut self.jc,
            &mut self.s1,
            &mut self.s2,
            &mut self.s3,
            &mut self.s4,
        ] {
            *size = size.filter(|size| *size > 0);
        }
        for size in [&mut self.jmin, &mut self.jmax] {
            *size = size.filter(|size| junk && *size > 0);
        }
        let types = [&mut self.h1, &mut self.h2, &mut self.h3, &mut self.h4];
        for (said, plain) in types.into_iter().zip(1u32..) {
            if said.as_deref().and_then(range) == Some((plain, plain)) {
                *said = None;
            }
        }
        self
    }
}

/// What makes two lines one server: the keys, the endpoint and what changes the
/// bytes on the wire. The tunnel's address, resolvers, MTU, keepalive and
/// ranges are the client's own, and a panel may write them differently in two
/// forms of one server.
#[derive(Debug, PartialEq, Eq, Hash)]
pub(crate) struct ServerId {
    private_key: String,
    public_key: String,
    preshared_key: Option<String>,
    host: String,
    port: u16,
    reserved: Option<[u8; 3]>,
    amnezia: Option<Amnezia>,
}

impl WireGuardLine {
    pub(crate) fn server(self) -> ServerId {
        ServerId {
            private_key: self.private_key,
            public_key: self.public_key,
            preshared_key: self.preshared_key,
            host: self.host.to_ascii_lowercase(),
            port: self.port,
            reserved: self.reserved,
            amnezia: self.amnezia.map(Amnezia::on_the_wire),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WireGuardLine {
    /// The three keys are base64 here, however the link writes them.
    pub private_key: String,
    pub public_key: String,
    pub preshared_key: Option<String>,
    pub host: String,
    pub port: u16,
    /// The tunnel's own addresses, one of a family at most.
    pub addresses: Vec<String>,
    /// The resolvers reached through the tunnel.
    pub dns: Vec<String>,
    pub allowed_ips: Vec<String>,
    pub mtu: Option<i32>,
    /// Seconds between keepalives, picked anew each time where the two differ.
    pub keepalive: Option<(u16, u16)>,
    pub reserved: Option<[u8; 3]>,
    /// None for plain WireGuard.
    pub amnezia: Option<Amnezia>,
    pub label: String,
}

/// What a query read of a base64 value, its `+` as spaces, as it was written.
fn pluses(written: &str) -> String {
    written
        .trim_matches(|c: char| c.is_whitespace() && c != ' ')
        .replace(' ', "+")
}

/// 32 bytes written as base64, standard or URL-safe, padded or not, or as 64
/// hex digits; as padded standard base64.
fn key(written: &str) -> Option<String> {
    let text = pluses(written);
    if text.len() > 64 {
        return None;
    }
    let bytes = if text.len() == 64 {
        text.as_bytes()
            .chunks_exact(2)
            .map(|pair| {
                let digit = |at: usize| char::from(pair[at]).to_digit(16);
                Some((digit(0)? * 16 + digit(1)?) as u8)
            })
            .collect::<Option<Vec<u8>>>()?
    } else {
        let config =
            GeneralPurposeConfig::new().with_decode_padding_mode(DecodePaddingMode::Indifferent);
        GeneralPurpose::new(&STANDARD_ALPHABET, config)
            .decode(text.replace('-', "+").replace('_', "/"))
            .ok()?
    };
    (bytes.len() == 32).then(|| STANDARD.encode(bytes))
}

fn is_zero_key(key: &str) -> bool {
    STANDARD
        .decode(key)
        .is_ok_and(|bytes| bytes.iter().all(|b| *b == 0))
}

/// An address the core takes for a device, a resolver or a peer: no
/// unspecified, multicast, broadcast, link-local or mapped one.
fn usable(ip: IpAddr) -> bool {
    let special = match ip {
        IpAddr::V4(ip) => ip.is_broadcast(),
        IpAddr::V6(ip) => ip.segments()[0] & 0xffc0 == 0xfe80 || ip.to_ipv4_mapped().is_some(),
    };
    !special && !ip.is_unspecified() && !ip.is_multicast()
}

/// `ip` or `ip/prefix` with a prefix that fits the family: the address, and the
/// prefix where one is written.
fn range_of_addresses(text: &str) -> Option<(IpAddr, Option<u8>)> {
    let (ip, prefix) = match text.split_once('/') {
        Some((ip, prefix)) => (ip, Some(prefix)),
        None => (text, None),
    };
    let ip: IpAddr = ip.parse().ok()?;
    let prefix = match prefix {
        Some(prefix) => {
            let most = if ip.is_ipv4() { 32 } else { 128 };
            let digits =
                (1..=3).contains(&prefix.len()) && prefix.bytes().all(|b| b.is_ascii_digit());
            Some(prefix.parse().ok().filter(|n| digits && *n <= most)?)
        }
        None => None,
    };
    Some((ip, prefix))
}

/// The first address of each family.
fn addresses(written: &str) -> Option<Vec<String>> {
    let mut families = Vec::new();
    let mut held = Vec::new();
    for text in comma_list(written) {
        let (ip, _) = range_of_addresses(&text).filter(|(ip, _)| usable(*ip))?;
        if !families.contains(&ip.is_ipv4()) {
            families.push(ip.is_ipv4());
            held.push(text);
        }
    }
    Some(held)
}

/// The ranges, each with its prefix: a bare address is the range of itself.
fn allowed_ips(written: &str) -> Option<Vec<String>> {
    let ranges = comma_list(written);
    if ranges.len() > MAX_ALLOWED_IPS {
        return None;
    }
    ranges
        .iter()
        .map(|text| {
            let (ip, prefix) = range_of_addresses(text)?;
            let prefix = prefix.unwrap_or(if ip.is_ipv4() { 32 } else { 128 });
            let address = text.split('/').next().unwrap_or(text);
            Some(format!("{address}/{prefix}"))
        })
        .collect()
}

/// The resolvers that are addresses, once each: a `.conf` may name search
/// domains too.
fn resolvers(written: &str) -> Vec<String> {
    let mut held: Vec<String> = Vec::new();
    for text in comma_list(written) {
        if held.len() < MAX_DNS && !held.contains(&text) && text.parse().is_ok_and(usable) {
            held.push(text);
        }
    }
    held
}

fn reserved(written: &str) -> Result<Option<[u8; 3]>, &'static str> {
    let text = pluses(written);
    if text.is_empty() {
        return Ok(None);
    }
    if text.len() > 32 {
        return Err(BAD_RESERVED);
    }
    let bytes: Option<Vec<u8>> = if text.contains(',') {
        text.trim_matches(['[', ']'])
            .split(',')
            .map(|item| item.replace('+', "").parse().ok())
            .collect()
    } else {
        STANDARD.decode(&text).ok()
    };
    let three = bytes
        .and_then(|bytes| <[u8; 3]>::try_from(bytes).ok())
        .ok_or(BAD_RESERVED)?;
    Ok(Some(three).filter(|three| *three != [0; 3]))
}

/// A number, or a range `from-to`.
fn range(text: &str) -> Option<(u32, u32)> {
    let (from, to) = text.split_once('-').unwrap_or((text, text));
    let number = |text: &str| {
        let digits = (1..=10).contains(&text.len()) && text.bytes().all(|b| b.is_ascii_digit());
        text.parse::<u32>().ok().filter(|_| digits)
    };
    let (from, to) = (number(from)?, number(to)?);
    (from <= to).then_some((from, to))
}

/// `25`, or `22-30` as AmneziaWG writes it; none for anything else, and for 0.
fn seconds(text: &str) -> Option<(u16, u16)> {
    let (from, to) = text.split_once('-').unwrap_or((text, text));
    let (from, to) = (from.trim().parse().ok()?, to.trim().parse().ok()?);
    (0 < from && from <= to).then_some((from, to))
}

fn amnezia(params: &Params) -> Result<Option<Amnezia>, String> {
    let bad = |name: &str| format!("the link's AmneziaWG value {name} is not a number");
    let number = |name: &str| match params.said(name) {
        Some(said) => said
            .parse::<i32>()
            .ok()
            .and_then(|number| u32::try_from(number).ok())
            .map(Some)
            .ok_or_else(|| bad(name)),
        None => Ok(None),
    };
    let message_type = |name: &str| match params.said(name) {
        Some(said) => range(&said)
            .map(|(from, to)| {
                Some(if from == to {
                    from.to_string()
                } else {
                    format!("{from}-{to}")
                })
            })
            .ok_or_else(|| bad(name)),
        None => Ok(None),
    };
    let signature = |name: &str| match params.said(name) {
        Some(said) if said.len() > MAX_SIGNATURE || said.chars().any(char::is_control) => {
            Err(BAD_SIGNATURE.to_string())
        }
        said => Ok(said),
    };
    // WireGuard's own is said by nothing at all, by a zero, or in a word.
    let picked = |name: &str| -> Result<Option<String>, String> {
        if params.said(name).as_deref() == Some("(off)") {
            return Ok(None);
        }
        Ok(message_type(name)?.filter(|said| said != "0"))
    };
    let switch = |name: &str| {
        let said = params.said(name).map(|said| said.to_ascii_lowercase());
        match said.as_deref() {
            None | Some("0" | "false" | "off" | "no") => Ok(false),
            Some("1" | "true" | "on" | "yes") => Ok(true),
            Some(_) => Err(format!(
                "the link's AmneziaWG value {name} is not on or off"
            )),
        }
    };
    let header_key = match params.said("headerprotectionkey") {
        Some(said) => Some(key(&said).ok_or(BAD_HEADER_KEY)?).filter(|key| !is_zero_key(key)),
        None => None,
    };
    let read = Amnezia {
        jc: number("jc")?,
        jmin: number("jmin")?,
        jmax: number("jmax")?,
        s1: number("s1")?,
        s2: number("s2")?,
        s3: number("s3")?,
        s4: number("s4")?,
        h1: message_type("h1")?,
        h2: message_type("h2")?,
        h3: message_type("h3")?,
        h4: message_type("h4")?,
        i1: signature("i1")?,
        i2: signature("i2")?,
        i3: signature("i3")?,
        i4: signature("i4")?,
        i5: signature("i5")?,
        header_protection_key: header_key,
        content_padding_addition: picked("contentpaddingaddition")?,
        rekey_after_time: picked("rekeyaftertime")?,
        rekey_timeout: picked("rekeytimeout")?,
        reject_after_time: picked("rejectaftertime")?,
        keepalive_timeout: picked("keepalivetimeout")?,
        max_handshake_attempts: picked("maxhandshakeattempts")?,
        random_trailers: switch("randomtrailers")?,
        disable_cookies: switch("disablecookies")?,
    };
    let paddings = [read.s1, read.s2, read.s3, read.s4];
    let room = |padding: &Option<u32>| padding.is_some_and(|size| size >= PROTECTED_PADDING);
    if read.header_protection_key.is_some() && !paddings.iter().all(room) {
        return Err(NO_ROOM_FOR_HEADER_KEY.to_string());
    }
    Ok(Some(read).filter(Amnezia::changes_anything))
}

pub fn parse_wireguard(line: &str) -> Result<WireGuardLine, Refusal> {
    let held = links_of_file_link(line).and_then(|links| links.into_iter().next());
    let link = cut(held.as_deref().unwrap_or(line), &SCHEMES, "wireguard")?;
    let broken = |why: &str| Refusal::Line(why.to_string());
    let port = link
        .port
        .ok_or_else(|| broken("wireguard line: no host:port"))?;
    let q = &link.params;
    let private_key = key(&percent_decode(link.user.unwrap_or("")))
        .filter(|key| !is_zero_key(key))
        .ok_or_else(|| broken(NO_PRIVATE_KEY))?;
    let public_key = key(q.first(&["publickey", "peerpublickey"]))
        .filter(|key| !is_zero_key(key))
        .ok_or_else(|| broken(NO_PUBLIC_KEY))?;
    let preshared_key = match q.first(&["presharedkey", "psk"]) {
        "" => None,
        said => Some(key(said).ok_or_else(|| broken(BAD_PRESHARED_KEY))?)
            .filter(|key| !is_zero_key(key)),
    };
    let mtu = q
        .get("mtu")
        .trim()
        .parse::<i32>()
        .ok()
        .filter(|mtu| *mtu > 0);
    Ok(WireGuardLine {
        private_key,
        public_key,
        preshared_key,
        addresses: addresses(q.first(&["address", "ip", "localaddress"]))
            .ok_or_else(|| broken(BAD_ADDRESS))?,
        dns: resolvers(q.get("dns")),
        allowed_ips: allowed_ips(q.get("allowedips")).ok_or_else(|| broken(BAD_ALLOWED_IPS))?,
        mtu: mtu.map(|mtu| mtu.clamp(MTU.0, MTU.1)),
        keepalive: seconds(q.first(&["keepalive", "persistentkeepalive"])),
        reserved: reserved(q.get("reserved")).map_err(broken)?,
        amnezia: amnezia(q).map_err(Refusal::Line)?,
        label: link.label(),
        host: link.host,
        port,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::text::percent_encode;

    /// Keys of the byte 251 and of the byte 7: the first has `+` and `/`.
    fn keys() -> (String, String) {
        (STANDARD.encode([251u8; 32]), STANDARD.encode([7u8; 32]))
    }

    fn link(user: &str, query: &str) -> String {
        format!("wireguard://{user}@example.com:51820?{query}")
    }

    fn read(query: &str) -> WireGuardLine {
        let (private, public) = keys();
        let query = format!("publickey={}&{query}", percent_encode(&public));
        parse_wireguard(&link(&percent_encode(&private), &query)).expect("a line")
    }

    fn refused(line: &str) -> String {
        parse_wireguard(line).expect_err("a refusal").text()
    }

    #[test]
    fn every_parameter_of_the_link_is_read() {
        let (private, public) = keys();
        let psk = STANDARD.encode([9u8; 32]);
        let query = format!(
            "publickey={}&presharedkey={}&address=10.0.0.2%2F32%2Cfd00%3A%3A2%2F128\
             &dns=1.1.1.1,example.com,2606:4700:4700::1111&mtu=1380&keepalive=25\
             &reserved=1,2,3&allowedips=0.0.0.0/0,::/0#WARP%20one",
            percent_encode(&public),
            percent_encode(&psk)
        );
        let line = parse_wireguard(&link(&percent_encode(&private), &query)).expect("a line");
        assert_eq!(
            line,
            WireGuardLine {
                private_key: private,
                public_key: public,
                preshared_key: Some(psk),
                host: "example.com".to_string(),
                port: 51820,
                addresses: vec!["10.0.0.2/32".to_string(), "fd00::2/128".to_string()],
                dns: vec!["1.1.1.1".to_string(), "2606:4700:4700::1111".to_string()],
                allowed_ips: vec!["0.0.0.0/0".to_string(), "::/0".to_string()],
                mtu: Some(1380),
                keepalive: Some((25, 25)),
                reserved: Some([1, 2, 3]),
                amnezia: None,
                label: "WARP one".to_string(),
            }
        );
    }

    #[test]
    fn a_key_is_read_however_it_is_written() {
        let (private, public) = keys();
        let hex = "fb".repeat(32);
        let url_safe = private.replace('+', "-").replace('/', "_");
        let unpadded = private.trim_end_matches('=').to_string();
        for user in [
            private.clone(),
            percent_encode(&private),
            url_safe,
            unpadded,
            hex.clone(),
            hex.to_uppercase(),
        ] {
            let line = parse_wireguard(&link(&user, &format!("publickey={public}")));
            assert_eq!(line.expect(&user).private_key, private, "{user}");
        }
        // in a query a `+` is a space until it is read as a key
        let line = parse_wireguard(&link(&hex, &format!("publickey={private}")));
        assert_eq!(line.expect("a line").public_key, private);
    }

    #[test]
    fn the_other_names_of_the_parameters_are_read_too() {
        let (private, public) = keys();
        for names in [
            ["publickey", "address", "presharedkey", "keepalive"],
            [
                "peer_public_key",
                "ip",
                "pre_shared_key",
                "persistentkeepalive",
            ],
            [
                "peerPublicKey",
                "local_address",
                "psk",
                "persistent-keepalive",
            ],
        ] {
            let [public_name, address, psk, keepalive] = names;
            let query =
                format!("{public_name}={public}&{address}=10.1.0.2&{psk}={private}&{keepalive}=15");
            for scheme in ["wireguard", "wg", "awg", "amneziawg"] {
                let link = format!("{scheme}://{private}@a.example:1?{query}");
                let line = parse_wireguard(&link).expect(&link);
                assert_eq!(line.addresses, ["10.1.0.2"]);
                assert_eq!(line.preshared_key.as_deref(), Some(private.as_str()));
                assert_eq!(line.keepalive, Some((15, 15)));
            }
        }
    }

    #[test]
    fn what_a_link_does_not_say_is_left_to_the_core() {
        let line = read("dns=example.com&mtu=0&keepalive=off&reserved=0,0,0");
        assert!(line.addresses.is_empty() && line.dns.is_empty());
        assert!(line.allowed_ips.is_empty());
        assert_eq!(
            (line.mtu, line.keepalive, line.reserved),
            (None, None, None)
        );
    }

    #[test]
    fn an_mtu_the_core_does_not_take_is_brought_to_one_it_does() {
        for (said, held) in [("1500", 1420), ("1200", 1280), ("2147483647", 1420)] {
            assert_eq!(read(&format!("mtu={said}")).mtu, Some(held), "{said}");
        }
    }

    #[test]
    fn reserved_is_three_numbers_or_their_base64() {
        for said in ["1,2,3", "[1, 2, 3]", "AQID"] {
            let line = read(&format!("reserved={}", percent_encode(said)));
            assert_eq!(line.reserved, Some([1, 2, 3]), "{said}");
        }
    }

    #[test]
    fn a_range_is_given_its_prefix_and_a_resolver_is_named_once() {
        let line = read("allowedips=10.0.0.1,fd00::1,10.0.0.0/08&dns=1.1.1.1,1.1.1.1,fe80::1");
        assert_eq!(
            line.allowed_ips,
            ["10.0.0.1/32", "fd00::1/128", "10.0.0.0/8"]
        );
        assert_eq!(line.dns, ["1.1.1.1"]);
    }

    #[test]
    fn only_the_first_address_of_a_family_is_taken() {
        let line = read("address=10.0.0.2/32,10.0.0.3/32,fd00::2");
        assert_eq!(line.addresses, ["10.0.0.2/32", "fd00::2"]);
    }

    #[test]
    fn amnezias_values_are_read_and_written_as_one() {
        let line = read(
            "jc=4&jmin=40&jmax=70&s1=15&s2=20&s3=0&s4=0&h1=100000-200000&h2=300000\
             &h3=400000&h4=500000&i1=%3Cb%200xc700000001%3E%3Cr%2016%3E&i2=",
        );
        assert_eq!(
            line.amnezia,
            Some(Amnezia {
                jc: Some(4),
                jmin: Some(40),
                jmax: Some(70),
                s1: Some(15),
                s2: Some(20),
                s3: Some(0),
                s4: Some(0),
                h1: Some("100000-200000".to_string()),
                h2: Some("300000".to_string()),
                h3: Some("400000".to_string()),
                h4: Some("500000".to_string()),
                i1: Some("<b 0xc700000001><r 16>".to_string()),
                ..Amnezia::default()
            })
        );
    }

    #[test]
    fn values_that_change_nothing_are_plain_wireguard() {
        for query in [
            "jc=0&jmin=40&jmax=70",
            "s1=0&s2=0&s3=0&s4=0",
            "h1=1&h2=2&h3=3&h4=4-4",
            "i1=&i2=",
        ] {
            assert_eq!(read(query).amnezia, None, "{query}");
        }
        for query in ["jc=1", "s4=1", "h1=2", "h4=4-5", "i5=%3Cr%201%3E"] {
            assert!(read(query).amnezia.is_some(), "{query}");
        }
    }

    #[test]
    fn the_third_versions_values_are_carried_as_they_are_written() {
        let key = STANDARD.encode([4; 32]);
        let line = read(&format!(
            "keepalive=22-30&s1=12&s2=12&s3=12&s4=12&header-protection-key={}&contentpaddingaddition=10-100\
             &rekeyaftertime=120-120&rekeytimeout=0&rejectaftertime=(off)&randomtrailers=on&disablecookies=false",
            key.replace('+', "%2B")
        ));
        assert_eq!(line.keepalive, Some((22, 30)));
        assert_eq!(
            line.amnezia,
            Some(Amnezia {
                s1: Some(12),
                s2: Some(12),
                s3: Some(12),
                s4: Some(12),
                header_protection_key: Some(key),
                content_padding_addition: Some("10-100".to_string()),
                rekey_after_time: Some("120".to_string()),
                random_trailers: true,
                ..Amnezia::default()
            })
        );
        for value in ["1", "true", "On", "yes"] {
            let line = read(&format!("disablecookies={value}"));
            assert!(line.amnezia.expect("amnezia").disable_cookies, "{value}");
        }
        // a key of zeroes is none, and needs no padding
        let none = STANDARD.encode([0; 32]);
        assert_eq!(read(&format!("headerprotectionkey={none}")).amnezia, None);
        for none in ["0", "30-22", "1-2-3", "0-5", "-5", "soon", "70000"] {
            assert_eq!(read(&format!("keepalive={none}")).keepalive, None, "{none}");
        }
    }

    #[test]
    fn what_cannot_be_dialled_is_refused_without_its_keys() {
        let (private, public) = keys();
        let zero = STANDARD.encode([0u8; 32]);
        let base = format!("publickey={public}");
        for (link_text, why) in [
            (format!("wireguard://a.example:1?{base}"), NO_PRIVATE_KEY),
            (link("short", &base), NO_PRIVATE_KEY),
            (link(&zero, &base), NO_PRIVATE_KEY),
            (link(&private, ""), NO_PUBLIC_KEY),
            (link(&private, "publickey=abc"), NO_PUBLIC_KEY),
            (link(&private, &format!("publickey={zero}")), NO_PUBLIC_KEY),
            (
                link(&private, &format!("{base}&psk=abc")),
                BAD_PRESHARED_KEY,
            ),
            (link(&private, &format!("{base}&address=x")), BAD_ADDRESS),
            (
                link(&private, &format!("{base}&address=10.0.0.2/33")),
                BAD_ADDRESS,
            ),
            (
                link(&private, &format!("{base}&address=0.0.0.0")),
                BAD_ADDRESS,
            ),
            (
                link(&private, &format!("{base}&allowedips=x/0")),
                BAD_ALLOWED_IPS,
            ),
            (
                link(&private, &format!("{base}&reserved=1,2")),
                BAD_RESERVED,
            ),
            (
                link(&private, &format!("{base}&reserved=1,2,256")),
                BAD_RESERVED,
            ),
            (link(&private, &format!("{base}&i1=a%0Ab")), BAD_SIGNATURE),
            (
                link(&private, &format!("{base}&i1={}", "a".repeat(20_000))),
                BAD_SIGNATURE,
            ),
        ] {
            let said = refused(&link_text);
            assert_eq!(said, why, "{link_text}");
            assert!(!said.contains(&private));
        }
        for bad in [
            "jc=x",
            "jc=1-2",
            "s1=-1",
            "h1=5-4",
            "h2=4294967296",
            "jmin=1x",
            "rekeytimeout=7-3",
        ] {
            let said = refused(&link(&private, &format!("{base}&{bad}")));
            assert!(said.contains("is not a number"), "{bad}: {said}");
        }
        let short = format!(
            "s1=12&s2=12&s3=12&s4=11&headerprotectionkey={}",
            STANDARD.encode([4; 32])
        );
        for (bad, why) in [
            ("randomtrailers=perhaps", "randomtrailers is not on or off"),
            ("headerprotectionkey=abc", BAD_HEADER_KEY),
            (short.as_str(), NO_ROOM_FOR_HEADER_KEY),
        ] {
            let said = refused(&link(&private, &format!("{base}&{bad}")));
            assert!(said.contains(why), "{bad}: {said}");
        }
        let many = vec!["10.0.0.0/8"; 257].join(",");
        let said = refused(&link(&private, &format!("{base}&allowedips={many}")));
        assert_eq!(said, BAD_ALLOWED_IPS);
    }
}
