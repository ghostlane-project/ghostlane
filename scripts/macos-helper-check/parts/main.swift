// The tunnel helper's parts that need neither root nor a network, asked on a
// Mac: what a `tun` request is read as and what in one is refused (a script by
// its name, wherever it stands), the config written for hev from it, and which
// request asks for a tunnel that the engine serves and no hev.
// Built with every file of desktopApp/tunneldaemon but its main, and run with
// the request the app's own test holds the app to:
//
//   helper-parts sharedUI/src/jvmTest/resources/macos-helper/tun-request.json
import Foundation
import Security

var failed = 0

func expect(_ what: String, _ found: String, _ pattern: String) {
    if found.range(of: pattern, options: .regularExpression) != nil {
        print("   ok    \(what): \(found.replacingOccurrences(of: "\n", with: "|"))")
    } else {
        print("   FAIL  \(what): found \"\(found)\", expected to match \(pattern)")
        failed = 1
    }
}

/// What the daemon makes of [request]: its config for hev, "the engine's" for a
/// tunnel without one, or the refusal.
func reading(_ request: [String: Any]) -> String {
    do {
        let parsed = try TunRequest.parse(request)
        guard let socks = parsed.socks else {
            return "the engine's: \(parsed.name) \(parsed.mtu) \(parsed.ipv4) \(parsed.ipv6 ?? "-")"
        }
        return parsed.yaml(to: socks)
    } catch {
        return "refused: " + ((error as? DaemonError)?.text ?? "\(error)")
    }
}

/// [request] with the field at [path] (one or two names, with a dot) set to [value], or taken away for nil.
func with(_ request: [String: Any], _ path: String, _ value: Any?) -> [String: Any] {
    var copy = request
    let names = path.split(separator: ".").map(String.init)
    if names.count == 1 {
        copy[names[0]] = value
    } else {
        var inner = copy[names[0]] as? [String: Any] ?? [:]
        inner[names[1]] = value
        copy[names[0]] = inner
    }
    return copy
}

let data = try! Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1]))
let request = try! JSONSerialization.jsonObject(with: data) as! [String: Any]

print("\n== the request the app sends")
let yaml = reading(request)
expect("is read", yaml, "^tunnel:\n")
expect("the tun is the one named, with both addresses",
       yaml, "\n  name: 'utun225'\n  mtu: 1500\n  multi-queue: false\n  ipv4: '172.19.0.1'\n  ipv6: 'fdfe:dcba:9876::1'\n")
expect("hev hands what it takes to the port, with the login, a quote in it doubled",
       yaml, "\nsocks5:\n  address: '127.0.0.1'\n  port: 18821\n  udp: 'udp'\n  pipeline: false\n  username: 'ghostlane'\n  password: 'p4ss w''rd'\n")
expect("and answers names itself",
       yaml, "\nmapdns:\n  address: '172.19.0.2'\n  port: 53\n  network: '198.18.0.0'\n  netmask: '255.254.0.0'\n  cache-size: 10000\n")
expect("it writes to the daemon's own pipe, and runs no script and no daemon of its own",
       "\(yaml.contains("  log-file: stderr\n")) \(yaml.contains("script")) \(yaml.contains("pid-file"))", "^true false false$")
expect("with no login, none", reading(with(with(request, "socks.username", nil), "socks.password", nil)), "\n  pipeline: false\n\nmapdns:")
let bare = reading(with(with(request, "mapdns", nil), "tun.ipv6", nil))
expect("with no mapdns and no IPv6, neither",
       "\(bare.hasPrefix("tunnel:")) \(bare.contains("ipv6")) \(bare.contains("mapdns"))", "^true false false$")

print("\n== a tunnel that the engine serves")
let ours = with(with(request, "socks", nil), "mapdns", nil)
expect("asked for with neither a SOCKS port nor mapdns", reading(ours), "^the engine's: utun225 1500 172\\.19\\.0\\.1 fdfe:dcba:9876::1$")
expect("its mtu as asked", reading(with(ours, "tun.mtu", 9000)), "^the engine's: utun225 9000 ")
expect("no script in it either", reading(with(ours, "tun.post-up-script", "/tmp/up.sh")), "^refused: .* tun.post-up-script is refused$")
expect("mapdns is hev's: not without its SOCKS port", reading(with(request, "socks", nil)), "^refused: a tun request with hev names the SOCKS port")
expect("an interface that is not a utun", reading(with(ours, "tun.name", "en0")), "^refused: the tunnel's interface is not a utun$")

