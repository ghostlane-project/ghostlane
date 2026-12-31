//! TUIC, AnyTLS, WireGuard and MASQUE: the outbound each writes, byte for
//! byte, what each is refused for, and how a server named by a hostname is
//! pinned.

use std::collections::BTreeMap;

use coreconfig::lines;
use coreconfig::{
    build, pin_host, refusal, Amnezia, AnyTls, Keepalive, Masque, RealityKeys, SocksLogin, Spec,
    Tls, Tuic, WireGuard, DEFAULT_SOCKS_PORT,
};

const ID: &str = "00010203-0405-0607-0809-0a0b0c0d0e0f";
const PIN: &str = "9bd53457e30acfb2356c8ea28edb9f952e0601f56a1aa3701a5b4ea278a111f8";
/// 32 bytes of 1 and of 2.
const PRIVATE: &str = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";
const PUBLIC: &str = "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=";

fn tls() -> Tls {
    Tls {
        sni: String::new(),
        insecure: false,
        fingerprint: None,
        alpn: Vec::new(),
        pin: None,
        verify_name: None,
    }
}

fn tuic() -> Tuic {
    Tuic {
        uuid: ID.to_string(),
        password: "pw".to_string(),
        host: "203.0.113.7".to_string(),
        port: 443,
        tls: tls(),
        congestion: None,
        udp_relay_mode: None,
        zero_rtt: false,
        tag: "t".to_string(),
    }
}

fn anytls() -> AnyTls {
    AnyTls {
        password: "pw".to_string(),
        host: "203.0.113.7".to_string(),
        port: 443,
        tls: tls(),
        reality: None,
        tag: "a".to_string(),
    }
}

fn wireguard() -> WireGuard {
    WireGuard {
        secret_key: PRIVATE.to_string(),
        host: "203.0.113.7".to_string(),
        port: 51820,
        public_key: PUBLIC.to_string(),
        preshared_key: None,
        addresses: Vec::new(),
        allowed_ips: Vec::new(),
        keepalive: None,
        mtu: None,
        reserved: None,
        dns: Vec::new(),
        amnezia: None,
        tag: "w".to_string(),
    }
}

fn masque() -> Masque {
    Masque {
        host: "203.0.113.7".to_string(),
        port: 443,
        tls: tls(),
        path: None,
        authority: None,
        user: None,
        password: None,
        headers: BTreeMap::new(),
        tag: "m".to_string(),
    }
}

