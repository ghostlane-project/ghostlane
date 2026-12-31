//! The command line: the commands, their flags and help, and the exit codes
//! (0 done, 1 refused or failed, 2 a command line that says nothing usable,
//! 3 no daemon to ask, or none this user may ask).
//!
//! `VERBS` is the one table of the commands: the parser, the help, the shell
//! completions and the man page (`shell_files`) are all read from it. What is
//! printed is for a person and may change; `--json`, the exit codes and the
//! control socket are for programs and keep their meaning. On a terminal
//! `ghostlane` alone and `ghostlane connect` alone ask (`menu`), and a connect
//! is followed until it is up (`progress`); anywhere else they do not.
//!
//! `run` is the daemon: it reads the config, applies the arguments and the
//! environment to it as the Go daemon did at its start, and serves the
//! control socket from the daemon's thread (`daemon::program`).

use std::fmt::Write as _;
use std::io::{self, Read as _, Write};
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::thread;

use base64::engine::general_purpose::STANDARD;
use base64::Engine as _;
use gocompat::text::{hex, quote};
use gocompat::time::Timestamp;
use sha2::{Digest as _, Sha256};
use signal_hook::consts::{SIGINT, SIGTERM};
use signal_hook::iterator::Signals;

use crate::daemon::program::{self, Settings};
use crate::engine;
use crate::ipc::{self, CallError, EntryView, Request, Response, Server, Status, VersionInfo};
use crate::store::{self, Config, Selection, Subscription};
use crate::terminal::{self, plain, quoted, Machine, Shell, Tone};
use crate::{menu, progress};

/// Set at build time (`GHOSTLANE_VERSION`), as the Go build sets its own.
pub const VERSION: &str = match option_env!("GHOSTLANE_VERSION") {
    Some(version) => version,
    None => "dev",
};

/// How a link is added, as a next step names it: typed into the command, the
/// link stays in the shell's history, and in the log sudo keeps.
const ADD: &str = "ghostlane add -";

/// The most `add -` reads: a list's body handed over by hand is far smaller.
const LONGEST_INPUT: u64 = 1 << 20;

/// What `version --json` says of an engine that is not there to ask.
const NO_ENGINE: &str = "unknown";

/// The key every release's SHA256SUMS is signed with (base64 of its DER);
/// install.sh carries the same one.
const RELEASE_KEY: &str = "MCowBQYDK2VwAyEAz252wYKYdbLzn/fyN1ZvGt7oTDNZTNJrWosR8/L+S/0=";

const USAGE_HEAD: &str = r#"ghostlane: Ghostlane for Linux servers and boxes.
Connects the lines of your subscription: olcRTC rooms (a tunnel inside a
video call), VLESS Reality, Hysteria2, XHTTP, TUIC, AnyTLS, WireGuard,
AmneziaWG and MASQUE, with failover between them.
Routes the machine through the tunnel: the whole box (tun) or a local
proxy (proxy).

Usage:
  ghostlane <command> [arguments] [flags]
  ghostlane            on a terminal: a menu to do all of it from

Commands:
"#;

const USAGE_TAIL: &str = r#"
Quick start:
  ghostlane add -                      # asks for the link your provider gave you
  ghostlane connect                    # asks where to and how
  ghostlane connect DE --proxy         # SOCKS5 + HTTP on 127.0.0.1:1080, no privileges
  ghostlane connect DE --tun           # the whole machine; SSH and your services keep working
  ghostlane status

The service takes commands from root and the group ghostlane: as another
user write sudo in front (sudo ghostlane status).

Flags of every command (write them after it):
  --socket <path>   control socket (default /run/ghostlane/ghostlane.sock)
  --json            machine-readable output for list, status and version

Docs: https://github.com/ghostlane-project/ghostlane/blob/main/docs/cli.md
"#;

const HELP_ADD: &str = r#"ghostlane add <source>

Adds a subscription and fetches it at once. <source> is one of:
  -                   asks for the link, and does not show it; in a script, or
                      with < link.txt, the link is read from the input
  a list URL          https://provider.example/sub/…  (as your provider gives it)
  a ghostlane:// link ghostlane://add?url=…  or  ghostlane://add/<url>
  one line            'olcrtc://dion?vp8channel@…#<key>$DE · olcRTC', or a vless://,
                      hysteria2:// (hy2://), tuic://, anytls://, wireguard:// (wg://,
                      awg://), masque:// or vpn:// line, as a provider hands them out
  a .conf             a WireGuard or AmneziaWG config file: ghostlane add - < wg.conf

The list is refreshed by itself on the interval the provider announces (every
hour when it announces none) and on 'ghostlane refresh'. The URL is a credential: it is stored
root-only under /var/lib/ghostlane and never printed in full. Typed into the
command it stays in the shell's history, and with sudo in the system's log:
'ghostlane add -' and the menu keep it out of both.

Examples:
  ghostlane add -
  ghostlane add - < link.txt
  ghostlane add 'https://sub.example/sub/a1b2c3/token?c=olcbox'
  ghostlane add 'olcrtc://dion?vp8channel@room_x#<64 hex>$DE · VP8 · DION'
  ghostlane add 'vless://<uuid>@203.0.113.9:443?type=tcp&security=reality&sni=…&pbk=…&sid=…&flow=xtls-rprx-vision#DE'
"#;

const HELP_LIST: &str = r#"ghostlane list [--json]

Shows every line of every subscription: its index (for 'connect <index>'),
country, kind (olcrtc, vless, hysteria2, tuic, anytls, wireguard, amneziawg,
masque), carrier, label and the provider's description of it; a column with
nothing in it is left out. A line this version cannot connect (VLESS over
grpc/ws, trojan, shadowsocks, vmess, socks5) is listed with a note saying why.
A list whose provider turned this device away has no lines, and the reason is
printed under the table.

Example:
  ghostlane list
  #  COUNTRY  KIND    CARRIER   LABEL
  1  DE       olcrtc  dion      🇩🇪 DE · VP8
  2  DE       olcrtc  mtslink   🇩🇪 DE · VP8 · MTS
"#;

const HELP_CONNECT: &str = r#"ghostlane connect <selector> [--tun [--kill-switch] | --proxy] [--subscription <url-prefix>]

<selector> is a country code (all of that country's lines, tried in the
list's order with failover between them, rooms and servers alike), an
exact label from 'list' (one line), or an index from 'list'. The country is
the code a label begins with, or else the flag in it; lines with neither (city
names), or with two different flags, are selected by label or index.

On a terminal, 'ghostlane connect' alone asks: a country or a server by its
number, then how it should work. The command then stays until the line is up,
and says what is tried; Ctrl+C leaves it to the service. In a script it
returns at once, and 'status' tells the outcome.

Every line and room runs in ghostlane-engine. In tun mode a server is
proven through a local proxy first, so a dead server never gets the tun.

  --proxy   (default) a local SOCKS5 + HTTP proxy on 127.0.0.1:1080; needs no
            privileges; 'status' prints the environment lines to paste.
  --tun     routes the whole machine through the tunnel. Inbound services
            (SSH, web, databases) keep answering on the public address; private
            ranges go into the tunnel too (an olcRTC room dials them directly);
            IPv6 is refused rather than leaked. Needs the service's
            CAP_NET_ADMIN (the installed unit has it).
  --kill-switch  with --tun: while the selection stands and no line is up
            (boot, a failover, a dead server), traffic that is not for the
            tunnel is refused instead of leaking. The LAN, Docker networks and
            inbound services keep working; 'disconnect' or stopping the service
            opens the box again. Connections opened before the switch keep
            their path.
  A service that runs as root (a container, 'ghostlane run' by hand) leaves
  what root runs outside the tunnel and the kill switch: they let past the
  service's own user. The packages give it a user of its own.

The selection is remembered: the service reconnects it after a reboot.
A line that does not answer within a minute, or three failed liveness probes
in a row, moves the connection to the next line of the selection. A line
chosen by its label or index stays that line, in its own list: while that
list's provider turns this device away, the connection waits ('status' says
why) and never moves to another list's line.

