//! What a `vpn://` key of AmneziaVPN's own holds: the JSON its app keeps of a
//! server, packed the way Qt packs (four bytes of length, then a zlib stream)
//! or as it is. Its `containers` are the ways to the server, and each that
//! another app can take has the client's whole config in it: a `.conf` for
//! WireGuard and AmneziaWG, a config of Xray's for the rest. A key of Amnezia's
//! own service has none, for only its app is let in there.

use serde_json::{Map, Value};

use crate::configs::{self, obj, text};
use crate::inflate;
use crate::text::{MAX_LIST_SERVERS, MAX_MADE_LINKS};
use crate::wgconf::links_of_conf;

type Object = Map<String, Value>;

/// The names the containers keep a client's config under: JSON with a `.conf`
/// in it, or Xray's own.
const CONF: [&str; 2] = ["awg", "wireguard"];
const XRAY: [&str; 2] = ["xray", "ssxray"];

/// The longest resolver a key names: an address, with room to spare.
const MAX_RESOLVER: usize = 64;
/// The longest name of a server: each way to it is listed under it.
const MAX_NAME: usize = 200;

/// The bytes of a key as they were before they were packed; what was unpacked
/// is taken off `left`.
pub(crate) fn unpacked(bytes: Vec<u8>, left: &mut usize) -> Vec<u8> {
    let stream = bytes
        .get(4..)
        .and_then(|stream| inflate::zlib(stream, left));
    stream.unwrap_or(bytes)
}

fn object(text: &str) -> Option<Object> {
    let framed = text.trim_start().starts_with('{');
    match framed.then(|| serde_json::from_str(text)) {
        Some(Ok(Value::Object(object))) => Some(object),
        _ => None,
    }
}

/// Whether `key` is one of Amnezia's own service.
pub(crate) fn of_the_service(key: &str) -> bool {
    let names = ["api_config", "api_endpoint", "auth_data"];
    object(key).is_some_and(|server| names.iter().any(|name| server.contains_key(*name)))
}

/// The links of the servers in `key`, the way its person uses first; none when
/// it is no such JSON. `name` is used where it has none of its own.
pub(crate) fn links(key: &str, name: &str) -> Option<Vec<String>> {
    let server = object(key)?;
    let ways = server.get("containers")?.as_array();
    let said = [
        text(&server, "description"),
        name.to_string(),
        text(&server, "hostName"),
    ];
    let said = said
        .into_iter()
        .find(|name| !name.is_empty() && name.chars().count() <= MAX_NAME)
        .unwrap_or_default();
    // The resolvers are the app's own choice, which a `.conf` inside a key
    // leaves open, as often as it likes.
    let resolvers = ["dns1", "dns2"].map(|key| {
        let mut said = text(&server, key);
        if said.len() > MAX_RESOLVER {
            said.clear();
        }
        said
    });
    let used = text(&server, "defaultContainer");
    let mut ways: Vec<&Object> = ways
        .into_iter()
        .flatten()
        .filter_map(Value::as_object)
        .take(MAX_LIST_SERVERS)
        .collect();
    ways.sort_by_key(|way| text(way, "container") != used);
    let mut length = 0;
    let links = ways
        .iter()
        .filter_map(|way| {
            let config = |names: [&str; 2]| {
                let configs = names.map(|name| text(obj(way, name), "last_config"));
                configs.into_iter().find(|config| !config.is_empty())
            };
            match config(CONF) {
                Some(config) => conf_links(&config, &resolvers, &said),
                None => xray_links(&config(XRAY)?, &said),
            }
        })
        .flatten()
        .take(MAX_LIST_SERVERS)
        .take_while(|link| {
            length += link.len();
            length <= MAX_MADE_LINKS
        });
    Some(links.collect())
}

fn conf_links(config: &str, [dns1, dns2]: &[String; 2], name: &str) -> Option<Vec<String>> {
    let conf = object(config).map_or_else(|| config.to_string(), |held| text(&held, "config"));
    let conf = conf
        .replace("$PRIMARY_DNS", dns1)
        .replace("$SECONDARY_DNS", dns2);
    links_of_conf(&conf, name)
}

fn xray_links(config: &str, name: &str) -> Option<Vec<String>> {
    let written = object(config)?;
    let mut own = match written.contains_key("outbounds") {
        true => written,
        false => object(&text(&written, "config"))?,
    };
    own.insert("remarks".into(), name.into());
    configs::links_of(&Value::Object(own).to_string())
}

