//! Refresh, device id, crypt1 and refusal cases from `daemon_test.go`, plus
//! the one case of `scrub_test.go`.

use super::*;
use crate::daemon::engine::{self, Refusal};
use crate::daemon::links::{REFUSAL_LIMIT, REFUSAL_NO_DEVICE};
use crate::daemon::Phase;
use crate::store;
use base64::Engine as _;
use std::os::unix::fs::PermissionsExt as _;

pub fn refusal(kind: &str, announce: &str) -> Refusal {
    Refusal {
        kind: kind.to_string(),
        announce: announce.to_string(),
    }
}

/// A stand-in for the crypt1 key and blob C2 ports: the daemon only ever
/// calls the injected decryptor, so the case can make a blob it can verify.
pub fn encrypt(plain: &[u8]) -> String {
    format!(
        "CRY1{}",
        base64::engine::general_purpose::STANDARD_NO_PAD.encode(plain)
    )
}

pub fn decrypt(blob: &str) -> Option<Vec<u8>> {
    base64::engine::general_purpose::STANDARD_NO_PAD
        .decode(blob.strip_prefix("CRY1")?)
        .ok()
}

pub fn with_decrypt(rig: &mut Rig) {
    rig.d.deps.decrypt = Some(Box::new(decrypt));
}

#[test]
pub fn refresh_reconnects_on_rotated_room() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "proxy");
    rig.wait_state("up");
    let body = rig.world.lock().expect("world").body.clone();
    let rotated = String::from_utf8(body)
        .unwrap()
        .replacen(
            "https://my.mts-link.ru/j/1/5092358972",
            "https://my.mts-link.ru/j/1/1111111111",
            1,
        )
        .into_bytes();
    engine::with_body(&rig.world, rotated);
    assert!(rig.call("refresh").ok);
    for _ in 0..4_000 {
        if rig
            .events()
            .contains("engine:mtslink@https://my.mts-link.ru/j/1/1111111111")
        {
            return;
        }
        rig.step();
    }
    panic!("a rotated room did not reconnect: {}", rig.events());
}

#[test]
pub fn refresh_keeps_entries_when_list_fails() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    engine::set_error(&rig.world, Some("list: HTTP 404".to_string()));
    rig.call("refresh");
    assert_eq!(rig.entries().len(), 64);
    let status = rig.status();
    assert_eq!(status.subscriptions.len(), 1);
    assert!(
        status.subscriptions[0].error.contains("404")
            && status.subscriptions[0].url == "https://sub.example/sub/a/…?c=olcbox",
        "{status:?}"
    );
}

#[test]
pub fn fetch_error_never_shows_token() {
    let mut rig = Rig::partner();
    let secret = "https://sub.example/sub/a/b?c=olcbox&token=SECRETTOKEN";
    engine::set_error(
        &rig.world,
        Some(format!("Get {secret}: dial tcp: i/o timeout")),
    );
    let response = rig.add(secret);
    assert!(
        !response.ok
            && !response.message.contains("SECRETTOKEN")
            && !response.message.contains("4gg96"),
        "{response:?}"
    );
    let mut config = store::Config::defaults();
    config.subscriptions.push(store::Subscription {
        url: secret.to_string(),
        interval_hours: 1,
        ..store::Subscription::default()
    });
    config.selection = Some(store::Selection {
        subscription: secret.to_string(),
        selector: "DE".to_string(),
        mode: "proxy".to_string(),
        ..store::Selection::default()
    });
    rig.set_config(config);
    rig.call("refresh");
    rig.pump_until(|d| d.state == "failed");
    let status = rig.status();
    let mut all = status.last_error.clone();
    for sub in &status.subscriptions {
        all.push(' ');
        all.push_str(&sub.error);
        all.push(' ');
        all.push_str(&sub.url);
    }
    assert!(!all.contains("SECRETTOKEN"), "{all}");
}

#[test]
pub fn selector_retried_on_refresh() {
    let mut rig = Rig::partner();
    let without_fr: Vec<u8> = String::from_utf8(rig.world.lock().expect("world").body.clone())
        .unwrap()
        .lines()
        .filter(|line| !line.contains("FR"))
        .collect::<Vec<_>>()
        .join("\n")
        .into_bytes();
    let full = rig.world.lock().expect("world").body.clone();
    engine::with_body(&rig.world, without_fr);
    let mut config = store::Config::defaults();
    config.subscriptions.push(store::Subscription {
        url: LIST_URL.to_string(),
        interval_hours: 1,
        ..store::Subscription::default()
    });
    config.selection = Some(store::Selection {
        subscription: LIST_URL.to_string(),
        selector: "FR".to_string(),
        mode: "proxy".to_string(),
        ..store::Selection::default()
    });
    rig.set_config(config);
    rig.d.run();
    rig.wait_state("failed");
    engine::with_body(&rig.world, full);
    rig.call("refresh");
    assert_eq!(rig.wait_state("up").line.expect("a line").country, "FR");
}

