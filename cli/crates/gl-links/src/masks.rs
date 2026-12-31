//! The two disguises a client puts on by itself, which the server need not
//! know: a TCP line's first bytes cut into pieces (`fragment`), and datagrams
//! of noise before a QUIC line's own. Each is kept as the `settings` of the
//! core's `finalmask` mask, compact JSON with its keys in one order, as the
//! app's `WireMasks.kt` writes them. What the core would refuse is dropped
//! here, and the line is dialled without it.

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use serde::Serialize;
use serde_json::{Map, Value};

type Object = Map<String, Value>;

/// A UDP noise mask.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct UdpNoise {
    pub settings: String,
    /// Keeps its place among the masks of a line under Salamander.
    #[serde(
        rename = "beforeSalamander",
        skip_serializing_if = "std::ops::Not::not"
    )]
    pub before_salamander: bool,
}

/// Longer than this, a value of a link is not read.
const MAX_TEXT: usize = 16_384;

/// `n` or `a-b` as written; none for anything else. Nine digits fit the core's numbers.
fn range(text: &str) -> Option<(u32, u32)> {
    if text.len() > 32 {
        return None;
    }
    let ends: Vec<&str> = text.trim().split('-').collect();
    let number =
        |end: &&str| (1..=9).contains(&end.len()) && end.bytes().all(|b| b.is_ascii_digit());
    if ends.len() > 2 || !ends.iter().all(number) {
        return None;
    }
    Some((ends.first()?.parse().ok()?, ends.last()?.parse().ok()?))
}

/// A range as a mask's settings give one: a number, a text, or nothing for 0.
/// In order, both ends.
fn range_of(value: Option<&Value>) -> Option<(u32, u32)> {
    let text = match value {
        None | Some(Value::Null) => return Some((0, 0)),
        Some(Value::String(text)) if text.is_empty() => return Some((0, 0)),
        Some(Value::String(text)) => text.clone(),
        Some(Value::Number(number)) => number.to_string(),
        Some(_) => return None,
    };
    let (a, b) = range(&text)?;
    Some((a.min(b), a.max(b)))
}

fn written((from, to): (u32, u32)) -> String {
    if from == to {
        from.to_string()
    } else {
        format!("{from}-{to}")
    }
}

/// A value that is a text, or empty for none; none for a value of another kind.
fn text_of(value: Option<&Value>) -> Option<&str> {
    match value {
        None | Some(Value::Null) => Some(""),
        Some(Value::String(text)) => Some(text),
        Some(_) => None,
    }
}

fn quoted(text: &str) -> String {
    Value::from(text).to_string()
}

/// `{"key":value,…}` in the order given, each value already JSON.
fn object(fields: &[(&str, String)]) -> String {
    let fields: Vec<String> = fields
        .iter()
        .map(|(key, value)| format!("{}:{value}", quoted(key)))
        .collect();
    format!("{{{}}}", fields.join(","))
}

fn array(items: &[String]) -> String {
    format!("[{}]", items.join(","))
}

/// The masks of one `finalmask` list, as the compact JSON a link's `fm=` takes.
pub(crate) fn mask_list(name: &str, masks: &[(&str, String)]) -> String {
    let masks: Vec<String> = masks
        .iter()
        .map(|(kind, settings)| {
            object(&[("type", quoted(kind)), ("settings", settings.to_string())])
        })
        .collect();
    object(&[(name, array(&masks))])
}

const TLS_HELLO: &str = "tlshello";
const LENGTHS: (u32, u32) = (1, 16_384);
const DELAYS: (u32, u32) = (0, 1000);
const SPLITS: (u32, u32) = (0, 4096);
const MAX_SEQUENCE: usize = 16;

/// Happ's `length,interval,packets[,maxSplit]`.
pub fn fragment_of_link(text: &str) -> Option<String> {
    if text.len() > 128 {
        return None;
    }
    let parts: Vec<&str> = text.split(',').map(str::trim).collect();
    let (length, delay, packets, split) = match parts[..] {
        [length, delay, packets] => (length, delay, packets, ""),
        [length, delay, packets, split] => (length, delay, packets, split),
        _ => return None,
    };
    // An empty length or interval here is a value left out, not the mask's 0.
    let said = |text: &str| Value::from(if text.is_empty() { "?" } else { text });
    let mut settings = Object::new();
    settings.insert("packets".into(), packets.into());
    settings.insert("length".into(), said(length));
    settings.insert("delay".into(), said(delay));
    settings.insert("maxSplit".into(), split.into());
    fragment_of_mask(&settings)
}

