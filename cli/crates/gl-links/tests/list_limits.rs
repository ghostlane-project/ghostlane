use gl_links::{is_local_network, is_this_device, plain_name, MAX_LIST_SERVERS};

#[test]
fn the_addresses_of_this_machine_are_told() {
    for host in [
        "localhost",
        "a.localhost",
        "127.0.0.1",
        "127.9",
        "2130706433",
        "0x7f000001",
        "0.0.0.0",
        "::1",
        "[::]",
        "::ffff:127.0.0.1",
    ] {
        assert!(is_this_device(host), "{host}");
    }
    for host in [
        "198.51.100.7",
        "example.test",
        "1.1.1.1",
        "2001:db8::1",
        "128.0.0.1",
    ] {
        assert!(!is_this_device(host), "{host}");
    }
}

#[test]
fn the_addresses_of_the_network_around_are_told() {
    for host in [
        "192.168.1.5",
        "10.0.0.2",
        "172.31.0.1",
        "169.254.3.3",
        "[fd00::5]",
        "fe80::1%eth0",
        "::ffff:192.168.1.5",
        "nas",
        "panel.lan",
        "router.home.arpa.",
    ] {
        assert!(is_local_network(host), "{host}");
    }
    for host in [
        "198.51.100.7",
        "172.32.0.1",
        "example.test",
        "2001:db8::1",
        "lan.example.test",
        "",
    ] {
        assert!(!is_local_network(host), "{host}");
    }
}

#[test]
fn a_name_carries_no_control_or_direction_characters() {
    assert_eq!(plain_name("a\u{202e} b\nc\u{2066}\u{7}"), "a b c ");
}

#[test]
fn a_list_is_two_thousand_servers_at_most() {
    let lines: Vec<String> = (0..MAX_LIST_SERVERS + 50)
        .map(|_| "vless://a@b.example.test:1#same".to_string())
        .collect();
    assert_eq!(
        gl_links::list::entries("https://lists.example.test/a", &lines).len(),
        MAX_LIST_SERVERS
    );
}

#[test]
fn a_name_said_once_for_many_servers_is_not_repeated_without_end() {
    let servers: Vec<_> = (1..=300)
        .map(|port| {
            serde_json::json!({
                "protocol": "trojan",
                "settings": {"address": "a.example", "port": port, "password": "p"},
                "streamSettings": {"security": "tls"},
            })
        })
        .collect();
    let config = serde_json::json!({"remarks": "n".repeat(100_000), "outbounds": servers});
    let links = gl_links::configs::links_of(&config.to_string()).expect("a config");
    let length = links.iter().map(String::len).sum::<usize>();
    assert!(length <= 8 << 20, "{length} bytes");
    assert!(links.len() > 50);
}
