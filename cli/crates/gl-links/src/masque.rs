//! `masque://[<user>:<password>@]<host>:<port>`, a MASQUE proxy over HTTP/3 or
//! HTTP/2.

use serde::Serialize;
use serde_json::Value;

use crate::native::{comma_list, cut};
use crate::share::Refusal;
use crate::text::percent_decode;

/// What is said of Cloudflare WARP, whose keys a link has no place for.
const WARP: &str =
    "the server is Cloudflare WARP's MASQUE, whose keys the app does not read from a link";
const NOT_TLS: &str = "MASQUE runs over TLS, and the link asks for another security";
const BAD_HEADERS: &str = "the link's headers are not ones the core sends";

/// The longest `headers` that is read, and the most braces in it: an object of
/// texts is flat, and what is nested is refused before it is parsed.
const MAX_HEADERS_TEXT: usize = 64 * 1024;
const MAX_BRACKETS: usize = 64;

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MasqueLine {
    pub user: Option<String>,
    pub password: Option<String>,
    pub host: String,
    pub port: u16,
    pub sni: String,
    pub insecure: bool,
    /// Of `h3` and `h2`; `h2` alone is HTTP/2.
    pub alpn: Vec<String>,
    /// `pcs`, the SHA-256 of the certificates the server may show.
    pub pin: Option<String>,
    pub path: Option<String>,
    /// `host`, the request's authority.
    pub authority: Option<String>,
    /// By name, sorted; the last of a repeated name.
    pub headers: Vec<(String, String)>,
    pub label: String,
}

/// The headers of `written`, a JSON object of texts; none for anything else.
/// What the core would refuse among them is the core line's to say.
fn headers_of(written: &str) -> Option<Vec<(String, String)>> {
    if written.is_empty() {
        return Some(Vec::new());
    }
    let brackets = written.chars().filter(|c| matches!(c, '{' | '['));
    if written.len() > MAX_HEADERS_TEXT || brackets.count() > MAX_BRACKETS {
        return None;
    }
    let Ok(Value::Object(object)) = serde_json::from_str(written) else {
        return None;
    };
    object
        .into_iter()
        .map(|(name, value)| match value {
            Value::String(value) => Some((name, value)),
            _ => None,
        })
        .collect()
}

pub fn parse_masque(line: &str) -> Result<MasqueLine, Refusal> {
    let link = cut(line, &["masque"], "masque")?;
    let broken = |why: &str| Refusal::Line(why.to_string());
    let port = link
        .port
        .ok_or_else(|| broken("masque line: no host:port"))?;
    let q = &link.params;
    match q.get("security").trim().to_ascii_lowercase().as_str() {
        "" | "tls" => {}
        "warp" => return Err(broken(WARP)),
        _ => return Err(broken(NOT_TLS)),
    }
    let (user, password) = match link.user {
        Some(said) => {
            let (user, password) = said.split_once(':').unwrap_or((said, ""));
            (percent_decode(user), percent_decode(password))
        }
        None => Default::default(),
    };
    let headers = headers_of(q.get("headers").trim()).ok_or_else(|| broken(BAD_HEADERS))?;
    Ok(MasqueLine {
        user: Some(user).filter(|user| !user.is_empty()),
        password: Some(password).filter(|password| !password.is_empty()),
        sni: q.first(&["sni", "peer"]).trim().to_string(),
        insecure: q.flag(&["allowinsecure", "insecure", "skipcertverify"]),
        alpn: comma_list(q.get("alpn"))
            .into_iter()
            .filter(|name| matches!(name.as_str(), "h2" | "h3"))
            .collect(),
        pin: q.said("pcs"),
        path: q.said("path"),
        authority: q.said("host"),
        headers,
        label: link.label(),
        host: link.host,
        port,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::text::percent_encode;

    fn refused(line: &str) -> String {
        parse_masque(line).expect_err("a refusal").text()
    }

    #[test]
    fn every_parameter_of_the_link_is_read() {
        let headers = percent_encode(r#"{"User-Agent":"curl","X-Key":"a+b c"}"#);
        let link = format!(
            "masque://al%40ice:se%3Acret@example.com:443?security=tls&alpn=h2&sni=s.example\
             &path=%2Fm%2F%7Btarget%7D%2F&host=h.example&headers={headers}&pcs=ab&allowInsecure=1#GB"
        );
        assert_eq!(
            parse_masque(&link).expect("a line"),
            MasqueLine {
                user: Some("al@ice".to_string()),
                password: Some("se:cret".to_string()),
                host: "example.com".to_string(),
                port: 443,
                sni: "s.example".to_string(),
                insecure: true,
                alpn: vec!["h2".to_string()],
                pin: Some("ab".to_string()),
                path: Some("/m/{target}/".to_string()),
                authority: Some("h.example".to_string()),
                headers: vec![
                    ("User-Agent".to_string(), "curl".to_string()),
                    ("X-Key".to_string(), "a+b c".to_string()),
                ],
                label: "GB".to_string(),
            }
        );
    }

    #[test]
    fn a_link_may_name_no_login() {
        let read = parse_masque("masque://a.example:8443?alpn=h3,quic,h2").expect("a line");
        assert_eq!((read.user, read.password), (None, None));
        assert_eq!(read.alpn, ["h3", "h2"]);
        assert_eq!(read.label, "a.example");
    }

    #[test]
    fn what_cannot_be_dialled_is_refused_in_words() {
        let base = "masque://a.example:443";
        let headers = |json: &str| format!("headers={}", percent_encode(json));
        let many: Vec<String> = (0..65).map(|at| format!("\"h{at}\":{{}}")).collect();
        for (link, why) in [
            (format!("{base}?security=none"), NOT_TLS),
            (format!("{base}?security=warp"), WARP),
            (format!("{base}?headers=x"), BAD_HEADERS),
            (format!("{base}?{}", headers("[1]")), BAD_HEADERS),
            (format!("{base}?{}", headers(r#"{"a":1}"#)), BAD_HEADERS),
            (
                format!("{base}?{}", headers(&format!("{{{}}}", many.join(",")))),
                BAD_HEADERS,
            ),
        ] {
            assert_eq!(refused(&link), why, "{link}");
        }
        for link in ["masque://", "masque://a.example", "masque://u:p@:443"] {
            assert!(refused(link).starts_with("masque line:"), "{link}");
        }
        // deep nesting is an error and not a crash
        let deep = "[".repeat(10_000);
        assert_eq!(refused(&format!("{base}?headers={deep}")), BAD_HEADERS);
    }
}
