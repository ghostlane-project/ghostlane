//! The server's name, asked outside the tunnel it is the other end of, and the
//! host a list is downloaded from: of the machine's own resolver, and of the
//! public ones at once when that one does not know it or keeps silent. The apps
//! do the same (`ServerNames.kt`, `RequestNames.kt`, `HostPin.swift`).

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, ToSocketAddrs as _, UdpSocket};
use std::path::Path;
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};

use gl_routes::hev::TUN_NAME;
use gl_routes::resolvectl;

/// Who is asked behind the machine's own: the apps' list
/// (`RoutingDefaults.PUBLIC_DNS`), in its order.
pub(crate) const PUBLIC_DNS: [IpAddr; 6] = [
    IpAddr::V4(Ipv4Addr::new(77, 88, 8, 8)),
    IpAddr::V4(Ipv4Addr::new(9, 9, 9, 9)),
    IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)),
    IpAddr::V6(Ipv6Addr::new(0x2a02, 0x6b8, 0, 0, 0, 0, 0xfeed, 0xff)),
    IpAddr::V6(Ipv6Addr::new(0x2620, 0xfe, 0, 0, 0, 0, 0, 0xfe)),
    IpAddr::V6(Ipv6Addr::new(0x2606, 0x4700, 0x4700, 0, 0, 0, 0, 0x1111)),
];

/// How long the first asked is waited for before the others are asked beside it.
const SLOW: Duration = Duration::from_millis(400);
/// How long a name nobody has answered for is waited for: longer than every
/// public resolver is asked, and than the machine's own takes to turn from a
/// dead server to the next, which is five seconds.
const GIVE_UP: Duration = Duration::from_secs(10);
const TRY: Duration = Duration::from_millis(1500);
const TRIES: usize = 2;
const TYPE_A: u16 = 1;
const TYPE_AAAA: u16 = 28;

type Asker = Box<dyn FnOnce() -> Vec<IpAddr> + Send>;

/// The address of `host`, IPv4 first; none when nobody knows it.
pub fn address(host: &str) -> Option<IpAddr> {
    pick(&addresses_of(host))
}

/// The addresses of `host`, an address of its own when it is written as one;
/// empty when nobody knows it.
pub fn addresses_of(host: &str) -> Vec<IpAddr> {
    if let Ok(written) = host
        .trim_start_matches('[')
        .trim_end_matches(']')
        .parse::<IpAddr>()
    {
        return vec![written];
    }
    let name = host.to_string();
    let mut askers: Vec<Asker> = vec![Box::new(move || {
        (name.as_str(), 0)
            .to_socket_addrs()
            .map(|found| found.map(|a| a.ip()).collect())
            .unwrap_or_default()
    })];
    for server in PUBLIC_DNS {
        let name = host.to_string();
        askers.push(Box::new(move || ask(SocketAddr::new(server, 53), &name)));
    }
    first_to_know(askers, SLOW)
}

/// The `dns` of a room's half while the tun is up: the machine's own
/// resolvers, then the public ones. To be read before the tun comes up. The
/// engine asks them over its own sockets, which the tun lets past; the
/// machine's resolver, which it asks only after them, may by then answer with
/// the tun's addresses.
pub(crate) fn engine_dns() -> String {
    let said = Path::new("/run/systemd/resolve")
        .is_dir()
        .then(|| std::fs::read_to_string("/proc/net/route").ok())
        .flatten()
        .and_then(|table| default_interface(&table, TUN_NAME))
        .and_then(|interface| resolvectl(&["dns", &interface]));
    let file = std::fs::read_to_string("/etc/resolv.conf").unwrap_or_default();
    dns_list(&own_resolvers(said.as_deref(), &file))
}