#[test]
pub fn refresh_is_parallel() {
    let mut rig = Rig::partner();
    rig.d.run();
    for url in [
        "https://a.example/sub/1/x",
        "https://b.example/sub/1/x",
        "https://c.example/sub/1/x",
        "https://d.example/sub/1/x",
    ] {
        rig.add(url);
    }
    rig.d.deps.fetch_delay_ms = 200;
    let before = rig.clock.millis();
    rig.call("refresh");
    let elapsed = rig.clock.millis() - before;
    assert!(elapsed <= 200, "four fetches took {elapsed}ms, not 200ms");
    assert_eq!(rig.world.lock().expect("world").fetches, 8);
}

#[test]
pub fn crypt1_links() {
    let mut rig = Rig::partner();
    with_decrypt(&mut rig);
    rig.d.run();
    let link = format!("olcrtc://crypt1/{}", encrypt(LIST_URL.as_bytes()));
    let response = rig.add(&link);
    assert!(
        response.ok && response.message.contains("64 entries"),
        "{response:?}"
    );
    let lines = format!(
        "olcrtc://dion?vp8channel@room_q#{}$JP · WB\nolcrtc://salutejazz?datachannel@a:b#{}$JP · SJ\n",
        "cd".repeat(32),
        "cd".repeat(32)
    );
    assert!(
        rig.add(&format!("olcrtc://crypt1/{}", encrypt(lines.as_bytes())))
            .ok
    );
    let entries = rig.entries();
    assert_eq!(entries.len(), 66);
    assert_eq!(entries[65].label, "JP · SJ");
    let response = rig.add(&format!("olcrtc://crypt1/{}", "A".repeat(88)));
    assert!(!response.ok && response.error == "bad_line", "{response:?}");
}

#[test]
pub fn crypt1_body() {
    let mut rig = Rig::partner();
    with_decrypt(&mut rig);
    let body = rig.world.lock().expect("world").body.clone();
    engine::with_body(&rig.world, encrypt(&body).into_bytes());
    rig.d.run();
    let response = rig.add(LIST_URL);
    assert!(
        response.ok && response.message.contains("64 entries"),
        "{response:?}"
    );
    rig.connect("DE", "proxy");
    rig.wait_state("up");
}

#[test]
pub fn crypt1_without_key() {
    let mut rig = Rig::partner();
    let response = rig.add(CRYPT1_LINK);
    assert!(
        !response.ok && response.message.contains("crypt1"),
        "{response:?}"
    );
}

#[test]
fn a_hidden_link_is_the_apps_alone() {
    let mut rig = Rig::partner();
    let response = rig.add("Ghostlane://crypt2/AAAA");
    assert!(
        !response.ok && response.error == "unsupported" && response.message.contains("app only"),
        "{response:?}"
    );
}

