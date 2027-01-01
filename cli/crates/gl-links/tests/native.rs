//! TUIC, AnyTLS, WireGuard and MASQUE as a list brings them: links, and the
//! configs of Clash, sing-box and Xray.

use gl_links::configs::links_of;
use gl_links::share::connection_of;
use gl_links::{decode_body, entries, parse_native, Entry, Kind, NativeLine, WireGuardLine};

use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use base64::Engine;

const ID: &str = "00010203-0405-0607-0809-0a0b0c0d0e0f";

fn key(byte: u8) -> String {
    STANDARD.encode([byte; 32])
}

/// Every link of `body`, read.
fn read(body: &str) -> Vec<NativeLine> {
    links_of(body)
        .expect("a config")
        .iter()
        .map(|link| {
            parse_native(link)
                .expect(link)
                .unwrap_or_else(|why| panic!("{link}: {why:?}"))
        })
        .collect()
}

fn wireguard(line: &NativeLine) -> &WireGuardLine {
    match line {
        NativeLine::WireGuard(line) => line,
        other => panic!("{other:?}"),
    }
}

fn listed(body: &str) -> Vec<Entry> {
    entries("https://example.com/l", &decode_body(body.as_bytes()))
}

#[test]
fn a_clash_list_gives_each_kind_its_server() {
    let yaml = format!(
        r#"
proxies:
  - {{name: T, type: tuic, server: t.example, port: 443, uuid: {ID}, password: "p w",
     alpn: [h3], sni: s.example, skip-cert-verify: true, reduce-rtt: true,
     congestion-controller: cubic, udp-relay-mode: quic, fingerprint: ab}}
  - {{name: A, type: anytls, server: a.example, port: 8443, password: pw,
     sni: s.example, client-fingerprint: firefox, alpn: [h2], skip-cert-verify: true}}
  - {{name: R, type: anytls, server: a.example, port: 8443, password: pw,
     sni: s.example, reality-opts: {{public-key: PBK, short-id: 0a}}}}
  - name: W
    type: wireguard
    server: w.example
    port: 51820
    ip: 10.0.0.2
    ipv6: fd00::2
    private-key: {private}
    public-key: {public}
    pre-shared-key: {psk}
    reserved: [1, 2, 3]
    mtu: 1400
    persistent-keepalive: 25
    dns: [1.1.1.1, "https://dns.example/q"]
    allowed-ips: ["0.0.0.0/0"]
    amnezia-wg-option: {{jc: 4, jmin: 40, jmax: 70, s1: 15, s2: 20, h1: 100, h2: 200-300, h3: 3, h4: 4}}
  - {{name: M, type: masque, server: m.example, port: 443, username: u, password: p,
     sni: s.example, network: h2}}
"#,
        private = key(1),
        public = key(2),
        psk = key(3),
    );
    let lines = read(&yaml);
    assert_eq!(lines.len(), 5);
    let NativeLine::Tuic(tuic) = &lines[0] else {
        panic!("{:?}", lines[0])
    };
    assert_eq!((tuic.label.as_str(), tuic.password.as_str()), ("T", "p w"));
    assert_eq!(tuic.alpn, ["h3"]);
    assert_eq!(tuic.sni, "s.example");
    assert!(tuic.insecure && tuic.zero_rtt);
    assert_eq!(tuic.congestion.as_deref(), Some("cubic"));
    assert_eq!(tuic.udp_relay_mode.as_deref(), Some("quic"));
    assert_eq!(tuic.pin.as_deref(), Some("ab"));
    let NativeLine::AnyTls(plain) = &lines[1] else {
        panic!("{:?}", lines[1])
    };
    assert_eq!(plain.fingerprint.as_deref(), Some("firefox"));
    assert_eq!((plain.port, plain.insecure), (8443, true));
    assert_eq!(plain.public_key, None);
    let NativeLine::AnyTls(reality) = &lines[2] else {
        panic!("{:?}", lines[2])
    };
    assert_eq!(reality.public_key.as_deref(), Some("PBK"));
    assert_eq!(reality.short_id, "0a");
    let line = wireguard(&lines[3]);
    assert_eq!(line.addresses, ["10.0.0.2", "fd00::2"]);
    assert_eq!(line.preshared_key, Some(key(3)));
    assert_eq!(line.reserved, Some([1, 2, 3]));
    assert_eq!((line.mtu, line.keepalive), (Some(1400), Some((25, 25))));
    assert_eq!(line.dns, ["1.1.1.1"]);
    let amnezia = line.amnezia.as_ref().expect("amnezia");
    assert_eq!(amnezia.h2.as_deref(), Some("200-300"));
    assert_eq!(amnezia.jc, Some(4));
    let NativeLine::Masque(masque) = &lines[4] else {
        panic!("{:?}", lines[4])
    };
    assert_eq!(masque.user.as_deref(), Some("u"));
    assert_eq!(masque.alpn, ["h2"]);
}

