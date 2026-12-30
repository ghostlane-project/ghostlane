//! XHTTP's `extra`: the settings of the transport beside host, path and mode,
//! and under `downloadSettings` a second server that the answers come from.
//!
//! Xray passes over a key it does not know. The core refuses the whole config
//! for one, so it is handed the keys it reads and no others: a key that Xray
//! has dropped, or never had, would cost a line that works without it. The
//! app's `XhttpExtra`, held to it by the examples of `links.json`.

use serde_json::{json, Map, Value};

use crate::configs::{lower, masks_of, obj, text, texts};
use crate::share::UNCARRIED_MASK;

type Object = Map<String, Value>;

/// The app's words for a second server that is not dialled, and so for its line.
macro_rules! unusable {
    ($why:literal) => {
        concat!(
            "the link's second server, the one for downloads (downloadSettings), cannot be used: ",
            $why
        )
    };
}
const NO_ADDRESS: &str = unusable!("it has no address and port");
const OTHER_TRANSPORT: &str = unusable!("it is not reached over XHTTP");
const UNPROTECTED: &str = unusable!("it has neither TLS nor Reality, as the line itself has");
const HIDDEN_NAME: &str = unusable!("it asks for ECH, which the app does not do");

/// What the core reads of XHTTP's settings, but host, path, mode, a further
/// `extra` and the second server.
const SETTINGS: [&str; 25] = [
    "headers",
    "xmux",
    "noGRPCHeader",
    "noSSEHeader",
    "xPaddingBytes",
    "xPaddingObfsMode",
    "xPaddingKey",
    "xPaddingHeader",
    "xPaddingPlacement",
    "xPaddingMethod",
    "sessionIDPlacement",
    "sessionIDKey",
    "sessionIDTable",
    "sessionIDLength",
    "seqPlacement",
    "seqKey",
    "uplinkHTTPMethod",
    "uplinkDataPlacement",
    "uplinkDataKey",
    "uplinkChunkSize",
    "scMaxEachPostBytes",
    "scMinPostsIntervalMs",
    "scMaxBufferedPosts",
    "scStreamUpServerSecs",
    "serverMaxHeaderBytes",
];
const XMUX: [&str; 6] = [
    "maxConcurrency",
    "maxConnections",
    "cMaxReuseTimes",
    "hMaxRequestTimes",
    "hMaxReusableSecs",
    "hKeepAlivePeriod",
];
const TLS: [&str; 5] = [
    "serverName",
    "fingerprint",
    "alpn",
    "pinnedPeerCertSha256",
    "verifyPeerCertByName",
];
const REALITY: [&str; 7] = [
    "serverName",
    "fingerprint",
    "publicKey",
    "password",
    "shortId",
    "spiderX",
    "mldsa65Verify",
];

/// The browsers whose TLS hello the core sends by these names; it refuses a
/// name it does not know.
const BROWSERS: [&str; 10] = [
    "chrome",
    "firefox",
    "safari",
    "ios",
    "android",
    "edge",
    "360",
    "qq",
    "random",
    "randomized",
];

/// Those of them the core has no Reality hello of: Chrome's is sent instead, as
/// for a line's own server.
const NO_REALITY_HELLO: [&str; 2] = ["android", "360"];

/// The names two settings had in Xray before the ones it has now.
const OLDER_NAMES: [(&str, &str); 2] = [
    ("sessionPlacement", "sessionIDPlacement"),
    ("sessionKey", "sessionIDKey"),
];

const DOWNLOAD: &str = "downloadSettings";

/// `extra` as the core takes it, compact and its keys in order, for a line in
/// `mode`; none when nothing is left of it. `plain` when the line itself has
/// neither TLS nor Reality.
///
/// One request carries both directions in `stream-one`, where Xray too takes no
/// second server: such a line is dialled at its own.
pub(crate) fn held(
    extra: &Object,
    mode: &str,
    plain: bool,
) -> Result<Option<String>, &'static str> {
    let mut fields = settings(extra);
    if let Some(second) = extra.get(DOWNLOAD).filter(|second| !second.is_null()) {
        if mode != "stream-one" {
            let said = second.as_object().cloned().unwrap_or_default();
            fields.insert(DOWNLOAD.to_string(), download(&said, plain)?.into());
        }
    }
    Ok((!fields.is_empty()).then(|| Value::Object(fields).to_string()))
}

/// The address of the second server in `extra`; none where the answers come
/// from the line's own.
pub fn download_server(extra: Option<&str>) -> Option<String> {
    let extra: Object = serde_json::from_str(extra?).ok()?;
    Some(text(obj(&extra, DOWNLOAD), "address")).filter(|address| !address.is_empty())
}

