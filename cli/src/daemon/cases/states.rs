//! State transitions in `daemon_test.go`: order of rules and engines, one
//! loop, the kill switch, and native lines in tun mode.

use super::*;
use crate::daemon::engine;
use crate::store;

#[test]
pub fn tun_mode_order() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("FR", "tun");
    rig.wait_state("up");
    let events = rig.events();
    assert!(
        events.find("routes:sync").expect("rules") < events.find("front:tun").expect("the tun"),
        "{events}"
    );
    rig.call("disconnect");
    rig.wait_state("idle");
    assert!(
        rig.events()
            .ends_with("front-close engine-stop watch-stop routes:tun-off routes:clear"),
        "{}",
        rig.events()
    );
}

#[test]
pub fn connect_replaces_running() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "tun");
    rig.wait_state("up");
    rig.connect("FR", "proxy");
    rig.pump_until(|d| d.state == "up" && d.cur.as_ref().is_some_and(|l| l.entry.country == "FR"));
    let events = rig.events();
    assert!(
        events.contains(
            "front-close engine-stop watch-stop routes:tun-off routes:clear engine:telemost@https://telemost.yandex.ru/j/1479206118"
        ),
        "{events}"
    );
    assert_eq!(rig.status().mode, "proxy");
}

#[test]
pub fn two_callers_do_not_overlap() {
    let mut rig = Rig::partner();
    rig.d.deps.stop_delay_ms = 30;
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "tun");
    rig.wait_state("up");
    // Paused time: three callers arrive while an engine is stopping. The last
    // selection stands, and no engine, front or rule set is left behind.
    for selector in ["FR", "GB", "IT"] {
        rig.connect(selector, "tun");
    }
    rig.pump_until(|d| d.state == "up" && d.stop_until.is_none() && d.pending_start.is_none());
    rig.call("disconnect");
    rig.wait_state("idle");
    let events = rig.events();
    let starts = events.matches("engine:").count();
    let stops = engine::count(&events, "engine-stop");
    assert_eq!(starts, stops, "{events}");
    assert_eq!(
        engine::count(&events, "front:tun:socks"),
        engine::count(&events, "front-close"),
        "{events}"
    );
    // one tun through all the changes of line, taken down once
    assert_eq!(engine::count(&events, "routes:tun-off"), 1, "{events}");
    assert_eq!(engine::count(&events, "routes:clear"), 1, "{events}");
    assert!(events.ends_with("routes:clear"), "{events}");
}

#[test]
pub fn native_line_proxy_mode() {
    let mut rig = Rig::unified();
    rig.d.run();
    rig.add(LIST_URL);
    assert!(rig.connect("1", "proxy").ok);
    let status = rig.wait_state("up");
    assert_eq!(status.line.expect("a line").kind, "vless");
    let events = rig.events();
    assert!(!events.contains("engine:"), "{events}");
    assert!(events.contains("front:proxy:vless"), "{events}");
    rig.call("disconnect");
    rig.wait_state("idle");
    assert!(rig.events().ends_with("front-close"), "{}", rig.events());
}

#[test]
pub fn native_line_tun_preflight() {
    let mut rig = Rig::unified();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("2", "tun"); // the Hysteria2 line
    rig.wait_state("up");
    let first = rig.events();
    assert!(
        first.contains("front:proxy:hy2 front-close routes:sync front:tun:hy2"),
        "{first}"
    );
    rig.call("disconnect");
    rig.wait_state("idle");

    // The next front is the third one made. Its pre-flight fails, so no rule
    // and no tun front are left behind.
    rig.world.lock().expect("world").dead_from = 3;
    rig.connect("2", "tun");
    let status = rig.wait_state("failed");
    let tail = rig.events()[first.len()..].to_string();
    assert!(
        !tail.contains("routes:sync") && !tail.contains("front:tun"),
        "{tail}"
    );
    assert!(!status.last_error.is_empty(), "{status:?}");
}