Examples:
  ghostlane connect DE --tun
  ghostlane connect "🇩🇪 DE · SJ" --proxy
  ghostlane connect 6
"#;

const HELP_STATUS: &str = r#"ghostlane status [--json]

Prints the state (idle | connecting | up | failed), the selection and mode,
the connected line and carrier, since when, the last error, the proxy
addresses with the export lines to paste, and each subscription with its
next refresh, traffic quota and last error. When nothing is connected it says
what to do next.
"#;

const HELP_DISCONNECT: &str = r#"ghostlane disconnect

Stops the tunnel (the tun and its rules go away; traffic flows directly
again) and clears the stored selection, so nothing reconnects at boot.
"#;

const HELP_REFRESH: &str = r#"ghostlane refresh

Re-fetches every subscription now; the service also does so on its own at the
times 'status' shows. A refresh never disconnects by itself;
if the connected room or key was rotated, the daemon reconnects to the new one.
A list that could not be fetched, or whose provider turned this device away,
is named with the reason.
"#;

const HELP_REMOVE: &str = r#"ghostlane remove <subscription>

Removes a subscription by its URL, by the masked URL 'status' shows
(prefix is enough), or by its title. Removing the subscription in use
disconnects first.

Example:
  ghostlane remove 'https://sub.example/sub/a1b2c3/'
"#;

const HELP_VERSION: &str = r#"ghostlane version [--json]

Prints the version, the version of the engine beside the program and the
commit of its core, whether this build reads encrypted (crypt1) lists, and the
sha256 of the public key every release is signed with (install.sh verifies
against it).
"#;

const HELP_RUN: &str = r#"ghostlane run [--state-dir <dir>] [--socket <path>] [--subscription <url> | --subscription-file <path>] [--connect <selector> --mode tun|proxy [--kill-switch]]

The daemon, in the foreground. systemd (or OpenRC) runs it as user ghostlane
with CAP_NET_ADMIN; in a container run it yourself:

  ghostlane run --state-dir /data --subscription 'https://…' --connect DE --mode proxy

The list's address is a credential: a command line shows it to every user of the
machine, so give it in GHOSTLANE_SUBSCRIPTION, or in a file (--subscription-file,
or GHOSTLANE_SUBSCRIPTION_FILE) that only you can read. --subscription is first
when several are given.

The proxy is set through the environment in a container: GHOSTLANE_PROXY_LISTEN
(0.0.0.0 to publish the port), GHOSTLANE_PROXY_PORT, GHOSTLANE_PROXY_USER and
GHOSTLANE_PROXY_PASS: a listen that is not loopback needs the credentials.
For --mode tun the container needs --cap-add NET_ADMIN --device /dev/net/tun.
Other flags: --probe-url <url> (liveness probe through the tunnel).
Image: ghcr.io/ghostlane-project/ghostlane-cli (see docs/cli.md).

On a router (GHOSTLANE_PROFILE=router; the router packages are built so) the
state directory is /etc/ghostlane and the socket /var/run/ghostlane.sock;
GHOSTLANE_STATE_DIR and GHOSTLANE_SOCKET name others (Entware: /opt/etc and
/opt/var/run), for the commands too. The router's own tools route (XKeen,
Podkop): point them at the SOCKS5 port, 127.0.0.1:1080. See docs/routers.md.
"#;

/// One command.
pub struct Verb {
    pub name: &'static str,
    /// Its argument as the help writes it; empty when it takes none.
    pub argument: &'static str,
    /// One line on it.
    pub summary: &'static str,
    /// `ghostlane help <name>`.
    pub help: &'static str,
    /// The flags that mean something for it, of those its parser reads.
    pub flags: &'static [&'static str],
}

/// The commands, in the order the help shows them.
pub const VERBS: &[Verb] = &[
    Verb {
        name: "add",
        argument: "<source>",
        summary: "Add the link your provider gave you: a list, or one server",
        help: HELP_ADD,
        flags: &["socket", "json"],
    },
    Verb {
        name: "list",
        argument: "",
        summary: "Every line with its number, country and carrier",
        help: HELP_LIST,
        flags: &["json", "subscription", "socket"],
    },
    Verb {
        name: "connect",
        argument: "<selector>",
        summary: "Connect a country (DE), a name or a number from the list",
        help: HELP_CONNECT,
        flags: &[
            "proxy",
            "tun",
            "kill-switch",
            "subscription",
            "socket",
            "json",
        ],
    },
    Verb {
        name: "status",
        argument: "",
        summary: "What is connected, since when, and the proxy lines to paste",
        help: HELP_STATUS,
        flags: &["json", "socket"],
    },
    Verb {
        name: "disconnect",
        argument: "",
        summary: "Stop the tunnel and forget the selection",
        help: HELP_DISCONNECT,
        flags: &["socket", "json"],
    },
    Verb {
        name: "refresh",
        argument: "",
        summary: "Fetch every list again now",
        help: HELP_REFRESH,
        flags: &["socket", "json"],
    },
    Verb {
        name: "remove",
        argument: "<sub>",
        summary: "Remove a list or a server by its title or its address",
        help: HELP_REMOVE,
        flags: &["socket", "json"],
    },
    Verb {
        name: "version",
        argument: "",
        summary: "The version, its engine and the release signing key",
        help: HELP_VERSION,
        flags: &["json"],
    },
    Verb {
        name: "run",
        argument: "",
        summary: "The daemon itself (the service runs it; use it in containers)",
        help: HELP_RUN,
        flags: &[
            "state-dir",
            "socket",
            "subscription",
            "subscription-file",
            "connect",
            "mode",
            "kill-switch",
            "probe-url",
        ],
    },
];

pub fn verb(name: &str) -> Option<&'static Verb> {
    VERBS.iter().find(|verb| verb.name == name)
}

/// What `ghostlane help` prints.
pub fn usage() -> String {
    let mut text = USAGE_HEAD.to_string();
    for verb in VERBS {
        let form = format!("{} {}", verb.name, verb.argument);
        let _ = writeln!(text, "  {form:<20} {}", verb.summary);
    }
    let _ = writeln!(
        text,
        "  {:<20} This text, or one command's details and examples",
        "help [command]"
    );
    text.push_str(USAGE_TAIL);
    text
}

