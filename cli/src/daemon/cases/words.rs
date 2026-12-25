//! What the daemon tells a person who is new to it. These are not cases of the
//! Go program: each one is a sentence that led nowhere.

use super::*;

fn list_of(names: &[&str]) -> Vec<u8> {
    names
        .iter()
        .map(|name| format!("hy2://pw@203.0.113.9:443#{name}\n"))
        .collect::<String>()
        .into_bytes()
}

/// Many lists name a country by its flag and a word, with no code.
#[test]
pub fn a_country_is_connected_by_the_flag_in_the_name() {
    let mut rig = Rig::new(list_of(&["🇩🇪 Germany", "🇳🇱 Amsterdam", "🇷🇺 → 🇩🇪 Fast"]));
    rig.d.run();
    let added = rig.add(LIST_URL);
    assert!(
        added
            .message
            .ends_with("3 entries (3 usable now); countries: DE NL"),
        "{added:?}"
    );
    let countries: Vec<String> = rig.entries().into_iter().map(|e| e.country).collect();
    assert_eq!(countries, ["DE", "NL", ""]);
    assert!(rig.connect("DE", "proxy").ok);
    let status = rig.wait_state("up");
    assert_eq!(status.line.expect("a line").label, "🇩🇪 Germany");
}

#[test]
pub fn no_country_is_no_empty_list_of_countries() {
    let mut rig = Rig::new(list_of(&["one", "two"]));
    let added = rig.add(LIST_URL);
    assert!(
        added.message.ends_with("2 entries (2 usable now)"),
        "{added:?}"
    );
    let refused = rig.connect("DE", "proxy");
    assert_eq!(refused.error, "no_match");
    assert!(
        !refused.message.contains("countries") && refused.message.contains("ghostlane list"),
        "{refused:?}"
    );
}

/// The selection was stored, and failed for ever with the reason in the log.
#[test]
pub fn a_line_this_version_cannot_connect_is_refused_at_once() {
    let mut rig = Rig::new(b"trojan://pw@203.0.113.9:443#DE%20one\n".to_vec());
    rig.add(LIST_URL);
    let refused = rig.connect("1", "proxy");
    assert_eq!(
        (refused.error.as_str(), refused.message.as_str()),
        (
            "unsupported",
            "this version cannot connect DE one: trojan:// is not supported"
        )
    );
    assert_eq!(rig.status().state, "idle");
}

#[test]
pub fn what_is_not_a_link_is_said_to_be_none() {
    let mut rig = Rig::partner();
    let refused = rig.add("Germany");
    assert_eq!(refused.error, "unsupported");
    assert!(
        refused.message.starts_with("this is not a link"),
        "{refused:?}"
    );
}

/// An empty name is where every address begins: it removed every list.
#[test]
pub fn an_empty_name_removes_nothing() {
    let mut rig = Rig::partner();
    rig.add(LIST_URL);
    for name in ["", " "] {
        assert_eq!(rig.remove(name).error, "no_match");
    }
    assert_eq!(rig.status().subscriptions.len(), 1);
    // the name that was typed may be the list's address, a credential
    let refused = rig.remove("https://sub.example/sub/other/secret");
    assert_eq!(refused.error, "no_match");
    assert!(!refused.message.contains("secret"), "{refused:?}");
}

/// "refreshed" over a list that was not.
#[test]
pub fn a_refresh_names_the_list_it_could_not_fetch() {
    let mut rig = Rig::partner();
    assert_eq!(
        rig.call("refresh").message,
        "nothing to refresh: no list is added"
    );
    rig.add(LIST_URL);
    engine::set_error(&rig.world, Some("list: HTTP 404".to_string()));
    let answer = rig.call("refresh");
    assert!(answer.ok, "the lines it had stay");
    let failed = "Partner: not refreshed (list: HTTP 404); the lines it had stay";
    assert_eq!(answer.message, failed);

    // one of two
    engine::set_error(&rig.world, None);
    rig.add("https://b.example/sub/2/y");
    rig.world
        .lock()
        .expect("world")
        .fetch_errs
        .insert(LIST_URL.to_string(), "list: HTTP 404".to_string());
    assert_eq!(
        rig.call("refresh").message,
        format!("refreshed 1 of 2 lists\n{failed}")
    );
}

/// The tun and the kill switch let past what the service's own user sends:
/// where that is root, whoever is told that all goes through has to know.
#[test]
pub fn a_service_that_runs_as_root_says_so() {
    for (uid, root) in [(977, false), (0, true)] {
        let mut rig = Rig::partner();
        rig.d.deps.uid = uid;
        let status = rig.status();
        assert_eq!(status.runs_as_root, root);
        let json =
            String::from_utf8(gocompat::json::marshal(&status).expect("JSON")).expect("text");
        assert_eq!(json.contains("runs_as_root"), root, "{json}");
    }
}

/// The proxy's address alone does not open one that asks for a login.
#[test]
pub fn a_proxy_with_a_login_says_so() {
    for (user, login) in [("", false), ("u", true)] {
        let mut rig = Rig::partner();
        let mut config = Config::defaults();
        config.proxy.user = user.to_string();
        config.proxy.pass = user.to_string();
        rig.set_config(config);
        rig.d.run();
        rig.add(LIST_URL);
        rig.connect("DE", "proxy");
        let proxy = rig.wait_state("up").proxy.expect("a proxy");
        assert_eq!(proxy.login, login);
        let json = String::from_utf8(gocompat::json::marshal(&proxy).expect("JSON")).expect("text");
        assert_eq!(json.contains("login"), login, "{json}");
    }
}