/// The line's outbound of the config, as written.
fn outbound(spec: &Spec) -> String {
    let login = SocksLogin::new("user", "password");
    let config = build(spec, &login, DEFAULT_SOCKS_PORT, false).expect("a config");
    let from = config
        .find(r#"{"tag":"out","#)
        .expect("the line's outbound");
    let to = config
        .find(r#",{"tag":"dns-out""#)
        .expect("the dns outbound");
    config[from..to].to_string()
}

#[test]
fn a_tuic_line_is_written_with_only_what_the_link_says() {
    assert_eq!(
        outbound(&Spec::Tuic(tuic())),
        format!(
            r#"{{"tag":"out","protocol":"tuic","settings":{{"address":"203.0.113.7","port":443,"uuid":"{ID}","password":"pw"}},"streamSettings":{{"network":"tuic","security":"tls","tlsSettings":{{}}}}}}"#
        )
    );
    let full = Tuic {
        tls: Tls {
            sni: "s.example".to_string(),
            insecure: true,
            alpn: vec!["h3".to_string()],
            ..tls()
        },
        congestion: Some("cubic".to_string()),
        udp_relay_mode: Some("quic".to_string()),
        zero_rtt: true,
        ..tuic()
    };
    assert_eq!(
        outbound(&Spec::Tuic(full.clone())),
        format!(
            r#"{{"tag":"out","protocol":"tuic","settings":{{"address":"203.0.113.7","port":443,"uuid":"{ID}","password":"pw","congestion":"cubic","udpRelayMode":"quic","zeroRtt":true}},"streamSettings":{{"network":"tuic","security":"tls","tlsSettings":{{"serverName":"s.example","allowInsecure":true,"alpn":["h3"]}}}}}}"#
        )
    );
    // a pin checks the certificate instead of the waiver
    let pinned = Tuic {
        tls: Tls {
            pin: Some(PIN.to_uppercase()),
            ..full.tls.clone()
        },
        ..full
    };
    let written = outbound(&Spec::Tuic(pinned));
    assert!(written.contains(&format!(r#""pinnedPeerCertSha256":"{PIN}""#)));
    assert!(!written.contains("allowInsecure"));
}

#[test]
fn an_anytls_line_is_written_over_tls_and_over_reality() {
    let over_tls = AnyTls {
        tls: Tls {
            sni: "s.example".to_string(),
            alpn: vec!["h2".to_string()],
            ..tls()
        },
        ..anytls()
    };
    assert_eq!(
        outbound(&Spec::AnyTls(over_tls)),
        r#"{"tag":"out","protocol":"anytls","settings":{"address":"203.0.113.7","port":443,"password":"pw"},"streamSettings":{"network":"raw","security":"tls","tlsSettings":{"serverName":"s.example","fingerprint":"chrome","alpn":["h2"]}}}"#
    );
    let over_reality = AnyTls {
        tls: Tls {
            sni: "s.example".to_string(),
            fingerprint: Some("android".to_string()),
            ..tls()
        },
        reality: Some(RealityKeys {
            public_key: "PBK".to_string(),
            short_id: "0a".to_string(),
            spider_x: Some("/x".to_string()),
            mldsa65_verify: None,
        }),
        ..anytls()
    };
    assert_eq!(
        outbound(&Spec::AnyTls(over_reality)),
        r#"{"tag":"out","protocol":"anytls","settings":{"address":"203.0.113.7","port":443,"password":"pw"},"streamSettings":{"network":"raw","security":"reality","realitySettings":{"serverName":"s.example","fingerprint":"chrome","publicKey":"PBK","shortId":"0a","spiderX":"/x"}}}"#
    );
}

#[test]
fn a_wireguard_line_has_no_stream_settings() {
    assert_eq!(
        outbound(&Spec::WireGuard(wireguard())),
        format!(
            r#"{{"tag":"out","protocol":"wireguard","settings":{{"secretKey":"{PRIVATE}","peers":[{{"publicKey":"{PUBLIC}","endpoint":"203.0.113.7:51820"}}]}}}}"#
        )
    );
    let full = WireGuard {
        host: "2001:db8::7".to_string(),
        preshared_key: Some(PUBLIC.to_string()),
        addresses: vec!["10.0.0.2/32".to_string(), "fd00::2/128".to_string()],
        allowed_ips: vec!["0.0.0.0/0".to_string()],
        keepalive: Some(Keepalive::Seconds(25)),
        mtu: Some(1380),
        reserved: Some(vec![1, 2, 3]),
        dns: vec!["9.9.9.9".to_string()],
        amnezia: Some(Amnezia {
            jc: Some(4),
            jmin: Some(40),
            jmax: Some(70),
            s1: Some(0),
            h1: Some("5-9".to_string()),
            i1: Some("<r 16>".to_string()),
            ..Amnezia::default()
        }),
        ..wireguard()
    };
    assert_eq!(
        outbound(&Spec::WireGuard(full)),
        format!(
            r#"{{"tag":"out","protocol":"wireguard","settings":{{"secretKey":"{PRIVATE}","address":["10.0.0.2/32","fd00::2/128"],"peers":[{{"publicKey":"{PUBLIC}","preSharedKey":"{PUBLIC}","endpoint":"[2001:db8::7]:51820","keepAlive":25,"allowedIPs":["0.0.0.0/0"]}}],"mtu":1380,"reserved":[1,2,3],"remoteDNS":["9.9.9.9"],"amnezia":{{"jc":4,"jmin":40,"jmax":70,"s1":0,"h1":"5-9","i1":"<r 16>"}}}}}}"#
        )
    );
    // The third version alone makes the line AmneziaWG's.
    let third = WireGuard {
        keepalive: Some(Keepalive::Range("22-30".to_string())),
        amnezia: Some(Amnezia {
            rekey_timeout: Some("3-7".to_string()),
            random_trailers: true,
            ..Amnezia::default()
        }),
        ..wireguard()
    };
    assert_eq!(
        outbound(&Spec::WireGuard(third)),
        format!(
            r#"{{"tag":"out","protocol":"wireguard","settings":{{"secretKey":"{PRIVATE}","peers":[{{"publicKey":"{PUBLIC}","endpoint":"203.0.113.7:51820","keepAlive":"22-30"}}],"amnezia":{{"rekeyTimeout":"3-7","randomTrailers":true}}}}}}"#
        )
    );
}

#[test]
fn a_masque_line_has_settings_of_its_own_only_when_the_link_says_some() {
    assert_eq!(
        outbound(&Spec::Masque(masque())),
        r#"{"tag":"out","protocol":"masque","settings":{"address":"203.0.113.7","port":443},"streamSettings":{"network":"masque","security":"tls","tlsSettings":{}}}"#
    );
    let full = Masque {
        tls: Tls {
            sni: "s.example".to_string(),
            alpn: vec!["h2".to_string()],
            ..tls()
        },
        path: Some("/m".to_string()),
        authority: Some("h.example".to_string()),
        user: Some("u".to_string()),
        password: Some("p".to_string()),
        headers: BTreeMap::from([("X-A".to_string(), "1".to_string())]),
        ..masque()
    };
    assert_eq!(
        outbound(&Spec::Masque(full)),
        r#"{"tag":"out","protocol":"masque","settings":{"address":"203.0.113.7","port":443},"streamSettings":{"network":"masque","security":"tls","tlsSettings":{"serverName":"s.example","alpn":["h2"]},"masqueSettings":{"path":"/m","host":"h.example","user":"u","pass":"p","headers":{"X-A":"1"}}}}"#
    );
}

#[test]
fn each_kind_is_found_by_its_shape() {
    let shape = |spec: Spec| {
        let line = lines::of(&spec).expect("a kind");
        (line.name(), line.shape(&spec).expect("a shape"))
    };
    assert_eq!(shape(Spec::Tuic(tuic())), ("Tuic", "tuic"));
    assert_eq!(shape(Spec::AnyTls(anytls())), ("AnyTls", "anytls"));
    let reality = AnyTls {
        reality: Some(RealityKeys {
            public_key: "k".to_string(),
            short_id: String::new(),
            spider_x: None,
            mldsa65_verify: None,
        }),
        ..anytls()
    };
    assert_eq!(shape(Spec::AnyTls(reality)), ("AnyTls", "anytls-reality"));
    assert_eq!(
        shape(Spec::WireGuard(wireguard())),
        ("WireGuard", "wireguard")
    );
    let amnezia = |values| {
        Spec::WireGuard(WireGuard {
            amnezia: Some(values),
            ..wireguard()
        })
    };
    let junk = Amnezia {
        jc: Some(4),
        ..Amnezia::default()
    };
    assert_eq!(shape(amnezia(junk)), ("WireGuard", "amneziawg"));
    // WireGuard's own message types and sizes without a count change nothing
    let own = Amnezia {
        jmin: Some(40),
        h1: Some("1".to_string()),
        ..Amnezia::default()
    };
    assert_eq!(shape(amnezia(own.clone())), ("WireGuard", "wireguard"));
    assert!(!outbound(&amnezia(own)).contains("amnezia"));
    assert_eq!(shape(Spec::Masque(masque())), ("Masque", "masque"));
}

#[test]
fn what_the_core_would_refuse_is_refused_in_words_without_secrets() {
    let long = "x".repeat(4097);
    let reality = |insecure, sni: &str| AnyTls {
        tls: Tls {
            insecure,
            sni: sni.to_string(),
            ..tls()
        },
        reality: Some(RealityKeys {
            public_key: "k".to_string(),
            short_id: String::new(),
            spider_x: None,
            mldsa65_verify: None,
        }),
        ..anytls()
    };
    let bad_tls = || Tls {
        pin: Some("zz".to_string()),
        ..tls()
    };
    let mitm = || Tls {
        sni: "fromMitm".to_string(),
        ..tls()
    };
    let cases: Vec<(Spec, &str)> = vec![
        (
            Spec::Tuic(Tuic {
                uuid: "u".into(),
                ..tuic()
            }),
            "UUID",
        ),
        (
            Spec::Tuic(Tuic {
                password: long.clone(),
                ..tuic()
            }),
            "password",
        ),
        (Spec::Tuic(Tuic { port: 0, ..tuic() }), "port"),
        (
            Spec::Tuic(Tuic {
                congestion: Some("x".into()),
                ..tuic()
            }),
            "congestion",
        ),
        (
            Spec::Tuic(Tuic {
                udp_relay_mode: Some("x".into()),
                ..tuic()
            }),
            "relay mode",
        ),
        (
            Spec::Tuic(Tuic {
                tls: bad_tls(),
                ..tuic()
            }),
            "pin",
        ),
        (
            Spec::Tuic(Tuic {
                tls: mitm(),
                ..tuic()
            }),
            "fromMitm",
        ),
        (
            Spec::Tuic(Tuic {
                host: "a.example".into(),
                ..tuic()
            }),
            "hostname",
        ),
        (
            Spec::AnyTls(AnyTls {
                password: String::new(),
                ..anytls()
            }),
            "password",
        ),
        (
            Spec::AnyTls(AnyTls {
                port: 70_000,
                ..anytls()
            }),
            "port",
        ),
        (
            Spec::AnyTls(AnyTls {
                tls: bad_tls(),
                ..anytls()
            }),
            "pin",
        ),
        (
            Spec::AnyTls(AnyTls {
                tls: mitm(),
                ..anytls()
            }),
            "fromMitm",
        ),
        (
            Spec::AnyTls(reality(true, "s.example")),
            "certificate checks",
        ),
        (Spec::AnyTls(reality(false, " ")), "no server name"),
        (
            Spec::AnyTls(AnyTls {
                reality: Some(RealityKeys {
                    public_key: String::new(),
                    short_id: String::new(),
                    spider_x: None,
                    mldsa65_verify: None,
                }),
                ..anytls()
            }),
            "no public key",
        ),
        (
            Spec::WireGuard(WireGuard {
                secret_key: "k".into(),
                ..wireguard()
            }),
            "key",
        ),
        (
            Spec::WireGuard(WireGuard {
                preshared_key: Some("k".into()),
                ..wireguard()
            }),
            "key",
        ),
        (
            Spec::WireGuard(WireGuard {
                port: 0,
                ..wireguard()
            }),
            "port",
        ),
        (
            Spec::WireGuard(WireGuard {
                addresses: vec!["10.0.0.1".into(), "10.0.0.2".into()],
                ..wireguard()
            }),
            "addresses",
        ),
        (
            Spec::WireGuard(WireGuard {
                addresses: vec!["x".into()],
                ..wireguard()
            }),
            "addresses",
        ),
        (
            Spec::WireGuard(WireGuard {
                allowed_ips: vec!["10.0.0.0/8".into(); 257],
                ..wireguard()
            }),
            "ranges",
        ),
        (
            Spec::WireGuard(WireGuard {
                mtu: Some(1500),
                ..wireguard()
            }),
            "MTU",
        ),
        (
            Spec::WireGuard(WireGuard {
                reserved: Some(vec![1, 2]),
                ..wireguard()
            }),
            "reserved",
        ),
        (
            Spec::WireGuard(WireGuard {
                reserved: Some(vec![1, 2, 256]),
                ..wireguard()
            }),
            "reserved",
        ),
        (
            Spec::WireGuard(WireGuard {
                dns: vec!["9.9.9.9".into(); 9],
                ..wireguard()
            }),
            "resolvers",
        ),
        (
            Spec::Masque(Masque {
                port: 0,
                ..masque()
            }),
            "port",
        ),
        (
            Spec::Masque(Masque {
                user: Some("a:b".into()),
                ..masque()
            }),
            "':'",
        ),
        (
            Spec::Masque(Masque {
                path: Some("x".into()),
                ..masque()
            }),
            "path",
        ),
        (
            Spec::Masque(Masque {
                path: Some("/{user}".into()),
                ..masque()
            }),
            "path",
        ),
        (
            Spec::Masque(Masque {
                authority: Some("a/b".into()),
                ..masque()
            }),
            "host",
        ),
        (
            Spec::Masque(Masque {
                headers: BTreeMap::from([("a b".into(), "x".into())]),
                ..masque()
            }),
            "headers",
        ),
        (
            Spec::Masque(Masque {
                headers: BTreeMap::from([("a".into(), "x\r\ny".into())]),
                ..masque()
            }),
            "headers",
        ),
        (
            Spec::Masque(Masque {
                user: Some("u".into()),
                headers: BTreeMap::from([("Authorization".into(), "x".into())]),
                ..masque()
            }),
            "headers",
        ),
        (
            Spec::Masque(Masque {
                headers: BTreeMap::from([("Host".into(), "x".into())]),
                ..masque()
            }),
            "headers",
        ),
        (
            Spec::Masque(Masque {
                tls: bad_tls(),
                ..masque()
            }),
            "pin",
        ),
        (
            Spec::Masque(Masque {
                tls: mitm(),
                ..masque()
            }),
            "fromMitm",
        ),
    ];
    for (spec, word) in cases {
        let why = refusal(&spec).unwrap_or_else(|| panic!("taken: {spec:?}"));
        assert!(why.contains(word), "{word}: {why}");
        assert!(!why.contains(PRIVATE) && !why.contains(ID), "{why}");
    }
}

#[test]
fn a_server_named_by_a_hostname_is_pinned_and_keeps_its_name() {
    let named = "vpn.example";
    let pinned = |spec: Spec| pin_host(&spec, "203.0.113.9");
    for spec in [
        Spec::Tuic(Tuic {
            host: named.into(),
            ..tuic()
        }),
        Spec::AnyTls(AnyTls {
            host: named.into(),
            ..anytls()
        }),
        Spec::Masque(Masque {
            host: named.into(),
            ..masque()
        }),
    ] {
        let spec = pinned(spec);
        assert_eq!(spec.host(), "203.0.113.9");
        let written = outbound(&spec);
        assert!(
            written.contains(r#""serverName":"vpn.example""#),
            "{written}"
        );
    }
    let spec = pinned(Spec::WireGuard(WireGuard {
        host: named.into(),
        ..wireguard()
    }));
    assert!(outbound(&spec).contains(r#""endpoint":"203.0.113.9:51820""#));
}

#[test]
fn a_spec_is_kept_as_json_and_read_again() {
    for spec in [
        Spec::Tuic(tuic()),
        Spec::AnyTls(anytls()),
        Spec::WireGuard(WireGuard {
            amnezia: Some(Amnezia {
                jc: Some(1),
                ..Amnezia::default()
            }),
            ..wireguard()
        }),
        Spec::Masque(masque()),
    ] {
        let json = serde_json::to_string(&spec).expect("JSON");
        let read: Spec = serde_json::from_str(&json).expect("a spec");
        assert_eq!(read, spec);
    }
}