/// The names of `VERBS` (the parity ledger reads this list; a test holds the
/// two together).
pub const COMMANDS: &[&str] = &[
    "run",
    "version",
    "add",
    "list",
    "connect",
    "disconnect",
    "status",
    "refresh",
    "remove",
];

/// Runs one command line (without the program's name) for a program: nothing
/// is asked and nothing is coloured. Returns the exit code.
pub fn run(args: &[String], stdout: &mut dyn Write, stderr: &mut dyn Write) -> u8 {
    run_on(
        args,
        &mut Shell {
            input: &mut io::empty(),
            out: stdout,
            err: stderr,
            asks: false,
            colour: false,
            machine: Machine::here(),
        },
    )
}

/// Runs one command line for whoever is at `shell`.
pub fn run_on(args: &[String], shell: &mut Shell<'_>) -> u8 {
    let Some((command, rest)) = args.split_first() else {
        if shell.asks {
            return menu::run(shell, &socket_here());
        }
        say!(shell.err, "{}", usage());
        return 2;
    };
    match (command.as_str(), verb(command)) {
        ("-h" | "--help" | "help", _) => match rest.first() {
            None => {
                say!(shell.out, "{}", usage());
                0
            }
            Some(topic) => match verb(topic) {
                Some(verb) => {
                    say!(shell.out, "{}", verb.help);
                    0
                }
                None => {
                    let near = did_you_mean("ghostlane help ", topic, &names());
                    sayln!(shell.err, "no help for {}{near}", quote(topic));
                    sayln!(shell.err, "See 'ghostlane help' for the commands.");
                    2
                }
            },
        },
        ("-V" | "--version", _) => version(rest, shell),
        (_, None) => unknown_command(command, shell),
        (_, Some(verb)) => match (rest.first().map(String::as_str), verb.name) {
            (Some("-h" | "--help"), _) => {
                say!(shell.out, "{}", verb.help);
                0
            }
            (_, "run") => run_daemon(rest, shell),
            (_, "version") => version(rest, shell),
            _ => client(verb, rest, shell),
        },
    }
}

fn names() -> Vec<&'static str> {
    VERBS.iter().map(|verb| verb.name).collect()
}

/// A command there is not: the message, the one that was probably meant, and
/// where to look. The whole help here pushed the message off the screen.
fn unknown_command(command: &str, shell: &mut Shell<'_>) -> u8 {
    if command.contains("://") {
        sayln!(
            shell.err,
            "this is a link; add it with this, which asks for it:\n  {}{ADD}",
            shell.machine.again()
        );
        return 2;
    }
    if command.starts_with('-') {
        sayln!(
            shell.err,
            "unknown flag {}: a flag follows its command, as in 'ghostlane status --json'",
            quote(command)
        );
    } else {
        let near = did_you_mean("ghostlane ", command, &names());
        sayln!(shell.err, "unknown command {}{near}", quote(command));
        if let ("log" | "logs", Some(log)) = (command, shell.machine.log()) {
            sayln!(shell.err, "The service's log:  {log}");
        }
    }
    sayln!(shell.err, "See 'ghostlane help' for the commands.");
    2
}

/// Words people type for a command that has another name.
const OTHER_WORDS: &[(&str, &str)] = &[
    ("ls", "list"),
    ("servers", "list"),
    ("import", "add"),
    ("start", "connect"),
    ("up", "connect"),
    ("stop", "disconnect"),
    ("down", "disconnect"),
    ("off", "disconnect"),
    ("info", "status"),
    ("update", "refresh"),
    ("rm", "remove"),
    ("delete", "remove"),
    ("daemon", "run"),
];