/// The second server as the core takes it: an outbound's stream, with the
/// address and the port in it.
fn download(said: &Object, plain: bool) -> Result<Object, &'static str> {
    let written = text(said, "address");
    let address = written
        .strip_prefix('[')
        .and_then(|rest| rest.strip_suffix(']'))
        .unwrap_or(&written);
    let port: u16 = text(said, "port").parse().unwrap_or(0);
    if address.is_empty()
        || port == 0
        || address.contains(|c: char| c.is_whitespace() || c.is_control())
    {
        return Err(NO_ADDRESS);
    }
    let method = lower(said, "method");
    let network = if method.is_empty() {
        lower(said, "network")
    } else {
        method
    };
    if !matches!(network.as_str(), "" | "xhttp" | "splithttp") {
        return Err(OTHER_TRANSPORT);
    }

    let mut out = Object::new();
    out.insert("address".to_string(), json!(address));
    out.insert("port".to_string(), json!(port));
    out.insert("network".to_string(), json!("xhttp"));
    let tls = obj(said, "tlsSettings");
    let mut over_quic = false;
    match lower(said, "security").as_str() {
        // Its certificate is always checked: the core waives nothing here.
        "tls" => {
            if !text(tls, "echConfigList").is_empty() {
                return Err(HIDDEN_NAME);
            }
            over_quic = texts(tls, "alpn") == ["h3"];
            out.insert("security".to_string(), json!("tls"));
            out.insert("tlsSettings".to_string(), guard(tls, &TLS).into());
        }
        "reality" => {
            let mut keys = guard(obj(said, "realitySettings"), &REALITY);
            if NO_REALITY_HELLO.contains(&text(&keys, "fingerprint").as_str()) {
                keys.insert("fingerprint".to_string(), json!("chrome"));
            }
            out.insert("security".to_string(), json!("reality"));
            out.insert("realitySettings".to_string(), keys.into());
        }
        _ if plain => {}
        _ => return Err(UNPROTECTED),
    }
    // Its masks are read as a line's own are: what only the client does is left out.
    if masks_of(obj(said, "finalmask"), false, over_quic).is_none() {
        return Err(UNCARRIED_MASK);
    }

    let given = match said.get("xhttpSettings").and_then(Value::as_object) {
        Some(given) => given,
        None => obj(said, "splithttpSettings"),
    };
    let mut transport = settings(given);
    transport.extend(only(given, &["host", "path", "mode"]));
    if let Some(further) = given.get("extra").and_then(Value::as_object) {
        transport.insert("extra".to_string(), settings(further).into());
    }
    out.insert("xhttpSettings".to_string(), transport.into());
    Ok(out)
}

/// TLS's or Reality's settings: of `said` what `keys` name, a browser the core
/// does not know read as Chrome.
fn guard(said: &Object, keys: &[&str]) -> Object {
    let mut kept = only(said, keys);
    let browser = lower(&kept, "fingerprint");
    if browser.is_empty() {
        kept.remove("fingerprint");
    } else {
        let known = BROWSERS.contains(&browser.as_str());
        let browser = if known { browser.as_str() } else { "chrome" };
        kept.insert("fingerprint".to_string(), json!(browser));
    }
    kept
}

/// XHTTP's settings in `said` under the names the core reads. The Host header
/// is the link's `host`: here it is refused.
fn settings(said: &Object) -> Object {
    let mut fields = only(said, &SETTINGS);
    for (old, new) in OLDER_NAMES {
        if let Some(value) = said.get(old).filter(|_| !said.contains_key(new)) {
            fields.insert(new.to_string(), value.clone());
        }
    }
    narrow(&mut fields, "headers", |headers| {
        headers.retain(|name, _| !name.eq_ignore_ascii_case("host"));
    });
    narrow(&mut fields, "xmux", |xmux| {
        xmux.retain(|key, _| XMUX.contains(&key.as_str()));
    });
    fields
}

/// The object `key` of `fields` with `change` made to it, or no such key when
/// it is no object or nothing is left of it.
fn narrow(fields: &mut Object, key: &str, change: impl Fn(&mut Object)) {
    let Some(value) = fields.remove(key) else {
        return;
    };
    if let Value::Object(mut kept) = value {
        change(&mut kept);
        if !kept.is_empty() {
            fields.insert(key.to_string(), kept.into());
        }
    }
}

fn only(said: &Object, keys: &[&str]) -> Object {
    said.iter()
        .filter(|(key, _)| keys.contains(&key.as_str()))
        .map(|(key, value)| (key.clone(), value.clone()))
        .collect()
}