print("\n== a script, wherever it stands, is refused by its name")
expect("in the tun", reading(with(request, "tun.post-up-script", "/tmp/up.sh")), "^refused: a tun request runs no script of anybody's: tun.post-up-script is refused$")
expect("beside it", reading(with(request, "pre-down-script", "/tmp/down.sh")), "^refused: .* pre-down-script is refused$")
expect("in the SOCKS port's", reading(with(request, "socks.post-up-script", "/tmp/up.sh")), "^refused: .* socks.post-up-script is refused$")
expect("in another case", reading(with(request, "tun.Pre-Down-Script", "/tmp/down.sh")), "^refused: .* tun.Pre-Down-Script is refused$")
expect("in an object of its own", reading(with(request, "misc", ["post-up-script": "/tmp/up.sh"])), "^refused: .* misc.post-up-script is refused$")
expect("in a list", reading(with(request, "extra", [["pre-down-script": "/tmp/down.sh"]])), "^refused: .* extra\\[0\\].pre-down-script is refused$")

print("\n== what else is refused")
expect("a config in place of fields", reading(with(request, "config", "tunnel:\n  name: utun225\n")), "^refused: a tun request has no field config$")
expect("a field it does not know", reading(with(request, "socks.mark", 1)), "^refused: a tun request has no field socks.mark$")
expect("a login that ends a line", reading(with(request, "socks.password", "x\npost-up: /tmp/up.sh")), "^refused: a SOCKS login ")
expect("a username with no password", reading(with(request, "socks.password", nil)), "^refused: a SOCKS login ")
expect("a SOCKS port that is not on the loopback", reading(with(request, "socks.address", "192.168.1.1")), "^refused: .*loopback")
expect("a port that is not a number", reading(with(request, "socks.port", "18821")), "^refused: the SOCKS port is a number")
expect("an interface that is not a utun", reading(with(request, "tun.name", "en0")), "^refused: the tunnel's interface is not a utun$")
expect("a utun written another way", reading(with(request, "tun.name", "utun0225")), "^refused: the tunnel's interface is not a utun$")
expect("an address with more after it", reading(with(request, "tun.ipv4", "172.19.0.1/30")), "^refused: the tun's ipv4 ")
expect("an mtu too small for IPv6", reading(with(request, "tun.mtu", 1000)), "^refused: the tun's mtu ")
expect("a mask with a gap", reading(with(request, "mapdns.netmask", "255.0.255.0")), "^refused: mapdns answers ")
expect("a network off its mask", reading(with(request, "mapdns.network", "198.19.0.0")), "^refused: mapdns answers ")
expect("more names than the network holds", reading(with(request, "mapdns.cacheSize", 200_000)), "^refused: mapdns's cache size ")
expect("no tun", reading(with(request, "tun", nil)), "^refused: a tun request names its tun$")

print("\n== what a tun keeps out of itself")
/// What the daemon reads [request]'s exclusions as, or the refusal.
func keptOut(_ request: [String: Any]) -> String {
    do {
        return try TunRequest.parse(request).exclude.map(\.text).joined(separator: " ")
    } catch {
        return "refused: " + ((error as? DaemonError)?.text ?? "\(error)")
    }
}
expect("what the app names", keptOut(request), "^203\\.0\\.113\\.7/32 2001:db8::7/128$")
expect("an address alone is that one address, and a prefix drops the bits past it",
       keptOut(with(request, "exclude", ["198.51.100.9", "10.1.2.3/8", "2001:DB8:0:0::1/64"])),
       "^198\\.51\\.100\\.9/32 10\\.0\\.0\\.0/8 2001:db8::/64$")
expect("nothing, when it names none", keptOut(with(request, "exclude", nil)), "^$")
expect("a name is refused", keptOut(with(request, "exclude", ["example.com"])), "^refused: a tun keeps out addresses and networks")
expect("a prefix longer than its address", keptOut(with(request, "exclude", ["10.0.0.0/33"])), "^refused: a tun keeps out addresses and networks")
expect("a prefix written another way", keptOut(with(request, "exclude", ["10.0.0.0/08"])), "^refused: a tun keeps out addresses and networks")
expect("one address that is not in a list", keptOut(with(request, "exclude", "203.0.113.7")), "^refused: a tun keeps out addresses and networks")
expect("more than 64 of them", keptOut(with(request, "exclude", Array(repeating: "203.0.113.7", count: 65))), "^refused: a tun keeps out at most 64 ")
let spread = ["2001:db8::1", "2400:cb00::1", "2606:4700::1", "2a00:1450::1", "2c0f:f248::1", "3000::1", "4000::1", "6000::1", "8000::1"]
expect("eight IPv6 addresses far apart, 996 routes around them", keptOut(with(request, "exclude", Array(spread.prefix(8)))), "^2001:db8::1/128 .* 6000::1/128$")
expect("nine, 1122 routes, too many", keptOut(with(request, "exclude", spread)), "^refused: the routes around what a tun keeps out are at most 1024, and these are 1122$")