/// "; did you mean 'ghostlane list'?", or nothing when no name is near.
fn did_you_mean(before: &str, word: &str, names: &[&'static str]) -> String {
    match nearest(word, names) {
        Some(name) => format!("; did you mean '{before}{name}'?"),
        None => String::new(),
    }
}

fn nearest(word: &str, names: &[&'static str]) -> Option<&'static str> {
    let word = word.to_lowercase();
    if let Some((_, name)) = OTHER_WORDS.iter().find(|(other, _)| *other == word) {
        return names.iter().copied().find(|known| known == name);
    }
    if word.len() >= 2 {
        if let Some(name) = names.iter().find(|name| name.starts_with(&word)) {
            return Some(name);
        }
    }
    // one slip in a short word, two in a longer one: more is another word
    let limit = if word.chars().count() <= 4 { 1 } else { 2 };
    names
        .iter()
        .map(|name| (slips(&word, name), *name))
        .min_by_key(|(slips, _)| *slips)
        .filter(|(slips, _)| *slips <= limit)
        .map(|(_, name)| name)
}

/// How many slips make one word the other: a letter too many, one missing,
/// one wrong, or two neighbours swapped.
fn slips(from: &str, to: &str) -> usize {
    let (from, to): (Vec<char>, Vec<char>) = (from.chars().collect(), to.chars().collect());
    let mut before: Vec<usize> = Vec::new();
    let mut last: Vec<usize> = (0..=to.len()).collect();
    for i in 1..=from.len() {
        let mut row = vec![i];
        for j in 1..=to.len() {
            let wrong = usize::from(from[i - 1] != to[j - 1]);
            let mut best = (last[j - 1] + wrong).min(last[j] + 1).min(row[j - 1] + 1);
            if i > 1 && j > 1 && from[i - 1] == to[j - 2] && from[i - 2] == to[j - 1] {
                best = best.min(before[j - 2] + 1);
            }
            row.push(best);
        }
        before = std::mem::replace(&mut last, row);
    }
    last[to.len()]
}

/// What this build is made of, for `version` and for the daemon's answer.
pub fn version_info() -> VersionInfo {
    version_with(&engine_here())
}

fn version_with(engine: &Result<engine::Version, String>) -> VersionInfo {
    let (name, pin) = match engine {
        Ok(engine) => (engine.engine.clone(), engine.pin.clone()),
        Err(_) => (NO_ENGINE.to_string(), String::new()),
    };
    VersionInfo {
        version: VERSION.to_string(),
        engine: name,
        core: pin,
        crypt1: program::decryptor().is_some(),
        ..VersionInfo::default()
    }
}

/// What the engine beside this program says of itself, or why there is no
/// word from it.
fn engine_here() -> Result<engine::Version, String> {
    engine::locate_here().and_then(|program| engine::check_version(&program))
}

/// The sha256 of the release signing key, as install.sh prints it.
pub fn release_key_fingerprint() -> String {
    match STANDARD.decode(RELEASE_KEY) {
        Ok(der) => hex(&Sha256::digest(der)),
        Err(_) => "invalid".to_string(),
    }
}

fn version_flags() -> FlagSet {
    FlagSet::new("version").boolean("json", "machine-readable output")
}

fn version(args: &[String], shell: &mut Shell<'_>) -> u8 {
    let mut flags = version_flags();
    if let Err(fault) = flags.parse(args) {
        return refuse_flags(shell, &flags, fault);
    }
    let engine = engine_here();
    let info = version_with(&engine);
    if flags.is_on("json") {
        return print_json(shell.out, &info);
    }
    let crypt = if info.crypt1 {
        "available"
    } else {
        "unavailable (no key in this build)"
    };
    let engine = match engine {
        Ok(engine) => format!("engine {}\ncore {}", engine.engine, engine.pin),
        // "engine unknown" told nobody that it is missing
        Err(why) => format!("engine not usable: {why}"),
    };
    say!(
        shell.out,
        "ghostlane {}\n{engine}\ncrypt1 lists {crypt}\nrelease signing key sha256 {}\n",
        info.version,
        release_key_fingerprint()
    );
    0
}

/// The flags of the commands that ask the daemon. All of them read all of
/// these; `Verb::flags` says which mean something.
fn client_flags(command: &str, socket: &str) -> FlagSet {
    FlagSet::new(command)
        .text("socket", socket, "control socket", Takes::File)
        .boolean("json", "machine-readable output")
        .boolean(
            "tun",
            "route the whole machine (needs the service's CAP_NET_ADMIN)",
        )
        .boolean("proxy", "local SOCKS5/HTTP proxy only")
        .boolean(
            "kill-switch",
            "with --tun: refuse traffic outside the tunnel while no line is up",
        )
        .text(
            "subscription",
            "",
            "restrict to one subscription",
            Takes::Text("url-prefix"),
        )
}

/// The flags of one command that mean something for it, with the defaults of
/// a server: what the completions and the man page offer.
pub fn flags_of(verb: &Verb) -> Vec<Flag> {
    let nothing = |_: &str| String::new();
    let socket = default_socket_path(&nothing);
    let set = match verb.name {
        "version" => version_flags(),
        "run" => run_flags(&default_state_dir(&nothing), &socket),
        name => client_flags(name, &socket),
    };
    let known = |name: &&str| set.flags.iter().find(|flag| flag.name == *name).cloned();
    verb.flags.iter().filter_map(known).collect()
}

/// What is said of a command line whose flags are wrong: the mistake, the flag
/// that was probably meant, and where to look. A call for help among the flags
/// is a call for help.
fn refuse_flags(shell: &mut Shell<'_>, flags: &FlagSet, fault: Fault) -> u8 {
    let command = flags.name.as_str();
    let help = verb(command).map_or("", |verb| verb.help);
    match fault {
        Fault::Help => {
            say!(shell.out, "{help}");
            return 0;
        }
        Fault::Unknown(name) => {
            let known: Vec<&'static str> =
                verb(command).map_or(Vec::new(), |verb| verb.flags.to_vec());
            let near = did_you_mean("--", &name, &known);
            sayln!(shell.err, "{command} has no flag --{}{near}", plain(&name));
        }
        Fault::Wrong(why) => sayln!(shell.err, "{why}"),
    }
    sayln!(shell.err, "See 'ghostlane help {command}'.");
    2
}

/// The control socket of this machine, where no flag names another.
fn socket_here() -> PathBuf {
    PathBuf::from(default_socket_path(&|name| {
        std::env::var(name).unwrap_or_default()
    }))
}

fn client(verb: &'static Verb, args: &[String], shell: &mut Shell<'_>) -> u8 {
    let command = verb.name;
    let mut flags = client_flags(command, &socket_here().to_string_lossy());
    // flags may follow the positional argument: `connect DE --tun`
    let mut positional: Vec<String> = Vec::new();
    let mut left = args.to_vec();
    while !left.is_empty() {
        if let Err(fault) = flags.parse(&left) {
            return refuse_flags(shell, &flags, fault);
        }
        left = flags.rest.clone();
        if !left.is_empty() {
            positional.push(left.remove(0));
        }
    }
    let socket = PathBuf::from(flags.value("socket"));
    let json = flags.is_on("json");
    let mut request = Request {
        verb: command.to_string(),
        subscription: flags.value("subscription").to_string(),
        ..Request::default()
    };
    if command == "connect" {
        let (tun, proxy, kill_switch) = (
            flags.is_on("tun"),
            flags.is_on("proxy"),
            flags.is_on("kill-switch"),
        );
        if tun && proxy {
            sayln!(shell.err, "pick one of --tun and --proxy");
            return 2;
        }
        if kill_switch && !tun {
            sayln!(shell.err, "the kill switch needs --tun");
            return 2;
        }
        if tun {
            request.mode = "tun".to_string();
            request.kill_switch = kill_switch;
        } else if proxy {
            request.mode = "proxy".to_string();
        }
    }
    match (command, positional.as_slice()) {
        ("add", [from]) if from == "-" => match read_link(shell) {
            Ok(link) => request.source = link,
            Err(code) => return code,
        },
        ("add", [link]) => request.source.clone_from(link),
        ("remove", [list]) => request.subscription.clone_from(list),
        ("connect", [place]) => request.selector.clone_from(place),
        ("connect", []) if shell.asks && !json => {
            return menu::connect(shell, &socket, request);
        }
        ("add" | "remove" | "connect", given) => return wrong_count(verb, given.len(), shell),
        (_, []) => {}
        _ => {
            sayln!(shell.err, "{command} takes no argument");
            sayln!(shell.err, "See 'ghostlane help {command}'.");
            return 2;
        }
    }
    // a program that reads JSON off a terminal gets nothing else
    let answer = if json {
        ipc::call(&socket, &request)
    } else {
        progress::ask(shell, &socket, &request)
    };
    let response = match answer {
        Ok(response) => response,
        Err(err) => return no_answer(shell, &err, &socket, command, args),
    };
    if json {
        if response.ok {
            return print_json(shell.out, &response);
        }
        // for programs: the code first
        sayln!(shell.err, "{}: {}", response.error, response.message);
        return 1;
    }
    if !response.ok {
        let why = refusal(shell, &response);
        sayln!(shell.err, "{why}");
        return 1;
    }
    match command {
        "status" => print_status(shell, response.status.as_ref()),
        "list" => print_list(shell, &response.entries, &response.message),
        "connect" if shell.asks => {
            sayln!(shell.out, "{}", plain(&response.message));
            return progress::follow(shell, &socket);
        }
        _ => {
            if !response.message.is_empty() {
                sayln!(shell.out, "{}", plain(&response.message));
            }
            if command == "add" && shell.asks {
                print_step_after_add(shell, &socket, &response.message);
            }
        }
    }
    0
}

/// The link `add -` is given: asked for at a terminal, else read from the
/// input. The exit code when none came.
fn read_link(shell: &mut Shell<'_>) -> Result<String, u8> {
    if shell.asks {
        let Some(link) = menu::ask_link(shell) else {
            return Err(0);
        };
        return if menu::was_cut(shell, &link) {
            Err(1)
        } else {
            Ok(link)
        };
    }
    let mut text = Vec::new();
    let read = (&mut *shell.input)
        .take(LONGEST_INPUT)
        .read_to_end(&mut text);
    if let Err(err) = read {
        sayln!(shell.err, "the link could not be read: {err}");
        return Err(1);
    }
    let link = menu::unwrapped(&String::from_utf8_lossy(&text));
    if link.is_empty() {
        sayln!(
            shell.err,
            "add - reads the link from the input, and nothing came"
        );
        sayln!(shell.err, "See 'ghostlane help add'.");
        return Err(2);
    }
    Ok(link)
}

/// What to do after an `add`: connect, when there is something to connect.
/// The service keeps a list whose host turned this device away, without lines.
fn print_step_after_add(shell: &mut Shell<'_>, socket: &Path, said: &str) {
    let list = Request {
        verb: "list".to_string(),
        ..Request::default()
    };
    let entries = progress::ask(shell, socket, &list).map_or(Vec::new(), |answer| answer.entries);
    if entries.iter().any(|entry| entry.problem.is_empty()) {
        sayln!(
            shell.out,
            "To connect:  {}ghostlane connect",
            shell.machine.again()
        );
    } else if said.contains(ipc::DEVICE_REFUSED) {
        print_refused_step(shell);
    }
}

/// What to do about lists that have no lines because their hosts turned this
/// device away: the reason stands above, and only the provider can lift it.
fn print_refused_step(shell: &mut Shell<'_>) {
    sayln!(
        shell.out,
        "There is nothing to connect until your provider lets this device in. Then:\n  {}ghostlane refresh",
        shell.machine.again()
    );
}

/// A command that takes one argument and got none, or several.
fn wrong_count(verb: &Verb, given: usize, shell: &mut Shell<'_>) -> u8 {
    let command = verb.name;
    if given > 1 {
        sayln!(
            shell.err,
            "{command} takes one argument and got {given}: put one with spaces in quotes"
        );
        sayln!(shell.err, "See 'ghostlane help {command}'.");
        return 2;
    }
    match command {
        "add" => {
            sayln!(
                shell.err,
                "add needs the link your provider gave you: '{ADD}' asks for it\n"
            );
            say!(shell.err, "{}", verb.help);
            return 2;
        }
        "remove" => sayln!(
            shell.err,
            "remove needs the title or the address of a list, as 'ghostlane status' shows them"
        ),
        _ => sayln!(
            shell.err,
            "connect needs a country (DE), or a name or a number from 'ghostlane list'"
        ),
    }
    sayln!(shell.err, "See 'ghostlane help {command}'.");
    2
}

/// Why nobody answered, and what to do about it on this machine. Returns the
/// exit code. `args` are the command's own, to repeat it with.
pub(crate) fn no_answer(
    shell: &mut Shell<'_>,
    err: &CallError,
    socket: &Path,
    command: &str,
    args: &[String],
) -> u8 {
    let packaged = socket == Path::new(ipc::DEFAULT_SOCKET_PATH);
    match err {
        CallError::Exchange(why) => {
            sayln!(shell.err, "{why}");
            1
        }
        CallError::DaemonDown(why) => {
            sayln!(shell.err, "{}", ipc::DAEMON_DOWN);
            if packaged || socket == socket_here() {
                sayln!(shell.err, "  start it:  {}", shell.machine.start());
            }
            sayln!(shell.err, "  ({why})");
            3
        }
        CallError::NotAllowed(why) => {
            sayln!(shell.err, "{}", ipc::NOT_ALLOWED);
            // a link in the arguments is a credential: it is not repeated
            let again = match command {
                "" => String::new(),
                "add" => " add -".to_string(),
                "remove" => " remove '<title>'".to_string(),
                _ => {
                    let word = |arg: &String| match arg.split_once('=') {
                        _ if !arg.contains("://") => quoted(&plain(arg)),
                        Some((flag, _)) if flag.starts_with('-') => {
                            format!("{flag}='<the link>'")
                        }
                        _ => "'<the link>'".to_string(),
                    };
                    let words: Vec<String> = args.iter().map(word).collect();
                    format!(" {command} {}", words.join(" "))
                }
            };
            let again = format!("ghostlane{}", again.trim_end());
            sayln!(
                shell.err,
                "  run it as root:  {}",
                shell.machine.as_root(&again)
            );
            if packaged {
                // the unit's socket is the group's: mode 0660, and its
                // directory lets the group in
                sayln!(
                    shell.err,
                    "  or join its group once, and sign in again:  {}",
                    shell.machine.join_group()
                );
            } else {
                sayln!(shell.err, "  ({why})");
            }
            3
        }
    }
}

/// The daemon's refusal in words for a person. Its code is for programs:
/// `--json` has it.
pub(crate) fn refusal(shell: &Shell<'_>, response: &Response) -> String {
    let message = plain(&response.message);
    match response.error.as_str() {
        "no_subscription" if response.message == ipc::NOTHING_ADDED => format!(
            "nothing is added yet; add the link your provider gave you:\n  {}{ADD}",
            shell.machine.again()
        ),
        "fetch" => format!(
            "the list could not be fetched, and is not added: {}",
            message.strip_prefix("list: ").unwrap_or(&message)
        ),
        "bad_line" => format!("this link cannot be used: {message}"),
        _ if message.is_empty() => format!("refused ({})", plain(&response.error)),
        _ => message,
    }
}

fn print_json<T: serde::Serialize>(out: &mut dyn Write, value: &T) -> u8 {
    match gocompat::json::encode_indent(value) {
        Ok(text) if out.write_all(&text).is_ok() => 0,
        _ => 1,
    }
}

/// What stands before the proxy's address where it asks for a login: the
/// address alone does not open it, and the daemon does not say the password.
pub(crate) fn proxy_login(proxy: &ipc::ProxyView) -> &'static str {
    if proxy.login {
        "USER:PASSWORD@"
    } else {
        ""
    }
}

/// The proxy's lines for a shell to take.
pub(crate) fn print_exports(shell: &mut Shell<'_>, proxy: &ipc::ProxyView) {
    let login = proxy_login(proxy);
    sayln!(
        shell.out,
        "  export ALL_PROXY=socks5h://{login}{}",
        proxy.socks
    );
    sayln!(
        shell.out,
        "  export http_proxy=http://{login}{0} https_proxy=http://{login}{0}",
        proxy.http
    );
    if proxy.login {
        sayln!(
            shell.out,
            "  (USER and PASSWORD are those of the proxy's settings)"
        );
    }
}

/// What to do where names go outside the tunnel.
pub(crate) const NAMES_OUTSIDE: &str = "run Ghostlane as its service and, as root, `systemctl enable --now ghostlane-names.service`; then connect again. The log says more";

pub(crate) fn print_status(shell: &mut Shell<'_>, status: Option<&Status>) {
    let Some(status) = status else {
        sayln!(shell.out, "no status");
        return;
    };
    let tone = match status.state.as_str() {
        "up" => Tone::Good,
        "failed" => Tone::Bad,
        "connecting" => Tone::Wait,
        _ => Tone::Strong,
    };
    if status.names_outside {
        let state = shell.paint(Tone::Bad, "up, names go outside");
        sayln!(shell.out, "State:     {state}");
        sayln!(shell.out, "Do:        {NAMES_OUTSIDE}");
    } else {
        let state = shell.paint(tone, &status.state);
        sayln!(shell.out, "State:     {state}");
    }
    if status.state == "failed" && status.mode == "tun" && !status.kill_switch {
        sayln!(
            shell.out,
            "Traffic:   goes directly, the tunnel is down until a line answers"
        );
    }
    if !status.selector.is_empty() {
        let kill_switch = if status.kill_switch {
            ", kill switch on"
        } else {
            ""
        };
        sayln!(
            shell.out,
            "Selection: {} ({} mode{kill_switch})",
            plain(&status.selector),
            status.mode
        );
    }
    if status.runs_as_root && status.mode == "tun" {
        sayln!(
            shell.out,
            "Outside:   what root runs (the service runs as root here)"
        );
    }
    if let Some(line) = &status.line {
        sayln!(shell.out, "Line:      {}", line_name(line));
    }
    if !status.since.is_empty() {
        sayln!(shell.out, "Since:     {}", status.since);
    }
    if !status.last_error.is_empty() {
        sayln!(shell.out, "Last error: {}", plain(&status.last_error));
    }
    if let Some(proxy) = &status.proxy {
        sayln!(
            shell.out,
            "Proxy:     socks5://{}  http://{}",
            proxy.socks,
            proxy.http
        );
        print_exports(shell, proxy);
    }
    for list in &status.subscriptions {
        if list.url == ipc::INLINE_VIEW {
            // added by its own link: it has a name and nothing to refresh
            say!(shell.out, "Server:    {}", plain(&list.title));
        } else {
            say!(shell.out, "List:      {}", plain(&list.url));
            if !list.title.is_empty() {
                say!(shell.out, "  ({})", plain(&list.title));
            }
        }
        if !list.next_refresh.is_empty() {
            say!(shell.out, "  next refresh {}", list.next_refresh);
        }
        if let Some(used) = list.user_info.as_ref().filter(|used| used.total > 0) {
            // bytes to GB; the sum wraps as Go's does
            let spent = used.upload.wrapping_add(used.download) as f64 / 1e9;
            say!(
                shell.out,
                "  used {spent:.1} of {:.1} GB",
                used.total as f64 / 1e9
            );
        }
        if !list.error.is_empty() {
            say!(shell.out, "  ERROR: {}", plain(&list.error));
        }
        sayln!(shell.out);
    }
    print_next_step(shell, status);
}

/// A list with no lines, since its host turned this device away.
fn refused(list: &ipc::SubscriptionView) -> bool {
    list.error.starts_with(ipc::DEVICE_REFUSED)
}

/// What to do when nothing is connected.
fn print_next_step(shell: &mut Shell<'_>, status: &Status) {
    let again = shell.machine.again();
    match status.state.as_str() {
        "idle" if status.subscriptions.is_empty() => {
            sayln!(
                shell.out,
                "Nothing is added yet. Add the link your provider gave you:\n  {again}{ADD}"
            );
        }
        "idle" if status.subscriptions.iter().all(refused) => print_refused_step(shell),
        "idle" => sayln!(
            shell.out,
            "Nothing is connected. Pick a server from a menu, or name a country or a number:\n  {again}ghostlane connect\n  {again}ghostlane connect 1"
        ),
        "failed" => {
            if goes_on(status) {
                sayln!(shell.out, "The service tries again by itself.");
            }
            if let Some(log) = shell.machine.log() {
                sayln!(shell.out, "Its log says more:  {log}");
            }
        }
        _ => {}
    }
}

/// Whether the service tries a failed connect again by itself. It does not
/// where the kill switch could not be put up: without it nothing is started.
pub(crate) fn goes_on(status: &Status) -> bool {
    !status.last_error.starts_with("kill switch: ")
}

/// A line by its name, and the carrier of a room.
pub(crate) fn line_name(line: &EntryView) -> String {
    let label = plain(&line.label);
    if line.carrier.is_empty() {
        label
    } else {
        format!("{label} via {}", line.carrier)
    }
}

/// Prints the lines; `note` is what the daemon says of the lists, such as
/// why one has none.
pub(crate) fn print_list(shell: &mut Shell<'_>, entries: &[EntryView], note: &str) {
    if entries.is_empty() {
        if note.is_empty() {
            sayln!(
                shell.out,
                "No servers yet. Add the link your provider gave you:\n  {}{ADD}",
                shell.machine.again()
            );
        }
    } else {
        let rows: Vec<Vec<String>> = entries
            .iter()
            .map(|entry| {
                vec![
                    entry.index.to_string(),
                    entry.country.clone(),
                    entry.kind.clone(),
                    entry.carrier.clone(),
                    plain(&entry.label),
                    plain(&entry.caption),
                    plain(&entry.problem),
                ]
            })
            .collect();
        let heading = [
            "#",
            "COUNTRY",
            "KIND",
            "CARRIER",
            "LABEL",
            "DESCRIPTION",
            "NOTE",
        ];
        for (at, line) in terminal::table(&heading, &rows).into_iter().enumerate() {
            let line = if at == 0 {
                shell.paint(Tone::Strong, &line)
            } else {
                line
            };
            sayln!(shell.out, "{line}");
        }
    }
    if !note.is_empty() {
        sayln!(shell.out, "{}", plain(note));
    }
}

/// What a flag takes after it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Takes {
    /// Nothing: `--tun`, or `--tun=false`.
    Nothing,
    File,
    Directory,
    /// One of these words.
    Word(&'static [&'static str]),
    /// Anything, called this in the help.
    Text(&'static str),
}

/// One flag of a command.
#[derive(Clone)]
pub struct Flag {
    pub name: &'static str,
    pub usage: &'static str,
    pub takes: Takes,
    pub default: String,
    value: String,
}

/// Why a flag was not read.
enum Fault {
    /// `-h` or `--help` stood among the flags.
    Help,
    Unknown(String),
    Wrong(String),
}

/// Go's `flag.FlagSet` as the commands use it: `-name` and `--name` are one
/// flag, a value follows after `=` or as the next argument, and parsing stops
/// at the first argument that is not a flag or after `--`.
struct FlagSet {
    name: String,
    flags: Vec<Flag>,
    /// What the last parse left: the arguments from the first that is not a flag.
    rest: Vec<String>,
}

impl FlagSet {
    fn new(name: &str) -> FlagSet {
        FlagSet {
            name: name.to_string(),
            flags: Vec::new(),
            rest: Vec::new(),
        }
    }

    fn text(
        mut self,
        name: &'static str,
        default: &str,
        usage: &'static str,
        takes: Takes,
    ) -> FlagSet {
        self.flags.push(Flag {
            name,
            usage,
            takes,
            default: default.to_string(),
            value: default.to_string(),
        });
        self
    }

    fn boolean(mut self, name: &'static str, usage: &'static str) -> FlagSet {
        self.flags.push(Flag {
            name,
            usage,
            takes: Takes::Nothing,
            default: String::new(),
            value: "false".to_string(),
        });
        self
    }

    fn value(&self, name: &str) -> &str {
        self.flags
            .iter()
            .find(|flag| flag.name == name)
            .map_or("", |flag| flag.value.as_str())
    }

    fn is_on(&self, name: &str) -> bool {
        self.value(name) == "true"
    }

    /// Reads the flags at the start of `args`, and keeps what follows them.
    fn parse(&mut self, args: &[String]) -> Result<(), Fault> {
        let mut at = 0;
        while self.parse_one(args, &mut at)? {}
        self.rest = args[at.min(args.len())..].to_vec();
        Ok(())
    }

    /// Go's `parseOne`: true when a flag was read, false at the end of the
    /// flags.
    fn parse_one(&mut self, args: &[String], at: &mut usize) -> Result<bool, Fault> {
        let Some(arg) = args.get(*at) else {
            return Ok(false);
        };
        let Some(name) = arg.strip_prefix('-').filter(|name| !name.is_empty()) else {
            return Ok(false);
        };
        let name = match name.strip_prefix('-') {
            // "--" ends the flags
            Some("") => {
                *at += 1;
                return Ok(false);
            }
            Some(name) => name,
            None => name,
        };
        if name.starts_with('-') || name.starts_with('=') {
            return Err(Fault::Wrong(format!("{} is not a flag", quote(arg))));
        }
        *at += 1;
        let (name, given) = match name.split_once('=') {
            Some((name, value)) => (name, Some(value)),
            None => (name, None),
        };
        let Some(flag) = self.flags.iter_mut().find(|flag| flag.name == name) else {
            return Err(match name {
                "help" | "h" => Fault::Help,
                _ => Fault::Unknown(name.to_string()),
            });
        };
        if flag.takes == Takes::Nothing {
            let on = match given {
                None => true,
                Some(value) => parse_bool(value).ok_or_else(|| {
                    Fault::Wrong(format!(
                        "--{name} is on or off (--{name}=false), not {}",
                        quote(value)
                    ))
                })?,
            };
            flag.value = on.to_string();
            return Ok(true);
        }
        flag.value = match given {
            Some(value) => value.to_string(),
            // the value is the next argument
            None => {
                let next = args
                    .get(*at)
                    .ok_or_else(|| Fault::Wrong(format!("--{name} needs a value after it")))?;
                *at += 1;
                next.clone()
            }
        };
        Ok(true)
    }
}

/// Go's `strconv.ParseBool`.
fn parse_bool(text: &str) -> Option<bool> {
    match text {
        "1" | "t" | "T" | "TRUE" | "true" | "True" => Some(true),
        "0" | "f" | "F" | "FALSE" | "false" | "False" => Some(false),
        _ => None,
    }
}

/// The profile this build starts in: `GHOSTLANE_BUILD_PROFILE` at build
/// time. The router tarballs are built with `router`; every other package
/// with nothing, the server's profile.
pub const BUILD_PROFILE: &str = match option_env!("GHOSTLANE_BUILD_PROFILE") {
    Some(profile) => profile,
    None => "",
};

/// `router` or `server`: `GHOSTLANE_PROFILE` when set, else the build's
/// (`built`, [`BUILD_PROFILE`] in the program). A router keeps its config
/// under /etc/ghostlane and its socket in /var/run; the proxy, not the tun,
/// is the default in both. A word other than `router` is the server's.
pub fn profile(getenv: &dyn Fn(&str) -> String, built: &str) -> &'static str {
    let named = getenv("GHOSTLANE_PROFILE");
    let chosen = if named.is_empty() {
        built
    } else {
        named.as_str()
    };
    if chosen == "router" {
        "router"
    } else {
        "server"
    }
}