/// The settings of a `finalmask` fragment, checked as the core checks them.
pub fn fragment_of_mask(settings: &Object) -> Option<String> {
    let packets = packets_of(settings.get("packets"))?;
    let lengths = sequence(settings.get("lengths"), LENGTHS)?;
    let delays = sequence(settings.get("delays"), DELAYS)?;
    let mut fields = Vec::new();
    if !packets.is_empty() {
        fields.push(("packets", quoted(&packets)));
    }
    if lengths.is_empty() {
        let length = within(settings.get("length"), LENGTHS)?;
        fields.push(("length", quoted(&length)));
    }
    if delays.is_empty() {
        let delay = within(settings.get("delay"), DELAYS)?;
        fields.push(("delay", quoted(&delay)));
    }
    let split = within(settings.get("maxSplit"), SPLITS)?;
    if split != "0" {
        fields.push(("maxSplit", quoted(&split)));
    }
    for (name, list) in [("lengths", lengths), ("delays", delays)] {
        if !list.is_empty() {
            let list: Vec<String> = list.iter().map(|one| quoted(one)).collect();
            fields.push((name, array(&list)));
        }
    }
    Some(object(&fields))
}

/// The `fragment` of a freedom outbound, the older spelling: the delay is `interval`.
pub fn fragment_of_freedom(settings: &Object) -> Option<String> {
    let mut mask = settings.clone();
    mask.retain(|key, _| matches!(key.as_str(), "packets" | "length" | "maxSplit"));
    if let Some(interval) = settings.get("interval") {
        mask.insert("delay".into(), interval.clone());
    }
    fragment_of_mask(&mask)
}

/// A fragment as a link's `fragment=` says it; none for one that only `fm=` can.
pub(crate) fn fragment_link_value(fragment: &str) -> Option<String> {
    let mask: Object = serde_json::from_str(fragment).ok()?;
    if mask.contains_key("lengths") || mask.contains_key("delays") {
        return None;
    }
    let of = |key: &str| mask.get(key).and_then(Value::as_str).unwrap_or("");
    let split = of("maxSplit");
    let split = if split.is_empty() {
        String::new()
    } else {
        format!(",{split}")
    };
    Some(format!(
        "{},{},{}{split}",
        of("length"),
        of("delay"),
        of("packets")
    ))
}

/// `tlshello`, empty for every write, or a write's number or range counted
/// from 1, as it was written.
fn packets_of(value: Option<&Value>) -> Option<String> {
    let text = text_of(value)?;
    if text.to_lowercase() == TLS_HELLO {
        return Some(TLS_HELLO.to_string());
    }
    if text.is_empty() {
        return Some(String::new());
    }
    let (from, to) = range(text)?;
    (from >= 1 && to >= from).then(|| written((from, to)))
}

fn within(value: Option<&Value>, (low, high): (u32, u32)) -> Option<String> {
    let (from, to) = range_of(value)?;
    (from >= low && to <= high).then(|| written((from, to)))
}

fn sequence(value: Option<&Value>, bounds: (u32, u32)) -> Option<Vec<String>> {
    match value {
        None | Some(Value::Null) => Some(Vec::new()),
        Some(Value::Array(items)) if items.len() <= MAX_SEQUENCE => {
            items.iter().map(|one| within(Some(one), bounds)).collect()
        }
        Some(_) => None,
    }
}

const MAX_ITEMS: usize = 16;
const MAX_BYTES: usize = 4096;
const MAX_DELAY: u32 = 1000;
const MAX_TOTAL_DELAY: u32 = 10_000;
const FAMILIES: [&str; 5] = ["", "ip", "all", "ipv4", "ipv6"];

/// A link's `noises=type,packet,delay[,applyTo]`, the noise of a freedom
/// outbound written as the core's mask. The mask knows no address family, so
/// `applyTo` is only checked.
pub fn noise_of_link(text: &str) -> Option<UdpNoise> {
    if text.len() > MAX_TEXT {
        return None;
    }
    let parts: Vec<&str> = text.split(',').map(str::trim).collect();
    let (kind, packet, delay) = match parts[..] {
        [kind, packet, delay] => (kind, packet, delay),
        [kind, packet, delay, family] if FAMILIES.contains(&family.to_lowercase().as_str()) => {
            (kind, packet, delay)
        }
        _ => return None,
    };
    let mut item = Object::new();
    match kind.to_lowercase().as_str() {
        "rand" => {
            let length = if packet.is_empty() { "?" } else { packet };
            item.insert("rand".into(), length.into());
        }
        kind @ ("str" | "hex") => {
            item.insert("type".into(), kind.into());
            item.insert("packet".into(), packet.into());
        }
        "base64" => {
            item.insert("type".into(), "base64".into());
            item.insert("packet".into(), standard_base64(packet).into());
        }
        _ => return None,
    }
    item.insert("delay".into(), delay.into());
    let mut settings = Object::new();
    settings.insert("noise".into(), Value::Array(vec![Value::Object(item)]));
    noise_of_mask(&settings)
}