print("\n== the routes a tun takes")
let whole = Routes.plan(holes: [])
expect("all of each family but its first /8, in the fewest prefixes",
       whole.map(\.text).joined(separator: " "),
       "^1\\.0\\.0\\.0/8 2\\.0\\.0\\.0/7 4\\.0\\.0\\.0/6 8\\.0\\.0\\.0/5 16\\.0\\.0\\.0/4 32\\.0\\.0\\.0/3 64\\.0\\.0\\.0/2 128\\.0\\.0\\.0/1 "
           + "100::/8 200::/7 400::/6 800::/5 1000::/4 2000::/3 4000::/2 8000::/1$")
let server = Prefix("203.0.113.7")!
let server6 = Prefix("2001:db8::7")!
let around = Routes.plan(holes: [server, server6])
expect("around a server of each family, as many as sing-box once laid",
       "\(around.filter { !$0.isV6 }.count) \(around.filter { $0.isV6 }.count)", "^38 132$")
expect("split exactly around it, lowest first",
       around.prefix(10).map(\.text).joined(separator: " "),
       "^1\\.0\\.0\\.0/8 2\\.0\\.0\\.0/7 4\\.0\\.0\\.0/6 8\\.0\\.0\\.0/5 16\\.0\\.0\\.0/4 32\\.0\\.0\\.0/3 64\\.0\\.0\\.0/2 128\\.0\\.0\\.0/2 192\\.0\\.0\\.0/5 200\\.0\\.0\\.0/7$")
let kept = [server, server6, Prefix("0.0.0.0/8")!, Prefix("::/8")!]
expect("none of them holds what is kept out", "\(around.contains { route in kept.contains { route.overlaps($0) } })", "^false$")
let held = around.filter { !$0.isV6 }.reduce(UInt64(0)) { $0 + (UInt64(1) << UInt64(32 - $1.length)) }
expect("and together they hold every other IPv4 address", "\(held)", "^\((UInt64(1) << 32) - (UInt64(1) << 24) - 1)$")
expect("an address in a first /8 costs no route", "\(Routes.plan(holes: [Prefix("0.1.2.3")!, Prefix("::1")!]).count)", "^16$")

print("\n== what an earlier helper left in root's directory")
let fm = FileManager.default
let sweepRoot = fm.temporaryDirectory.appendingPathComponent("helper-sweep-\(UUID().uuidString)", isDirectory: true)
try! fm.createDirectory(at: sweepRoot.appendingPathComponent("bin"), withIntermediateDirectories: true)
try! fm.createDirectory(at: sweepRoot.appendingPathComponent("rules"), withIntermediateDirectories: true)
for name in ["bin/sing-box", "bin/xray", "bin/olcrtc-darwin-arm64", "bin/libolcrtc-darwin-arm64.dylib",
             "bin/hev-socks5-tunnel", "bin/as-group", "tun.json", "hev.yml", "rules/geoip.srs"] {
    try! Data([1]).write(to: sweepRoot.appendingPathComponent(name))
}
expect("the Go copies, the old config and the rule-sets go",
       Sweep.run(in: sweepRoot).joined(separator: " "),
       "^bin/libolcrtc-darwin-arm64\\.dylib bin/olcrtc-darwin-arm64 bin/sing-box bin/xray rules tun\\.json$")
let left = ((try? fm.contentsOfDirectory(atPath: sweepRoot.path)) ?? []).sorted()
    + ((try? fm.contentsOfDirectory(atPath: sweepRoot.appendingPathComponent("bin").path)) ?? []).sorted().map { "bin/" + $0 }
expect("hev, the step and hev's config stay", left.joined(separator: " "), "^bin hev\\.yml bin/as-group bin/hev-socks5-tunnel$")
expect("a second sweep finds nothing", "[\(Sweep.run(in: sweepRoot).joined(separator: " "))]", "^\\[\\]$")
expect("a directory that is not there is a clean one",
       "[\(Sweep.run(in: sweepRoot.appendingPathComponent("none")).joined(separator: " "))]", "^\\[\\]$")
