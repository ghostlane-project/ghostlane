//! A WireGuard or AmneziaWG `.conf` file, as wg-quick reads it, `vpn://`,
//! which holds one as base64, or AmneziaVPN's own key with one in it
//! (`amnezia_key`), and a WireGuard link with a file in base64 where its keys
//! and host would stand. Each `[Peer]` with an `Endpoint` comes out as a
//! `wireguard://` link, which says what is wrong with it when it is read.

use std::collections::HashSet;

use base64::alphabet::STANDARD;
use base64::engine::general_purpose::{GeneralPurpose, GeneralPurposeConfig};
use base64::engine::DecodePaddingMode;
use base64::Engine;

use crate::amnezia_key;
use crate::native::{host_and_port, write};
use crate::text::{percent_encode, url_decode, MAX_LIST_SERVERS, MAX_MADE_LINKS};
use crate::wireguard::{parse_wireguard, ServerId, AMNEZIA_NAMES, SCHEMES};

/// A list's body is not longer.
const MAX_CONF: usize = 4 << 20;
/// What the `vpn://` links of one list may be unpacked to, all of them.
const MAX_UNPACKED: usize = 32 << 20;
/// The longest `vpn://` link that is read.
const MAX_VPN_LINK: usize = 256 * 1024;
/// The longest comment that is a name.
const MAX_REMARK: usize = 200;

pub const VPN_OF_THE_SERVICE: &str =
    "the key is for Amnezia's own service, which lets in only AmneziaVPN";
pub const VPN_NO_CONFIG: &str = "the vpn:// key holds no WireGuard, AmneziaWG or Xray server";

#[derive(Default)]
struct Section {
    /// Written in lower case.
    keys: Vec<(String, String)>,
    name: Option<String>,
    /// What a comment beside a `[Peer]` says, which is how a panel or a
    /// provider names one without `Name =`.
    remark: Option<String>,
}

impl Section {
    /// Every value of `key`, joined: wg-quick takes a list in several lines.
    fn get(&self, key: &str) -> String {
        let values: Vec<&str> = self
            .keys
            .iter()
            .filter(|(name, value)| name == key && !value.is_empty())
            .map(|(_, value)| value.as_str())
            .collect();
        values.join(",")
    }

    fn last(&self, key: &str) -> &str {
        self.keys
            .iter()
            .rev()
            .find(|(name, _)| name == key)
            .map_or("", |(_, value)| value)
    }
}

#[derive(Default)]
struct Conf {
    interface: Section,
    peers: Vec<Section>,
}

/// `Name = …` behind a `#`.
fn named(comment: &str) -> Option<String> {
    let rest = comment.trim_start_matches('#').trim_start();
    let word = rest.get(..4)?;
    let value = rest[4..].trim_start().strip_prefix('=')?.trim();
    (word.eq_ignore_ascii_case("name") && !value.is_empty()).then(|| value.to_string())
}

/// A comment's words, or none for one that holds none or a setting somebody
/// took out.
fn remark(comment: &str) -> Option<String> {
    let words = comment.trim_start_matches('#').trim();
    let named = !words.is_empty() && !words.contains('=') && words.chars().count() <= MAX_REMARK;
    named.then(|| words.to_string())
}

/// The conf `text` is, or none: its first line that says something is a
/// section's head, and one of the sections is `[Interface]`.
fn read(text: &str) -> Option<Conf> {
    if text.len() > MAX_CONF {
        return None;
    }
    let mut conf = Conf::default();
    let (mut interface, mut in_peer, mut started) = (false, false, false);
    // A name said above a `[Peer]` is that peer's.
    let mut pending: Option<String> = None;
    // The words of a comment right above this line, and whether this line is
    // right below a `[Peer]`.
    let (mut above, mut below): (Option<String>, bool) = (None, false);
    for line in text
        .trim_start_matches(crate::text::BYTE_ORDER_MARK)
        .lines()
    {
        let line = line.trim();
        if line.starts_with('#') {
            pending = named(line).or(pending);
            above = remark(line);
            if let Some(peer) = conf.peers.last_mut().filter(|_| below) {
                peer.remark = peer.remark.take().or_else(|| above.clone());
            }
            below = false;
            continue;
        }
        let beside = above.take();
        below = false;
        let line = line.split('#').next().unwrap_or("").trim();
        if line.is_empty() {
            continue;
        }
        let head = line.to_ascii_lowercase();
        if head == "[interface]" || head == "[peer]" {
            started = true;
            in_peer = head == "[peer]";
            interface |= !in_peer;
            if in_peer {
                if conf.peers.len() == MAX_LIST_SERVERS {
                    break;
                }
                conf.peers.push(Section {
                    remark: beside,
                    ..Section::default()
                });
                below = true;
            }
        } else if !started {
            return None;
        }
        let section = match conf.peers.last_mut() {
            Some(peer) if in_peer => peer,
            _ => &mut conf.interface,
        };
        if let Some(name) = pending.take() {
            section.name = Some(name);
        }
        if let Some((key, value)) = line.split_once('=') {
            section
                .keys
                .push((key.trim().to_ascii_lowercase(), value.trim().to_string()));
        }
    }
    if let Some(name) = pending {
        conf.interface.name.get_or_insert(name);
    }
    interface.then_some(conf)
}

