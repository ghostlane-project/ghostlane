//! Lines of TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE: added, listed by
//! their kinds, brought up and written for the core.

use super::*;
use crate::daemon::program::spec_from_link;

const ID: &str = "00010203-0405-0607-0809-0a0b0c0d0e0f";
/// 32 bytes of 1 and of 2.
const PRIVATE: &str = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";
const PUBLIC: &str = "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=";

fn links() -> Vec<(String, &'static str)> {
    let wireguard = format!(
        "wireguard://{}@203.0.113.9:51820?publickey={}",
        PRIVATE.trim_end_matches('='),
        PUBLIC.trim_end_matches('=')
    );
    vec![
        (format!("tuic://{ID}:pw@203.0.113.9:443#DE tuic"), "tuic"),
        (
            "anytls://pw@203.0.113.9:443#DE anytls".to_string(),
            "anytls",
        ),
        (format!("{wireguard}#DE wg"), "wireguard"),
        (format!("{wireguard}&jc=3#DE awg"), "amneziawg"),
        (
            "masque://u:p@203.0.113.9:443#DE masque".to_string(),
            "masque",
        ),
    ]
}

#[test]
pub fn a_line_of_each_new_kind_is_added_listed_and_brought_up() {
    let mut rig = Rig::partner();
    rig.d.run();
    for (link, _) in links() {
        let response = rig.add(&link);
        assert!(response.ok, "{link}: {response:?}");
    }
    let entries = rig.entries();
    let kinds: Vec<&str> = entries.iter().map(|e| e.kind.as_str()).collect();
    assert_eq!(
        kinds,
        ["tuic", "anytls", "wireguard", "amneziawg", "masque"]
    );
    for (link, kind) in links() {
        let label = link.rsplit_once('#').expect("a name").1;
        assert!(rig.connect(label, "proxy").ok, "{label}");
        let line = rig.wait_state("up").line.expect("a line");
        assert_eq!((line.kind.as_str(), line.label.as_str()), (kind, label));
    }
    let logs = rig.logs().join("\n");
    assert!(!logs.contains(PRIVATE.trim_end_matches('=')), "{logs}");
}

#[test]
pub fn each_new_kind_is_a_line_the_core_takes() {
    for (link, _) in links() {
        let spec = spec_from_link(&link).expect(&link);
        assert_eq!(coreconfig::refusal(&spec), None, "{link}");
    }
    // one that is not read says why
    let why = spec_from_link("tuic://token@203.0.113.9:443").expect_err("a refusal");
    assert!(why.contains("version 4"), "{why}");
}

#[test]
pub fn a_wireguard_conf_is_added_as_its_servers_and_is_there_after_a_restart() {
    let conf = format!(
        "[Interface]\nPrivateKey = {PRIVATE}\nAddress = 10.0.0.2/32\nJc = 4\n\n\
         # Name = Home\n[Peer]\nPublicKey = {PUBLIC}\nEndpoint = 203.0.113.9:51820\n\
         AllowedIPs = 0.0.0.0/0\n"
    );
    let mut rig = Rig::partner();
    rig.d.run();
    let response = rig.add(&conf);
    assert!(response.ok, "{response:?}");
    assert_eq!(response.message, "added Home");
    rig.restart();
    rig.d.run();
    let entries = rig.entries();
    assert_eq!(entries.len(), 1);
    assert_eq!(
        (entries[0].kind.as_str(), entries[0].label.as_str()),
        ("amneziawg", "Home")
    );
    assert!(entries[0].problem.is_empty());
    let response = rig.add(&format!("[Interface]\nPrivateKey = {PRIVATE}\n"));
    assert!(!response.ok && response.error == "bad_line", "{response:?}");
    assert!(!response.message.contains(PRIVATE), "{response:?}");
}

#[test]
pub fn a_vpn_link_is_added_and_a_compressed_key_says_why_not() {
    let conf = format!(
        "[Interface]\nPrivateKey = {PRIVATE}\n[Peer]\nPublicKey = {PUBLIC}\n\
         Endpoint = 203.0.113.9:51820\n"
    );
    let encoded =
        base64::engine::Engine::encode(&base64::engine::general_purpose::URL_SAFE_NO_PAD, conf);
    let mut rig = Rig::partner();
    rig.d.run();
    let response = rig.add(&format!("vpn://{encoded}#Office"));
    assert!(response.ok, "{response:?}");
    assert_eq!(rig.entries()[0].kind, "wireguard");
    assert_eq!(rig.entries()[0].label, "Office");
    let response = rig.add("vpn://AAAAAHja");
    assert!(
        !response.ok && response.message.contains("AmneziaVPN"),
        "{response:?}"
    );
}