#[test]
fn clash_wireguard_peers_are_servers_and_what_no_link_says_is_left_out() {
    let yaml = format!(
        r#"
proxies:
  - name: W
    type: wireguard
    private-key: {private}
    ip: 10.0.0.2
    peers:
      - {{server: one.example, port: 1, public-key: {public}, allowed-ips: ["10.0.0.0/8"]}}
      - {{server: two.example, port: 2, public-key: {public}, reserved: AQID}}
  - {{name: chained, type: tuic, server: a.example, port: 1, uuid: {ID}, password: p, dialer-proxy: x}}
  - {{name: nokey, type: wireguard, server: a.example, port: 1, public-key: {public}}}
  - {{name: noport, type: anytls, server: a.example, password: p}}
"#,
        private = key(1),
        public = key(2),
    );
    let lines = read(&yaml);
    assert_eq!(lines.len(), 2);
    assert_eq!(wireguard(&lines[0]).allowed_ips, ["10.0.0.0/8"]);
    assert_eq!(wireguard(&lines[1]).host, "two.example");
    assert_eq!(wireguard(&lines[1]).reserved, Some([1, 2, 3]));
}

#[test]
fn a_token_and_a_warp_masque_are_shown_and_refused() {
    let yaml = format!(
        "proxies:\n  - {{name: V4, type: tuic, server: a.example, port: 1, token: {ID}}}\n  \
         - {{name: CF, type: masque, server: a.example, port: 1, private-key: k, public-key: p}}\n"
    );
    let listed = listed(&yaml);
    assert_eq!(listed.len(), 2);
    assert_eq!((listed[0].kind, listed[1].kind), (Kind::Tuic, Kind::Masque));
    for (entry, words) in listed.iter().zip(["version 4", "WARP"]) {
        assert!(!entry.connectable());
        assert!(entry.problem.contains(words), "{}", entry.problem);
    }
    assert_eq!(
        (listed[0].label.as_str(), listed[1].label.as_str()),
        ("V4", "CF")
    );
}

#[test]
fn sing_boxs_outbounds_and_endpoints_are_read() {
    let json = format!(
        r#"{{"outbounds": [
            {{"type": "tuic", "tag": "T", "server": "t.example", "server_port": 443,
              "uuid": "{ID}", "password": "p", "congestion_control": "new_reno",
              "udp_relay_mode": "native", "zero_rtt_handshake": true,
              "tls": {{"enabled": true, "server_name": "s.example", "alpn": "h3", "insecure": true}}}},
            {{"type": "anytls", "tag": "A", "server": "a.example", "server_port": 8443,
              "password": "pw", "tls": {{"enabled": true, "server_name": "s.example",
              "utls": {{"enabled": true, "fingerprint": "chrome"}},
              "reality": {{"enabled": true, "public_key": "PBK", "short_id": "0a"}}}}}},
            {{"type": "anytls", "tag": "no-tls", "server": "a.example", "server_port": 1, "password": "p"}},
            {{"type": "wireguard", "tag": "old", "server": "o.example", "server_port": 2,
              "local_address": ["10.0.0.2/32"], "private_key": "{private}",
              "peer_public_key": "{public}", "reserved": [1, 2, 3], "mtu": 1408}},
            {{"type": "direct", "tag": "direct"}}
          ],
          "endpoints": [
            {{"type": "wireguard", "tag": "new", "address": ["10.0.0.3/32"], "private_key": "{private}",
              "peers": [{{"address": "n.example", "port": 3, "public_key": "{public}",
                          "pre_shared_key": "{psk}", "allowed_ips": ["::/0"],
                          "persistent_keepalive_interval": 5}}]}}
          ]}}"#,
        private = key(1),
        public = key(2),
        psk = key(3),
    );
    let lines = read(&json);
    let names: Vec<&str> = lines.iter().map(NativeLine::label).collect();
    assert_eq!(names, ["T", "A", "old", "new"]);
    let NativeLine::Tuic(tuic) = &lines[0] else {
        panic!("{:?}", lines[0])
    };
    assert_eq!(tuic.congestion.as_deref(), Some("newreno"));
    assert!(tuic.zero_rtt && tuic.insecure);
    let NativeLine::AnyTls(anytls) = &lines[1] else {
        panic!("{:?}", lines[1])
    };
    assert_eq!(anytls.public_key.as_deref(), Some("PBK"));
    assert_eq!(anytls.fingerprint.as_deref(), Some("chrome"));
    let old = wireguard(&lines[2]);
    assert_eq!((old.host.as_str(), old.port), ("o.example", 2));
    assert_eq!((old.reserved, old.mtu), (Some([1, 2, 3]), Some(1408)));
    let new = wireguard(&lines[3]);
    assert_eq!(new.addresses, ["10.0.0.3/32"]);
    assert_eq!(new.preshared_key, Some(key(3)));
    assert_eq!(new.keepalive, Some((5, 5)));
    assert_eq!(new.allowed_ips, ["::/0"]);
}

