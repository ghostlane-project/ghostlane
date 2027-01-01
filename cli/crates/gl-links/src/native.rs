//! The links of the kinds the core has a scheme of its own for beside VLESS
//! and Hysteria 2: TUIC, AnyTLS, WireGuard (AmneziaWG with it) and MASQUE.
//! What they share is here: how such a link is cut, how its parameters are
//! read and how one is written.

use crate::anytls::{parse_anytls, AnyTlsLine};
use crate::masque::{parse_masque, MasqueLine};
use crate::share::Refusal;
use crate::text::{percent_encode, url_decode};
use crate::tuic::{parse_tuic, TuicLine};
use crate::wireguard::{parse_wireguard, WireGuardLine};

/// The longest link that is read.
pub(crate) const MAX_LINK: usize = 128 * 1024;

/// A link of one of these kinds, read.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NativeLine {
    Tuic(TuicLine),
    AnyTls(AnyTlsLine),
    WireGuard(Box<WireGuardLine>),
    Masque(MasqueLine),
}

impl NativeLine {
    pub fn host(&self) -> &str {
        match self {
            NativeLine::Tuic(line) => &line.host,
            NativeLine::AnyTls(line) => &line.host,
            NativeLine::WireGuard(line) => &line.host,
            NativeLine::Masque(line) => &line.host,
        }
    }

    pub fn port(&self) -> u16 {
        match self {
            NativeLine::Tuic(line) => line.port,
            NativeLine::AnyTls(line) => line.port,
            NativeLine::WireGuard(line) => line.port,
            NativeLine::Masque(line) => line.port,
        }
    }

    pub fn label(&self) -> &str {
        match self {
            NativeLine::Tuic(line) => &line.label,
            NativeLine::AnyTls(line) => &line.label,
            NativeLine::WireGuard(line) => &line.label,
            NativeLine::Masque(line) => &line.label,
        }
    }
}

/// The line `text` says, or why it is not dialled; none when its scheme is not
/// one of these kinds'.
pub fn parse_native(text: &str) -> Option<Result<NativeLine, Refusal>> {
    let text = text.trim();
    let (scheme, _) = text.split_once("://")?;
    Some(match scheme {
        "tuic" => parse_tuic(text).map(NativeLine::Tuic),
        "anytls" => parse_anytls(text).map(NativeLine::AnyTls),
        "wireguard" | "wg" | "awg" | "amneziawg" => {
            parse_wireguard(text).map(|line| NativeLine::WireGuard(Box::new(line)))
        }
        "masque" => parse_masque(text).map(NativeLine::Masque),
        _ => return None,
    })
}

/// Whether `text` begins as a link of one of these kinds, or as `vpn://`.
pub fn is_native_link(text: &str) -> bool {
    [
        "tuic://",
        "anytls://",
        "wireguard://",
        "wg://",
        "awg://",
        "amneziawg://",
        "masque://",
        "vpn://",
    ]
    .iter()
    .any(|scheme| text.starts_with(scheme))
}

/// A link cut into its parts.
pub(crate) struct Link<'a> {
    /// What stands before the last `@`, as written.
    pub(crate) user: Option<&'a str>,
    /// An IPv6 address without its brackets.
    pub(crate) host: String,
    pub(crate) port: Option<u16>,
    pub(crate) params: Params,
    /// What stands after `#`.
    pub(crate) name: String,
}

impl Link<'_> {
    /// The line's name, or else its server.
    pub(crate) fn label(&self) -> String {
        if self.name.is_empty() {
            self.host.clone()
        } else {
            self.name.clone()
        }
    }
}

/// The query of a link. A name is read without regard to case, `-` or `_`; a
/// value is decoded once; the last of a repeated name wins.
pub(crate) struct Params(Vec<(String, String)>);

impl Params {
    fn of(query: &str) -> Params {
        Params(
            query
                .split('&')
                .filter_map(|pair| pair.split_once('='))
                .map(|(key, value)| (folded(&url_decode(key)), url_decode(value)))
                .collect(),
        )
    }

    /// The value under `name`, written folded; empty for none.
    pub(crate) fn get(&self, name: &str) -> &str {
        self.0
            .iter()
            .rev()
            .find(|(key, _)| key == name)
            .map_or("", |(_, value)| value.as_str())
    }

    /// The value of the first of `names` that says something.
    pub(crate) fn first(&self, names: &[&str]) -> &str {
        names
            .iter()
            .map(|name| self.get(name))
            .find(|value| !value.trim().is_empty())
            .unwrap_or("")
    }

    /// The value under `name` without the blanks around it, none when empty.
    pub(crate) fn said(&self, name: &str) -> Option<String> {
        Some(self.get(name).trim())
            .filter(|value| !value.is_empty())
            .map(str::to_string)
    }

    pub(crate) fn flag(&self, names: &[&str]) -> bool {
        names.iter().any(|name| {
            let value = self.get(name);
            value == "1" || value.eq_ignore_ascii_case("true")
        })
    }
}

pub(crate) fn folded(name: &str) -> String {
    name.chars()
        .filter(|c| !matches!(c, '-' | '_'))
        .flat_map(char::to_lowercase)
        .collect()
}