#[cfg(test)]
mod tests {
    use crate::wgconf::{links_of_vpn, VPN_NO_CONFIG, VPN_OF_THE_SERVICE};
    use crate::wireguard::parse_wireguard;
    use crate::{decode_body, entries, parse_vless};
    use base64::engine::general_purpose::URL_SAFE_NO_PAD;
    use base64::Engine;
    use serde_json::json;

    /// A server with three ways to it: OpenVPN, Xray and the one in use,
    /// AmneziaWG as the app sets it up today. The keys are bytes of 1 to 4. The
    /// app's own test has the same (`AmneziaKeyTest`).
    const SHARED: &str = "\
        vpn://AAAIJnjajRVrb-I48K9Eo_2YUOfFI1pWYttK5ap2ubIf7lSjyiQD9TXYkWNeV-W_n8YBWqRWV1Dkeb88nn\
        mFXCsrpEJTQ_b4-oZCBmKl8F8pAl2h2lQKfDhC2SuUorZPuVYLuYQMXjm0MIeMQ15KVJZzZXClLXoRizusE4ZxZ8\
        ChgabxP3a0M2IPPrjjIxdSzfVaFTWnUDmUsraonMcw6nUY-eDgc6i0sRyykPVZn1Cjrc516SRrnb_UTqpGa6Vakr\
        VXDuui4pBZs8ammfkcSr1sGaVelrjBVhuN0YZD43PQa3sWzZmXTYn1R142Cnf2oCCKwjipjMNZhd4ySJLY57Cu0R\
        y9oMrNvrJSt3krrdApLEq9dZSdLevAVGYXbGTtxHwOsnA8xljIIhYHLGFpwLqsF7A-GwRMsDnLWcGQLTg0s2ZGCd\
        bWoFhNz-JXaLfavDhrNq-ccYOilHZ_LriQaommMlLZtiWejV61oVbreSnzW9w7xmg5vvzid6in2aC5F2Qs47Ddbj\
        u4E6uqxE6uV63IszZ2fEhZhPOWWMkCzV-O2F5gjfnaSNuGcUiCQ9PMGvDdBUAGSRKDD9YIVRPlyV0yZJT7520sts\
        sIfBDb5f89lMexsmgWIscZ52rUNoQ39ELW6XfCTnQRR5yrq_upN_S-TR7Gd6OHv5-u7qe-9216ffnr_uqAc64mRm\
        6ExVvce0Nv9Of1zy9-Q87VH7k39FICVlI59w4WOyITPA29oTfoExR5Q68bEhR7Qy-h-KaJN_SiHufqhuTCKE7Sbi\
        -gc9B3ZFKKWjKhpBm_oYkzdETHZOO78aIf3-ce2_XTPnN9237tr9sddONu3l300m7C4m7cXXQLdpLLGcvf64QsFY\
        yxJCnSftyLez_IDcVEZ3w4k8OZtucNigLNxGiLOT23trA_v15ZKuylVhaVnYiikGo5KgpJploHD_iC-9HCovktV-\
        iqzoIwYkcWUfXaUqmCniP-g7k9U0hZEPZJ4RaxEqXc4JtSGoR0o3didyNUUT-LFxxZi6vKugZLg9aTUIVe_TZClm\
        iIoRU1nKzFvMRLrV8knqicq8cJoqFWnRzfMDXb11_w0DUq1s_CYHHQ3t5dffEj7VFZ6i0W4wmFxdzMZxfM97Lsgv\
        K5VkWlpaICvBupWTxIQ-rUCZraLQ17qpjrzCAmZTcnnnVtT9Plk7HszPnHPfckq3YHHR4trbjTAHGihB62w9OGQt\
        CKWJ3ww9myLmi2zHwocCHWpb38fMQUWOdGunUAGdztvXY6EkfVIWQQdty_JUSO4NYk-LDQZiXsWzyRf8odsveZQ_\
        Mfc5uMGQ";
    /// A key of Amnezia's own service.
    const SERVICE: &str = "\
        vpn://AAAAy3icbc0xDsIwDIXhq6A3h4UxGztC3CCKUlMsSBw5CVCq3h2FSp0Y7f9J3wyf2QVJVx5hZxTSJwdyWa\
        VKkAcs_GuE2UKdMvVnTPRhv89KkVuEQSukLkhLVScXZOir8wmLgW_15gZffQc6d6cJFu_eVtk9SQtLgj0YDFSCcq\
        6_G8cV2l02KPlIf8LyBf5mR88=";