pub(crate) fn is_router(getenv: &dyn Fn(&str) -> String) -> bool {
    profile(getenv, BUILD_PROFILE) == "router"
}

/// `GHOSTLANE_STATE_DIR` when set (the Docker image sets it to /data, the
/// volume; Entware's init script /opt/etc/ghostlane), else the profile's:
/// /etc/ghostlane on a router, the package's directory elsewhere.
pub fn default_state_dir(getenv: &dyn Fn(&str) -> String) -> String {
    let dir = getenv("GHOSTLANE_STATE_DIR");
    if !dir.is_empty() {
        dir
    } else if is_router(getenv) {
        "/etc/ghostlane".to_string()
    } else {
        "/var/lib/ghostlane".to_string()
    }
}

/// The control socket, for the daemon and the commands alike:
/// `GHOSTLANE_SOCKET` when set, else /var/run/ghostlane.sock on a router
/// (Keenetic and OpenWrt have /var/run; /run is not on every one), else the
/// systemd unit's runtime directory.
pub fn default_socket_path(getenv: &dyn Fn(&str) -> String) -> String {
    let path = getenv("GHOSTLANE_SOCKET");
    if !path.is_empty() {
        path
    } else if is_router(getenv) {
        "/var/run/ghostlane.sock".to_string()
    } else {
        ipc::DEFAULT_SOCKET_PATH.to_string()
    }
}

