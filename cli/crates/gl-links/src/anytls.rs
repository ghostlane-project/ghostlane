//! `anytls://<password>@<host>:<port>/`, over TLS or REALITY.

use serde::Serialize;

use crate::native::{comma_list, cut};
use crate::share::Refusal;
use crate::text::percent_decode;

const NO_PASSWORD: &str = "the link has no AnyTLS password";
const LONG_PASSWORD: &str = "an AnyTLS password longer than the app sends";
const PLAIN: &str = "AnyTLS runs over TLS or REALITY, and the link asks for neither";
const NO_KEY: &str = "the link asks for REALITY and names no public key (pbk)";

const MAX_PASSWORD_BYTES: usize = 4096;
/// The longest path of `spx` that is read.
const MAX_SPIDER_X: usize = 2048;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AnyTlsLine {
    pub password: String,
    pub host: String,
    pub port: u16,
    pub sni: String,
    pub insecure: bool,
    /// `fp` as the link gives it.
    pub fingerprint: Option<String>,
    pub alpn: Vec<String>,
    /// `pcs`, the SHA-256 of the certificates the server may show.
    pub pin: Option<String>,
    /// REALITY's `pbk`; none for a line over ordinary TLS.
    pub public_key: Option<String>,
    pub short_id: String,
    pub spider_x: Option<String>,
    pub mldsa65_verify: Option<String>,
    pub label: String,
}

pub fn parse_anytls(line: &str) -> Result<AnyTlsLine, Refusal> {
    let link = cut(line, &["anytls"], "anytls")?;
    let broken = |why: &str| Refusal::Line(why.to_string());
    let password = percent_decode(link.user.unwrap_or(""));
    if password.is_empty() {
        return Err(broken(NO_PASSWORD));
    }
    if password.len() > MAX_PASSWORD_BYTES {
        return Err(broken(LONG_PASSWORD));
    }
    let q = &link.params;
    let key = q.said("pbk");
    let reality = match q.get("security").trim().to_ascii_lowercase().as_str() {
        "reality" => true,
        "" => key.is_some(),
        "tls" => false,
        _ => return Err(broken(PLAIN)),
    };
    let public_key = match (reality, key) {
        (true, None) => return Err(broken(NO_KEY)),
        (true, key) => key,
        (false, _) => None,
    };
    let of_reality = |name: &str| q.said(name).filter(|_| reality);
    Ok(AnyTlsLine {
        password,
        sni: q.first(&["sni", "peer"]).trim().to_string(),
        insecure: q.flag(&["insecure", "allowinsecure", "skipcertverify"]),
        fingerprint: q.said("fp"),
        alpn: if reality {
            Vec::new()
        } else {
            comma_list(q.get("alpn"))
        },
        pin: q.said("pcs").filter(|_| !reality),
        public_key,
        short_id: of_reality("sid").unwrap_or_default(),
        spider_x: of_reality("spx")
            .filter(|path| path.starts_with('/') && path.len() <= MAX_SPIDER_X),
        mldsa65_verify: of_reality("pqv"),
        label: link.label(),
        port: link.port.unwrap_or(443),
        host: link.host,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn refused(line: &str) -> String {
        parse_anytls(line).expect_err("a refusal").text()
    }

    #[test]
    fn every_parameter_of_an_ordinary_tls_link_is_read() {
        let read = parse_anytls(
            "anytls://pa%40ss@example.com:8443/?sni=s.example&insecure=1&fp=firefox\
             &alpn=h2,http/1.1&pcs=ab&security=tls#NL",
        )
        .expect("a line");
        assert_eq!(
            read,
            AnyTlsLine {
                password: "pa@ss".to_string(),
                host: "example.com".to_string(),
                port: 8443,
                sni: "s.example".to_string(),
                insecure: true,
                fingerprint: Some("firefox".to_string()),
                alpn: vec!["h2".to_string(), "http/1.1".to_string()],
                pin: Some("ab".to_string()),
                public_key: None,
                short_id: String::new(),
                spider_x: None,
                mldsa65_verify: None,
                label: "NL".to_string(),
            }
        );
    }

    #[test]
    fn a_link_without_a_port_goes_to_443() {
        for link in [
            "anytls://p@a.example",
            "anytls://p@a.example/",
            "anytls://p@a.example/?sni=s",
        ] {
            assert_eq!(parse_anytls(link).expect("a line").port, 443, "{link}");
        }
        let v6 = parse_anytls("anytls://p@[2001:db8::2]/").expect("a line");
        assert_eq!((v6.host.as_str(), v6.port), ("2001:db8::2", 443));
    }

    #[test]
    fn reality_is_said_by_its_security_or_by_its_key() {
        let tail = "pbk=KEY&sid=0a1b&spx=%2Fx&pqv=PQ&sni=s.example&alpn=h2&pcs=ab";
        for link in [
            format!("anytls://p@a.example/?security=reality&{tail}"),
            format!("anytls://p@a.example/?{tail}"),
        ] {
            let read = parse_anytls(&link).expect("a line");
            assert_eq!(read.public_key.as_deref(), Some("KEY"), "{link}");
            assert_eq!(read.short_id, "0a1b");
            assert_eq!(read.spider_x.as_deref(), Some("/x"));
            assert_eq!(read.mldsa65_verify.as_deref(), Some("PQ"));
            // there is no certificate to pin and no ALPN of the link's
            assert!(read.alpn.is_empty() && read.pin.is_none());
        }
        let tls = parse_anytls(&format!("anytls://p@a.example/?security=tls&{tail}"));
        let tls = tls.expect("a line");
        assert_eq!(tls.public_key, None);
        assert_eq!(tls.short_id, "");
    }

    #[test]
    fn what_cannot_be_dialled_is_refused_in_words() {
        let long = "x".repeat(5000);
        for (link, why) in [
            ("anytls://@a.example:443".to_string(), NO_PASSWORD),
            ("anytls://a.example:443".to_string(), NO_PASSWORD),
            (format!("anytls://{long}@a.example"), LONG_PASSWORD),
            ("anytls://p@a.example/?security=none".to_string(), PLAIN),
            ("anytls://p@a.example/?security=reality".to_string(), NO_KEY),
        ] {
            assert_eq!(refused(&link), why);
        }
        for link in ["anytls://", "anytls://p@", "anytls://p@a.example:0"] {
            assert!(refused(link).starts_with("anytls line:"), "{link}");
        }
    }
}