#[test]
fn a_sing_box_config_of_endpoints_alone_is_a_config() {
    let json = format!(
        r#"{{"endpoints": [{{"type": "wireguard", "tag": "e", "private_key": "{}",
            "peers": [{{"address": "n.example", "port": 3, "public_key": "{}"}}]}}]}}"#,
        key(1),
        key(2)
    );
    assert_eq!(read(&json).len(), 1);
}

#[test]
fn xrays_shapes_and_the_cores_own_are_read() {
    let json = format!(
        r#"{{"remarks": "", "outbounds": [
            {{"protocol": "tuic", "tag": "T", "settings": {{"address": "t.example", "port": 443,
              "uuid": "{ID}", "password": "p", "congestion": "bbr", "udpRelayMode": "quic",
              "zeroRtt": false}},
              "streamSettings": {{"network": "tuic", "security": "tls",
                "tlsSettings": {{"serverName": "s.example", "alpn": ["h3"],
                  "pinnedPeerCertSha256": "ab", "allowInsecure": false}}}}}},
            {{"protocol": "anytls", "tag": "A", "settings": {{"address": "a.example", "port": 443,
              "password": "pw"}}, "streamSettings": {{"network": "raw", "security": "reality",
              "realitySettings": {{"serverName": "s.example", "publicKey": "PBK", "shortId": "0a",
                "fingerprint": "chrome"}}}}}},
            {{"protocol": "wireguard", "tag": "W", "settings": {{"secretKey": "{private}",
              "address": ["10.0.0.2"], "mtu": 1280, "reserved": [1, 2, 3], "remoteDNS": ["9.9.9.9"],
              "peers": [{{"publicKey": "{public}", "endpoint": "[2001:db8::7]:51820",
                          "keepAlive": 10, "allowedIPs": ["0.0.0.0/0"]}}],
              "amnezia": {{"jc": "4", "jmin": 40, "jmax": 70, "h1": "5-9", "i1": "<r 16>"}}}}}},
            {{"protocol": "masque", "tag": "M", "settings": {{"address": "m.example", "port": 443}},
              "streamSettings": {{"network": "masque", "security": "tls",
                "tlsSettings": {{"serverName": "s.example", "alpn": ["h2"]}},
                "masqueSettings": {{"user": "u", "pass": "p:q", "path": "/m", "host": "h.example",
                  "headers": {{"X-A": "1"}}}}}}}}
          ]}}"#,
        private = key(1),
        public = key(2),
    );
    let lines = read(&json);
    let names: Vec<&str> = lines.iter().map(NativeLine::label).collect();
    assert_eq!(names, ["T", "A", "W", "M"]);
    let NativeLine::Tuic(tuic) = &lines[0] else {
        panic!("{:?}", lines[0])
    };
    assert_eq!(tuic.pin.as_deref(), Some("ab"));
    assert_eq!(tuic.udp_relay_mode.as_deref(), Some("quic"));
    let line = wireguard(&lines[2]);
    assert_eq!((line.host.as_str(), line.port), ("2001:db8::7", 51820));
    assert_eq!(line.dns, ["9.9.9.9"]);
    let amnezia = line.amnezia.as_ref().expect("amnezia");
    assert_eq!((amnezia.jc, amnezia.h1.as_deref()), (Some(4), Some("5-9")));
    assert_eq!(amnezia.i1.as_deref(), Some("<r 16>"));
    let NativeLine::Masque(masque) = &lines[3] else {
        panic!("{:?}", lines[3])
    };
    assert_eq!(masque.password.as_deref(), Some("p:q"));
    assert_eq!(masque.path.as_deref(), Some("/m"));
    assert_eq!(masque.authority.as_deref(), Some("h.example"));
    assert_eq!(masque.headers, [("X-A".to_string(), "1".to_string())]);
}

