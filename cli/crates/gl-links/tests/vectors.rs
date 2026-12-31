//! The port held to the app's vectors (`LinkVectorsTest`, sharedUI), which the
//! app's own test holds to its parsers: every case of the Go link tests, the
//! crypt1 blobs and their refusals, and the list cases with their fixtures.
//!
//! `vectors.sha256` beside this crate names every file the vectors are, with
//! its digest, and the app's test holds it to them too, so a stale vector
//! fails both sides.

use std::collections::BTreeSet;
use std::fs;
use std::path::{Path, PathBuf};

use base64::Engine;
use gl_links::{
    configs, crypt1, import, list, olcrtc, said_with, share, split_caption, split_list_address,
};
use serde_json::Value;
use sha2::{Digest, Sha256};

const LINKS: &str = "sharedUI/src/commonTest/resources/vectors/links.json";
const CONFIGS: &str = "sharedUI/src/commonTest/resources/vectors/configs.json";
const CRYPT1: &str = "sharedUI/src/commonTest/resources/vectors/crypt1.json";
const LISTS: &str = "sharedUI/src/commonTest/resources/vectors/lists.json";
const PANELS: &str = "sharedUI/src/commonTest/resources/vectors/panel-answers.json";
const SELLER: &str = "sharedUI/src/commonTest/resources/vectors/seller-controls.json";
const NAMES: &str = "sharedUI/src/commonTest/resources/vectors/server-names.json";

fn root() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..")
}

fn vector(name: &str) -> Value {
    let path = root().join(name);
    let text = fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap_or_else(|e| panic!("{name}: {e}"))
}

fn cases(v: &Value) -> &Vec<Value> {
    v["cases"].as_array().expect("cases")
}

fn text<'a>(v: &'a Value, key: &str) -> &'a str {
    v[key]
        .as_str()
        .unwrap_or_else(|| panic!("no text {key} in {v}"))
}

fn optional(v: &Value) -> Option<&str> {
    if v.is_null() {
        None
    } else {
        Some(
            v.as_str()
                .unwrap_or_else(|| panic!("neither text nor null: {v}")),
        )
    }
}

fn flag(v: &Value, key: &str) -> bool {
    v[key]
        .as_bool()
        .unwrap_or_else(|| panic!("no flag {key} in {v}"))
}

/// A refusal's words are a field of its own in the vector: the port's error
/// text has to be the same, so a changed refusal fails here.
fn refusal_text(v: &Value) -> Option<&str> {
    v["expect"]["refusal"].as_str()
}