/// The interface the IPv4 default route of the best metric leaves by, `tun`
/// aside, as `/proc/net/route` says it.
fn default_interface(table: &str, tun: &str) -> Option<String> {
    table
        .lines()
        .filter_map(|line| {
            let fields: Vec<&str> = line.split_whitespace().collect();
            let (interface, to, metric, mask) = (
                *fields.first()?,
                *fields.get(1)?,
                fields.get(6)?.parse::<u32>().ok()?,
                *fields.get(7)?,
            );
            (to == "00000000" && mask == "00000000" && interface != tun)
                .then_some((metric, interface))
        })
        .min_by_key(|(metric, _)| *metric)
        .map(|(_, interface)| interface.to_string())
}

/// The machine's own resolvers: what `resolvectl dns <interface>` printed
/// (`said`), else the nameservers of `resolv_conf`. Each once; a stand-in
/// ([`stands_in`]) and an address that needs a zone are left out.
fn own_resolvers(said: Option<&str>, resolv_conf: &str) -> Vec<IpAddr> {
    let resolver = |word: &str| {
        let written = word.split('#').next()?;
        let address = written.parse::<IpAddr>().ok()?;
        let zoned = matches!(address, IpAddr::V6(a) if a.segments()[0] & 0xffc0 == 0xfe80);
        (!zoned && !stands_in(&address)).then_some(address)
    };
    let mut found: Vec<IpAddr> = said
        .unwrap_or_default()
        .split_whitespace()
        .filter_map(resolver)
        .collect();
    if found.is_empty() {
        found = resolv_conf
            .lines()
            .filter_map(|line| {
                let mut words = line.split_whitespace();
                (words.next() == Some("nameserver"))
                    .then(|| words.next())
                    .flatten()
            })
            .filter_map(resolver)
            .collect();
    }
    each_once(found)
}

fn each_once(addresses: impl IntoIterator<Item = IpAddr>) -> Vec<IpAddr> {
    let mut out = Vec::new();
    for address in addresses {
        if !out.contains(&address) {
            out.push(address);
        }
    }
    out
}

/// The `dns` of a room's half: `own`, then the public resolvers, each once.
fn dns_list(own: &[IpAddr]) -> String {
    each_once(own.iter().copied().chain(PUBLIC_DNS))
        .iter()
        .map(ToString::to_string)
        .collect::<Vec<_>>()
        .join(",")
}

/// The first IPv4 address of `found`, else the first.
fn pick(found: &[IpAddr]) -> Option<IpAddr> {
    found
        .iter()
        .find(|a| a.is_ipv4())
        .or_else(|| found.first())
        .copied()
}

/// What the first of `askers` to know anything said. The first of the list is
/// asked alone; when it knows nothing, or has said nothing for `slow`, the
/// rest are asked at once beside it. Each asks on a thread of its own: one
/// that lost ends by itself and nobody reads it.
///
/// Nothing but stand-ins ([`stands_in`]) is no knowledge: a resolver that
/// filters names says that where another would refuse, and the tun answers with
/// an address of its own pool. It is what is said when nobody has better, for a
/// name that is this machine's own.
fn first_to_know(askers: Vec<Asker>, slow: Duration) -> Vec<IpAddr> {
    let until = Instant::now() + GIVE_UP;
    let (said, heard) = mpsc::channel::<Vec<IpAddr>>();
    let mut askers = askers.into_iter();
    let mut waiting = 0_usize;
    let mut stand_ins = Vec::new();
    let known = |answer: &[IpAddr]| answer.iter().any(|a| !stands_in(a));
    if let Some(first) = askers.next() {
        waiting += start(first, &said);
        match heard.recv_timeout(slow) {
            Ok(answer) if known(&answer) => return answer,
            Ok(answer) => {
                waiting -= 1;
                stand_ins = answer;
            }
            Err(_) => {}
        }
    }
    for asker in askers {
        waiting += start(asker, &said);
    }
    drop(said);
    while waiting > 0 {
        match heard.recv_timeout(until.saturating_duration_since(Instant::now())) {
            Ok(answer) if known(&answer) => return answer,
            Ok(answer) => {
                waiting -= 1;
                if stand_ins.is_empty() {
                    stand_ins = answer;
                }
            }
            Err(_) => break,
        }
    }
    stand_ins
}