/// Whether `text` is a `.conf` file.
pub fn is_conf(text: &str) -> bool {
    read(text).is_some()
}

/// The links of the conf's peers, or none when `text` is no conf. `name` is
/// used where the file names a server nowhere.
pub fn links_of_conf(text: &str, name: &str) -> Option<Vec<String>> {
    let conf = read(text)?;
    let face = &conf.interface;
    // Each link repeats the interface's values, so all of them together are
    // bounded too.
    let mut length = 0;
    let links = conf.peers.iter().filter_map(|peer| {
        let (host, port) = host_and_port(peer.last("endpoint"))?;
        let port = port?;
        let public = peer.last("publickey");
        let psk = peer.last("presharedkey");
        let address = face.get("address");
        let dns = face.get("dns");
        let allowed = peer.get("allowedips");
        let mut params = vec![
            ("publickey", public),
            ("presharedkey", psk),
            ("address", address.as_str()),
            ("dns", dns.as_str()),
            ("mtu", face.last("mtu")),
            ("keepalive", peer.last("persistentkeepalive")),
            ("allowedips", allowed.as_str()),
        ];
        params.extend(AMNEZIA_NAMES.iter().map(|key| (*key, face.last(key))));
        let name = peer
            .name
            .as_deref()
            .or(face.name.as_deref())
            .or(peer.remark.as_deref())
            .or(Some(name).filter(|name| !name.is_empty()))
            .unwrap_or(&host);
        let user = percent_encode(face.last("privatekey"));
        Some(write("wireguard", &user, &host, port, &params, name))
    });
    let held = links.take_while(|link| {
        length += link.len();
        length <= MAX_CONF
    });
    Some(held.collect())
}

/// Base64 of either alphabet, padded or not.
fn from_base64(text: &str) -> Option<Vec<u8>> {
    let config =
        GeneralPurposeConfig::new().with_decode_padding_mode(DecodePaddingMode::Indifferent);
    GeneralPurpose::new(&STANDARD, config)
        .decode(text.trim().replace('-', "+").replace('_', "/"))
        .ok()
}

/// The links of what a `vpn://` link holds, a conf or AmneziaVPN's own key, or
/// why it holds none that is read.
pub fn links_of_vpn(link: &str) -> Result<Vec<String>, &'static str> {
    links_within(link, &mut { MAX_CONF })
}

/// As `links_of_vpn`; what is unpacked for it is taken off `left`.
fn links_within(link: &str, left: &mut usize) -> Result<Vec<String>, &'static str> {
    let link = link.trim();
    let body = link.strip_prefix("vpn://").ok_or(VPN_NO_CONFIG)?;
    if body.len() > MAX_VPN_LINK {
        return Err(VPN_NO_CONFIG);
    }
    let (body, name) = body.split_once('#').unwrap_or((body, ""));
    let bytes = from_base64(body).ok_or(VPN_NO_CONFIG)?;
    let most = MAX_CONF.min(*left);
    let mut own = most;
    let text = String::from_utf8(amnezia_key::unpacked(bytes, &mut own));
    *left -= most - own;
    let text = text.map_err(|_| VPN_NO_CONFIG)?;
    let name = url_decode(name);
    links_of_conf(&text, name.trim())
        .or_else(|| amnezia_key::links(&text, name.trim()))
        .filter(|links| !links.is_empty())
        .ok_or(match amnezia_key::of_the_service(&text) {
            true => VPN_OF_THE_SERVICE,
            false => VPN_NO_CONFIG,
        })
}