/// An address the machine alone reaches, as Go's `IsLoopback` has it: an
/// IPv4 one written as IPv6 counts too.
fn is_loopback(address: IpAddr) -> bool {
    match address {
        IpAddr::V4(v4) => v4.is_loopback(),
        IpAddr::V6(v6) => v6
            .to_ipv4_mapped()
            .map_or(v6.is_loopback(), |v4| v4.is_loopback()),
    }
}

/// Applies `GHOSTLANE_PROXY_LISTEN`, `_PORT`, `_USER` and `_PASS` to the
/// config (containers set the proxy this way) and says whether any was set.
/// A listen that is not loopback needs credentials, or the proxy would be
/// open to whoever reaches the port.
pub fn apply_proxy_env(
    config: &mut Config,
    getenv: &dyn Fn(&str) -> String,
) -> Result<bool, String> {
    let (listen, port) = (
        getenv("GHOSTLANE_PROXY_LISTEN"),
        getenv("GHOSTLANE_PROXY_PORT"),
    );
    let (user, pass) = (
        getenv("GHOSTLANE_PROXY_USER"),
        getenv("GHOSTLANE_PROXY_PASS"),
    );
    if listen.is_empty() && port.is_empty() && user.is_empty() && pass.is_empty() {
        return Ok(false);
    }
    if !listen.is_empty() {
        if listen.parse::<IpAddr>().is_err() {
            return Err(format!(
                "GHOSTLANE_PROXY_LISTEN must be an IP address (127.0.0.1, ::1 or 0.0.0.0), not {}",
                quote(&listen)
            ));
        }
        config.proxy.listen = listen;
    }
    if !port.is_empty() {
        config.proxy.port = match port.parse::<i64>() {
            Ok(number) if (1..=65535).contains(&number) => number,
            _ => {
                return Err(format!(
                    "GHOSTLANE_PROXY_PORT must be a port number, not {}",
                    quote(&port)
                ))
            }
        };
    }
    if !user.is_empty() || !pass.is_empty() {
        config.proxy.user = user;
        config.proxy.pass = pass;
    }
    let open = config
        .proxy
        .listen
        .parse::<IpAddr>()
        .is_ok_and(|address| !is_loopback(address));
    if open && (config.proxy.user.is_empty() || config.proxy.pass.is_empty()) {
        return Err(format!("a proxy on {} is reachable from the network: set GHOSTLANE_PROXY_USER and GHOSTLANE_PROXY_PASS", config.proxy.listen));
    }
    Ok(true)
}

