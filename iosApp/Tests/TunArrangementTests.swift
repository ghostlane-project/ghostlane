import Foundation

/// Compiled with the production TunArrangement and HevConfiguration by
/// scripts/test-ios-tun-arrangement.sh.
/// No Cores framework, signing identity or device is needed; a swift.org
/// toolchain on Linux runs it as well as Xcode does.
///
/// Given the repository root as its argument, it also reads the configs the
/// shared Kotlin writes (RustCoreConfigDumpTest's reference files, every
/// `*ios-core-*.json`: a line of every kind the core runs), so the parser is
/// held to the builder and not only to a copy of its output here.
@main
enum TunArrangementTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    // core.json's inbounds as XrayConfig.buildIosCore writes them, trimmed to
    // what the parser reads and one neighbour of each.
    static let core = #"""
    {"inbounds":[{"tag":"in","port":10810,"listen":"127.0.0.1","protocol":"socks","settings":{"auth":"password","accounts":[{"user":"cu","pass":"cp"}],"udp":true}},{"tag":"tun","protocol":"tun"}],"outbounds":[{"protocol":"vless","tag":"out"}]}
    """#
    // The same as the app wrote it up to 1.0.565, for a core behind hev.
    static let before = core.replacingOccurrences(of: #",{"tag":"tun","protocol":"tun"}"#, with: "")
    // sing-box's SOCKS inbound, which no build writes any more: its users
    // are not Xray's accounts, and its file decides nothing.
    static let singBox = #"""
    {"inbounds":[{"type":"socks","tag":"in","listen":"127.0.0.1","listen_port":10810,"users":[{"username":"u","password":"p"}]}],"outbounds":[{"type":"vless","tag":"out"}]}
    """#
    static let olcrtc = LoopbackSocks(port: 10810, username: "ou", password: "op")

    /// The lines of one section of hev's YAML, nil when it has none.
    static func section(_ name: String, of yaml: String) -> [String]? {
        let lines = yaml.components(separatedBy: "\n")
        guard let at = lines.firstIndex(of: name + ":") else { return nil }
        return lines[(at + 1)...].prefix { $0.hasPrefix("  ") }.map { $0.trimmingCharacters(in: .whitespaces) }
    }

    static func main() {
        // The core's SOCKS inbound: its port and login, in Xray's field names.
        let login = TunArrangement.xraySocksLogin(in: core)
        check(login?.username == "cu" && login?.password == "cp", "Xray's accounts[].user/pass")
        check(TunArrangement.xraySocksPort(in: core) == 10810, "Xray's port")
        let otherPort = core.replacingOccurrences(of: #""port":10810"#, with: #""port":20810"#)
        check(TunArrangement.xraySocksPort(in: otherPort) == 20810, "the port is read, not assumed")
        let noPort = core.replacingOccurrences(of: #""port":10810,"#, with: "")
        check(TunArrangement.xraySocksPort(in: noPort) == TunArrangement.defaultSocksPort, "no port: the one the builder uses")
        let noAuth = core.replacingOccurrences(of: #""auth":"password","#, with: "")
        check(TunArrangement.xraySocksLogin(in: noAuth) == nil, "an inbound without auth demands no login")
        check(TunArrangement.xraySocksLogin(in: "not json") == nil, "a config that does not parse")
        check(TunArrangement.xraySocksPort(in: "not json") == TunArrangement.defaultSocksPort, "a config that does not parse: the builder's port")
        check(TunArrangement.xraySocksLogin(in: singBox) == nil, "sing-box's users are not Xray's accounts")

        // The decision, from core.json and olcrtc.json alone: the core's
        // lines on ghostlane-core's xray core, a room on its olcRTC client,
        // and neither file a refusal. The app writes one of them for every
        // line it starts and refuses, naming the line, any it cannot.
        let coreSocks = LoopbackSocks(port: 10810, username: "cu", password: "cp")
        check(TunArrangement.decide(coreConfig: core, olcrtcSocks: nil) == .core(coreSocks),
              "core.json: the Rust core with the tun, its login read from core.json")
        check(before != core && TunArrangement.decide(coreConfig: before, olcrtcSocks: nil) == .engineBehindHev(.core, coreSocks),
              "a core.json of an app from before: the core behind hev")
        check(TunArrangement.decide(coreConfig: core, olcrtcSocks: olcrtc) == .engineBehindHev(.olcrtc, olcrtc),
              "olcRTC is asked first, as it always was")
        check(TunArrangement.decide(coreConfig: nil, olcrtcSocks: olcrtc) == .engineBehindHev(.olcrtc, olcrtc),
              "olcrtc.json: the Rust olcRTC client behind hev")
        check(TunArrangement.decide(coreConfig: nil, olcrtcSocks: nil) == .refused(TunArrangement.noLine),
              "neither file: refused")
        // What the running tunnel takes in place: any core for one that has
        // the tun, and behind hev only what the hev that runs is set for.
        let onTun = TunArrangement.core(coreSocks)
        let onCore = TunArrangement.engineBehindHev(.core, coreSocks)
        let onRoom = TunArrangement.engineBehindHev(.olcrtc, olcrtc)
        let onExt = TunArrangement.engineBehindHev(.ext, olcrtc)
        check(onTun.canBeReplaced(by: onTun), "a line of the core for another")
        check(onTun.canBeReplaced(by: .core(LoopbackSocks(port: 20810, username: "cu", password: "new"))),
              "a port and a login of its own: nothing in front of the core has the old ones")
        check(!onTun.canBeReplaced(by: onRoom) && !onRoom.canBeReplaced(by: onTun), "a room, whose tun is hev's")
        check(!onCore.canBeReplaced(by: onTun) && !onTun.canBeReplaced(by: onCore), "a core behind hev")
        check(onCore.canBeReplaced(by: onCore), "a line of the core behind hev for another")
        check(onRoom.canBeReplaced(by: onRoom), "a room for another")
        check(!onCore.canBeReplaced(by: onRoom) && !onRoom.canBeReplaced(by: onCore), "another UDP mode and login")
        check(!onCore.canBeReplaced(by: .engineBehindHev(.core, LoopbackSocks(port: 20810, username: "cu", password: "cp"))),
              "another port")
        check(!onCore.canBeReplaced(by: .engineBehindHev(.core, LoopbackSocks(port: 10810, username: "cu", password: "new"))),
              "another password")
        check(!onExt.canBeReplaced(by: onExt) && !onRoom.canBeReplaced(by: onExt), "the external module's line")
        check(!onCore.canBeReplaced(by: .refused(TunArrangement.noLine)), "no line")

        // An olcrtc.json the app marked for the external module: the module
        // behind hev, on the port and login of that start, as plain SOCKS5.
        check(TunArrangement.decide(coreConfig: nil, olcrtcSocks: olcrtc, externalModule: true) == .engineBehindHev(.ext, olcrtc),
              "olcrtc.json marked for the external module: the module behind hev")
        check(TunArrangement.decide(coreConfig: core, olcrtcSocks: olcrtc, externalModule: true) == .engineBehindHev(.ext, olcrtc),
              "asked first, as olcrtc.json is")
        check(TunArrangement.decide(coreConfig: core, olcrtcSocks: nil, externalModule: true) == .core(coreSocks),
              "the mark means nothing without olcrtc.json")
        check(TunArrangement.engineBehindHev(.ext, olcrtc).hevUdp == "udp", "the external module: UDP ASSOCIATE")
        check(TunArrangement.engineBehindHev(.ext, olcrtc).engineLabel == "ext+hev", "label: ext+hev")
        check(TunArrangement.decide(coreConfig: "", olcrtcSocks: nil) == .refused(TunArrangement.noLine),
              "an empty core.json is no core.json")
        check(TunArrangement.noLine.contains("core.json") && TunArrangement.noLine.contains("olcrtc.json"),
              "the refusal names the files it looked for")
        check(!TunArrangement.noLine.contains("Go") && !TunArrangement.noLine.contains("sing-box"),
              "and sends nobody looking for an engine this build does not carry")

        // What follows from it: what hev forwards to and how it carries UDP,
        // and what the diagnostics call it.
        let refused = TunArrangement.refused(TunArrangement.noLine)
        check(onTun.socks == coreSocks && onCore.socks == coreSocks, "the core's port")
        check(onRoom.socks == olcrtc, "hev forwards to olcRTC's port")
        check(refused.socks == nil, "nothing to forward to on a refusal")
        check(onTun.isCore && onCore.isCore && !onRoom.isCore && !onExt.isCore && !refused.isCore, "what is a core's line")
        check(TunArrangement.engineBehindHev(.core, coreSocks).hevUdp == "tcp",
              "the core: UDP in hev's TCP lane (its password inbound refuses UDP ASSOCIATE for 0.0.0.0:0)")
        check(TunArrangement.engineBehindHev(.olcrtc, olcrtc).hevUdp == "udp", "olcRTC: UDP ASSOCIATE, as before")
        check(onTun.engineLabel == "rust", "label: rust, the app's own")
        check(onCore.engineLabel == "rust+hev", "label: rust+hev")
        check(TunArrangement.engineBehindHev(.olcrtc, olcrtc).engineLabel == "olcrtc+hev", "label: olcrtc+hev")
        check(refused.engineLabel == "none", "label: none")

        // Who answers the system's questions about names: hev in front of a
        // room, the engine everywhere else.
        check(onRoom.hevAnswersNames, "a room: hev, with an address it made up")
        check(!onTun.hevAnswersNames && !onCore.hevAnswersNames, "the core: its own, by the line's rules")
        check(!onExt.hevAnswersNames && !refused.hevAnswersNames, "the external module: the module")

        // What hev is told of it.
        let room = HevConfiguration.yaml(socks: olcrtc, mtu: 9000, udp: onRoom.hevUdp, namesAt: "203.0.113.53")
        check(section("mapdns", of: room) == ["address: 203.0.113.53", "port: 53", "network: 198.19.0.0",
                                              "netmask: 255.255.0.0", "cache-size: 10000"],
              "the resolver hev answers at, and the addresses it makes up")
        let line = HevConfiguration.yaml(socks: coreSocks, mtu: 9000, udp: onCore.hevUdp, namesAt: nil)
        check(section("mapdns", of: line) == nil, "nothing about names where the engine answers them")
        for (yaml, socks, udp) in [(room, olcrtc, "udp"), (line, coreSocks, "tcp")] {
            check(section("tunnel", of: yaml) == ["mtu: 9000"], "the tun's MTU and no interface to set up")
            check(section("socks5", of: yaml) == ["port: 10810", "address: 127.0.0.1", "udp: '\(udp)'",
                                                  "username: '\(socks.username!)'", "password: '\(socks.password!)'"],
                  "the engine's port, its login and how it takes UDP")
            check(section("misc", of: yaml)?.contains("max-session-count: 768") == true, "the phone's own bounds")
        }
        let quoted = HevConfiguration.yaml(socks: LoopbackSocks(port: 1, username: "o'u", password: "p'w"),
                                           mtu: 9000, udp: "udp", namesAt: nil)
        check(section("socks5", of: quoted)?.contains("username: 'o''u'") == true
              && section("socks5", of: quoted)?.contains("password: 'p''w'") == true, "a quote in a login ends nothing")

        // The builder's own output, when the repository is at hand: every
        // core.json reference of the iPhone's, whatever kind of line it is.
        var read = 0
        if CommandLine.arguments.count > 1 {
            let configs = URL(fileURLWithPath: CommandLine.arguments[1])
                .appendingPathComponent("sharedUI/src/jvmTest/resources/reference-configs")
            let names = ((try? FileManager.default.contentsOfDirectory(atPath: configs.path)) ?? [])
                .filter { $0.contains("ios-core-") && $0.hasSuffix(".json") }
                .sorted()
            // The first six lines and one of each kind added beside them: the
            // list is the directory's, and these say it is the right one.
            for slug in ["reality", "grpc-reality", "webtunnel-ws", "webtunnel-httpupgrade", "hysteria2", "xhttp",
                         "trojan", "shadowsocks", "shadowsocks-2022", "vmess-raw", "vless-tls", "vless-none"] {
                check(names.contains("ios-core-\(slug).json") && names.contains("bypass-ios-core-\(slug).json"),
                      "ios-core-\(slug).json and its Bypass Russia twin are among the references")
            }
            for name in names {
                guard let text = try? String(contentsOf: configs.appendingPathComponent(name), encoding: .utf8) else {
                    check(false, "\(name) cannot be read under \(configs.path)")
                    return
                }
                guard case .core(let socks) = TunArrangement.decide(coreConfig: text, olcrtcSocks: nil) else {
                    check(false, "\(name): the Rust core with the tun")
                    return
                }
                check(socks.port == 10810, "\(name): the builder's port")
                check(socks.username?.isEmpty == false && socks.password?.isEmpty == false, "\(name): the builder's login")
                read += 1
            }

            // The addresses hev makes up are of the core's block: no network
            // gives one out, and a rule for the local network takes none of
            // them past the room.
            let kotlin = URL(fileURLWithPath: CommandLine.arguments[1])
                .appendingPathComponent("sharedUI/src/commonMain/kotlin/org/olcbox/app/net")
            let ofTheCore = (try? String(contentsOf: kotlin.appendingPathComponent("core/CoreDns.kt"), encoding: .utf8)) ?? ""
            check(ofTheCore.contains("FAKE_IP_POOL = \"198.18.0.0/15\"")
                  && HevConfiguration.namesNetwork == "198.19.0.0", "the block the core makes its own up in")
            let ranges = (try? String(contentsOf: kotlin.appendingPathComponent("XrayConfig.kt"), encoding: .utf8)) ?? ""
            check(ranges.contains("\"100.64.0.0/10\"") && !ranges.contains("\"198.18.0.0/15\""),
                  "no address of the local network")
        }

        print("ok (\(read) reference configs)")
    }
}