/// The settings of a `finalmask` noise, checked as the core checks them.
pub fn noise_of_mask(settings: &Object) -> Option<UdpNoise> {
    // A script is Lua, which the core does not run.
    if text_of(settings.get("script")) != Some("") {
        return None;
    }
    let reset = range_of(settings.get("reset"))?;
    let listed = settings.get("noise")?.as_array()?;
    if !(1..=MAX_ITEMS).contains(&listed.len()) {
        return None;
    }
    let mut total = 0;
    let mut items = Vec::with_capacity(listed.len());
    for item in listed {
        let item = item.as_object()?;
        let delay = range_of(item.get("delay")).filter(|delay| delay.1 <= MAX_DELAY)?;
        total += delay.1;
        items.push(item_of(item, delay)?);
    }
    if total > MAX_TOTAL_DELAY {
        return None;
    }
    let mut fields = Vec::new();
    if reset.1 > 0 {
        fields.push(("reset", quoted(&written(reset))));
    }
    fields.push(("noise", array(&items)));
    Some(UdpNoise {
        settings: object(&fields),
        before_salamander: false,
    })
}

fn item_of(item: &Object, delay: (u32, u32)) -> Option<String> {
    let length = range_of(item.get("rand")).filter(|length| length.1 <= MAX_BYTES as u32)?;
    let bytes = match item.get("randRange") {
        None | Some(Value::Null) => None,
        value => Some(range_of(value).filter(|bytes| bytes.1 <= 255)?),
    };
    if length.1 > 0 && item.contains_key("packet") {
        return None;
    }
    let kind = text_of(item.get("type"))?.to_lowercase();
    let packet = item.get("packet").filter(|packet| !packet.is_null());
    if !reads(&kind, packet) {
        return None;
    }
    let mut fields = Vec::new();
    if length.1 > 0 {
        fields.push(("rand", quoted(&written(length))));
    }
    if let Some(bytes) = bytes {
        fields.push(("randRange", quoted(&written(bytes))));
    }
    if !kind.is_empty() && kind != "array" {
        fields.push(("type", quoted(&kind)));
    }
    if let Some(packet) = packet {
        fields.push(("packet", packet.to_string()));
    }
    if delay.1 > 0 {
        fields.push(("delay", quoted(&written(delay))));
    }
    Some(object(&fields))
}

/// Whether the core reads `packet` as a packet of `kind`. An `exp` packet is
/// not read here, and is dropped.
fn reads(kind: &str, packet: Option<&Value>) -> bool {
    let text = packet.and_then(Value::as_str);
    match kind {
        "" | "array" => match packet {
            None => true,
            Some(Value::Array(bytes)) => {
                bytes.len() <= MAX_BYTES
                    && bytes
                        .iter()
                        .all(|byte| byte.as_u64().is_some_and(|byte| byte <= 255))
            }
            Some(_) => text.is_some_and(is_base64),
        },
        "str" => text.is_some_and(|text| text.len() <= MAX_BYTES),
        "hex" => text.is_some_and(|text| {
            text.len().is_multiple_of(2)
                && text.len() <= 2 * MAX_BYTES
                && text.bytes().all(|byte| byte.is_ascii_hexdigit())
        }),
        "base64" => text.is_some_and(is_base64),
        _ => false,
    }
}

/// Standard base64 with its padding, as the core's mask takes it.
fn is_base64(text: &str) -> bool {
    text.len() <= MAX_TEXT
        && text.len().is_multiple_of(4)
        && STANDARD
            .decode(text)
            .is_ok_and(|bytes| bytes.len() <= MAX_BYTES && STANDARD.encode(bytes) == text)
}

/// Either alphabet, padded or not, as freedom's own noise takes it, written
/// the mask's way.
fn standard_base64(text: &str) -> String {
    let mut body = text.replace('-', "+").replace('_', "/");
    body.truncate(body.trim_end_matches('=').len());
    let padding = (4 - body.len() % 4) % 4;
    body + &"=".repeat(padding)
}