#[test]
fn a_mask_the_server_shares_is_one_no_link_says() {
    let outbound = |mask: &str| {
        format!(
            r#"{{"outbounds": [{{"protocol": "tuic", "settings": {{"address": "a.example",
                "port": 1, "uuid": "{ID}", "password": "p"}},
                "streamSettings": {{"finalmask": {{"udp": [{{"type": "{mask}"}}]}}}}}}]}}"#
        )
    };
    assert_eq!(links_of(&outbound("salamander")), Some(Vec::new()));
    assert_eq!(links_of(&outbound("noise")).map(|l| l.len()), Some(1));
}

#[test]
fn a_chain_and_an_outbound_of_many_peers_are_bounded() {
    let peers: Vec<String> = (1..=500)
        .map(|port| {
            format!(
                r#"{{"publicKey": "{}", "endpoint": "a.example:{port}"}}"#,
                key(2)
            )
        })
        .collect();
    let peers = peers.join(",");
    let json = format!(
        r#"{{"outbounds": [{{"protocol": "wireguard", "settings": {{"secretKey": "{}",
            "peers": [{peers}]}}}},
            {{"protocol": "wireguard", "tag": "hop", "streamSettings": {{"sockopt": {{"dialerProxy": "x"}}}}}}]}}"#,
        key(1)
    );
    // the eight peers the core takes of one outbound, and nothing of a chain
    assert_eq!(links_of(&json).map(|links| links.len()), Some(8));
}

#[test]
fn a_conf_as_a_list_body_is_its_servers_and_no_line_of_it_is_shown() {
    let conf = format!(
        "[Interface]\nPrivateKey = {}\nAddress = 10.0.0.2/32\n\n[Peer]\n# Name = Home\n\
         PublicKey = {}\nEndpoint = w.example:51820\nAllowedIPs = 0.0.0.0/0\n",
        key(1),
        key(2)
    );
    for body in [
        conf.clone(),
        format!("vpn://{}", URL_SAFE_NO_PAD.encode(&conf)),
    ] {
        let entries = listed(&body);
        assert_eq!(entries.len(), 1, "{body}");
        assert_eq!(entries[0].kind, Kind::WireGuard);
        assert_eq!(entries[0].label, "Home");
        assert!(entries[0].connectable());
    }
    // a conf that names no server gives none, not its own lines
    let empty = format!("[Interface]\nPrivateKey = {}\n", key(1));
    assert!(listed(&empty).is_empty());
}

#[test]
fn a_list_of_links_names_each_kind() {
    let body = format!(
        "tuic://{ID}:p@a.example:1#t\nanytls://p@a.example#a\nwg://{private}@a.example:1?publickey={public}#w\n\
         awg://{private}@a.example:1?publickey={public}&jc=3\nmasque://a.example:1#m\n\
         vpn://AAAAAHja#amnezia\ntuic://token@a.example:1\n",
        private = key(1).trim_end_matches('='),
        public = key(2),
    );
    let entries = listed(&body);
    let kinds: Vec<&str> = entries.iter().map(|e| e.kind.name()).collect();
    assert_eq!(
        kinds,
        [
            "tuic",
            "anytls",
            "wireguard",
            "wireguard",
            "masque",
            "unsupported",
            "tuic"
        ]
    );
    assert_eq!(entries[3].label, "a.example");
    assert!(entries[5].problem.contains("vpn:// key"));
    assert_eq!(entries[5].label, "amnezia");
    // a line that is not read is named without what it holds
    assert_eq!(entries[6].label, "tuic://\u{2026}");
}