#[test]
fn every_link_case_is_parsed_or_refused_as_the_vector_says() {
    let v = vector(LINKS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let name = text(case, "name");
        let group = text(case, "group");
        if !matches!(group, "vless" | "hy2" | "olcrtc" | "import" | "envelope") {
            continue;
        }
        let line = text(case, "line");
        let want = &case["expect"];
        if let Some(why) = refusal_text(case) {
            let got = match group {
                "vless" => share::parse_vless(line).err().map(|e| e.text()),
                "hy2" => share::parse_hy2(line).err().map(|e| e.text()),
                "olcrtc" => olcrtc::parse_olcrtc(line).err().map(|e| e.text()),
                other => panic!("{name}: no refusal parser for {other}"),
            };
            match got {
                None => failures.push(format!("{name}: the port accepted a refused line")),
                Some(got) => {
                    // The vector holds the stable part of the refusal: the
                    // prefix before any transport name the parser appends.
                    if !got.starts_with(why) {
                        failures.push(format!(
                            "{name}: the port says {got}, the vector says {why}"
                        ));
                    }
                }
            }
            continue;
        }
        let got = match group {
            "vless" => serde_json::to_value(
                share::parse_vless(line).unwrap_or_else(|e| panic!("{name}: {e}")),
            )
            .unwrap(),
            "hy2" => serde_json::to_value(
                share::parse_hy2(line).unwrap_or_else(|e| panic!("{name}: {e}")),
            )
            .unwrap(),
            "olcrtc" => serde_json::to_value(
                olcrtc::parse_olcrtc(line).unwrap_or_else(|e| panic!("{name}: {e}")),
            )
            .unwrap(),
            "import" | "envelope" => {
                serde_json::json!({ "payload": import::import_payload(line) })
            }
            _ => continue,
        };
        // A hop or a relay the vector does not say is one the port must not read.
        let extras: &[&str] = match group {
            "hy2" => &["hop", "relay", "noise"],
            "vless" => &[
                "disguise",
                "spiderX",
                "mldsa65Verify",
                "pin",
                "verifyName",
                "alpn",
                "fragment",
            ],
            _ => &[],
        };
        for key in extras {
            if got.get(key) != want.get(key) {
                failures.push(format!(
                    "{name}: {key} is {:?} in the port and {:?} in the vector",
                    got.get(key),
                    want.get(key)
                ));
            }
        }
        let extra = |of: &Value| of.pointer("/transport/extra").cloned();
        if group == "vless" && extra(&got) != extra(want) {
            failures.push(format!("{name}: extra is {:?}", extra(&got)));
        }
        for (key, expected) in want.as_object().expect("an object of expected fields") {
            if got.get(key) != Some(expected) {
                failures.push(format!(
                    "{name}: {key} is {} in the port and {expected} in the vector",
                    got.get(key)
                        .map(|v| v.to_string())
                        .unwrap_or_else(|| "missing".to_string())
                ));
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// A WireGuard link that is a `.conf` file in base64, and a server a list
/// writes twice. A vector with no links is one the list leaves as it is.
#[test]
fn every_wireguard_file_and_list_case_is_read_as_the_vector_says() {
    let v = vector(LINKS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let body = match text(case, "group") {
            "wg-file" => {
                let repeated = case["repeat"].as_str().unwrap_or("");
                let times = case["times"].as_u64().unwrap_or(0) as usize;
                format!("{}{}", text(case, "line"), repeated.repeat(times))
            }
            "wg-list" => text(case, "body").to_string(),
            _ => continue,
        };
        let want: Vec<&str> = match case["expect"]["links"].as_array() {
            Some(links) => links.iter().map(|l| l.as_str().expect("a link")).collect(),
            None => vec![&body],
        };
        let got = list::decode_body(body.as_bytes());
        if got != want {
            let name = text(case, "name");
            failures.push(format!("{name}:\n got {got:.200?}\nwant {want:.200?}"));
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn normalizers_and_countries_are_the_vectors() {
    let v = vector(LINKS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        match text(case, "group") {
            "normalizers" => {
                let expect = &case["expect"];
                for pair in expect["cases"].as_array().expect("cases") {
                    let input = pair[0].as_str().expect("a text pair");
                    let want = optional(&pair[1]);
                    let got = if text(expect, "function") == "normalizeProvider" {
                        olcrtc::normalize_provider(input)
                    } else {
                        olcrtc::normalize_transport(input)
                    };
                    if got != want {
                        failures.push(format!(
                            "{}: {input}: got {got:?}, want {want:?}",
                            text(case, "name")
                        ));
                    }
                }
            }
            "country" => {
                for pair in case["expect"]["cases"].as_array().expect("cases") {
                    let label = pair[0].as_str().expect("a text pair");
                    let want = pair[1].as_str().expect("a text pair");
                    let got = import::country_of(label);
                    if got != want {
                        failures.push(format!("{label}: country {got}, want {want}"));
                    }
                }
            }
            _ => {}
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn every_crypt1_case_is_decrypted_or_refused_as_the_vector_says() {
    let v = vector(CRYPT1);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let name = text(case, "name");
        let master = crypt1::parse_key(text(case, "master"))
            .unwrap_or_else(|| panic!("{name}: the master key is not a key"));
        let got = if text(case, "group") == "link" {
            let link = format!("{}{}", crypt1::LINK_PREFIX, text(case, "blob"));
            let link = link.as_str();
            if !crypt1::is_link(link) {
                failures.push(format!("{name}: not named a crypt link"));
                continue;
            }
            crypt1::decrypt_link(&master, link)
        } else {
            crypt1::decrypt(&master, text(case, "blob"))
        };
        if flag(case, "accept") {
            let want = text(case, "plain").as_bytes();
            match got {
                Some(plain) if plain == want => {}
                Some(plain) => failures.push(format!(
                    "{name}: decrypted {:?}, want {:?}",
                    String::from_utf8_lossy(&plain),
                    text(case, "plain")
                )),
                None => failures.push(format!("{name}: did not decrypt")),
            }
        } else if got.is_some() {
            failures.push(format!("{name}: a refused blob decrypted"));
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

fn fixture(name: &str) -> String {
    let path = root().join("cli/testdata/links").join(name);
    fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()))
}

#[test]
fn every_body_case_is_decoded_as_the_vector_says() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        if text(case, "group") != "decode" {
            continue;
        }
        let name = text(case, "name");
        let expect = &case["expect"];
        let body = expect["body"].as_str().unwrap_or("").as_bytes();
        let got = if let Some(plain) = expect["decryptorPayload"].as_str() {
            list::decode_body_with(
                body,
                Some(&|blob: &str| {
                    if blob == plain {
                        expect["plain"]
                            .as_str()
                            .map(|value| value.as_bytes().to_vec())
                    } else {
                        None
                    }
                }),
            )
        } else {
            list::decode_body(body)
        };
        let want: Vec<String> = expect["lines"]
            .as_array()
            .expect("lines")
            .iter()
            .map(|v| v.as_str().unwrap_or("").to_string())
            .collect();
        if got != want {
            failures.push(format!("{name}: decoded {got:?}, want {want:?}"));
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn every_header_case_is_parsed_as_the_vector_says() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        if text(case, "group") != "headers" {
            continue;
        }
        let name = text(case, "name");
        let hdrs: Vec<(&str, &str)> = case["headers"]
            .as_object()
            .expect("headers")
            .iter()
            .map(|(k, v)| (k.as_str(), v.as_str().unwrap_or("")))
            .collect();
        let got = list::parse_headers(&hdrs);
        let want = &case["expect"];
        if let Some(title) = want["title"].as_str() {
            if got.title != title {
                failures.push(format!("{name}: title {:?}, want {title}", got.title));
            }
        }
        if let Some(refusal) = want["refusal"].as_str() {
            if got.refusal != refusal {
                failures.push(format!("{name}: refusal {:?}, want {refusal}", got.refusal));
            }
        }
        if let Some(n) = want["updateIntervalHours"].as_i64() {
            if got.update_interval_hours as i64 != n {
                failures.push(format!(
                    "{name}: interval {}, want {n}",
                    got.update_interval_hours
                ));
            }
        }
        if let Some(ui) = want["userInfo"].as_object() {
            let info = got
                .user_info
                .as_ref()
                .unwrap_or_else(|| panic!("{name}: no user info"));
            for (key, expected) in ui {
                let value = match key.as_str() {
                    "upload" => info.upload,
                    "download" => info.download,
                    "total" => info.total,
                    "expire" => info.expire,
                    _ => continue,
                };
                if value != expected.as_i64().unwrap() {
                    failures.push(format!("{name}: {key} {value}, want {expected}"));
                }
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn device_fields_and_refusal_words_are_the_vectors() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        match text(case, "group") {
            "ascii" => {
                let expect = &case["expect"];
                let got = list::device_headers("", "", "", expect["input"].as_str().unwrap_or(""))
                    .into_iter()
                    .next()
                    .map(|(_, v)| v)
                    .unwrap_or_default();
                if got != expect["want"].as_str().unwrap_or("") {
                    failures.push(format!("{}: ascii header {got:?}", text(case, "name")));
                }
            }
            "refusal-text" => {
                if case["skipPort"].as_bool() == Some(true) {
                    continue;
                }
                let expect = &case["expect"];
                let got = list::refusal_text(text(expect, "kind"), text(expect, "announce"));
                if let Some(want) = expect["want"].as_str() {
                    if got != want {
                        failures.push(format!(
                            "{}: words {got:?}, want {want}",
                            text(case, "name")
                        ));
                    }
                }
                if let Some(part) = expect["wantContains"].as_str() {
                    if !got.contains(part) {
                        failures.push(format!("{}: words {got:?} lack {part}", text(case, "name")));
                    }
                }
                if let Some(n) = expect["runeCount"].as_i64() {
                    if got.chars().count() as i64 != n {
                        failures.push(format!(
                            "{}: {} characters, want {n}",
                            text(case, "name"),
                            got.chars().count()
                        ));
                    }
                }
            }
            _ => {}
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn every_fixture_is_parsed_as_the_vector_says() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    for fixture_vector in v["fixtures"].as_array().expect("fixtures") {
        let name = text(fixture_vector, "name");
        let url = text(fixture_vector, "url");
        let body = fixture(name);
        let lines = list::decode_body(body.as_bytes());
        let got = list::entries(url, &lines);
        let want = fixture_vector["entries"].as_array().expect("entries");
        if got.len() != want.len() {
            failures.push(format!(
                "{name}: {} entries, want {}",
                got.len(),
                want.len()
            ));
            continue;
        }
        for (entry, expected) in got.iter().zip(want) {
            for (key, value) in expected.as_object().expect("an entry") {
                let actual = match key.as_str() {
                    "raw" => serde_json::Value::String(entry.raw.clone()),
                    "label" => serde_json::Value::String(entry.label.clone()),
                    "country" => serde_json::Value::String(entry.country.clone()),
                    "kind" => serde_json::Value::String(entry.kind.name().to_string()),
                    "id" => serde_json::Value::String(entry.id.clone()),
                    "connectable" => serde_json::Value::Bool(entry.connectable()),
                    _ => continue,
                };
                if actual != *value {
                    failures.push(format!("{name}: {} is {actual}, want {value}", entry.label));
                }
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn every_entry_and_selection_case_is_as_the_vector_says() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let name = text(case, "name");
        let expect = &case["expect"];
        let fixture_name = expect["fixture"]
            .as_str()
            .or_else(|| expect["entries"].as_str());
        let entries = if let Some(f) = fixture_name {
            let fv = v["fixtures"]
                .as_array()
                .expect("fixtures")
                .iter()
                .find(|f2| text(f2, "name") == f)
                .unwrap_or_else(|| panic!("{name}: no fixture {f}"));
            let url = text(fv, "url");
            let body = fixture(f);
            list::entries(url, &list::decode_body(body.as_bytes()))
        } else if let Some(lines) = expect["lines"].as_array() {
            let lines: Vec<String> = lines
                .iter()
                .map(|l| l.as_str().unwrap_or("").to_string())
                .collect();
            list::entries("u", &lines)
        } else {
            continue;
        };
        match text(case, "group") {
            "entries" => {
                if let Some(n) = expect["count"].as_i64() {
                    if entries.len() as i64 != n {
                        failures.push(format!("{name}: {} entries, want {n}", entries.len()));
                    }
                }
                if let Some(n) = expect["groups"].as_i64() {
                    let groups = list::group_by_country(&entries);
                    if groups.len() as i64 != n {
                        failures.push(format!("{name}: {} groups, want {n}", groups.len()));
                    }
                    if let Some(country) = expect["firstCountry"].as_str() {
                        if groups.first().map(|g| g.country.as_str()) != Some(country) {
                            failures.push(format!(
                                "{name}: first group {:?}",
                                groups.first().map(|g| &g.country)
                            ));
                        }
                    }
                }
                if let Some(ids) = expect["uniqueIDs"].as_bool() {
                    if ids {
                        let uniq: BTreeSet<&str> = entries.iter().map(|e| e.id.as_str()).collect();
                        if uniq.len() != entries.len() {
                            failures.push(format!("{name}: repeated ids"));
                        }
                    }
                }
                if let Some(kinds) = expect["kinds"].as_array() {
                    let got: Vec<&str> = entries.iter().map(|e| e.kind.name()).collect();
                    let want: Vec<&str> = kinds.iter().map(|k| k.as_str().unwrap_or("")).collect();
                    if got != want {
                        failures.push(format!("{name}: kinds {got:?}, want {want:?}"));
                    }
                }
                if let Some(flags) = expect["allConnectable"].as_bool() {
                    if flags && entries.iter().any(|e| !e.connectable()) {
                        failures.push(format!("{name}: a line is not connectable"));
                    }
                }
                for (key, value) in [("hy2", list::Kind::Hysteria2), ("vless", list::Kind::Vless)] {
                    if let Some(n) = expect[key].as_i64() {
                        let got = entries.iter().filter(|e| e.kind == value).count();
                        if got as i64 != n {
                            failures.push(format!("{name}: {key} {got}, want {n}"));
                        }
                    }
                }
                if let Some(connectable) = expect["connectable"].as_bool() {
                    if !connectable && entries.first().map(|e| e.connectable()) != Some(false) {
                        failures.push(format!("{name}: an unsupported line connected"));
                    }
                }
            }
            "select" => {
                if expect["selector"].as_str().is_none() {
                    continue;
                }
                let selector = text(expect, "selector");
                let got = list::select(&entries, selector);
                if let Some(err_part) = expect["errorContains"].as_str() {
                    match got {
                        Err(e) if !e.contains(err_part) => {
                            failures.push(format!("{name}: error {e} lacks {err_part}"))
                        }
                        Err(_) => {}
                        Ok(_) => failures.push(format!("{name}: an unknown selector matched")),
                    }
                    continue;
                }
                if expect["error"].as_bool() == Some(true) {
                    if got.is_ok() {
                        failures.push(format!("{name}: a bad selector matched"));
                    }
                    continue;
                }
                let got = got.unwrap_or_else(|e| panic!("{name}: {e}"));
                if let Some(n) = expect["wantLabels"].as_i64() {
                    if got.len() as i64 != n {
                        failures.push(format!("{name}: {} entries, want {n}", got.len()));
                    }
                }
                if let Some(n) = expect["count"].as_i64() {
                    if got.len() as i64 != n {
                        failures.push(format!("{name}: {} entries, want {n}", got.len()));
                    }
                }
                if let Some(provider) = expect["wantProvider"].as_str() {
                    let line = &got[0].raw;
                    if !line.contains(provider) {
                        failures.push(format!("{name}: {}", line));
                    }
                }
                if let Some(i) = expect["wantIndex"].as_i64() {
                    if got[0].id != entries[i as usize].id {
                        failures.push(format!("{name}: the index chose the wrong entry"));
                    }
                }
                if expect["distinctIDs"].as_bool() == Some(true) && entries[0].id == entries[1].id {
                    failures.push(format!("{name}: two labels share an id"));
                }
            }
            _ => {}
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

#[test]
fn fetch_device_fields_are_the_vectors() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        if text(case, "group") != "fetch" {
            continue;
        }
        let name = text(case, "name");
        let expect = &case["expect"];
        let d = &case["device"];
        let headers = list::device_headers(
            d["ID"].as_str().unwrap_or(""),
            d["OS"].as_str().unwrap_or(""),
            d["OSVersion"].as_str().unwrap_or(""),
            d["Model"].as_str().unwrap_or(""),
        );
        let get = |key: &str| {
            headers
                .iter()
                .find(|(k, _)| k.eq_ignore_ascii_case(key))
                .map(|(_, v)| v.as_str())
        };
        for key in ["x-hwid", "x-device-os", "x-ver-os", "x-device-model"] {
            if let Some(want) = expect[key].as_str() {
                if get(key) != Some(want) {
                    failures.push(format!("{name}: {key} {:?}, want {want}", get(key)));
                }
            }
        }
        if expect["no-hwid"].as_bool() == Some(true) && get("x-hwid").is_some() {
            failures.push(format!("{name}: no id still sent x-hwid"));
        }
        if let Some(names) = expect["no-device-headers"].as_array() {
            for n in names {
                if get(n.as_str().unwrap_or("")).is_some() {
                    failures.push(format!(
                        "{name}: an empty device sent {}",
                        n.as_str().unwrap_or("")
                    ));
                }
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// A server line as `scheme://[user@]host:port...`: its scheme, host and port.
fn server_parts(raw: &str) -> (String, String, u16) {
    let (scheme, rest) = raw
        .split_once("://")
        .unwrap_or_else(|| panic!("no scheme: {raw}"));
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let hostport = authority.rsplit('@').next().unwrap_or("");
    let (host, port) = hostport.rsplit_once(':').unwrap_or((hostport, "0"));
    (
        scheme.to_string(),
        host.to_string(),
        port.parse().unwrap_or(0),
    )
}

/// What a provider panel's answer comes to, by the captures in `panel-answers.json`:
/// a refusal (whatever the status), servers, or a rejection.
#[test]
fn panel_answers_are_the_vectors() {
    let v = vector(PANELS);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let name = text(case, "name");
        let status = case["status"].as_u64().expect("status") as u16;
        let headers: Vec<(&str, &str)> = case["headers"]
            .as_object()
            .expect("headers")
            .iter()
            .map(|(k, v)| (k.as_str(), v.as_str().unwrap_or("")))
            .collect();
        let body = text(case, "body").as_bytes();
        // A case made from a capture keeps the capture's headers. Its length has
        // to be the length of the body it carries now: a client that believes
        // the header reads another answer than the one written here.
        if let Some((_, length)) = headers
            .iter()
            .find(|(k, _)| k.eq_ignore_ascii_case("content-length"))
        {
            if length.parse::<usize>().ok() != Some(body.len()) {
                failures.push(format!(
                    "{name}: Content-Length says {length}, the body is {} bytes",
                    body.len()
                ));
                continue;
            }
        }
        let expect = &case["expect"];
        let got = list::answer_refusal(status, &headers, body);
        if let Some(want) = expect["refusal"].as_object() {
            match got {
                None => failures.push(format!("{name}: no refusal, want {want:?}")),
                Some(r) => {
                    let kind = want["kind"].as_str().unwrap_or("");
                    let reason = want["reason"].as_str().unwrap_or("");
                    if r.kind != kind || r.reason != reason {
                        failures.push(format!(
                            "{name}: refusal {:?} {:?}, want {kind} {reason:?}",
                            r.kind, r.reason
                        ));
                    }
                }
            }
            continue;
        }
        if let Some(r) = got {
            failures.push(format!("{name}: refused as {:?}, want none", r.kind));
            continue;
        }
        if let Some(code) = expect["rejected"].as_u64() {
            if u64::from(status) != code || (200..=299).contains(&status) {
                failures.push(format!("{name}: status {status}, want rejected {code}"));
            }
            continue;
        }
        let want = expect["servers"].as_array().expect("servers");
        let lines = list::decode_body(body);
        let entries = list::entries("https://panel.example/sub", &lines);
        // the program takes no server on this machine from a list
        let served: Vec<_> = entries
            .iter()
            .filter(|e| e.connectable() && !gl_links::is_this_device(&server_parts(&e.raw).1))
            .collect();
        if served.len() != want.len() {
            failures.push(format!(
                "{name}: {} servers, want {}",
                served.len(),
                want.len()
            ));
            continue;
        }
        for (entry, w) in served.iter().zip(want) {
            let (scheme, host, port) = server_parts(&entry.raw);
            if scheme != text(w, "scheme")
                || host != text(w, "host")
                || u64::from(port) != w["port"].as_u64().unwrap_or(0)
                || entry.label != text(w, "label")
            {
                failures.push(format!(
                    "{name}: server {scheme} {host} {port} {:?}, want {w}",
                    entry.label
                ));
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// What an answer says of its list: its headers, and the lines of its body.
fn said(answer: &Value) -> Vec<(String, String)> {
    let body = answer["body"].as_str().unwrap_or("");
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(body.trim())
        .ok()
        .and_then(|bytes| String::from_utf8(bytes).ok());
    let mut body = decoded.unwrap_or_else(|| body.to_string());
    if let Some(repeat) = answer.get("repeat") {
        let times = repeat["times"].as_u64().expect("times") as usize;
        body = format!("{}\n", text(repeat, "line")).repeat(times) + &body;
    }
    let headers: Vec<(&str, &str)> = answer["headers"]
        .as_object()
        .map(|all| {
            all.iter()
                .map(|(k, v)| (k.as_str(), v.as_str().unwrap_or("")))
                .collect()
        })
        .unwrap_or_default();
    said_with(&headers, &body)
}

/// A server's name and its caption, as the app parts them.
#[test]
fn every_name_is_parted_from_its_caption_as_the_vector_says() {
    let v = vector(NAMES);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let got = split_caption(text(case, "label"));
        let want = (
            text(case, "name").to_string(),
            case["caption"].as_str().unwrap_or("").to_string(),
        );
        if got != want {
            failures.push(format!("{}: {got:?}, want {want:?}", text(case, "about")));
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// The lines a list writes of itself, and the address with a spare one behind
/// `#`: what of them this client reads.
#[test]
fn a_list_says_of_itself_what_the_vector_says() {
    let v = vector(LISTS);
    let mut failures = Vec::new();
    let mut seen = 0;
    for case in cases(&v) {
        let name = text(case, "name");
        let expect = &case["expect"];
        match text(case, "group") {
            "lines" => {
                let said = said(case);
                let said: Vec<(&str, &str)> =
                    said.iter().map(|(n, v)| (n.as_str(), v.as_str())).collect();
                let headers = list::parse_headers(&said);
                let seller = list::seller_controls(&said, flag(case, "https"));
                let info = seller.info.unwrap_or_default().text;
                let expire = headers.user_info.map_or(0, |u| u.expire);
                let servers = list::entries("u", &list::decode_body(text(case, "body").as_bytes()));
                let refusal = headers.refusal;
                for (field, got, want) in [
                    ("title", headers.title, expect["title"].as_str()),
                    ("info", info, expect["infoText"].as_str()),
                    ("refusal", refusal, Some("")),
                ] {
                    if want.is_some_and(|want| want != got) {
                        failures.push(format!("{name}: {field} is {got:?}, want {want:?}"));
                    }
                }
                for (field, got, want) in [
                    (
                        "hours",
                        headers.update_interval_hours as i64,
                        &expect["updateIntervalHours"],
                    ),
                    ("expire", expire, &expect["expire"]),
                    ("servers", servers.len() as i64, &expect["servers"]),
                ] {
                    if want.as_i64().is_some_and(|want| want != got) {
                        failures.push(format!("{name}: {field} is {got}, want {want}"));
                    }
                }
            }
            "address" => {
                let got = split_list_address(&import::import_payload(text(case, "line")));
                let want = (
                    text(expect, "address").to_string(),
                    text(expect, "spare").to_string(),
                );
                if got != want {
                    failures.push(format!("{name}: {got:?}, want {want:?}"));
                }
            }
            _ => continue,
        }
        seen += 1;
    }
    assert!(seen > 20, "{seen} cases");
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// What a seller's headers leave with the list: one answer, or one after an
/// earlier one, read as `seller-controls.json` says. The vector names what is
/// kept, so a header that was absent has to leave the earlier answer's state.
#[test]
fn seller_controls_are_the_vectors() {
    let v = vector(SELLER);
    let mut failures = Vec::new();
    for case in cases(&v) {
        let name = text(case, "name");
        let mut kept = list::SellerControls::default();
        for answer in [case.get("before"), Some(case)].into_iter().flatten() {
            let said = said(answer);
            let said: Vec<(&str, &str)> =
                said.iter().map(|(n, v)| (n.as_str(), v.as_str())).collect();
            kept = list::seller_controls(&said, flag(answer, "https")).over(&kept);
        }
        let want = &case["expect"];
        let s = |v: &Value, key: &str| v[key].as_str().unwrap_or("").to_string();
        let got_info = kept.info.clone().unwrap_or_default();
        let got_expire = kept.expire.clone().unwrap_or_default();
        let checks = [
            ("info.text", got_info.text, s(&want["info"], "text")),
            ("info.color", got_info.color, s(&want["info"], "color")),
            (
                "info.button_text",
                got_info.button_text,
                s(&want["info"], "button_text"),
            ),
            (
                "info.button_link",
                got_info.button_link,
                s(&want["info"], "button_link"),
            ),
            (
                "expire.on",
                got_expire.on.to_string(),
                want["expire"]["on"].as_bool().unwrap_or(false).to_string(),
            ),
            (
                "expire.button_link",
                got_expire.button_link,
                s(&want["expire"], "button_link"),
            ),
            (
                "expire_notifications",
                kept.expire_notifications.unwrap_or(false).to_string(),
                want["expire_notifications"]
                    .as_bool()
                    .unwrap_or(false)
                    .to_string(),
            ),
            (
                "hide_settings",
                kept.hide_settings.unwrap_or(false).to_string(),
                want["hide_settings"].as_bool().unwrap_or(false).to_string(),
            ),
        ];
        for (field, got, wanted) in checks {
            if got != wanted {
                failures.push(format!("{name}: {field} is {got:?}, want {wanted:?}"));
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// A plain-http answer says nothing at all, not even as an empty set of controls.
#[test]
fn a_plain_http_answer_says_nothing() {
    let all = [
        ("sub-info-text", "Hi"),
        ("sub-expire", "true"),
        ("notification-subs-expire", "true"),
        ("hide-settings", "true"),
    ];
    assert!(list::seller_controls(&all, false).is_empty());
    assert!(!list::seller_controls(&all, true).is_empty());
}

/// Whole configs of another client: the same servers, names and links as the
/// app makes of them, and a body that is not such a list is left alone.
#[test]
fn every_config_is_read_as_the_links_the_vector_says() {
    let v = vector(CONFIGS);
    // Links of a kind no case of the vector has yet are not held to it: the
    // app's twin of this reader writes the vector, and may be behind.
    let unwritten: Vec<&str> = ["tuic://", "anytls://", "wireguard://", "masque://"]
        .into_iter()
        .filter(|scheme| {
            !cases(&v).iter().any(|case| {
                case["links"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .any(|link| link.as_str().is_some_and(|l| l.starts_with(scheme)))
            })
        })
        .collect();
    let mut failures = Vec::new();
    for case in cases(&v) {
        let name = text(case, "name");
        let body = match case["text"].as_str() {
            Some(body) => body.to_string(),
            None => case["config"].to_string(),
        };
        let want: Option<Vec<&str>> = case["links"]
            .as_array()
            .map(|links| links.iter().map(|link| link.as_str().unwrap()).collect());
        let got = configs::links_of(&body).map(|mut links| {
            links.retain(|link| !unwritten.iter().any(|s| link.starts_with(s)));
            links
        });
        let got: Option<Vec<&str>> = got
            .as_ref()
            .map(|links| links.iter().map(String::as_str).collect());
        if got != want {
            failures.push(format!("{name}:\n got {got:#?}\nwant {want:#?}"));
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

/// A list's body of configs becomes entries like any other list's.
#[test]
fn a_body_of_configs_is_a_list_of_entries() {
    let v = vector(CONFIGS);
    let case = cases(&v)
        .iter()
        .find(|case| text(case, "name") == "xray-array-reality-and-ws")
        .expect("the case");
    let lines = list::decode_body(case["config"].to_string().as_bytes());
    let entries = list::entries("https://list.example/json/a", &lines);
    let labels: Vec<&str> = entries.iter().map(|e| e.label.as_str()).collect();
    assert_eq!(labels, ["🇩🇪 Berlin #1", "NL"]);
    assert!(entries[0].connectable());
}

/// The digests are in sha256sum's order, not the order of the files above.
fn listing() -> String {
    let mut files: BTreeSet<String> = BTreeSet::new();
    files.insert(LINKS.to_string());
    files.insert(CONFIGS.to_string());
    files.insert(CRYPT1.to_string());
    files.insert(LISTS.to_string());
    files.insert(PANELS.to_string());
    files.insert(SELLER.to_string());
    files.insert(NAMES.to_string());
    files
        .iter()
        .map(|f| {
            let bytes = fs::read(root().join(f)).unwrap_or_else(|e| panic!("{f}: {e}"));
            let digest = Sha256::digest(bytes);
            let hex: String = digest.iter().map(|b| format!("{b:02x}")).collect();
            format!("{hex}  {f}\n")
        })
        .collect()
}

#[test]
fn the_digests_name_every_vector_file_as_it_is() {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("vectors.sha256");
    let held = fs::read_to_string(&path)
        .unwrap_or_else(|e| panic!("{}: {e}", path.display()))
        .replace("\r\n", "\n");
    let wanted = listing();
    assert!(
        held == wanted,
        "cli/crates/gl-links/vectors.sha256 is not the vectors as they are; it should read:\n{wanted}"
    );
}

#[test]
fn a_blocked_device_has_words_of_its_own() {
    assert_eq!(
        list::refusal_text("blocked", ""),
        "Your provider has blocked this device. Ask your provider."
    );
    assert_eq!(list::refusal_text("blocked", "Lab: no"), "Lab: no");
}

#[test]
fn the_blocked_flag_is_read_first() {
    let all = [
        ("x-hwid-not-supported", "true"),
        ("X-Hwid-Max-Devices-Reached", "true"),
        ("X-HWID-BLOCKED", " True "),
    ];
    assert_eq!(list::parse_headers(&all).refusal, "blocked");
    assert_eq!(list::parse_headers(&all[..2]).refusal, "limit");
}