#[test]
pub fn xhttp_line_uses_xray() {
    // The case keeps its Go name; an XHTTP line now runs in one core, the
    // front's own, like any other VLESS line.
    let mut rig = Rig::unified();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("3", "proxy");
    let status = rig.wait_state("up");
    assert_eq!(status.line.expect("a line").kind, "vless");
    let events = rig.events();
    assert!(
        events.contains("front:proxy:vless") && !events.contains("socks"),
        "{events}"
    );
    assert!(
        !events.contains("xray") && !events.contains("engine:"),
        "{events}"
    );
    assert_eq!(events.matches("front:").count(), 1, "{events}");
    rig.call("disconnect");
    rig.wait_state("idle");
    assert!(rig.events().ends_with("front-close"), "{}", rig.events());
}

#[test]
pub fn xhttp_line_in_tun_mode_is_one_core_after_its_preflight() {
    let mut rig = Rig::unified();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("3", "tun");
    rig.wait_state("up");
    let events = rig.events();
    assert!(
        events.contains("front:proxy:vless front-close routes:sync front:tun:vless"),
        "{events}"
    );
    assert!(
        !events.contains("xray") && !events.contains("engine:") && !events.contains("socks"),
        "{events}"
    );
    rig.call("disconnect");
    rig.wait_state("idle");
    assert!(
        rig.events()
            .ends_with("front-close watch-stop routes:tun-off routes:clear"),
        "{}",
        rig.events()
    );
}

#[test]
pub fn tun_rules_cleared_when_probe_inbound_fails() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.world.lock().expect("world").fail_first_probe_inbound = true;
    rig.connect("DE", "tun");
    rig.wait_state("up");
    // the next line takes the rules that stand; the disconnect takes them out
    let events = rig.events();
    assert!(!events.contains("routes:clear"), "{events}");
    rig.call("disconnect");
    rig.wait_state("idle");
    assert!(rig.events().ends_with("routes:clear"), "{}", rig.events());
}

#[test]
pub fn kill_switch_lifecycle() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    let response = rig.connect_as("DE", "proxy", true, "");
    assert!(!response.ok && response.error == "bad_mode", "{response:?}");
    rig.connect_as("DE", "tun", true, "");
    let status = rig.wait_state("up");
    assert!(status.kill_switch, "{status:?}");
    let config = store::load(&rig.dir.join("config.yaml")).expect("a config");
    assert!(config.selection.expect("a selection").kill_switch);

    let events = rig.events();
    let installed = events.find("routes:killswitch:977 routes:sync watch");
    let engine = events.find("engine");
    assert!(
        installed.is_some() && engine.is_some() && installed < engine,
        "{events}"
    );

    rig.world
        .lock()
        .expect("world")
        .dead_probe
        .insert("front:1".to_string());
    rig.pump_until(|d| {
        d.state == "up"
            && d.cur
                .as_ref()
                .is_some_and(|l| carrier(&l.entry) != "telemost")
    });
    let events = rig.events();
    assert!(
        !events.contains("killswitch-off")
            && !events.contains("routes:clear")
            && engine::count(&events, "routes:sync") == 1,
        "{events}"
    );

    rig.call("disconnect");
    rig.wait_state("idle");
    assert!(
        rig.events()
            .ends_with("watch-stop routes:clear routes:killswitch-off"),
        "{}",
        rig.events()
    );
}

#[test]
pub fn kill_switch_restored_at_start_removed_at_stop() {
    let mut rig = Rig::partner();
    let mut config = store::Config::defaults();
    config.subscriptions.push(store::Subscription {
        url: LIST_URL.to_string(),
        interval_hours: 1,
        ..store::Subscription::default()
    });
    config.selection = Some(store::Selection {
        selector: "DE".to_string(),
        mode: "tun".to_string(),
        kill_switch: true,
        ..store::Selection::default()
    });
    rig.set_config(config);
    rig.d.run();
    rig.wait_state("up");
    let events = rig.events();
    let cleanup = events.find("routes:cleanup");
    let switch = events.find("routes:killswitch:977");
    let engine = events.find("engine");
    assert!(
        cleanup.is_some()
            && switch.is_some()
            && engine.is_some()
            && cleanup < switch
            && switch < engine,
        "{events}"
    );
    rig.d.stop();
    assert!(
        rig.events().contains("routes:killswitch-off"),
        "{}",
        rig.events()
    );
}