/// Whether `address` is nobody's server: 0.0.0.0 or this machine, in either
/// family, or one of the fake pool (`gl_coreconfig::FAKE_IP_POOL`,
/// 198.18.0.0/15). systemd-resolved asks through the tun while it is up, so the
/// machine's own resolver says such an address to the daemon too, whose
/// connections the tun lets past.
fn stands_in(address: &IpAddr) -> bool {
    let fake = matches!(address, IpAddr::V4(a) if matches!(a.octets(), [198, 18 | 19, ..]));
    fake || address.is_unspecified() || address.is_loopback()
}

/// How many threads were started: none on a machine that has no more.
fn start(asker: Asker, said: &mpsc::Sender<Vec<IpAddr>>) -> usize {
    let said = said.clone();
    thread::Builder::new()
        .name("dns".to_string())
        .spawn(move || drop(said.send(asker())))
        .map_or(0, |_| 1)
}

/// `host`'s addresses from the resolver at `server`, by datagram: its IPv4
/// ones, or its IPv6 ones when it has no other. Empty when the resolver knows
/// none, refuses or keeps silent.
fn ask(server: SocketAddr, host: &str) -> Vec<IpAddr> {
    exchange(server, host).unwrap_or_default()
}

fn exchange(server: SocketAddr, host: &str) -> Option<Vec<IpAddr>> {
    let any: IpAddr = if server.is_ipv4() {
        Ipv4Addr::UNSPECIFIED.into()
    } else {
        Ipv6Addr::UNSPECIFIED.into()
    };
    let socket = UdpSocket::bind((any, 0)).ok()?;
    socket.connect(server).ok()?;
    let mut random = [0_u8; 2];
    getrandom(&mut random);
    let id = u16::from_be_bytes(random);
    // One question each, with ids of their own.
    let mut asked = [(TYPE_A, id, None), (TYPE_AAAA, id ^ 1, None)];
    for _ in 0..TRIES {
        for (kind, id, answer) in &asked {
            if answer.is_none() {
                socket.send(&query(host, *kind, *id)?).ok()?;
            }
        }
        let until = Instant::now() + TRY;
        while asked.iter().any(|(_, _, answer)| answer.is_none()) {
            let left = until.saturating_duration_since(Instant::now());
            if left.is_zero() {
                break;
            }
            socket.set_read_timeout(Some(left)).ok()?;
            let mut buffer = [0_u8; 4096];
            let length = match socket.recv(&mut buffer) {
                Ok(length) => length,
                Err(e)
                    if matches!(
                        e.kind(),
                        std::io::ErrorKind::WouldBlock
                            | std::io::ErrorKind::TimedOut
                            | std::io::ErrorKind::Interrupted
                    ) =>
                {
                    continue
                }
                // Nobody is there.
                Err(_) => return None,
            };
            for (kind, id, answer) in &mut asked {
                if let Some(found) = addresses(&buffer[..length], *id, *kind) {
                    *answer = Some(found);
                }
            }
            if let Some(found) = asked[0].2.take_if(|found| !found.is_empty()) {
                return Some(found);
            }
        }
        if asked.iter().all(|(_, _, answer)| answer.is_some()) {
            break;
        }
    }
    asked[1].2.take()
}

/// The id of a question, which a stranger must not guess.
fn getrandom(bytes: &mut [u8; 2]) {
    // SAFETY: the pointer and the length are those of `bytes`, which outlives the call.
    let got = unsafe { libc::getrandom(bytes.as_mut_ptr().cast(), bytes.len(), 0) };
    if got != 2 {
        *bytes = (std::process::id() as u16).to_be_bytes();
    }
}