/// Puts the list the daemon starts with into the config, and gives the address
/// it is filed under: without what stands behind `#`, where a spare one is.
fn start_list(config: &mut Config, written: &str) -> String {
    let (url, spare) = match written.starts_with("https://") {
        true => gl_links::split_list_address(written),
        false => (written.to_string(), String::new()),
    };
    let added = config
        .subscriptions
        .iter_mut()
        .find(|list| list.url == url || list.url == written);
    if let Some(list) = added {
        if !spare.is_empty() {
            list.fallback_url = spare;
        }
        return list.url.clone();
    }
    config.subscriptions.push(Subscription {
        url: url.clone(),
        fallback_url: spare,
        added_at: Timestamp::now(),
        interval_hours: 1,
        ..Subscription::default()
    });
    url
}

/// The list the daemon starts with. The address is a credential, so besides
/// `--subscription` (first, as it always was) it can come from a file
/// (`--subscription-file`), from `GHOSTLANE_SUBSCRIPTION` or from the file
/// `GHOSTLANE_SUBSCRIPTION_FILE` names: none of those is in the process list.
/// Empty when none is given.
pub fn start_subscription(
    flag: &str,
    flag_file: &str,
    getenv: &dyn Fn(&str) -> String,
    read: &dyn Fn(&str) -> Result<String, String>,
) -> Result<String, String> {
    if !flag.is_empty() {
        return Ok(flag.to_string());
    }
    let from_file = |path: &str| match read(path) {
        Ok(text) if !text.trim().is_empty() => Ok(text.trim().to_string()),
        Ok(_) => Err(format!("the list file {} is empty", quote(path))),
        Err(why) => Err(format!("the list file {}: {why}", quote(path))),
    };
    if !flag_file.is_empty() {
        return from_file(flag_file);
    }
    let named = getenv("GHOSTLANE_SUBSCRIPTION");
    if !named.is_empty() {
        return Ok(named);
    }
    let file = getenv("GHOSTLANE_SUBSCRIPTION_FILE");
    if !file.is_empty() {
        return from_file(&file);
    }
    Ok(String::new())
}

