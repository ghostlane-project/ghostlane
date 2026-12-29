use gl_links::{is_this_device, plain_name, MAX_LIST_SERVERS};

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