/// One question of class IN, recursion asked; none for a name that cannot be
/// written, or is this machine's own.
fn query(host: &str, kind: u16, id: u16) -> Option<Vec<u8>> {
    let name = host.strip_suffix('.').unwrap_or(host);
    if name.is_empty() || name.len() > 253 || !name.is_ascii() {
        return None;
    }
    if name
        .rsplit('.')
        .next()
        .is_some_and(|top| top.eq_ignore_ascii_case("localhost"))
    {
        return None;
    }
    let mut out = Vec::with_capacity(name.len() + 18);
    for word in [id, 0x0100, 1, 0, 0, 0] {
        out.extend(word.to_be_bytes());
    }
    for label in name.split('.') {
        if label.is_empty() || label.len() > 63 {
            return None;
        }
        out.push(label.len() as u8);
        out.extend(label.as_bytes());
    }
    out.push(0);
    out.extend(kind.to_be_bytes());
    out.extend(1_u16.to_be_bytes());
    Some(out)
}

fn word(message: &[u8], at: usize) -> Option<u16> {
    Some(u16::from_be_bytes([
        *message.get(at)?,
        *message.get(at + 1)?,
    ]))
}

/// The addresses of `kind` in `message`, the answer to the question `id`:
/// empty when the resolver has none or refuses, none when it is no answer to
/// that question.
fn addresses(message: &[u8], id: u16, kind: u16) -> Option<Vec<IpAddr>> {
    let flags = word(message, 2)?;
    if word(message, 0)? != id || flags & 0x8000 == 0 || word(message, 4)? != 1 {
        return None;
    }
    let question = skip_name(message, 12)?;
    if word(message, question)? != kind {
        return None;
    }
    let mut found = Vec::new();
    if flags & 0xf != 0 {
        return Some(found);
    }
    let mut at = question + 4;
    for _ in 0..word(message, 6)? {
        let Some((address, next)) = record(message, at, kind) else {
            break;
        };
        found.extend(address);
        at = next;
    }
    Some(found)
}

/// The record at `at`: its address when it is one of `kind`, and where the
/// next one starts. None when the message ends before it does.
fn record(message: &[u8], at: usize, kind: u16) -> Option<(Option<IpAddr>, usize)> {
    let head = skip_name(message, at)?;
    let end = head + 10 + usize::from(word(message, head + 8)?);
    let data = message.get(head + 10..end)?;
    let ours = word(message, head)? == kind && word(message, head + 2)? == 1;
    let address = match kind {
        _ if !ours => None,
        TYPE_A => <[u8; 4]>::try_from(data).ok().map(IpAddr::from),
        _ => <[u8; 16]>::try_from(data).ok().map(IpAddr::from),
    };
    Some((address, end))
}