#[test]
fn hostile_texts_are_an_error_or_nothing_and_never_a_panic() {
    let pieces = [
        "tuic://",
        "anytls://",
        "wireguard://",
        "masque://",
        "vpn://",
        "@",
        ":",
        "[",
        "]",
        "?",
        "#",
        "&",
        "=",
        "%",
        "%2",
        "%ff",
        "é",
        "🙂",
        " ",
        "\u{0}",
        "/",
        "443",
        "a.example",
        "reserved",
        "publickey",
        "i1",
        "[Interface]\n",
        "[Peer]\n",
        "Endpoint",
        "{",
        "}",
        "\"",
    ];
    let mut seed = 0x2545_f491_4f6c_dd1du64;
    let mut next = || {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        seed
    };
    for _ in 0..20_000 {
        let text: String = (0..next() % 12)
            .map(|_| pieces[next() as usize % pieces.len()])
            .collect();
        let _ = parse_native(&text);
        let _ = links_of(&text);
        let _ = listed(&text);
    }
}

/// What a running connection is compared by after a list is fetched again.
#[test]
fn a_connection_is_the_servers_and_the_credentials_and_not_the_name() {
    let of = |link: String| connection_of(&link).expect("a connection");
    let wireguard = |port: u16, tail: &str| {
        of(format!(
            "wg://{}@a.example:{port}?publickey={}{tail}",
            key(1).trim_end_matches('='),
            key(2).trim_end_matches('=')
        ))
    };
    for (one, same, other) in [
        (
            of(format!("tuic://{ID}:p@a.example:1?sni=a#one")),
            of(format!("tuic://{ID}:p@a.example:1?sni=b#two")),
            of(format!("tuic://{ID}:q@a.example:1#one")),
        ),
        (
            of("anytls://p@a.example:1?sni=a#one".to_string()),
            of("anytls://p@a.example:1?fp=qq#two".to_string()),
            of("anytls://p@b.example:1#one".to_string()),
        ),
        (
            wireguard(1, "#one"),
            wireguard(1, "&keepalive=5#two"),
            wireguard(1, "&jc=3#one"),
        ),
        (
            of("masque://u:p@a.example:1#one".to_string()),
            of("masque://u:p@a.example:1?sni=b#two".to_string()),
            of("masque://u:p@a.example:1?alpn=h2#one".to_string()),
        ),
    ] {
        assert_eq!(one, same);
        assert_ne!(one, other);
    }
    assert_eq!(connection_of("tuic://token@a.example:1"), None);
}

fn file_link(conf: &str) -> String {
    format!("amneziawg://{}", URL_SAFE_NO_PAD.encode(conf))
}

fn tunnel_conf() -> String {
    format!(
        "[Interface]\nPrivateKey = {}\nAddress = 10.8.0.2/32\nJc = 4\n\
         [Peer]\nPublicKey = {}\nEndpoint = 198.51.100.7:51820\n",
        key(1),
        key(2)
    )
}

#[test]
fn one_link_that_is_a_file_is_the_server_of_the_file() {
    let link = format!("{}#My%20server", file_link(&tunnel_conf()));
    let line = parse_native(&link).expect("a link").expect("a line");
    let line = wireguard(&line);
    assert_eq!(line.label, "My server");
    assert_eq!((line.host.as_str(), line.port), ("198.51.100.7", 51820));
    assert_eq!(line.amnezia.as_ref().and_then(|a| a.jc), Some(4));
}

#[test]
fn servers_that_cannot_be_dialled_are_not_taken_for_one() {
    let broken = "wireguard://short@198.51.100.7:1?publickey=x";
    assert_eq!(listed(&format!("{broken}#a\n{broken}#b\n")).len(), 2);
}

#[test]
fn a_server_written_twice_does_not_count_against_the_limit() {
    let (private, public) = (key(1).replace('=', "%3D"), key(2).replace('=', "%3D"));
    let body: String = (1..=1500)
        .map(|n| {
            let line = format!("wireguard://{private}@h{n}.example:1?publickey={public}");
            format!("{line}#a\n{line}#b\n")
        })
        .collect();
    let held = format!("{body}{}\n", file_link(&tunnel_conf()));
    assert_eq!(listed(&held).len(), 1501);
}

#[test]
fn a_config_that_names_a_server_twice_gives_it_once() {
    let peer = format!(
        "[Peer]\nPublicKey = {}\nEndpoint = 198.51.100.7:51820\n",
        key(2)
    );
    let conf = format!("[Interface]\nPrivateKey = {}\n{peer}{peer}", key(1));
    assert_eq!(listed(&conf).len(), 1);
}
