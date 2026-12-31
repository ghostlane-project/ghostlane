//! `tuic://<uuid>:<password>@<host>:<port>`, TUIC version 5.

use serde::Serialize;

use crate::native::{comma_list, cut};
use crate::share::Refusal;
use crate::text::percent_decode;

/// What is said of a link of the older version, which names a token.
pub const TUIC_VERSION_4: &str =
    "the link is TUIC version 4 (a token), and the app speaks version 5 only";
const BAD_UUID: &str = "the link's TUIC user is not a UUID";
const LONG_PASSWORD: &str = "a TUIC password longer than the app sends";
const NOT_TLS: &str = "TUIC runs over TLS, and the link asks for another security";

const MAX_PASSWORD_BYTES: usize = 4096;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TuicLine {
    pub uuid: String,
    pub password: String,
    pub host: String,
    pub port: u16,
    pub sni: String,
    pub alpn: Vec<String>,
    pub insecure: bool,
    /// `bbr`, `cubic` or `newreno`; none where the link leaves it to the core.
    pub congestion: Option<String>,
    /// `native` or `quic`; none where the link leaves it to the core.
    pub udp_relay_mode: Option<String>,
    pub zero_rtt: bool,
    /// `pcs`, the SHA-256 of the certificates the server may show.
    pub pin: Option<String>,
    /// `vcn`, the names the certificate may be for, comma separated.
    pub verify_name: Option<String>,
    pub label: String,
}

/// A UUID written with its four hyphens or with none, hyphenated.
pub(crate) fn uuid(text: &str) -> Option<String> {
    let bytes = text.as_bytes();
    let hex = |b: &u8| b.is_ascii_hexdigit();
    match bytes.len() {
        32 if bytes.iter().all(hex) => Some(format!(
            "{}-{}-{}-{}-{}",
            &text[..8],
            &text[8..12],
            &text[12..16],
            &text[16..20],
            &text[20..]
        )),
        36 if bytes.iter().enumerate().all(|(at, b)| {
            if matches!(at, 8 | 13 | 18 | 23) {
                *b == b'-'
            } else {
                hex(b)
            }
        }) =>
        {
            Some(text.to_string())
        }
        _ => None,
    }
}