/// The index past the name at `at`, a pointer ending it unfollowed.
fn skip_name(message: &[u8], mut at: usize) -> Option<usize> {
    loop {
        match *message.get(at)? {
            0 => return Some(at + 1),
            length if length & 0xc0 == 0xc0 => return Some(at + 2),
            length if length & 0xc0 != 0 => return None,
            length => at += 1 + usize::from(length),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    const V4: [u8; 4] = [192, 0, 2, 44];

    fn known(last: u8) -> Vec<IpAddr> {
        vec![IpAddr::from([192, 0, 2, last])]
    }

    /// The answer to `query`: a CNAME, then `data` as a record of the type
    /// asked, the names of both a pointer.
    fn reply(query: &[u8], data: Option<&[u8]>, code: u8) -> Vec<u8> {
        let mut out = query[..2].to_vec();
        out.extend([0x81, 0x80 | code, 0, 1, 0, 1 + u8::from(data.is_some())]);
        out.extend([0, 0, 0, 0]);
        out.extend(&query[12..]);
        out.extend([0xc0, 12, 0, 5, 0, 1, 0, 0, 0, 60, 0, 5, 3]);
        out.extend(*b"cdn\0");
        if let Some(data) = data {
            out.extend([0xc0, 12, 0, query[query.len() - 3], 0, 1, 0, 0, 0, 60, 0]);
            out.push(data.len() as u8);
            out.extend(data);
        }
        out
    }

    /// A resolver on loopback that says what `answer` gives for a query, or nothing.
    fn resolver(answer: impl Fn(&[u8]) -> Option<Vec<u8>> + Send + 'static) -> SocketAddr {
        let socket = UdpSocket::bind("127.0.0.1:0").unwrap();
        let at = socket.local_addr().unwrap();
        thread::spawn(move || {
            let mut buffer = [0_u8; 512];
            while let Ok((length, from)) = socket.recv_from(&mut buffer) {
                if let Some(said) = answer(&buffer[..length]) {
                    let _ = socket.send_to(&said, from);
                }
            }
        });
        at
    }

    fn kind(query: &[u8]) -> u16 {
        u16::from(query[query.len() - 3])
    }

    #[test]
    fn the_address_is_read_past_a_cname() {
        let v6 = Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, 7);
        let both = resolver(move |q| {
            Some(match kind(q) {
                TYPE_A => reply(q, Some(&V4), 0),
                _ => reply(q, Some(&v6.octets()), 0),
            })
        });
        assert_eq!(ask(both, "server.example"), known(44));
        let only6 = resolver(move |q| {
            Some(match kind(q) {
                TYPE_A => reply(q, None, 0),
                _ => reply(q, Some(&v6.octets()), 0),
            })
        });
        assert_eq!(ask(only6, "server.example"), vec![IpAddr::V6(v6)]);
    }

    #[test]
    fn a_refusal_is_not_waited_on_and_silence_is_asked_again() {
        let asked = Instant::now();
        for code in [2, 3, 5] {
            let refuses = resolver(move |q| Some(reply(q, None, code)));
            assert_eq!(ask(refuses, "server.example"), Vec::<IpAddr>::new());
        }
        assert!(
            asked.elapsed() < Duration::from_secs(1),
            "a no was waited on"
        );
        let questions = AtomicUsize::new(0);
        let drops_the_first = resolver(move |q| {
            (questions.fetch_add(1, Ordering::Relaxed) >= 2).then(|| reply(q, Some(&V4), 0))
        });
        assert_eq!(ask(drops_the_first, "server.example"), known(44));
    }

    #[test]
    fn an_answer_is_read_and_nothing_else() {
        let question = query("server.example", TYPE_A, 0x4242).unwrap();
        let answer = reply(&question, Some(&V4), 0);
        assert_eq!(addresses(&answer, 0x4242, TYPE_A), Some(known(44)));
        assert_eq!(
            addresses(&answer, 0x4243, TYPE_A),
            None,
            "another query's id"
        );
        assert_eq!(
            addresses(&answer, 0x4242, TYPE_AAAA),
            None,
            "not the answer to AAAA"
        );
        assert_eq!(
            addresses(&question, 0x4242, TYPE_A),
            None,
            "a query is no answer"
        );
        for length in 0..answer.len() {
            let cut = addresses(&answer[..length], 0x4242, TYPE_A).unwrap_or_default();
            assert!(cut.is_empty(), "cut at {length}: {cut:?}");
        }
    }

    #[test]
    fn a_name_that_cannot_be_written_is_not_asked() {
        let long = ["abcdefghi"; 26].join(".");
        for name in ["", ".", "a..b", &"a".repeat(64), &long, "\u{43f}.example"] {
            assert_eq!(query(name, TYPE_A, 1), None, "{name}");
        }
        assert_eq!(
            query("a.example.", TYPE_A, 1),
            query("a.example", TYPE_A, 1)
        );
    }

    #[test]
    fn an_ipv4_address_is_preferred() {
        let v6 = IpAddr::from([0x2001, 0xdb8, 0, 0, 0, 0, 0, 1]);
        assert_eq!(pick(&[v6, known(1)[0]]), Some(known(1)[0]));
        assert_eq!(pick(&[v6]), Some(v6));
        assert_eq!(pick(&[]), None);
    }

    #[test]
    fn the_first_is_asked_alone_while_it_answers() {
        let others = Arc::new(AtomicUsize::new(0));
        let seen = Arc::clone(&others);
        let askers: Vec<Asker> = vec![
            Box::new(|| known(1)),
            Box::new(move || {
                seen.fetch_add(1, Ordering::SeqCst);
                known(2)
            }),
        ];
        assert_eq!(first_to_know(askers, Duration::from_secs(30)), known(1));
        assert_eq!(others.load(Ordering::SeqCst), 0);
    }

    #[test]
    fn the_others_are_asked_at_once_when_it_knows_nothing() {
        let asked = Instant::now();
        let askers: Vec<Asker> = vec![
            Box::new(Vec::new),
            Box::new(Vec::new),
            Box::new(|| known(3)),
        ];
        assert_eq!(first_to_know(askers, Duration::from_secs(30)), known(3));
        let nobody: Vec<Asker> = vec![Box::new(Vec::new), Box::new(Vec::new)];
        assert_eq!(
            first_to_know(nobody, Duration::from_secs(30)),
            Vec::<IpAddr>::new()
        );
        assert_eq!(first_to_know(Vec::new(), SLOW), Vec::<IpAddr>::new());
        assert!(
            asked.elapsed() < Duration::from_secs(15),
            "a no was waited on"
        );
    }

    #[test]
    fn nobodys_silence_is_waited_out() {
        let asked = Instant::now();
        let silent = || {
            thread::sleep(Duration::from_secs(20));
            Vec::new()
        };
        let askers: Vec<Asker> = vec![Box::new(silent), Box::new(silent), Box::new(|| known(3))];
        assert_eq!(first_to_know(askers, SLOW), known(3));
        assert!(
            asked.elapsed() < Duration::from_secs(10),
            "waited for the silent ones"
        );
        // Slow is not silent: the first may still be the one to know.
        let slow = || {
            thread::sleep(Duration::from_millis(300));
            known(1)
        };
        let askers: Vec<Asker> = vec![Box::new(slow), Box::new(Vec::new)];
        assert_eq!(first_to_know(askers, Duration::from_millis(10)), known(1));
    }

    #[test]
    fn a_stand_in_is_no_answer_while_another_knows() {
        let asked = Instant::now();
        for address in ["0.0.0.0", "127.0.0.1", "127.0.0.53", "::", "::1"] {
            let stub: IpAddr = address.parse().unwrap();
            let askers: Vec<Asker> = vec![Box::new(move || vec![stub]), Box::new(|| known(2))];
            assert_eq!(first_to_know(askers, Duration::from_secs(30)), known(2));
            // It is what is said when nobody has better, whoever said it.
            for turn in 0..2 {
                let mut askers: Vec<Asker> = vec![Box::new(Vec::new)];
                askers.insert(turn, Box::new(move || vec![stub]));
                assert_eq!(first_to_know(askers, Duration::from_secs(30)), vec![stub]);
            }
        }
        assert!(
            asked.elapsed() < Duration::from_secs(15),
            "a stub was waited on"
        );
        for name in ["localhost", "localhost.", "a.LocalHost"] {
            assert_eq!(query(name, TYPE_A, 1), None, "{name}");
        }
        assert!(query("localhost.example", TYPE_A, 1).is_some());
    }

    /// The tun answers a name with an address of the core's own pool, which
    /// leads nowhere for a program the tun lets past, as this one is.
    #[test]
    fn an_address_of_the_tunnels_own_pool_is_no_answer() {
        for address in ["198.18.0.5", "198.19.255.254"] {
            let fake: IpAddr = address.parse().unwrap();
            let askers: Vec<Asker> = vec![Box::new(move || vec![fake]), Box::new(|| known(2))];
            assert_eq!(first_to_know(askers, Duration::from_secs(30)), known(2));
        }
        for address in ["198.17.255.255", "198.20.0.0"] {
            assert!(!stands_in(&address.parse().unwrap()), "{address}");
        }
    }

    #[test]
    fn the_resolvers_of_resolvectl_are_read() {
        let said = "Link 2 (eth0): 192.0.2.53 2001:db8::53 192.0.2.53 9.9.9.9#dns.example\n";
        let want: Vec<IpAddr> = ["192.0.2.53", "2001:db8::53", "9.9.9.9"]
            .iter()
            .map(|a| a.parse().unwrap())
            .collect();
        assert_eq!(own_resolvers(Some(said), "nameserver 127.0.0.53\n"), want);
    }

    #[test]
    fn the_nameservers_of_resolv_conf_are_read() {
        let file = "# made by hand\nsearch lan\nnameserver 192.0.2.1 # the router\n\
                    nameserver\t192.0.2.2\n;nameserver 192.0.2.3\nnameserver fe80::1%eth0\n\
                    nameserver fe80::2\nnameserver 198.18.0.2\nnameserver 0.0.0.0\n";
        let want = vec![known(1)[0], known(2)[0]];
        assert_eq!(own_resolvers(None, file), want);
        // resolved names none for the link: the file is read
        assert_eq!(own_resolvers(Some("Link 2 (eth0):\n"), file), want);
    }

    #[test]
    fn a_loopback_stub_or_nothing_is_no_resolver() {
        for file in ["nameserver 127.0.0.53\nnameserver ::1\n", ""] {
            assert_eq!(own_resolvers(None, file), Vec::<IpAddr>::new());
            assert_eq!(own_resolvers(Some(""), file), Vec::<IpAddr>::new());
        }
    }

    #[test]
    fn the_public_resolvers_stand_behind_the_machines_own_each_once() {
        let own = ["192.0.2.53".parse().unwrap(), "1.1.1.1".parse().unwrap()];
        assert_eq!(
            dns_list(&own),
            "192.0.2.53,1.1.1.1,77.88.8.8,9.9.9.9,2a02:6b8::feed:ff,2620:fe::fe,2606:4700:4700::1111"
        );
        assert!(dns_list(&[]).starts_with("77.88.8.8,9.9.9.9,"));
    }

    #[test]
    fn the_default_routes_interface_is_read() {
        let table = "Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\n\
                     ghostlane0\t00000000\t00000000\t0001\t0\t0\t0\t00000000\n\
                     wlan0\t00000000\t010200C0\t0003\t0\t0\t600\t00000000\n\
                     eth0\t00000000\t010200C0\t0003\t0\t0\t100\t00000000\n\
                     eth1\t000200C0\t00000000\t0001\t0\t0\t0\t00FFFFFF\n";
        assert_eq!(
            default_interface(table, "ghostlane0").as_deref(),
            Some("eth0")
        );
        assert_eq!(default_interface("", "ghostlane0"), None);
    }

    #[test]
    fn an_address_is_asked_of_nobody() {
        for (written, address) in [
            ("192.0.2.44", "192.0.2.44"),
            ("127.0.0.1", "127.0.0.1"),
            ("[2001:db8::7]", "2001:db8::7"),
            ("2001:db8::7", "2001:db8::7"),
        ] {
            let address: IpAddr = address.parse().unwrap();
            assert_eq!(addresses_of(written), vec![address], "{written}");
        }
        assert_eq!(address("127.0.0.1"), "127.0.0.1".parse().ok());
    }

    /// The apps' list is the one asked here.
    #[test]
    fn the_public_resolvers_are_the_apps() {
        let kotlin =
            include_str!("../../../sharedUI/src/commonMain/kotlin/org/olcbox/app/net/Routing.kt");
        let list = kotlin.split("val PUBLIC_DNS = listOf(").nth(1).unwrap();
        let list = list.split(')').next().unwrap();
        let apps: Vec<IpAddr> = list
            .split(',')
            .map(str::trim)
            .filter(|item| !item.is_empty())
            .map(|item| match item {
                "DIRECT_DNS_FALLBACK" => "77.88.8.8".parse().unwrap(),
                quoted => quoted.trim_matches('"').parse().unwrap(),
            })
            .collect();
        assert_eq!(apps, PUBLIC_DNS);
    }
}