/// `host`, `host:port` or `[v6]:port`, one `/` after it allowed; none for
/// anything else.
pub(crate) fn host_and_port(authority: &str) -> Option<(String, Option<u16>)> {
    let authority = authority.strip_suffix('/').unwrap_or(authority);
    let (host, port) = if let Some(inner) = authority.strip_prefix('[') {
        let (host, rest) = inner.split_once(']')?;
        match rest.strip_prefix(':') {
            Some(port) => (host, Some(port)),
            None if rest.is_empty() => (host, None),
            None => return None,
        }
    } else {
        // An IPv6 address without its brackets is no authority.
        match authority.split_once(':') {
            Some((_, port)) if port.contains(':') => return None,
            Some((host, port)) => (host, Some(port)),
            None => (authority, None),
        }
    };
    let held = !host.is_empty()
        && !host
            .chars()
            .any(|c| c.is_whitespace() || c.is_control() || matches!(c, '/' | '[' | ']' | '@'));
    if !held {
        return None;
    }
    let port = match port {
        Some(text) => {
            let digits = (1..=5).contains(&text.len()) && text.bytes().all(|b| b.is_ascii_digit());
            Some(text.parse().ok().filter(|port| digits && *port != 0)?)
        }
        None => None,
    };
    Some((host.to_string(), port))
}

/// `[user@]host[:port][?query][#name]` after one of `schemes`; `kind` names the
/// line in what is said of a broken one.
pub(crate) fn cut<'a>(text: &'a str, schemes: &[&str], kind: &str) -> Result<Link<'a>, Refusal> {
    let broken = |why: &str| Refusal::Line(format!("{kind} line: {why}"));
    let text = text.trim();
    if text.len() > MAX_LINK {
        return Err(broken("the link is too long"));
    }
    let body = schemes
        .iter()
        .find_map(|scheme| text.strip_prefix(scheme)?.strip_prefix("://"))
        .ok_or_else(|| broken("not a link of this kind"))?;
    let (body, name) = match body.split_once('#') {
        Some((body, name)) => (body, url_decode(name).trim().to_string()),
        None => (body, String::new()),
    };
    let (body, query) = body.split_once('?').unwrap_or((body, ""));
    let (user, authority) = match body.rsplit_once('@') {
        Some((user, authority)) => (Some(user), authority),
        None => (None, body),
    };
    let (host, port) = host_and_port(authority).ok_or_else(|| broken("no host:port"))?;
    Ok(Link {
        user,
        host,
        port,
        params: Params::of(query),
        name,
    })
}

/// A link as it is shared: `user` as it is to be written, each value of
/// `params` that says something, and the name.
pub(crate) fn write(
    scheme: &str,
    user: &str,
    host: &str,
    port: u16,
    params: &[(&str, &str)],
    name: &str,
) -> String {
    let mut link = format!("{scheme}://");
    if !user.is_empty() {
        link.push_str(user);
        link.push('@');
    }
    if host.contains(':') && !host.starts_with('[') {
        link.push_str(&format!("[{host}]:{port}"));
    } else {
        link.push_str(&format!("{host}:{port}"));
    }
    let query: Vec<String> = params
        .iter()
        .filter(|(_, value)| !value.is_empty())
        .map(|(key, value)| format!("{key}={}", percent_encode(value)))
        .collect();
    if !query.is_empty() {
        link.push('?');
        link.push_str(&query.join("&"));
    }
    if !name.is_empty() {
        link.push('#');
        link.push_str(&percent_encode(name));
    }
    link
}

/// The items of a list written with commas, the empty ones left out.
pub(crate) fn comma_list(text: &str) -> Vec<String> {
    text.split(',')
        .map(str::trim)
        .filter(|item| !item.is_empty())
        .map(str::to_string)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_authority_is_a_host_and_perhaps_a_port() {
        let read = |text: &str| host_and_port(text);
        let is = |host: &str, port: Option<u16>| Some((host.to_string(), port));
        assert_eq!(read("a.example:443"), is("a.example", Some(443)));
        assert_eq!(read("a.example:443/"), is("a.example", Some(443)));
        assert_eq!(read("a.example"), is("a.example", None));
        assert_eq!(read("[2001:db8::1]:8443"), is("2001:db8::1", Some(8443)));
        assert_eq!(read("[2001:db8::1]"), is("2001:db8::1", None));
        for bad in [
            "",
            ":443",
            "a.example:",
            "a.example:0",
            "a.example:65536",
            "a.example:+1",
            "a.example:000443",
            "2001:db8::1:443",
            "a.example:443/path",
            "a.example/path:443",
            "a b:443",
            "[]:443",
            "[2001:db8::1]x",
            "[2001:db8::1",
        ] {
            assert_eq!(read(bad), None, "{bad}");
        }
    }

    #[test]
    fn a_parameter_is_named_in_any_case_with_or_without_its_marks() {
        let params = Params::of("Allow_Insecure=1&SNI=a&sni=b&x=%2B+&bare");
        assert_eq!(params.get("allowinsecure"), "1");
        assert_eq!(params.get("sni"), "b");
        assert_eq!(params.get("x"), "+ ");
        assert_eq!(params.get("bare"), "");
        assert_eq!(params.first(&["peer", "sni"]), "b");
    }

    #[test]
    fn a_link_too_long_is_not_read() {
        let long = format!("tuic://u:p@a.example:443#{}", "a".repeat(MAX_LINK));
        assert!(cut(&long, &["tuic"], "tuic").is_err());
    }
}