#[test]
pub fn device_id_is_reused_from_the_engine_file() {
    let v4 = |id: &str| is_v4(id);
    // A file the engine made is read back unchanged.
    let dir = std::env::temp_dir().join(format!("gl-c3-device-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("a directory");
    let engine_id = "6f1d3c2a-5b7e-4a90-8c11-2d3e4f5a6b7c";
    std::fs::write(device_path(&dir), format!("{engine_id}\n")).expect("a file");
    assert_eq!(make_device_id(&dir).expect("an id"), engine_id);
    assert_eq!(
        std::fs::read_to_string(device_path(&dir)).expect("the file"),
        format!("{engine_id}\n")
    );

    // Whatever the engine wrote is the id, trimmed.
    std::fs::write(device_path(&dir), "  install-0123456789abcdef \r\n\n").expect("a file");
    assert_eq!(
        make_device_id(&dir).expect("an id"),
        "install-0123456789abcdef"
    );

    // Absent: a v4 id is written with a newline and mode 0600.
    let first_dir = dir.join("state");
    let first = make_device_id(&first_dir).expect("an id");
    assert!(v4(&first), "{first}");
    let mode = std::fs::metadata(device_path(&first_dir))
        .expect("the file")
        .permissions()
        .mode()
        & 0o777;
    assert_eq!(mode, 0o600);
    assert_eq!(
        std::fs::read_to_string(device_path(&first_dir)).expect("the file"),
        format!("{first}\n")
    );
    assert_eq!(make_device_id(&first_dir).expect("an id"), first);
    let other = make_device_id(&dir.join("other-state")).expect("an id");
    assert_ne!(other, first);

    // An empty file holds no id.
    std::fs::write(device_path(&dir), " \n").expect("a file");
    let made = make_device_id(&dir).expect("an id");
    assert!(v4(&made));
    assert_eq!(
        std::fs::read_to_string(device_path(&dir)).expect("the file"),
        format!("{made}\n")
    );

    // Neither a state directory under a file nor a directory at the file's
    // path can hold an id: an error, not an invented id.
    let blocked = dir.join("blocked");
    std::fs::write(&blocked, "").expect("a file");
    assert!(make_device_id(&blocked.join("state")).is_err());
    std::fs::create_dir_all(dir.join("a-directory")).expect("a directory");
    let as_dir = dir.join("a-directory");
    std::fs::create_dir_all(device_path(&as_dir)).expect("a directory at the file");
    assert!(make_device_id(&as_dir).is_err());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
pub fn the_daemon_names_its_device_on_every_fetch() {
    let mut rig = Rig::partner();
    rig.add(LIST_URL);
    rig.call("refresh");
    let id = read_device_id(&rig.dir).expect("an id");
    let devices = rig.world.lock().expect("world").devices.clone();
    assert!(devices.len() >= 2 && !id.is_empty(), "{devices:?} / {id}");
    for device in devices {
        assert_eq!(
            device,
            Device {
                id: id.clone(),
                ..device_fixture()
            }
        );
    }
    rig.restart();
    assert_eq!(rig.d.device().id, id);
}

#[test]
pub fn run_makes_the_device_id_at_its_start() {
    let mut rig = Rig::partner();
    rig.d.run();
    assert!(
        read_device_id(&rig.dir).is_some_and(|id| !id.is_empty()),
        "Run left no device-id behind"
    );
}

#[test]
pub fn a_device_id_that_cannot_be_made_is_not_invented() {
    let dir = std::env::temp_dir().join(format!("gl-c3-no-device-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("a directory");
    let blocked = dir.join("file");
    std::fs::write(&blocked, "").expect("a file");
    let logs = std::sync::Arc::new(std::sync::Mutex::new(Vec::<String>::new()));
    let for_log = std::sync::Arc::clone(&logs);
    let mut rig = Rig::partner();
    rig.d = Daemon::new(engine::deps(
        &rig.world,
        blocked.join("state"),
        &rig.clock,
        Box::new(move |line| for_log.lock().expect("log").push(line.to_string())),
    ));
    for _ in 0..3 {
        assert_eq!(rig.d.device(), device_fixture());
    }
    let logs = logs.lock().expect("log");
    assert_eq!(logs.len(), 1, "{logs:?}");
    assert!(logs[0].contains("device id"), "{logs:?}");
    drop(logs);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
pub fn a_refused_list_is_emptied_and_says_why() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    assert_eq!(rig.entries().len(), 64);
    rig.world.lock().expect("world").refusal = Some(refusal(REFUSAL_LIMIT, LIMIT_SENTENCE));
    assert!(rig.call("refresh").ok);
    let list = rig.call("list");
    assert!(list.entries.is_empty(), "{list:?}");
    assert!(
        list.message
            .contains(&format!("Partner: device refused: {LIMIT_SENTENCE}")),
        "{list:?}"
    );
    let status = rig.status();
    let sub = &status.subscriptions[0];
    assert_eq!(sub.error, format!("device refused: {LIMIT_SENTENCE}"));
    assert_eq!(sub.title, "Partner");
    assert!(
        !sub.fetched_at.is_empty() && !sub.next_refresh.is_empty(),
        "{sub:?}"
    );
    let cache = store::load_cache(&rig.dir, LIST_URL)
        .expect("a cache")
        .expect("a cache");
    assert!(cache.body.is_none());
    assert_eq!(cache.headers.refusal, REFUSAL_LIMIT);
    assert_eq!(cache.headers.announce, LIMIT_SENTENCE);
    assert!(rig
        .logs()
        .iter()
        .any(|line| { line.contains("device refused: ") && line.contains(LIMIT_SENTENCE) }));
    assert!(!engine::logged(&rig.world, "/sub/a/b"), "{:?}", rig.logs());

    rig.world.lock().expect("world").refusal = None;
    rig.call("refresh");
    let list = rig.call("list");
    assert_eq!(list.entries.len(), 64);
    assert!(list.message.is_empty(), "{list:?}");
    assert!(rig.status().subscriptions[0].error.is_empty());
}

/// What a seller's headers say stays with the list across answers: one that
/// is silent on a control leaves it, one that says it is off clears it.
#[test]
pub fn a_sellers_controls_stay_with_the_list_until_an_answer_says_otherwise() {
    let kept = |rig: &Rig| {
        store::load_cache(&rig.dir, LIST_URL)
            .expect("a cache")
            .expect("a cache")
            .headers
            .seller
    };
    let mut rig = Rig::partner();
    rig.world.lock().expect("world").seller = gl_links::SellerControls {
        info: Some(gl_links::InfoBlock {
            text: "Renew by 1 Dec".to_string(),
            ..Default::default()
        }),
        hide_settings: Some(true),
        ..Default::default()
    };
    rig.d.run();
    rig.add(LIST_URL);
    assert_eq!(kept(&rig).hide_settings, Some(true));

    // an answer that says nothing about the controls
    rig.world.lock().expect("world").seller = gl_links::SellerControls::default();
    assert!(rig.call("refresh").ok);
    let now = kept(&rig);
    assert_eq!(now.hide_settings, Some(true), "{now:?}");
    assert_eq!(now.info.expect("the block stays").text, "Renew by 1 Dec");

    // an answer that takes them down
    rig.world.lock().expect("world").seller = gl_links::SellerControls {
        info: Some(gl_links::InfoBlock::default()),
        hide_settings: Some(false),
        ..Default::default()
    };
    assert!(rig.call("refresh").ok);
    let now = kept(&rig);
    assert_eq!(now.hide_settings, Some(false), "{now:?}");
    assert_eq!(now.info.expect("a taken-down block").text, "");
}

#[test]
pub fn adding_a_refused_list_keeps_it_and_says_why() {
    let mut rig = Rig::partner();
    rig.world.lock().expect("world").refusal = Some(refusal(REFUSAL_LIMIT, LIMIT_SENTENCE));
    let response = rig.add(LIST_URL);
    assert!(
        response.ok
            && response
                .message
                .contains(&format!("device refused: {LIMIT_SENTENCE}")),
        "{response:?}"
    );
    let config = store::load(&rig.dir.join("config.yaml")).expect("a config");
    assert_eq!(config.subscriptions.len(), 1);
    assert_eq!(config.subscriptions[0].url, LIST_URL);
    assert_eq!(
        rig.status().subscriptions[0].error,
        format!("device refused: {LIMIT_SENTENCE}")
    );
    assert!(!rig.connect("DE", "proxy").ok);
    rig.world.lock().expect("world").refusal = None;
    rig.call("refresh");
    assert_eq!(rig.entries().len(), 64);
}

#[test]
pub fn a_refusal_without_an_announce_uses_the_built_in_sentence() {
    for (kind, wanted) in [
        (
            REFUSAL_LIMIT,
            "device refused: This list has no place for this device. Ask your provider.",
        ),
        (
            REFUSAL_NO_DEVICE,
            "device refused: The provider could not read this device's id. Refresh the list; if it stays so, ask your provider.",
        ),
    ] {
        let mut rig = Rig::partner();
        rig.world.lock().expect("world").refusal = Some(refusal(kind, ""));
        let response = rig.add(LIST_URL);
        assert!(response.ok && response.message.contains(wanted), "{response:?}");
        assert_eq!(rig.status().subscriptions[0].error, wanted);
    }
}

#[test]
pub fn a_refusal_leaves_the_running_line_up() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "proxy");
    rig.wait_state("up");
    rig.world.lock().expect("world").refusal = Some(refusal(REFUSAL_LIMIT, LIMIT_SENTENCE));
    rig.call("refresh");
    rig.settle(5);
    let status = rig.status();
    assert!(
        status.state == "up" && status.line.as_ref().is_some_and(|l| l.country == "DE"),
        "{status:?}"
    );
    assert!(!rig.events().contains("engine-stop"), "{}", rig.events());
    assert_eq!(
        status.subscriptions[0].error,
        format!("device refused: {LIMIT_SENTENCE}")
    );
}

#[test]
pub fn a_device_id_that_could_not_be_had_is_asked_for_again() {
    let mut rig = Rig::partner();
    let place = device_path(&rig.dir);
    std::fs::create_dir_all(&place).expect("a directory where the file should be");
    rig.add(LIST_URL);
    rig.call("refresh");
    fn last(rig: &Rig) -> super::super::links::Device {
        rig.world
            .lock()
            .expect("world")
            .devices
            .last()
            .cloned()
            .expect("a device")
    }
    assert!(
        last(&rig).id.is_empty() && last(&rig).os == "Linux",
        "{:?}",
        last(&rig)
    );
    assert_eq!(id_logs(&rig), 1);

    std::fs::remove_dir(&place).expect("the directory gone");
    std::os::unix::fs::symlink(&place, &place).expect("a self-referential link");
    rig.call("refresh");
    rig.call("refresh");
    assert!(last(&rig).id.is_empty(), "{:?}", last(&rig));
    assert_eq!(id_logs(&rig), 2);

    std::fs::remove_file(&place).expect("the link gone");
    rig.call("refresh");
    let id = read_device_id(&rig.dir).expect("an id");
    assert_eq!(last(&rig).id, id);
    rig.call("refresh");
    assert_eq!(last(&rig).id, id);
    assert_eq!(id_logs(&rig), 2);
}

pub fn id_logs(rig: &Rig) -> usize {
    rig.logs()
        .iter()
        .filter(|line| line.contains("device id:"))
        .count()
}

#[test]
pub fn connect_and_refresh_name_the_refused_lists() {
    let mut rig = Rig::partner();
    rig.world.lock().expect("world").refusal = Some(refusal(REFUSAL_LIMIT, LIMIT_SENTENCE));
    rig.add(LIST_URL);
    let why = format!("Partner: device refused: {LIMIT_SENTENCE}");
    let response = rig.connect("DE", "proxy");
    assert!(
        !response.ok
            && response.error == "no_match"
            && response.message.ends_with(&format!("\n{why}")),
        "{response:?}"
    );
    let response = rig.call("refresh");
    assert!(
        response.ok && response.message == format!("refreshed\n{why}"),
        "{response:?}"
    );
    rig.world.lock().expect("world").refusal = None;
    let response = rig.call("refresh");
    assert!(
        response.ok && response.message == "refreshed",
        "{response:?}"
    );
    let response = rig.connect("XX", "proxy");
    assert!(
        !response.ok
            && response.error == "no_match"
            && !response.message.contains("device refused"),
        "{response:?}"
    );
}

#[test]
pub fn a_selection_stays_in_its_list_while_its_host_refuses_the_device() {
    const URL_B: &str = "https://b.example/sub/2/y";
    let vless = |label: &str| format!("{VLESS_SOLO}\n").replacen("#solo", &format!("#{label}"), 1);
    for (name, selector) in [("by index", "3"), ("by label", "🇨🇦 CA · SJ")] {
        let mut rig = Rig::partner();
        engine::bodies_lock(&rig.world).bodies.insert(
            URL_B.to_string(),
            format!("{}{}{}", vless("B one"), vless("B two"), vless("B three")).into_bytes(),
        );
        rig.d.run();
        rig.add(LIST_URL);
        rig.add(URL_B);
        assert!(rig.connect(selector, "proxy").ok, "{name}");
        let first = rig.wait_state("up").line.expect("a line").clone();
        assert_eq!(first.label, "🇨🇦 CA · SJ");
        assert_eq!(first.carrier, "salutejazz");
        let stored = store::load(&rig.dir.join("config.yaml"))
            .expect("a config")
            .selection
            .expect("a selection");
        assert_eq!(stored.entry_id, first.id);
        assert_eq!(stored.entry_subscription, LIST_URL);

        engine::refusals_lock(&rig.world)
            .refusals
            .insert(LIST_URL.to_string(), refusal(REFUSAL_LIMIT, LIMIT_SENTENCE));
        engine::bodies_lock(&rig.world).bodies.insert(
            URL_B.to_string(),
            format!(
                "{}{}{}",
                vless("B one"),
                vless("B two"),
                vless("🇨🇦 CA · SJ")
            )
            .into_bytes(),
        );
        rig.call("refresh");
        let status = rig.wait_state("up");
        assert_eq!(status.line.expect("a line").id, first.id);

        rig.world.lock().expect("world").eng_state = "exited".to_string();
        let status = rig.wait_state("failed");
        assert_eq!(
            status.last_error,
            format!("device refused: {LIMIT_SENTENCE}")
        );
        rig.d.stop();

        rig.world.lock().expect("world").eng_state.clear();
        rig.restart();
        rig.d.run();
        let status = rig.wait_state("failed");
        assert_eq!(
            status.last_error,
            format!("device refused: {LIMIT_SENTENCE}")
        );
        assert!(!rig.events().contains(":vless"), "{}", rig.events());
        let again = store::load(&rig.dir.join("config.yaml"))
            .expect("a config")
            .selection
            .expect("a selection");
        assert_eq!(again, stored);

        engine::refusals_lock(&rig.world).refusals.remove(LIST_URL);
        rig.call("refresh");
        let status = rig.wait_state("up");
        assert_eq!(status.line.expect("a line").id, first.id);
        let _ = name;
    }
}

#[test]
pub fn scrub() {
    let key = "ab".repeat(32);
    let text = format!(
        "joined olcrtc://mtslink?vp8channel@room#{key} from https://sub.x/sub/j7k9e/4gg96t28380ot6es?c=olcbox and https://proofkit.org/sub/abcdefghijklmnop/unified token=zzz"
    );
    let got = scrub_text(&text);
    for bad in [key.as_str(), "4gg96t28380ot6es", "abcdefghijklmnop", "zzz"] {
        assert!(!got.contains(bad), "{got}");
    }
    assert!(
        got.contains("/sub/j7k9e/…") && got.contains("/sub/…/unified") && got.contains("#<key>"),
        "{got}"
    );
    let uuid = scrub_text("invalid UUID: 9f4b2c3a-1111-4222-8333-444455556666 in line");
    assert!(!uuid.contains("9f4b2c3a"), "{uuid}");
    let panel = scrub_text("refresh https://panel.example/api/v1/subscribe/TOKEN123?x=1: Get \"https://panel.example/api/v1/subscribe/TOKEN123\": dial tcp: timeout");
    assert!(
        !panel.contains("TOKEN123") && panel.contains("https://panel.example/…"),
        "{panel}"
    );
}

// ---- the list refreshed by itself ---------------------------------------

const HOUR: i64 = 3_600_000;
const MINUTE: i64 = 60_000;

/// Moves time on and lets the daemon do what came due meanwhile.
fn pass(rig: &mut Rig, ms: i64) {
    rig.clock.advance(ms);
    for _ in 0..8 {
        rig.d.tick();
    }
}

fn fetches(rig: &Rig) -> usize {
    rig.world.lock().expect("world").fetches
}

/// A daemon with the partner's list added and its DE line up.
fn up() -> Rig {
    let mut rig = Rig::partner();
    rig.d.run();
    assert!(rig.add(LIST_URL).ok);
    assert!(rig.connect("DE", "proxy").ok);
    rig.wait_state("up");
    rig
}

fn body_of(rig: &Rig) -> String {
    String::from_utf8(rig.world.lock().expect("world").body.clone()).expect("text")
}

#[test]
fn a_refresh_comes_by_itself_at_its_time_and_not_earlier() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    assert_eq!(fetches(&rig), 1);
    // the only thing an idle daemon with a list waits for
    let due = rig.clock.millis() + HOUR;
    assert_eq!(rig.d.next_deadline(), Some(due));
    pass(&mut rig, HOUR - 1);
    assert_eq!(fetches(&rig), 1);
    pass(&mut rig, 1);
    assert_eq!(fetches(&rig), 2);
    pass(&mut rig, HOUR);
    assert_eq!(fetches(&rig), 3);
}

#[test]
fn a_daemon_that_starts_again_asks_a_stale_list_and_leaves_a_fresh_one() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.clock.advance(HOUR / 2);
    rig.restart();
    rig.d.run();
    pass(&mut rig, 0);
    assert_eq!(fetches(&rig), 1);
    rig.clock.advance(HOUR);
    rig.restart();
    rig.d.run();
    pass(&mut rig, 0);
    assert_eq!(fetches(&rig), 2);
}

#[test]
fn a_refresh_by_itself_keeps_a_line_that_did_not_change() {
    let mut rig = up();
    pass(&mut rig, HOUR);
    assert_eq!(fetches(&rig), 2);
    // only the words under the names are new: the line is the same one
    let said: String = body_of(&rig)
        .lines()
        .map(|line| format!("{line}?serverDescription=new\n"))
        .collect();
    engine::with_body(&rig.world, said.into_bytes());
    pass(&mut rig, HOUR);
    pass(&mut rig, 1_000);
    assert_eq!(fetches(&rig), 3);
    assert_eq!(rig.status().state, "up");
    assert!(!rig.events().contains("engine-stop"), "{}", rig.events());
}

#[test]
fn a_refresh_by_itself_connects_a_rotated_room_again() {
    let mut rig = up();
    let rotated = body_of(&rig).replacen(
        "https://my.mts-link.ru/j/1/5092358972",
        "https://my.mts-link.ru/j/1/1111111111",
        1,
    );
    engine::with_body(&rig.world, rotated.into_bytes());
    pass(&mut rig, HOUR);
    rig.pump_until(|d| d.state == "up");
    assert!(
        rig.events()
            .contains("engine:mtslink@https://my.mts-link.ru/j/1/1111111111"),
        "{}",
        rig.events()
    );
}

/// A list of one Reality line, as a panel answers that writes `spx`, and one of
/// its server's names and ids, anew every time.
fn panel(host: &str, path: &str, sni: &str) -> Vec<u8> {
    format!(
        "vless://00000000-0000-4000-8000-000000000000@{host}:443?security=reality&pbk=K&sid=01\
         &type=xhttp&path=%2Fx&spx=%2F{path}&sni={sni}#DE box"
    )
    .into_bytes()
}

#[test]
fn a_refresh_by_itself_keeps_a_line_whose_link_is_only_written_another_way() {
    let mut rig = Rig::new(panel("203.0.113.9", "one", "a.example"));
    rig.d.run();
    assert!(rig.add(LIST_URL).ok);
    assert!(rig.connect("DE", "proxy").ok);
    rig.wait_state("up");
    for (path, sni) in [("two", "a.example"), ("three", "b.example")] {
        engine::with_body(&rig.world, panel("203.0.113.9", path, sni));
        pass(&mut rig, HOUR);
        assert_eq!(rig.status().state, "up");
    }
    assert!(!rig.events().contains("front-close"), "{}", rig.events());
    // Another address is another line.
    engine::with_body(&rig.world, panel("203.0.113.10", "four", "b.example"));
    pass(&mut rig, HOUR);
    rig.pump_until(|d| d.state == "up");
    assert!(rig.events().contains("front-close"), "{}", rig.events());
}

#[test]
fn a_stale_list_waits_for_the_line_and_is_asked_through_it() {
    let mut rig = up();
    rig.clock.advance(HOUR);
    rig.restart();
    rig.d.run();
    // the line first, from the list that is there
    while rig.d.state != "up" {
        assert_eq!(fetches(&rig), 1, "asked while the line was connected");
        rig.step();
    }
    pass(&mut rig, 0);
    assert_eq!(fetches(&rig), 2);
}

#[test]
fn a_line_connected_from_an_older_list_is_compared_with_every_later_one() {
    let mut rig = up();
    // The room rotates, and the new list is stored by a hand's `refresh` that
    // came while the line was being connected.
    let rotated = body_of(&rig).replacen(
        "https://my.mts-link.ru/j/1/5092358972",
        "https://my.mts-link.ru/j/1/1111111111",
        1,
    );
    assert!(rig.connect("DE", "proxy").ok);
    while !matches!(rig.d.loop_.as_ref().map(|l| &l.phase), Some(Phase::Confirm)) {
        rig.step();
    }
    engine::with_body(&rig.world, rotated.into_bytes());
    rig.call("refresh");
    rig.wait_state("up");
    // The list by itself is the same as the one stored, and the line is not in it.
    pass(&mut rig, HOUR);
    rig.pump_until(|d| d.state == "up");
    assert!(
        rig.events()
            .contains("engine:mtslink@https://my.mts-link.ru/j/1/1111111111"),
        "{}",
        rig.events()
    );
}

/// A list of three servers in one country, at addresses of `net`.
fn three(net: &str) -> Vec<u8> {
    (1..4)
        .flat_map(|n| {
            [
                panel(&format!("{net}.{n}"), "one", "a.example"),
                b"\n".to_vec(),
            ]
            .concat()
        })
        .collect()
}

/// A daemon connecting to the first of [`three`], which does not answer.
fn on_a_dead_line() -> Rig {
    let mut rig = Rig::new(three("203.0.113"));
    rig.world
        .lock()
        .expect("world")
        .dead_probe
        .insert("front:1".to_string());
    rig.d.run();
    assert!(rig.add(LIST_URL).ok);
    rig
}

fn address(rig: &Rig) -> String {
    let live = rig.d.cur.as_ref().expect("a line that is up");
    live.entry
        .raw
        .split(['@', ':'])
        .nth(2)
        .expect("a host")
        .to_string()
}

#[test]
fn after_a_line_that_failed_a_stale_list_is_asked_before_the_next() {
    let mut rig = on_a_dead_line();
    // The machine was off for longer than the list's hour, and the seller has
    // moved every server.
    rig.clock.advance(HOUR);
    engine::with_body(&rig.world, three("198.51.100"));
    assert!(rig.connect("DE", "proxy").ok);
    while !rig.events().contains("front-close") {
        assert_eq!(fetches(&rig), 1, "asked before a line had failed");
        rig.step();
    }
    rig.wait_state("up");
    assert_eq!(fetches(&rig), 2);
    // the one behind the line that failed, as it stands in the new list
    assert_eq!(address(&rig), "198.51.100.2", "{}", rig.events());
}

#[test]
fn a_list_refreshed_by_hand_is_where_the_next_line_comes_from() {
    let mut rig = on_a_dead_line();
    assert!(rig.connect("DE", "proxy").ok);
    while !matches!(rig.d.loop_.as_ref().map(|l| &l.phase), Some(Phase::Confirm)) {
        rig.step();
    }
    engine::with_body(&rig.world, three("198.51.100"));
    rig.call("refresh");
    rig.wait_state("up");
    // the one behind the line that failed, as it stands in the new list
    assert_eq!(address(&rig), "198.51.100.2", "{}", rig.events());
}

#[test]
fn a_refresh_that_fails_keeps_the_list_and_tries_again_later() {
    let mut rig = up();
    engine::set_error(&rig.world, Some("list: HTTP 502".to_string()));
    pass(&mut rig, HOUR);
    assert_eq!(fetches(&rig), 2);
    assert_eq!(rig.entries().len(), 64);
    let sub = rig.status().subscriptions.remove(0);
    assert!(sub.error.contains("502"), "{sub:?}");
    // the next attempt is what status says, and it is ahead
    assert_eq!(
        sub.next_refresh,
        engine::timestamp((rig.clock.millis() + 5 * MINUTE) / 1000).to_rfc3339()
    );
    pass(&mut rig, 5 * MINUTE - 1);
    assert_eq!(fetches(&rig), 2);
    pass(&mut rig, 1);
    assert_eq!(fetches(&rig), 3);
    // a list that stays dead is asked less often
    pass(&mut rig, 5 * MINUTE);
    assert_eq!(fetches(&rig), 3);
    pass(&mut rig, 5 * MINUTE);
    assert_eq!(fetches(&rig), 4);
    engine::set_error(&rig.world, None);
    pass(&mut rig, HOUR);
    assert!(rig.status().subscriptions[0].error.is_empty());
    assert!(!rig.events().contains("engine-stop"), "{}", rig.events());
}

#[test]
fn an_answer_with_nothing_readable_keeps_the_list_that_was_there() {
    for body in [
        "",
        "<html>\n<a href=\"https://panel.example\">502</a>\n</html>",
        "{}",
    ] {
        let mut rig = up();
        engine::with_body(&rig.world, body.as_bytes().to_vec());
        let response = rig.call("refresh");
        assert!(response.message.contains("not refreshed"), "{response:?}");
        assert_eq!(rig.entries().len(), 64, "{body:?}");
        pass(&mut rig, HOUR);
        assert_eq!(rig.entries().len(), 64, "{body:?}");
        assert_eq!(rig.status().state, "up");
    }
}

#[test]
fn a_list_of_configs_is_read_as_the_app_reads_it() {
    let config = r#"{"outbounds":[{"type":"vless","tag":"DE box","server":"203.0.113.9",
        "server_port":443,"uuid":"00000000-0000-4000-8000-000000000000"}]}"#;
    for body in [
        config.to_string(),
        format!("#profile-title: Acme\n{config}"),
    ] {
        let mut rig = Rig::new(body.into_bytes());
        let response = rig.add(LIST_URL);
        assert!(response.ok, "{response:?}");
        let entries = rig.entries();
        assert_eq!(entries.len(), 1, "{entries:?}");
        assert_eq!(
            (entries[0].label.as_str(), entries[0].kind.as_str()),
            ("DE box", "vless")
        );
    }
}