#[test]
pub fn remove_subscription_removes_kill_switch() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect_as("DE", "tun", true, LIST_URL);
    rig.wait_state("up");
    assert!(rig.remove(LIST_URL).ok);
    let status = rig.wait_state("idle");
    assert!(!status.kill_switch && !rig.d.kill_switch_on(), "{status:?}");
    assert!(
        rig.events().ends_with("routes:killswitch-off"),
        "{}",
        rig.events()
    );
    let config = store::load(&rig.dir.join("config.yaml")).expect("a config");
    assert!(config.selection.is_none() && config.subscriptions.is_empty());
}

#[test]
pub fn connect_before_run_starts_one_loop() {
    let mut rig = Rig::partner();
    rig.add(LIST_URL);
    rig.connect("DE", "proxy");
    rig.wait_state("up");
    rig.d.run();
    rig.settle(10);
    let status = rig.status();
    let events = rig.events();
    assert!(
        status.state == "up"
            && events.matches("engine:").count() == 1
            && !events.contains("engine-stop"),
        "{status:?} / {events}"
    );
}

#[test]
fn a_change_of_line_keeps_the_tun_and_a_disconnect_takes_it_down() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "tun");
    rig.wait_state("up");
    rig.connect("GB", "tun");
    rig.wait_state("up");
    let events = rig.events();
    assert!(!events.contains("routes:tun-off"), "{events}");
    assert!(!events.contains("routes:clear"), "{events}");
    rig.call("disconnect");
    rig.wait_state("idle");
    let events = rig.events();
    assert!(events.ends_with("routes:tun-off routes:clear"), "{events}");
}

#[test]
fn a_round_that_gave_nothing_takes_the_tun_down() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "tun");
    rig.wait_state("up");
    engine::set_probe_error(&rig.world, Some("dead".to_string()));
    rig.wait_state("failed");
    let events = rig.events();
    assert_eq!(engine::count(&events, "routes:tun-off"), 1, "{events}");
}

#[test]
fn names_that_go_outside_are_said() {
    let mut rig = Rig::partner();
    rig.world.lock().expect("world").names_leak = true;
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "tun");
    let status = rig.wait_state("up");
    assert!(status.names_outside, "{status:?}");
    // a look that comes back every time asks once while the answer is known
    let world = Arc::clone(&rig.world);
    rig.pump_until(|_| world.lock().expect("world").names_asked.len() > 2);
    assert_eq!(world.lock().expect("world").names_asked, [6, 1, 1]);
    rig.world.lock().expect("world").names_leak = false;
    rig.connect("GB", "tun");
    assert!(!rig.wait_state("up").names_outside);
}

#[test]
fn a_list_is_asked_through_the_line_that_is_up() {
    let mut rig = Rig::partner();
    rig.d.run();
    rig.add(LIST_URL);
    rig.connect("DE", "proxy");
    rig.wait_state("up");
    rig.call("refresh");
    let world = rig.world.lock().expect("world");
    assert_eq!(world.vias.first(), Some(&None), "with no line: directly");
    assert!(
        world.vias.last().is_some_and(Option::is_some),
        "{:?}",
        world.vias
    );
}

#[test]
fn a_list_at_home_is_asked_directly_with_a_line_up() {
    let home = "https://192.168.1.5:8443/sub";
    let mut rig = Rig::partner();
    rig.d.run();
    assert!(rig.add(home).ok);
    rig.connect("DE", "proxy");
    rig.wait_state("up");
    rig.call("refresh");
    let world = rig.world.lock().expect("world");
    assert!(world.vias.len() > 1, "{:?}", world.vias);
    assert!(world.vias.iter().all(Option::is_none), "{:?}", world.vias);
}