    #[test]
    fn a_server_is_read_the_way_in_use_first() {
        let links = links_of_vpn(SHARED).expect("links");
        assert_eq!(links.len(), 2, "{links:?}");
        let line = parse_wireguard(&links[0]).expect("a line");
        assert_eq!(line.label, "My server");
        assert_eq!((line.host.as_str(), line.port), ("203.0.113.9", 39512));
        assert_eq!(line.addresses, ["10.8.1.2/32"]);
        assert_eq!(line.dns, ["1.1.1.1", "1.0.0.1"]);
        assert_eq!(line.keepalive, Some((22, 30)));
        let amnezia = line.amnezia.expect("amnezia");
        assert_eq!((amnezia.jc, amnezia.s4), (Some(5), Some(27)));
        assert_eq!(amnezia.h1.as_deref(), Some("1234567-1234987"));
        assert_eq!(
            amnezia.header_protection_key.as_deref(),
            Some("BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=")
        );
        assert_eq!(amnezia.max_handshake_attempts.as_deref(), Some("15-20"));
        assert_eq!(amnezia.content_padding_addition, None);
        assert!(amnezia.random_trailers && amnezia.disable_cookies);
        let line = parse_vless(&links[1]).expect("a line");
        assert_eq!(line.label, "My server");
        assert_eq!((line.host.as_str(), line.port), ("203.0.113.9", 443));
        assert_eq!(line.sni, "www.example.com");
    }

    #[test]
    fn a_list_shows_every_way() {
        let listed = entries("", &decode_body(format!("{SHARED}\n").as_bytes()));
        let labels: Vec<&str> = listed.iter().map(|entry| entry.label.as_str()).collect();
        assert_eq!(labels, ["My server", "My server"]);
        assert!(listed.iter().all(|entry| entry.connectable()));
    }

    #[test]
    fn a_key_that_is_not_packed_is_read_the_same() {
        let bytes = URL_SAFE_NO_PAD
            .decode(SHARED.trim_start_matches("vpn://"))
            .expect("base64");
        let text = super::unpacked(bytes, &mut (1 << 20));
        assert_eq!(text.first(), Some(&b'{'));
        let plain = format!("vpn://{}", URL_SAFE_NO_PAD.encode(text));
        assert_eq!(links_of_vpn(&plain), links_of_vpn(SHARED));
    }

    #[test]
    fn a_key_with_no_server_in_it_says_so() {
        assert_eq!(links_of_vpn(SERVICE), Err(VPN_OF_THE_SERVICE));
        // cut short, it is no key either
        for cut in [1, 5, 40, 400] {
            let short = &SHARED[..SHARED.len() - cut];
            assert_eq!(links_of_vpn(short), Err(VPN_NO_CONFIG), "{cut}");
        }
    }
    fn key(server: &serde_json::Value) -> String {
        format!("vpn://{}", URL_SAFE_NO_PAD.encode(server.to_string()))
    }

    #[test]
    fn a_resolver_is_no_longer_than_an_address() {
        let conf = format!(
            "[Interface]\nDNS = $PRIMARY_DNS, $SECONDARY_DNS\n[Peer]\nEndpoint = a.example:1\n{}",
            "# $PRIMARY_DNS\n".repeat(1000)
        );
        let of = |dns: &str| {
            let ways = json!([{"container": "awg", "awg": {"last_config": conf}}]);
            links_of_vpn(&key(
                &json!({"dns1": dns, "dns2": "1.0.0.1", "containers": ways}),
            ))
        };
        let links = of("2001:db8::1").expect("links");
        assert!(
            links[0].contains("dns=2001%3Adb8%3A%3A1%2C%201.0.0.1"),
            "{links:?}"
        );
        let links = of(&"1".repeat(60_000)).expect("a server with a resolver less");
        assert!(links[0].contains("dns=%2C%201.0.0.1"), "{links:?}");
    }

    #[test]
    fn what_the_ways_of_a_key_say_together_is_bounded() {
        let conf = format!(
            "[Interface]\nI1={}\n{}",
            "a".repeat(8000),
            "[Peer]\nEndpoint=a:1\n".repeat(500)
        );
        let way = json!({"container": "awg", "awg": {"last_config": conf}});
        let links = links_of_vpn(&key(&json!({"containers": vec![way; 6]}))).expect("links");
        let length = links.iter().map(String::len).sum::<usize>();
        assert!(length <= 8 << 20, "{length} bytes");
        assert!(links.len() > 500);
    }
}