/// The links of a `wireguard://` (or `wg://`, `awg://`, `amneziawg://`) link
/// that is a whole `.conf` in base64, named by what stands after `#` where the
/// file has one server; none for any other link.
pub(crate) fn links_of_file_link(link: &str) -> Option<Vec<String>> {
    let (scheme, body) = link.trim().split_once("://")?;
    if !SCHEMES.contains(&scheme) || body.len() > MAX_VPN_LINK {
        return None;
    }
    let (body, name) = body.split_once('#').unwrap_or((body, ""));
    let body = body.split('?').next().unwrap_or("");
    let text = String::from_utf8(from_base64(body)?).ok()?;
    let name = url_decode(name);
    let name = name.trim();
    let mut links = links_of_conf(&text, name).filter(|links| !links.is_empty())?;
    if let ([one], false) = (links.as_mut_slice(), name.is_empty()) {
        one.truncate(one.rfind('#').map_or(one.len(), |at| at));
        one.push('#');
        one.push_str(&percent_encode(name));
    }
    Some(links)
}

/// The server a line dials, for the lines that are WireGuard's and can be.
fn server_of(line: &str) -> Option<ServerId> {
    let (scheme, _) = line.split_once("://")?;
    if !SCHEMES.contains(&scheme) {
        return None;
    }
    parse_wireguard(line).ok().map(|line| line.server())
}