try? fm.removeItem(at: sweepRoot)

print("\n== who may ask: the user at the console or root, and what one user put up only that user or root")
// caller, console, owner, verb -> why it is refused, or "ok"
func asked(_ verb: String, caller: uid_t?, console: uid_t?, owner: uid_t?) -> String {
    CallerPolicy.refusal(verb: verb, caller: caller, console: console, owner: owner) ?? "ok"
}
let consoleUser: uid_t = 501, other: uid_t = 502
for verb in ["tun", "stop", "release", "line", "line-stop", "line-say"] {
    expect("\(verb): the console user, nothing standing", asked(verb, caller: consoleUser, console: consoleUser, owner: nil), "^ok$")
    expect("\(verb): the console user, what stands is theirs", asked(verb, caller: consoleUser, console: consoleUser, owner: consoleUser), "^ok$")
    expect("\(verb): root, whoever is at the console", asked(verb, caller: 0, console: consoleUser, owner: other), "^ok$")
    expect("\(verb): root, nobody at the console", asked(verb, caller: 0, console: nil, owner: nil), "^ok$")
    expect("\(verb): another local user", asked(verb, caller: other, console: consoleUser, owner: nil), "^only the user at the console")
    expect("\(verb): another user, even when what stands is theirs", asked(verb, caller: other, console: consoleUser, owner: other), "^only the user at the console")
    expect("\(verb): nobody at the console", asked(verb, caller: other, console: nil, owner: nil), "^only the user at the console")
    if verb == "stop" || verb == "release" {
        expect("\(verb): the console user, what stands is another's", asked(verb, caller: consoleUser, console: consoleUser, owner: other), "^ok$")
    } else {
        expect("\(verb): the console user, what stands is another's", asked(verb, caller: consoleUser, console: consoleUser, owner: other), "^what stands was put up by another user$")
    }
    expect("\(verb): a peer that cannot be named", asked(verb, caller: nil, console: consoleUser, owner: nil), "^the user who asks cannot be named$")
}
expect("a status is read by anyone", asked("status", caller: other, console: consoleUser, owner: consoleUser), "^ok$")
expect("a status is read by a peer that cannot be named", asked("status", caller: nil, console: nil, owner: nil), "^ok$")

print("\n== the daemon answers a refusal in its own error shape, and holds a user to what they put up")
let policyDaemon = Daemon(consoleUser: { consoleUser })
func said(_ request: String, from user: uid_t?) -> String {
    String(data: policyDaemon.handle(request, from: user), encoding: .utf8) ?? ""
}
expect("another user's stop", said("{\"verb\":\"stop\"}", from: other), "\"error\":\"refused: only the user at the console may change the tunnel\"")
expect("it is a failure", said("{\"verb\":\"stop\"}", from: other), "\"ok\":false")
expect("another user's release of the block", said("{\"verb\":\"release\"}", from: other), "\"error\":\"refused: only the user at the console")
expect("another user's tun", said("{\"verb\":\"tun\"}", from: other), "\"error\":\"refused: only the user at the console")
expect("a status is answered", said("{\"verb\":\"status\"}", from: other), "\"ok\":true")
expect("in the eighth protocol", said("{\"verb\":\"status\"}", from: other), "\"protocol\":8")
expect("a line for a program nobody started", said("{\"verb\":\"line-say\",\"pid\":1,\"line\":\"x\"}", from: consoleUser),
       "\"error\":\"the line is not this user's\"")

print("\n== what is handed to a line's stdin: one line, at most 4 KiB")
func refused(_ text: String) -> String { LineChild.refusal(of: text) ?? "ok" }
expect("a command", refused("{\"id\":1,\"command\":\"groups\"}"), "^ok$")
expect("4096 bytes", refused(String(repeating: "x", count: 4096)), "^ok$")
expect("4097 bytes", refused(String(repeating: "x", count: 4097)), "at most 4096 bytes")
expect("the bytes count, not the characters", refused(String(repeating: "é", count: 2049)), "at most 4096 bytes")
for (what, text) in [("a line feed", "a\nb"), ("a return", "a\rb"), ("both", "a\r\nb")] {
    expect("\(what) inside", refused(text), "one line$")
}
expect("nothing", refused(""), "nothing to say")