#[test]
fn an_add_link_holds_the_address_percent_encoded_or_as_it_is() {
    for link in [
        "ghostlane://add/https%3A%2F%2Fsub.example%2Fsub%2Fa%2Fb%3Fc%3Dolcbox",
        "Ghostlane://import/https%3a%2f%2fsub.example%2fsub%2fa%2fb%3fc%3dolcbox",
        "ghostlane://add/https://sub.example/sub/a/b?c=olcbox",
    ] {
        let mut rig = Rig::partner();
        let response = rig.add(link);
        assert!(response.ok, "{link}: {response:?}");
        assert_eq!(rig.d.cfg.subscriptions[0].url, LIST_URL, "{link}");
    }
}

#[test]
fn a_spare_address_is_asked_when_the_lists_own_gives_nothing() {
    const SPARE: &str = "https://spare.example/x";
    let written = format!("{LIST_URL}#Acme?fallback-url=https%3A%2F%2Fspare.example%2Fx");
    let mut rig = Rig::partner();
    engine::fetch_errs_lock(&rig.world)
        .fetch_errs
        .insert(LIST_URL.to_string(), "list: fetch: timeout".to_string());
    rig.d.run();
    let response = rig.add(&written);
    assert!(
        response.ok
            && response.message.contains("64 entries")
            && response.message.contains("sub.example")
            && response.message.contains("spare.example"),
        "{response:?}"
    );
    assert_eq!(fetches(&rig), 2);
    let stored = store::load(&rig.dir.join("config.yaml")).expect("a config");
    assert_eq!(stored.subscriptions[0].url, LIST_URL);
    assert_eq!(stored.subscriptions[0].fallback_url, SPARE);
    assert_eq!(rig.add(&written).message, "already added");

    // the list stays filed under its own address, and the spare is kept
    pass(&mut rig, HOUR);
    assert_eq!(fetches(&rig), 4);
    assert!(rig.status().subscriptions[0].error.is_empty());
    assert_eq!(rig.d.cfg.subscriptions[0].fallback_url, SPARE);

    // neither answers
    engine::set_error(&rig.world, Some("list: HTTP 404".to_string()));
    rig.call("refresh");
    assert_eq!(rig.entries().len(), 64);
    let sub = rig.status().subscriptions.remove(0);
    assert!(!sub.error.is_empty(), "{sub:?}");
    assert!(rig.remove(&written).ok);
}