/// `lines` as a list shows them: each one that holds a config replaced by its
/// links, and a WireGuard server written twice shown once, the first time. A
/// line that holds none stays, to be shown with why it is not read. A few
/// kilobytes may hold megabytes, so all of the list's together are bounded, and
/// a config past that is left out.
pub fn expand_vpn(lines: Vec<String>) -> Vec<String> {
    let mut out = Vec::with_capacity(lines.len());
    let mut seen = HashSet::new();
    let mut expanded = false;
    let (mut unpacked, mut made) = (MAX_UNPACKED, MAX_MADE_LINKS);
    let mut first = |line: &str| server_of(line).is_none_or(|server| seen.insert(server));
    for line in lines {
        // A list shows no more servers than this, whatever they came in.
        if expanded && out.len() > MAX_LIST_SERVERS {
            break;
        }
        let held = match line.starts_with("vpn://") {
            true if unpacked == 0 || made == 0 => continue,
            true => links_within(&line, &mut unpacked).ok(),
            false => links_of_file_link(&line),
        };
        match held {
            Some(links) => {
                expanded = true;
                let fit = links.into_iter().take_while(|link| {
                    made = made.saturating_sub(link.len());
                    made > 0
                });
                out.extend(fit.filter(|link| first(link)));
            }
            None if first(&line) => out.push(line),
            None => {}
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wireguard::parse_wireguard;
    use base64::engine::general_purpose::{STANDARD as B64, URL_SAFE_NO_PAD};

    fn key(byte: u8) -> String {
        B64.encode([byte; 32])
    }

    fn conf() -> String {
        format!(
            "# made by a panel\n\
             [Interface]\n\
             PrivateKey = {}   # mine\n\
             Address = 10.8.0.2/32\n\
             address = fd00::2/128\n\
             DNS = 1.1.1.1, lan\n\
             MTU = 1280\n\
             PostUp = iptables -A FORWARD\n\
             Jc = 4\nJmin = 40\nJmax = 70\nS1 = 15\nS2 = 20\n\
             H1 = 100-200\nH2 = 300\nH3 = 400\nH4 = 500\n\
             I1 = <b 0xc7><r 16>\n\
             \n\
             # Name = Berlin\n\
             [Peer]\n\
             PublicKey = {}\n\
             PresharedKey = {}\n\
             AllowedIPs = 0.0.0.0/0\n\
             AllowedIPs = ::/0\n\
             Endpoint = [2001:db8::1]:51820\n\
             PersistentKeepalive = 25\n",
            key(1),
            key(2),
            key(3)
        )
    }

    #[test]
    fn a_conf_of_one_peer_is_one_server() {
        let links = links_of_conf(&conf(), "").expect("a conf");
        assert_eq!(links.len(), 1);
        let line = parse_wireguard(&links[0]).expect("a line");
        assert_eq!(line.label, "Berlin");
        assert_eq!((line.host.as_str(), line.port), ("2001:db8::1", 51820));
        assert_eq!(line.private_key, key(1));
        assert_eq!(line.public_key, key(2));
        assert_eq!(line.preshared_key, Some(key(3)));
        assert_eq!(line.addresses, ["10.8.0.2/32", "fd00::2/128"]);
        assert_eq!(line.dns, ["1.1.1.1"]);
        assert_eq!(line.allowed_ips, ["0.0.0.0/0", "::/0"]);
        assert_eq!((line.mtu, line.keepalive), (Some(1280), Some((25, 25))));
        let amnezia = line.amnezia.expect("amnezia");
        assert_eq!((amnezia.jc, amnezia.s2), (Some(4), Some(20)));
        assert_eq!(amnezia.h1.as_deref(), Some("100-200"));
        assert_eq!(amnezia.i1.as_deref(), Some("<b 0xc7><r 16>"));
    }

    #[test]
    fn each_peer_with_an_endpoint_is_a_server() {
        let text = format!(
            "[interface]\nprivatekey={}\n\
             [PEER]\nPublicKey={}\nEndpoint=one.example:1\n# Name = First\n\
             [Peer]\nPublicKey={}\n\
             [Peer]\n# name=Second\nPublicKey={}\nEndpoint=two.example:2\n\
             [Peer]\nPublicKey={}\nEndpoint=nowhere\n\
             [Peer]\nPublicKey=broken\nEndpoint=three.example:3\n",
            key(1),
            key(2),
            key(2),
            key(4),
            key(5)
        );
        let links = links_of_conf(&text, "").expect("a conf");
        let names: Vec<String> = links
            .iter()
            .map(|link| url_decode(link.rsplit_once('#').expect("a name").1))
            .collect();
        // a name right above a `[Peer]` is that peer's
        assert_eq!(names, ["one.example", "Second", "three.example"]);
        // a broken key is said when the link is read, not dropped
        assert!(parse_wireguard(&links[2]).is_err());
    }

    #[test]
    fn a_comment_beside_a_peer_names_it() {
        let peer = |before: &str, after: &str, at: u32| {
            format!(
                "{before}[Peer]\n{after}PublicKey={}\nEndpoint={at}.example:1\n\n",
                key(2)
            )
        };
        let text = [
            format!("[Interface]\n# Key for a phone\nPrivateKey={}\n\n", key(1)),
            peer("# DE Berlin #2\n", "", 1),
            peer("", "# CH#10\n", 2),
            peer("# about the next one\n\n", "", 3),
            peer("", "# PresharedKey = none\n", 4),
            peer("# above\n", "# below\n# Name = said\n", 5),
            peer("#\n", "\n# not beside it\n", 6),
            peer(&format!("# {}\n", "a".repeat(MAX_REMARK + 1)), "", 7),
        ]
        .concat();
        let links = links_of_conf(&text, "").expect("a conf");
        let names: Vec<String> = links
            .iter()
            .map(|link| url_decode(link.rsplit_once('#').expect("a name").1))
            .collect();
        #[rustfmt::skip]
        assert_eq!(names, ["DE Berlin #2", "CH#10", "3.example", "4.example", "said", "6.example", "7.example"]);
    }

    #[test]
    fn a_name_at_the_top_is_the_files() {
        let text = format!(
            "# Name = Home\n[Interface]\nPrivateKey={}\n[Peer]\nPublicKey={}\nEndpoint=a.example:1\n",
            key(1),
            key(2)
        );
        let links = links_of_conf(&text, "").expect("a conf");
        assert!(links[0].ends_with("#Home"), "{}", links[0]);
    }

    #[test]
    fn a_text_that_is_no_conf_is_none() {
        for text in [
            "",
            "vless://u@a.example:443",
            "PrivateKey = x",
            "name\n[Interface]",
            "[Peer]\nEndpoint = a.example:1",
            "[proxies]\n",
            "[1, 2]",
            "{\"outbounds\": []}",
        ] {
            assert_eq!(links_of_conf(text, ""), None, "{text}");
        }
        // a conf that names no server is still a conf: its lines are no list
        assert_eq!(
            links_of_conf("[Interface]\nPrivateKey = x\n", ""),
            Some(Vec::new())
        );
    }

    #[test]
    fn a_vpn_link_is_the_base64_of_a_conf() {
        for encoded in [URL_SAFE_NO_PAD.encode(conf()), B64.encode(conf())] {
            let links = links_of_vpn(&format!("vpn://{encoded}")).expect("links");
            assert_eq!(links, links_of_conf(&conf(), "").expect("a conf"));
        }
        let bare = conf().replace("# Name = Berlin\n", "");
        let link = format!("vpn://{}#From%20link", URL_SAFE_NO_PAD.encode(bare));
        let links = links_of_vpn(&link).expect("links");
        assert!(links[0].ends_with("#From%20link"), "{}", links[0]);
    }

    #[test]
    fn what_a_vpn_link_cannot_be_read_for_is_said() {
        let of = |bytes: &[u8]| links_of_vpn(&format!("vpn://{}", URL_SAFE_NO_PAD.encode(bytes)));
        assert_eq!(of(&[0, 0, 4, 0, 0x78, 0xda, 1, 2]), Err(VPN_NO_CONFIG));
        assert_eq!(of(br#"{"containers":[]}"#), Err(VPN_NO_CONFIG));
        assert_eq!(of(br#"{"api_config":{}}"#), Err(VPN_OF_THE_SERVICE));
        assert_eq!(of(b"nothing"), Err(VPN_NO_CONFIG));
        assert_eq!(of(&[0xff, 0xfe]), Err(VPN_NO_CONFIG));
        assert_eq!(of(b"[Interface]\n"), Err(VPN_NO_CONFIG));
        for link in ["vpn://", "vpn://***", "vpn://a", "tuic://x"] {
            assert_eq!(links_of_vpn(link), Err(VPN_NO_CONFIG), "{link}");
        }
        let long = format!("vpn://{}", "A".repeat(MAX_VPN_LINK + 4));
        assert_eq!(links_of_vpn(&long), Err(VPN_NO_CONFIG));
    }

    #[test]
    fn a_list_shows_what_its_vpn_lines_hold() {
        let held = format!("vpn://{}", URL_SAFE_NO_PAD.encode(conf()));
        let lines = vec!["vpn://junk".to_string(), held, "x://y".to_string()];
        let out = expand_vpn(lines);
        assert_eq!(out.len(), 3);
        assert_eq!(out[0], "vpn://junk");
        assert!(out[1].starts_with("wireguard://"));
        assert_eq!(out[2], "x://y");
    }

    #[test]
    fn a_hostile_conf_is_bounded() {
        let many = format!(
            "[Interface]\n{}",
            "[Peer]\nEndpoint=a.example:1\n".repeat(5000)
        );
        assert_eq!(
            links_of_conf(&many, "").expect("a conf").len(),
            MAX_LIST_SERVERS
        );
        assert!(!is_conf(&format!("[Interface]\n{}", "a".repeat(MAX_CONF))));
        // what every server repeats is bounded in all
        let heavy = format!(
            "[Interface]\nI1={}\n{}",
            "a".repeat(100_000),
            "[Peer]\nEndpoint=a.example:1\n".repeat(2000)
        );
        let links = links_of_conf(&heavy, "").expect("a conf");
        assert!(links.iter().map(String::len).sum::<usize>() <= MAX_CONF);
        assert!(!links.is_empty());
    }
    #[test]
    fn what_the_files_of_a_list_say_together_is_bounded() {
        let file = format!(
            "[Interface]\nI1={}\n{}",
            "a".repeat(100_000),
            "[Peer]\nEndpoint=a.example:1\n".repeat(40)
        );
        let file = URL_SAFE_NO_PAD.encode(file);
        for scheme in ["vpn", "awg"] {
            let mut lines = vec![format!("{scheme}://{file}"); 10];
            lines.push("trojan://p@a.example:1#last".to_string());
            let out = expand_vpn(lines);
            let length = out.iter().map(String::len).sum::<usize>();
            assert!(length < 9 << 20, "{scheme}: {length} bytes");
            assert!(out.len() > 41, "{scheme}: more than the first is shown");
            assert_eq!(
                out.last().map(String::as_str),
                Some("trojan://p@a.example:1#last")
            );
        }
    }

    /// A key packed from more than a key may hold: one letter, and then the
    /// longest repeat there is of it, over and over, in the format's own codes.
    fn bomb() -> String {
        let mut bits = "110".to_string() + "10010001";
        bits.push_str(&("11000101".to_string() + "00000").repeat(MAX_CONF / 258 + 1));
        let mut bytes = vec![0, 0, 0, 0, 0x78, 0x9c];
        bytes.extend(bits.as_bytes().chunks(8).map(|byte| {
            let set = |(at, bit): (usize, &u8)| u8::from(*bit == b'1') << at;
            byte.iter().enumerate().map(set).sum::<u8>()
        }));
        format!("vpn://{}", URL_SAFE_NO_PAD.encode(bytes))
    }

    #[test]
    fn what_the_keys_of_a_list_are_unpacked_to_is_bounded() {
        let mut lines = vec![bomb(); 100];
        lines.push("trojan://p@a.example:1#last".to_string());
        let out = expand_vpn(lines);
        assert!(out.len() < 12, "{} keys were unpacked", out.len());
        assert_eq!(
            out.last().map(String::as_str),
            Some("trojan://p@a.example:1#last")
        );
    }
}