print("\n== the hold: which kind is asked for, and what it lets out")
func hold(_ object: [String: Any]) -> HoldRequest? {
    (try? HoldRequest.parse(object)) ?? nil
}
expect("a hold that says nothing is a kill switch's", "\(hold(["interface": "utun225"])?.keep ?? false)", "^true$")
expect("a session's hold goes with its tunnel", "\(hold(["interface": "utun225", "keep": false])?.keep ?? true)", "^false$")
let rules = TrafficHold.rules(for: HoldRequest(interface: "utun225", passes: []))
func line(of text: String) -> Int {
    rules.components(separatedBy: "\n").firstIndex { $0.contains(text) } ?? -1
}
expect("names are refused beside the tunnel, on both ports", rules, "block return out quick proto \\{ tcp, udp \\} from any to any port \\{ 53, 853 \\}")
expect("the tunnel's resolver is refused beside it", rules, "block return out quick inet from any to 172\\.19\\.0\\.2")
expect("both before the local network is let out",
       "\(line(of: "port { 53, 853 }") < line(of: "10.0.0.0/8")) \(line(of: "to 172.19.0.2") < line(of: "172.16.0.0/12"))", "^true true$")
expect("a public range is not in the local network", "\(rules.contains("203.0.113") || rules.contains("198.51.100"))", "^false$")
expect("and it ends refusing", rules, "block return out quick all\n?$")

print("\n== a client that says nothing costs a while, not the daemon")
func pair() -> (Int32, Int32) {
    var fds: [Int32] = [0, 0]
    precondition(socketpair(AF_UNIX, SOCK_STREAM, 0, &fds) == 0)
    return (fds[0], fds[1])
}
func taken(_ sent: String?, closing: Bool) -> String {
    let (ours, theirs) = pair()
    defer { close(ours); if !closing { close(theirs) } }
    if let sent { _ = sent.withCString { write(theirs, $0, strlen($0)) } }
    if closing { close(theirs) }
    let started = Date()
    let read = readRequest(ours, within: (0.3, 0.6))
    let seconds = Date().timeIntervalSince(started)
    return "\(read?.trimmingCharacters(in: .newlines) ?? "nothing") \(seconds < 2 ? "soon" : "late")"
}
expect("silent", taken(nil, closing: false), "^nothing soon$")
expect("half a request and no more", taken("{\"verb\":", closing: false), "^nothing soon$")
expect("a whole request", taken("{\"verb\":\"status\"}\n", closing: false), "^\\{\"verb\":\"status\"\\} soon$")
expect("a request ended by hanging up", taken("{}", closing: true), "^\\{\\} soon$")
let named = pair()
expect("the peer's process is named by the kernel", "\(peerProcess(named.0) ?? 0)", "^\(getpid())$")
close(named.0)
close(named.1)

print("\n== the requirements name our own identifiers, not the team alone")
let team = "^anchor apple generic and certificate leaf\\[subject\\.OU\\] = \"3QJG3J7L66\" and "
let hevRule = PeerAuthority.requirement(identifiers: [PeerAuthority.hevIdentifier])
let stepRule = PeerAuthority.requirement(identifiers: [PeerAuthority.stepIdentifier])
let lineRule = PeerAuthority.requirement(identifiers: PeerAuthority.lineIdentifiers)
expect("hev", hevRule, team + "\\(identifier \"org\\.olcbox\\.app\\.hev\"\\)$")
expect("the helper's own copy, for the step into a group", stepRule,
       team + "\\(identifier \"org\\.olcbox\\.app\\.desktopApp\\.tunneld\"\\)$")
expect("a line's program", lineRule,
       team + "\\(identifier \"org\\.olcbox\\.app\\.engine\" or identifier \"org\\.olcbox\\.app\\.ext\"\\)$")
func compiles(_ text: String) -> Bool {
    var requirement: SecRequirement?
    return SecRequirementCreateWithString(text as CFString, [], &requirement) == errSecSuccess
}
expect("all of them compile as code requirements",
       "\(compiles(hevRule)) \(compiles(stepRule)) \(compiles(lineRule)) \(compiles(PeerAuthority.clientRequirement))",
       "^true true true true$")
expect("a program this team did not sign is none of them",
       "\(PeerAuthority.isTrusted(at: URL(fileURLWithPath: CommandLine.arguments[0]), as: [PeerAuthority.stepIdentifier]))", "^false$")

print()
print(failed == 0 ? "the helper's parts do what the document says" : "the helper's parts do not do what the document says")
exit(Int32(failed))