fn run_flags(state_dir: &str, socket: &str) -> FlagSet {
    FlagSet::new("run")
        .text("socket", socket, "control socket path", Takes::File)
        .text(
            "state-dir",
            state_dir,
            "state directory (config.yaml lives here; GHOSTLANE_STATE_DIR)",
            Takes::Directory,
        )
        .text(
            "subscription",
            "",
            "add this list at start (containers)",
            Takes::Text("url"),
        )
        .text(
            "subscription-file",
            "",
            "read the list's address from this file (it stays out of the process list)",
            Takes::File,
        )
        .text(
            "connect",
            "",
            "connect this selector at start (containers)",
            Takes::Text("selector"),
        )
        .text(
            "mode",
            "proxy",
            "tun | proxy, with --connect",
            Takes::Word(&["tun", "proxy"]),
        )
        .boolean(
            "kill-switch",
            "with --mode tun: refuse traffic outside the tunnel while no line is up",
        )
        .text(
            "probe-url",
            "http://cp.cloudflare.com/generate_204",
            "liveness probe through the tunnel",
            Takes::Text("url"),
        )
}

fn run_daemon(args: &[String], shell: &mut Shell<'_>) -> u8 {
    let getenv = |name: &str| std::env::var(name).unwrap_or_default();
    let mut flags = run_flags(&default_state_dir(&getenv), &default_socket_path(&getenv));
    if let Err(fault) = flags.parse(args) {
        return refuse_flags(shell, &flags, fault);
    }
    let stderr = &mut *shell.err;
    let (mode, kill_switch) = (flags.value("mode"), flags.is_on("kill-switch"));
    if mode != "tun" && mode != "proxy" {
        sayln!(stderr, "--mode must be tun or proxy, not {}", quote(mode));
        return 2;
    }
    if kill_switch && mode != "tun" {
        sayln!(stderr, "--kill-switch needs --mode tun");
        return 2;
    }

    // containers: the list, the selection and the proxy come from the
    // arguments and the environment, written into the config before the start
    let config_path = Path::new(flags.value("state-dir")).join("config.yaml");
    let mut config = match store::load(&config_path) {
        Ok(config) => config,
        Err(err) => {
            sayln!(stderr, "{err}");
            return 1;
        }
    };
    let mut changed = match apply_proxy_env(&mut config, &getenv) {
        Ok(changed) => changed,
        Err(why) => {
            sayln!(stderr, "{why}");
            return 2;
        }
    };
    let subscription = match start_subscription(
        flags.value("subscription"),
        flags.value("subscription-file"),
        &getenv,
        &|path| std::fs::read_to_string(path).map_err(|err| err.to_string()),
    ) {
        Ok(subscription) => subscription,
        Err(why) => {
            sayln!(stderr, "{why}");
            return 2;
        }
    };
    let selector = flags.value("connect");
    if !subscription.is_empty() {
        let subscription = start_list(&mut config, &subscription);
        if !selector.is_empty() {
            config.selection = Some(Selection {
                subscription,
                selector: selector.to_string(),
                mode: mode.to_string(),
                kill_switch,
                ..Selection::default()
            });
        }
        changed = true;
    }
    if changed {
        if let Err(err) = store::save(&config_path, &config) {
            sayln!(stderr, "{err}");
            return 1;
        }
    }

    let server = match Server::bind(Path::new(flags.value("socket")), 0o660) {
        Ok(server) => server,
        Err(err) => {
            sayln!(stderr, "control socket: {err}");
            return 1;
        }
    };
    let mut signals = match Signals::new([SIGTERM, SIGINT]) {
        Ok(signals) => signals,
        Err(err) => {
            sayln!(stderr, "signals: {err}");
            return 1;
        }
    };
    let stopper = server.stopper();
    thread::spawn(move || {
        if signals.forever().next().is_some() {
            stopper.stop();
        }
    });
    let settings = Settings {
        state_dir: Path::new(flags.value("state-dir")).to_path_buf(),
        probe_url: flags.value("probe-url").to_string(),
        version: VERSION.to_string(),
    };
    let log = program::stderr_log();
    log(&format!(
        "ghostlane {VERSION} starting (uid {}, state {})",
        // SAFETY: getuid cannot fail.
        unsafe { libc::getuid() },
        settings.state_dir.display()
    ));
    let daemon = Arc::new(program::Running::start({
        let log = Arc::clone(&log);
        move || program::deps(&settings, log)
    }));
    program::notify_ready();
    let served = {
        let daemon = Arc::clone(&daemon);
        server.serve(move |request| daemon.call(request))
    };
    // closes the line and takes the rules out, whatever ended the serving
    daemon.stop();
    match served {
        Ok(()) => 0,
        Err(err) => {
            sayln!(stderr, "control socket: {err}");
            1
        }
    }
}

#[cfg(test)]
mod start_list_tests {
    use super::*;

    #[test]
    fn a_list_the_daemon_starts_with_is_filed_without_what_stands_behind_the_hash() {
        let mut config = Config::defaults();
        let written = "https://sub.example/a#Acme?fallback-url=https%3A%2F%2Fspare.example%2Fa";
        for _ in 0..2 {
            assert_eq!(start_list(&mut config, written), "https://sub.example/a");
        }
        assert_eq!(config.subscriptions.len(), 1);
        assert_eq!(
            config.subscriptions[0].fallback_url,
            "https://spare.example/a"
        );

        // one filed with its `#` by an earlier version stays as it is filed
        let mut config = Config::defaults();
        config.subscriptions.push(Subscription {
            url: "https://sub.example/b#Acme".to_string(),
            ..Subscription::default()
        });
        let filed = start_list(&mut config, "https://sub.example/b#Acme");
        assert_eq!(filed, "https://sub.example/b#Acme");
        assert_eq!(config.subscriptions.len(), 1);
    }
}
