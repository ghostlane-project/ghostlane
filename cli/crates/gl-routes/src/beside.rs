//! What the routes cannot hold, held by an nft table of ours.
//!
//! A socket bound to the host's address or to an interface is not sent into
//! the tun by the rules: the first is let by the rule that keeps inbound
//! services answering, the second passes every route on another device. The
//! table refuses what such a socket starts towards the outside: a connection
//! (a TCP SYN), a datagram nobody sent first, an echo request. The replies of
//! accepted connections, the local network and the daemon's own user pass.
//!
//! The kill switch's table also holds ports 53 and 853 to loopback and the
//! tun, as the tun's does once names are asked through it, so that the local network's router is not asked for names while no
//! line stands, by a program or by a resolver that binds to the link.

use std::io::Write as _;
use std::process::{Command, Stdio};

/// The table that stands with the tun's rules.
pub const TUN_TABLE: &str = "ghostlane_tun";
/// The table that stands with the kill switch.
pub const KILL_SWITCH_TABLE_NAME: &str = "ghostlane_ks";

/// Private, link-local and multicast: what stays reachable on the way out.
pub const LOCAL_V4: [&str; 6] = [
    "10.0.0.0/8",
    "172.16.0.0/12",
    "192.168.0.0/16",
    "169.254.0.0/16",
    "224.0.0.0/4",
    "255.255.255.255/32",
];
pub const LOCAL_V6: [&str; 3] = ["fc00::/7", "fe80::/10", "ff00::/8"];

/// The text `nft -f -` is given: `table` replaced in one transaction. With
/// `names`, ports 53 and 853 are refused too, forwarded ones included.
pub fn ruleset(table: &str, uid: u32, tun: &str, names: bool) -> String {
    let v4 = LOCAL_V4.join(", ");
    let v6 = LOCAL_V6.join(", ");
    let through = format!("oifname \"lo\" accept\n    oifname \"{tun}\" accept");
    let refuse_names = "meta l4proto { tcp, udp } th dport { 53, 853 } reject";
    let (names_out, forward) = if names {
        (
            format!("{refuse_names}\n    "),
            format!(
                "  chain forward {{\n    type filter hook forward priority 0; policy accept;\n    {through}\n    {refuse_names}\n  }}\n"
            ),
        )
    } else {
        (String::new(), String::new())
    };
    format!(
        "table inet {table}\ndelete table inet {table}\ntable inet {table} {{\n  chain output {{\n    type filter hook output priority 0; policy accept;\n    {through}\n    meta skuid {uid} accept\n    {names_out}ip daddr {{ {v4} }} accept\n    ip6 daddr {{ {v6} }} accept\n    udp dport {{ 67, 547 }} accept\n    tcp flags & (syn | ack) == syn reject with tcp reset\n    meta l4proto udp ct direction original reject\n    icmp type echo-request reject\n    icmpv6 type echo-request reject\n  }}\n{forward}}}\n"
    )
}

fn nft(input: &str) -> std::io::Result<()> {
    let mut child = Command::new("nft")
        .args(["-f", "-"])
        .stdin(Stdio::piped())
        .stdout(Stdio::null())
        .stderr(Stdio::piped())
        .spawn()?;
    if let Some(mut stdin) = child.stdin.take() {
        stdin.write_all(input.as_bytes())?;
    }
    let out = child.wait_with_output()?;
    if out.status.success() {
        Ok(())
    } else {
        Err(std::io::Error::other(
            String::from_utf8_lossy(&out.stderr).trim().to_string(),
        ))
    }
}

/// Puts the table in. Where it cannot be (no `nft`, an old kernel) the routes
/// still stand, and the log says what they do not hold.
pub(crate) fn put(table: &str, uid: u32, tun: &str, names: bool) {
    if let Err(e) = nft(&ruleset(table, uid, tun, names)) {
        eprintln!(
            "nftables: {table} could not be put in ({e}): a program bound to this host's address or to an interface can pass the tunnel. Install nftables"
        );
    }
}

/// Takes the table out, one that is not there included.
pub(crate) fn take(table: &str) {
    let _ = nft(&format!("table inet {table}\ndelete table inet {table}\n"));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_tun_table_refuses_what_is_started_beside_the_tun() {
        let text = ruleset(TUN_TABLE, 998, "ghostlane0", false);
        for line in [
            "oifname \"ghostlane0\" accept",
            "meta skuid 998 accept",
            "tcp flags & (syn | ack) == syn reject with tcp reset",
            "meta l4proto udp ct direction original reject",
        ] {
            assert!(text.contains(line), "{line}\n{text}");
        }
        assert!(!text.contains("53, 853"), "{text}");
        assert!(text.starts_with("table inet ghostlane_tun\ndelete table inet ghostlane_tun\n"));
    }

    #[test]
    fn the_kill_switchs_table_holds_names_before_the_local_network() {
        let text = ruleset(KILL_SWITCH_TABLE_NAME, 998, "ghostlane0", true);
        let names = text.find("th dport { 53, 853 } reject").expect("names");
        assert!(names < text.find("ip daddr {").expect("local"), "{text}");
        assert!(
            names > text.find("meta skuid 998 accept").expect("own"),
            "{text}"
        );
        assert!(text.contains("chain forward"), "{text}");
    }
}