pub fn parse_tuic(line: &str) -> Result<TuicLine, Refusal> {
    let link = cut(line, &["tuic"], "tuic")?;
    let broken = |why: &str| Refusal::Line(why.to_string());
    let user = link
        .user
        .filter(|user| !user.is_empty())
        .ok_or_else(|| broken("tuic line: no credentials before @"))?;
    let port = link.port.ok_or_else(|| broken("tuic line: no host:port"))?;
    // `%3A` stands for the colon in some links, and a UUID has none of its own.
    let user = percent_decode(user);
    let (id, password) = user.split_once(':').unwrap_or((&user, ""));
    let q = &link.params;
    let id_read = uuid(id);
    if q.get("version").trim() == "4" || password.is_empty() && id_read.is_none() {
        return Err(broken(TUIC_VERSION_4));
    }
    let id = id_read.ok_or_else(|| broken(BAD_UUID))?;
    if password.len() > MAX_PASSWORD_BYTES {
        return Err(broken(LONG_PASSWORD));
    }
    if !matches!(
        q.get("security").trim().to_ascii_lowercase().as_str(),
        "" | "tls"
    ) {
        return Err(broken(NOT_TLS));
    }
    let congestion = match q
        .first(&["congestioncontrol", "congestioncontroller", "congestion"])
        .trim()
        .to_ascii_lowercase()
        .replace(['_', '-'], "")
        .as_str()
    {
        name @ ("bbr" | "cubic" | "newreno") => Some(name.to_string()),
        _ => None,
    };
    let udp_relay_mode = match q.get("udprelaymode").trim().to_ascii_lowercase().as_str() {
        name @ ("native" | "quic") => Some(name.to_string()),
        _ => None,
    };
    Ok(TuicLine {
        uuid: id,
        password: password.to_string(),
        sni: q.first(&["sni", "peer"]).trim().to_string(),
        alpn: comma_list(q.get("alpn")),
        insecure: q.flag(&["allowinsecure", "insecure", "skipcertverify"]),
        congestion,
        udp_relay_mode,
        zero_rtt: q.flag(&["zerortthandshake", "reducertt"]),
        pin: q.said("pcs"),
        verify_name: q.said("vcn"),
        label: link.label(),
        host: link.host,
        port,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "00010203-0405-0607-0809-0a0b0c0d0e0f";

    fn line(tail: &str) -> Result<TuicLine, Refusal> {
        parse_tuic(&format!("tuic://{ID}:secret@example.com:443{tail}"))
    }

    fn refused(line: &str) -> String {
        parse_tuic(line).expect_err("a refusal").text()
    }

    #[test]
    fn every_parameter_of_the_link_is_read() {
        let read = line(
            "?congestion_control=new_reno&alpn=h3&sni=s.example&udp_relay_mode=quic\
             &allow_insecure=1&zero_rtt_handshake=1&pcs=ab&vcn=v.example#DE%20one",
        )
        .expect("a line");
        assert_eq!(
            read,
            TuicLine {
                uuid: ID.to_string(),
                password: "secret".to_string(),
                host: "example.com".to_string(),
                port: 443,
                sni: "s.example".to_string(),
                alpn: vec!["h3".to_string()],
                insecure: true,
                congestion: Some("newreno".to_string()),
                udp_relay_mode: Some("quic".to_string()),
                zero_rtt: true,
                pin: Some("ab".to_string()),
                verify_name: Some("v.example".to_string()),
                label: "DE one".to_string(),
            }
        );
    }

    #[test]
    fn a_bare_link_says_nothing_but_its_server() {
        let read = line("").expect("a line");
        assert_eq!(read.label, "example.com");
        assert_eq!(read.sni, "");
        assert!(read.alpn.is_empty() && !read.insecure && !read.zero_rtt);
        assert_eq!((read.congestion, read.udp_relay_mode), (None, None));
        assert_eq!((read.pin, read.verify_name), (None, None));
    }

    #[test]
    fn the_other_spellings_of_the_parameters_are_read_too() {
        for tail in [
            "?congestion_controller=cubic",
            "?congestion=CUBIC",
            "?Congestion-Control=cubic",
        ] {
            let read = line(tail).expect("a line");
            assert_eq!(read.congestion.as_deref(), Some("cubic"), "{tail}");
        }
        for tail in [
            "?insecure=1",
            "?allowInsecure=true",
            "?skip_cert_verify=1",
            "?skip-cert-verify=1",
        ] {
            assert!(line(tail).expect("a line").insecure, "{tail}");
        }
        assert!(line("?reduce_rtt=1").expect("a line").zero_rtt);
        assert_eq!(
            line("?peer=p.example&security=tls").expect("a line").sni,
            "p.example"
        );
        // a word the core does not know is the core's own choice
        let read = line("?congestion_control=hybla&udp_relay_mode=x&disable_sni=1&new=1");
        let read = read.expect("a line");
        assert_eq!((read.congestion, read.udp_relay_mode), (None, None));
    }

    #[test]
    fn the_user_part_may_write_its_colon_as_an_escape() {
        let read =
            parse_tuic(&format!("tuic://{ID}%3Ap%40ss%3Aword@[2001:db8::1]:8443")).expect("a line");
        assert_eq!(read.password, "p@ss:word");
        assert_eq!((read.host.as_str(), read.port), ("2001:db8::1", 8443));
    }

    #[test]
    fn a_uuid_without_hyphens_is_given_them() {
        let bare = ID.replace('-', "");
        let read = parse_tuic(&format!("tuic://{bare}:p@a.example:443")).expect("a line");
        assert_eq!(read.uuid, ID);
    }

    #[test]
    fn a_token_is_version_4_and_is_refused_in_words() {
        for link in [
            "tuic://sometoken@example.com:443".to_string(),
            "tuic://sometoken:@example.com:443".to_string(),
            format!("tuic://{ID}@example.com:443?version=4"),
        ] {
            assert_eq!(refused(&link), TUIC_VERSION_4, "{link}");
        }
        // a UUID with no password is version 5 with an empty one
        let read = parse_tuic(&format!("tuic://{ID}@a.example:443")).expect("a line");
        assert_eq!(read.password, "");
    }

    #[test]
    fn what_cannot_be_dialled_is_refused_without_its_secrets() {
        let long = "x".repeat(5000);
        for (link, why) in [
            ("tuic://name:secret@example.com:443".to_string(), BAD_UUID),
            (format!("tuic://{ID}:{long}@a.example:443"), LONG_PASSWORD),
            (
                format!("tuic://{ID}:p@a.example:443?security=reality"),
                NOT_TLS,
            ),
        ] {
            assert_eq!(refused(&link), why);
        }
        for link in [
            "tuic://",
            "tuic://@:1",
            "tuic://a.example:443",
            "tuic://@a.example:443",
            "tuic://u:p@a.example",
            "tuic://u:p@a.example:70000",
            "tuic://u:p@[::1:443",
            "tuic://u:p@a.example:443/path",
            "tuic://%ff%fe:%@a.example:443",
        ] {
            let why = refused(link);
            assert!(!why.contains("u:p"), "{why}");
        }
    }
}