#[test]
fn a_refusal_is_an_answer_and_the_spare_is_not_asked() {
    let mut rig = Rig::partner();
    rig.world.lock().expect("world").refusal = Some(refusal(REFUSAL_LIMIT, LIMIT_SENTENCE));
    rig.add(&format!(
        "{LIST_URL}#?fallback-url=https%3A%2F%2Fspare.example%2Fx"
    ));
    assert_eq!(fetches(&rig), 1);
}

#[test]
fn a_caption_stands_beside_the_name_and_is_no_part_of_it() {
    let body = format!(
        "{}\nolcrtc://dion?vp8channel@room#{}$\u{1f1eb}\u{1f1f7} Paris?serverDescription=UXVpY2s=\n",
        VLESS_SOLO.replace("#solo", "#DE%20one?serverDescription=Fast%20one"),
        "ab".repeat(32)
    );
    let mut rig = Rig::new(body.into_bytes());
    rig.add(LIST_URL);
    let entries = rig.entries();
    let got: Vec<(&str, &str, &str)> = entries
        .iter()
        .map(|e| (e.label.as_str(), e.caption.as_str(), e.country.as_str()))
        .collect();
    assert_eq!(
        got,
        [
            ("DE one", "Fast one", "DE"),
            ("\u{1f1eb}\u{1f1f7} Paris", "Quick", "FR")
        ]
    );
    assert!(rig.connect("DE one", "proxy").ok);
}
