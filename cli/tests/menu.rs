//! What a person at a terminal is asked and told: the menu, `ghostlane
//! connect` without a place, and the progress of a connect. The questions are
//! driven with typed lines in this process, and once through a real terminal
//! (a pty), where Ctrl+C, colour and the choice between a person and a script
//! are the program's own.

mod common;

use std::fs::File;
use std::io::{Read as _, Write as _};
use std::os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd};
use std::os::unix::process::CommandExt as _;
use std::path::Path;
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use common::{FakeDaemon, Outcome, Scratch};
use ghostlane_cli::commands;
use ghostlane_cli::ipc::{self, EntryView, ProxyView, Request, Response, Status, SubscriptionView};
use ghostlane_cli::menu;
use ghostlane_cli::progress::{ask_at, follow_at, Pace};
use ghostlane_cli::terminal::{Machine, Shell};

const FLAG: &str = "\u{1f1e9}\u{1f1ea}";
const LINK: &str = "vless://0f3c1a52-secret@203.0.113.9:443?type=tcp#Home";

/// A service as the menu sees it: what it holds, how a connect to it goes,
/// and what it was asked.
#[derive(Default)]
struct Service {
    entries: Vec<EntryView>,
    subscriptions: Vec<SubscriptionView>,
    /// The statuses a connect goes through, one an answer; the last one stays.
    course: Vec<Status>,
    /// Whether it is on its way through them.
    going: bool,
    now: Status,
    asked: Vec<Request>,
}

impl Service {
    fn answer(&mut self, request: Request) -> Response {
        let verb = request.verb.clone();
        if verb != "status" && verb != "list" {
            self.asked.push(request.clone());
        }
        let mut answer = Response {
            ok: true,
            ..Response::default()
        };
        match verb.as_str() {
            "status" => {
                let mut status = self.now.clone();
                status.subscriptions.clone_from(&self.subscriptions);
                answer.status = Some(status);
                if self.going && !self.course.is_empty() {
                    self.now = self.course.remove(0);
                }
            }
            "list" => answer.entries.clone_from(&self.entries),
            "add" if request.source.contains("trojan") => {
                return ipc::fail("unsupported", "trojan:// is not supported by this version");
            }
            "add" => {
                self.entries
                    .push(entry(self.entries.len() as i64 + 1, "Home", ""));
                self.subscriptions.push(server("Home"));
                answer.message = "added Home".to_string();
            }
            "connect" => {
                answer.message = format!("connecting to {}", request.selector);
                self.going = true;
                if !self.course.is_empty() {
                    self.now = self.course.remove(0);
                }
            }
            "disconnect" => {
                self.now = state("idle");
                answer.message = "disconnected".to_string();
            }
            "refresh" => answer.message = "refreshed".to_string(),
            "remove" => {
                self.subscriptions.pop();
                answer.message = "removed 1".to_string();
            }
            verb => return ipc::fail("bad_verb", verb),
        }
        answer
    }
}

fn entry(index: i64, label: &str, country: &str) -> EntryView {
    EntryView {
        index,
        id: format!("id-{index}"),
        label: label.to_string(),
        country: country.to_string(),
        kind: "vless".to_string(),
        ..EntryView::default()
    }
}

fn server(title: &str) -> SubscriptionView {
    SubscriptionView {
        url: ipc::INLINE_VIEW.to_string(),
        title: title.to_string(),
        interval_hours: 24,
        ..SubscriptionView::default()
    }
}

fn state(name: &str) -> Status {
    Status {
        state: name.to_string(),
        ..Status::default()
    }
}

fn trying(line: &EntryView, error: &str) -> Status {
    Status {
        selector: "DE".to_string(),
        line: Some(line.clone()),
        last_error: error.to_string(),
        ..state("connecting")
    }
}

fn up(line: &EntryView) -> Status {
    Status {
        mode: "proxy".to_string(),
        selector: "DE".to_string(),
        line: Some(line.clone()),
        proxy: Some(ProxyView {
            socks: "127.0.0.1:1080".to_string(),
            http: "127.0.0.1:1080".to_string(),
            login: false,
        }),
        ..state("up")
    }
}

/// Lines of three countries, one that says none, one with a name another has,
/// and one that this version cannot connect.
fn listed() -> Vec<EntryView> {
    vec![
        entry(1, &format!("{FLAG} Germany"), "DE"),
        entry(2, "DE two", "DE"),
        entry(3, "NL one", "NL"),
        entry(4, "somewhere", ""),
        entry(5, "somewhere", ""),
        EntryView {
            problem: "trojan:// is not supported".to_string(),
            ..entry(6, "FR one", "FR")
        },
    ]
}

fn serve(service: Service) -> (Arc<Mutex<Service>>, FakeDaemon) {
    let service = Arc::new(Mutex::new(service));
    let answering = Arc::clone(&service);
    let daemon =
        FakeDaemon::start(move |request| answering.lock().expect("the service").answer(request));
    (service, daemon)
}

/// Runs something with the lines a person types; the terminal is one of a
/// root shell on a systemd machine.
fn typed(input: &str, run: impl FnOnce(&mut Shell<'_>) -> u8) -> Outcome {
    let server = |path: &str| path == "/run/systemd/system" || path == "/usr/bin/curl";
    typed_on(Machine::new(0, &|_| String::new(), server), input, run)
}

fn typed_on(machine: Machine, input: &str, run: impl FnOnce(&mut Shell<'_>) -> u8) -> Outcome {
    let (mut out, mut err) = (Vec::new(), Vec::new());
    let code = run(&mut Shell {
        input: &mut input.as_bytes(),
        out: &mut out,
        err: &mut err,
        asks: true,
        colour: false,
        machine,
    });
    Outcome {
        code,
        stdout: String::from_utf8(out).expect("text"),
        stderr: String::from_utf8(err).expect("text"),
    }
}

fn verbs(service: &Mutex<Service>) -> Vec<String> {
    let service = service.lock().expect("the service");
    service.asked.iter().map(|r| r.verb.clone()).collect()
}

fn has(outcome: &Outcome, wanted: &[&str]) {
    let mut from = 0;
    for want in wanted {
        match outcome.stdout[from..].find(want) {
            Some(at) => from += at + want.len(),
            None => panic!("no {want:?} after byte {from} in:\n{}", outcome.stdout),
        }
    }
}

/// The first minutes: nothing is added, a link is pasted, and the one server
/// in it is connected.
#[test]
fn a_newcomer_gets_from_nothing_to_a_connection() {
    let home = entry(1, "Home", "");
    let (service, daemon) = serve(Service {
        now: state("idle"),
        course: vec![state("connecting"), trying(&home, ""), up(&home)],
        ..Service::default()
    });
    let input = format!("1\n'{LINK}'\n1\n");
    let done = typed(&input, |shell| menu::run(shell, &daemon.socket_path()));
    assert_eq!(
        (done.code, done.stderr.as_str()),
        (0, ""),
        "{}",
        done.stdout
    );
    has(
        &done,
        &[
            "Not connected; nothing is added yet, start with 3",
            "\n  1  Connect\n",
            "\n  0  Quit\n",
            "There are no servers yet.",
            "Paste the link",
            "added Home",
            "The only server: Home",
            "How should it work?",
            "   1  A proxy on this machine",
            "   2  The whole machine",
            "connecting to Home",
            "trying Home ...",
            "Connected: Home",
            "export ALL_PROXY=socks5h://127.0.0.1:1080",
            "curl -x socks5h://127.0.0.1:1080 https://api.ipify.org",
            "ghostlane disconnect",
        ],
    );
    // the link is a credential: it is not printed back
    assert!(!done.stdout.contains("secret"), "{}", done.stdout);
    let asked = service.lock().expect("the service").asked.clone();
    assert_eq!(asked[0].source, LINK, "the quotes around it are the help's");
    assert_eq!(
        (asked[1].selector.as_str(), asked[1].mode.as_str()),
        ("Home", "proxy")
    );
}

/// `ghostlane connect` alone: the countries by name, a wrong answer asked
/// again, and the whole machine with its kill switch.
#[test]
fn connect_without_a_place_asks_for_one() {
    let nl = entry(3, "NL one", "NL");
    let choose = |input: &str, more: &[&str]| {
        let (service, daemon) = serve(Service {
            entries: listed(),
            now: up(&nl),
            ..Service::default()
        });
        let socket = daemon.socket();
        let mut args: Vec<String> = ["connect", "--socket", &socket]
            .iter()
            .map(|arg| (*arg).to_string())
            .collect();
        args.extend(more.iter().map(|arg| (*arg).to_string()));
        let done = typed(input, |shell| commands::run_on(&args, shell));
        let asked = service.lock().expect("the service").asked.clone();
        (done, asked)
    };
    let (done, asked) = choose("9\nwhere\n0\n2\n4\n3\n", &[]);
    assert_eq!(done.code, 0, "{}{}", done.stdout, done.stderr);
    has(
        &done,
        &[
            "   1  Germany (DE)      2 servers\n",
            "   2  Netherlands (NL)  1 server\n",
            "   3  One server from the list\n",
            "Type a number from 1 to 3.",
            "Type a number from 1 to 3.",
            "Type a number from 1 to 3.",
            "How should it work?",
            "Type a number from 1 to 3.",
            "Connected: NL one",
        ],
    );
    // a line that cannot be connected offers no country
    assert!(!done.stdout.contains("France"), "{}", done.stdout);
    assert_eq!(asked.len(), 1);
    assert_eq!(
        (
            asked[0].selector.as_str(),
            asked[0].mode.as_str(),
            asked[0].kill_switch
        ),
        ("NL", "tun", true)
    );

    // the code is as good as the number, and a mode that was given is not asked
    let (done, asked) = choose("de\n", &["--tun"]);
    assert_eq!(done.code, 0, "{}", done.stdout);
    assert!(!done.stdout.contains("How should"), "{}", done.stdout);
    assert_eq!(
        (asked[0].selector.as_str(), asked[0].mode.as_str()),
        ("DE", "tun")
    );

    // one server, by its number in the list: by its name, or by the number
    // where two have the name
    let (done, asked) = choose("3\n6\n1\n1\n", &[]);
    has(
        &done,
        &["#  COUNTRY  KIND   LABEL\n", "Type one of the numbers"],
    );
    assert_eq!(asked[0].selector, format!("{FLAG} Germany"));
    let (_, asked) = choose("3\n5\n1\n", &[]);
    assert_eq!(asked[0].selector, "5");

    // an empty line, at any question, connects nothing
    for input in ["\n", "3\n\n", "1\n\n", ""] {
        let (done, asked) = choose(input, &[]);
        assert_eq!(
            (done.code, asked.len()),
            (0, 0),
            "{input:?}: {}",
            done.stdout
        );
    }
}

#[test]
fn every_item_of_the_menu_asks_the_service_what_its_command_asks() {
    let (service, daemon) = serve(Service {
        entries: listed(),
        subscriptions: vec![server("Home"), server("Away")],
        now: state("idle"),
        ..Service::default()
    });
    // disconnect, a refused link and a good one, the servers, refresh, a
    // removal that is not confirmed and one that is, the help, and out
    let input = format!("2\n3\ntrojan://secret@x\n{LINK}\n4\n\n5\n6\n1\n\n6\n3\ny\n7\n\n8\nx\n0\n");
    let done = typed(&input, |shell| menu::run(shell, &daemon.socket_path()));
    assert_eq!(
        (done.code, done.stderr.as_str()),
        (0, ""),
        "{}",
        done.stdout
    );
    has(
        &done,
        &[
            "Not connected; 2 lists and servers are added",
            "disconnected",
            "trojan:// is not supported by this version",
            "Paste the link",
            "added Home",
            "4           vless  somewhere",
            "Enter shows the menu again",
            "refreshed",
            "Remove Home? 2 have this name, and all of them go.",
            "Nothing is removed.",
            "removed 1",
            "Quick start:",
            "Type a number from 0 to 7.",
            "Type a number from 0 to 7.",
        ],
    );
    assert!(!done.stdout.contains("secret"), "{}", done.stdout);
    assert_eq!(
        verbs(&service),
        ["disconnect", "add", "add", "refresh", "remove"]
    );
}

#[test]
fn a_link_pasted_at_the_menu_is_added_and_the_end_of_the_input_leaves() {
    let (service, daemon) = serve(Service {
        now: state("idle"),
        ..Service::default()
    });
    let done = typed(&format!("{LINK}\n"), |shell| {
        menu::run(shell, &daemon.socket_path())
    });
    assert_eq!(done.code, 0);
    has(&done, &["added Home", "Not connected; added: Home"]);
    assert!(!done.stdout.contains("secret"), "{}", done.stdout);
    assert_eq!(verbs(&service), ["add"]);

    // what a terminal cut is not added as if it were whole
    let long = format!("3\nhttps://sub.example/{}\n\n\n", "a".repeat(5000));
    let done = typed(&long, |shell| menu::run(shell, &daemon.socket_path()));
    has(
        &done,
        &["longer than a terminal takes", "ghostlane add - < link.txt"],
    );
    assert_eq!(verbs(&service), ["add"]);
}

#[test]
fn the_menu_without_a_service_says_how_to_start_it() {
    let scratch = Scratch::create();
    let done = typed("", |shell| menu::run(shell, &scratch.join("none.sock")));
    assert_eq!((done.code, done.stdout.as_str()), (3, ""));
    assert!(
        done.stderr
            .starts_with("the ghostlane service is not running\n"),
        "{}",
        done.stderr
    );
}

fn quick() -> Pace {
    Pace {
        ask: Duration::from_millis(1),
        still: Duration::from_secs(60),
        limit: Duration::from_secs(60),
    }
}

/// A connect tells every line it tries and why one did not work, and ends
/// with what to do.
#[test]
fn a_connect_is_followed_line_by_line() {
    let (one, two) = (entry(1, "DE one", "DE"), entry(2, "DE two", "DE"));
    let dead = "no traffic through the line: no answer in 10 s";
    let follow = |course: Vec<Status>| {
        let (_, daemon) = serve(Service {
            now: state("connecting"),
            course,
            going: true,
            ..Service::default()
        });
        typed("", |shell| {
            follow_at(shell, &daemon.socket_path(), &quick())
        })
    };
    let done = follow(vec![
        trying(&one, ""),
        trying(&one, ""),
        trying(&two, dead),
        up(&two),
    ]);
    assert_eq!(done.code, 0);
    let steps = format!(
        "  trying DE one ...\n  did not work: {dead}\n  trying DE two ...\nConnected: DE two\n"
    );
    assert!(done.stdout.starts_with(&steps), "{}", done.stdout);

    // every line fails, the last for the reason of the one before it
    let failed = Status {
        selector: "DE".to_string(),
        last_error: dead.to_string(),
        ..state("failed")
    };
    let done = follow(vec![trying(&one, ""), trying(&two, dead), failed]);
    assert_eq!(done.code, 1);
    let steps = format!(
        "  trying DE one ...\n  did not work: {dead}\n  trying DE two ...\n  did not work: {dead}\nNot connected: nothing under DE works now. The service tries again by itself.\n"
    );
    assert!(done.stdout.starts_with(&steps), "{}", done.stdout);
    has(&done, &["journalctl -u ghostlane", "ghostlane disconnect"]);

    let refused = Status {
        selector: "DE".to_string(),
        last_error: "kill switch: no rights".to_string(),
        ..state("failed")
    };
    let done = follow(vec![refused]);
    assert_eq!(done.code, 1);
    assert!(!done.stdout.contains("tries again"), "{}", done.stdout);

    // somebody else stopped it
    let done = follow(vec![trying(&one, ""), state("idle")]);
    assert_eq!(done.code, 1);
    has(&done, &["The connection was stopped."]);
}

/// A country of many dead lines gives the terminal back.
#[test]
fn a_long_connect_goes_on_without_the_person() {
    let one = entry(1, "DE one", "DE");
    let (_, daemon) = serve(Service {
        now: trying(&one, ""),
        ..Service::default()
    });
    let pace = Pace {
        ask: Duration::from_millis(5),
        still: Duration::from_millis(20),
        limit: Duration::from_millis(200),
    };
    let done = typed("", |shell| follow_at(shell, &daemon.socket_path(), &pace));
    assert_eq!(done.code, 0);
    has(
        &done,
        &[
            "trying DE one",
            "still trying (0 s)",
            "Not up yet.",
            "ghostlane status",
        ],
    );
}

/// The whole machine: other words, and no lines to paste.
#[test]
fn the_whole_machine_has_nothing_to_paste() {
    let one = entry(1, "DE one", "DE");
    let (_, daemon) = serve(Service {
        now: Status {
            proxy: None,
            mode: "tun".to_string(),
            kill_switch: true,
            ..up(&one)
        },
        ..Service::default()
    });
    let done = typed("", |shell| {
        follow_at(shell, &daemon.socket_path(), &quick())
    });
    has(
        &done,
        &[
            "Everything on this machine",
            "SSH",
            "kill switch",
            "curl https://api.ipify.org",
        ],
    );
    assert!(!done.stdout.contains("export"), "{}", done.stdout);
    assert!(!done.stdout.contains("root"), "{}", done.stdout);
}

/// The service of a container, or one started by hand: the tunnel lets past
/// what its own user sends, and that is root. "Everything" was not true there,
/// and the check, typed into the same shell, showed the machine's own address.
#[test]
fn a_service_of_roots_does_not_promise_the_whole_machine() {
    let one = entry(1, "DE one", "DE");
    let whole = Status {
        proxy: None,
        mode: "tun".to_string(),
        kill_switch: true,
        runs_as_root: true,
        ..up(&one)
    };
    let (_, daemon) = serve(Service {
        entries: vec![one],
        now: whole,
        ..Service::default()
    });
    let socket = daemon.socket();
    let args = ["connect", "--socket", &socket].map(str::to_string);
    let done = typed("3\n", |shell| commands::run_on(&args, shell));
    has(
        &done,
        &[
            "   2  The whole machine, except what root runs",
            "   3  The same, and only root's traffic outside",
            "This machine goes through the tunnel now, except what root runs",
            "(kill switch), but not root's.",
            "Check it as another user than root",
        ],
    );
    assert!(!done.stdout.contains("verything"), "{}", done.stdout);
    let menu = typed("", |shell| menu::run(shell, &daemon.socket_path()));
    has(&menu, &["goes through it, except what root runs"]);
    let status = common::ghostlane(&["status", "--socket", &socket]);
    has(
        &status,
        &["(tun mode, kill switch on)\nOutside:   what root runs"],
    );
}

/// Nobody pastes export lines on a router, and its shell has no curl.
#[test]
fn a_router_is_told_what_its_proxy_is_for() {
    let one = entry(1, "DE one", "DE");
    let (_, daemon) = serve(Service {
        now: up(&one),
        ..Service::default()
    });
    let env = |name: &str| match name {
        "GHOSTLANE_PROFILE" => "router".to_string(),
        _ => String::new(),
    };
    let router = Machine::new(0, &env, |path| path == "/etc/rc.common");
    let done = typed_on(router, "", |shell| {
        follow_at(shell, &daemon.socket_path(), &quick())
    });
    has(
        &done,
        &[
            "127.0.0.1:1080",
            "XKeen or Podkop",
            "docs/routers.md",
            "To stop it:",
        ],
    );
    for not_here in ["export", "curl", "paste"] {
        assert!(!done.stdout.contains(not_here), "{}", done.stdout);
    }
    // a server without curl is not told to use it either
    let bare = Machine::new(0, &|_| String::new(), |_| false);
    let done = typed_on(bare, "", |shell| {
        follow_at(shell, &daemon.socket_path(), &quick())
    });
    has(&done, &["export ALL_PROXY=", "To stop it:"]);
    assert!(!done.stdout.contains("curl"), "{}", done.stdout);
}

/// The service does one thing at a time: a request may wait for the end of a
/// line that does not answer.
#[test]
fn a_request_that_takes_long_gives_a_sign_of_life() {
    let daemon = FakeDaemon::start(|_| {
        thread::sleep(Duration::from_millis(300));
        Response {
            ok: true,
            ..Response::default()
        }
    });
    let ask = |shell: &mut Shell<'_>| {
        let answer = ask_at(
            shell,
            &daemon.socket_path(),
            &Request::default(),
            Duration::from_millis(50),
        );
        u8::from(!answer.expect("an answer").ok)
    };
    let done = typed("", ask);
    assert_eq!(done.code, 0);
    has(&done, &["  still waiting for the service (0 s)\n"]);
    // a script is told nothing
    let done = typed("", |shell| {
        shell.asks = false;
        ask(shell)
    });
    assert_eq!((done.code, done.stdout.as_str()), (0, ""));
}

/// "ghostlane connect" after an add that brought nothing to connect only said
/// the refusal again.
#[test]
fn the_step_after_an_add_is_one_that_works() {
    let add = |entries: Vec<EntryView>, said: &'static str| {
        let daemon = FakeDaemon::start(move |request| Response {
            ok: true,
            message: if request.verb == "add" { said } else { "" }.to_string(),
            entries: if request.verb == "list" {
                entries.clone()
            } else {
                Vec::new()
            },
            ..Response::default()
        });
        let args = ["add", LINK, "--socket", &daemon.socket()].map(str::to_string);
        typed("", |shell| commands::run_on(&args, shell)).stdout
    };
    assert_eq!(
        add(vec![entry(1, "Home", "")], "added Home"),
        "added Home\nTo connect:  ghostlane connect\n"
    );
    let refused = "Acme: device refused: it is in use on 2 devices";
    assert_eq!(
        add(Vec::new(), refused),
        format!(
            "{refused}\nThere is nothing to connect until your provider lets this device in. Then:\n  ghostlane refresh\n"
        )
    );
    let unusable = EntryView {
        problem: "trojan:// is not supported".to_string(),
        ..entry(1, "FR one", "FR")
    };
    let said = "Acme: 1 entries (0 usable now)";
    assert_eq!(add(vec![unusable], said), format!("{said}\n"));
}

// ---------------------------------------------------------------------------
// A real terminal

/// The program on a terminal of its own.
struct OnTerminal {
    child: Child,
    keys: File,
    shown: Arc<Mutex<Vec<u8>>>,
}

impl OnTerminal {
    fn start(args: &[&str], socket: &Path, env: &[(&str, &str)]) -> OnTerminal {
        let (mut master, mut slave) = (0, 0);
        // SAFETY: two integers to write the descriptors to; the optional
        // pointers are null.
        let opened = unsafe {
            libc::openpty(
                &mut master,
                &mut slave,
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            )
        };
        assert_eq!(opened, 0, "a pty");
        // SAFETY: openpty handed both over to this process.
        let (master, slave) =
            unsafe { (OwnedFd::from_raw_fd(master), OwnedFd::from_raw_fd(slave)) };
        // SAFETY: a flag of this test's own descriptor: the child must not
        // hold the terminal's other end open.
        unsafe { libc::fcntl(master.as_raw_fd(), libc::F_SETFD, libc::FD_CLOEXEC) };
        let end = || Stdio::from(slave.try_clone().expect("the terminal"));
        let mut command = Command::new(env!("CARGO_BIN_EXE_ghostlane"));
        command
            .args(args)
            .env("GHOSTLANE_SOCKET", socket)
            .env("TERM", "xterm")
            .env_remove("NO_COLOR")
            .env_remove("GHOSTLANE_PROFILE")
            .stdin(end())
            .stdout(end())
            .stderr(end());
        for (name, value) in env {
            command.env(name, value);
        }
        // SAFETY: both calls are safe between fork and exec.
        unsafe {
            command.pre_exec(|| {
                // a session of its own, so that Ctrl+C is this terminal's
                libc::setsid();
                libc::ioctl(0, libc::TIOCSCTTY as _, 0);
                Ok(())
            });
        }
        let child = command.spawn().expect("the program starts");
        drop(command);
        drop(slave);
        let shown = Arc::new(Mutex::new(Vec::new()));
        let mut screen = File::from(master.try_clone().expect("the terminal"));
        let seen = Arc::clone(&shown);
        thread::spawn(move || {
            let mut part = [0u8; 4096];
            // the read fails once nobody holds the other end
            while let Ok(count @ 1..) = screen.read(&mut part) {
                seen.lock().expect("the screen").extend(&part[..count]);
            }
        });
        OnTerminal {
            child,
            keys: File::from(master),
            shown,
        }
    }

    fn screen(&self) -> String {
        String::from_utf8_lossy(&self.shown.lock().expect("the screen")).into_owned()
    }

    fn wait_for(&self, text: &str) {
        let until = Instant::now() + Duration::from_secs(20);
        while !self.screen().contains(text) {
            assert!(Instant::now() < until, "no {text:?} in:\n{}", self.screen());
            thread::sleep(Duration::from_millis(10));
        }
    }

    /// Whether the terminal shows what is typed.
    fn echoes(&self) -> bool {
        // SAFETY: tcgetattr writes into the zeroed struct it is given.
        unsafe {
            let mut now: libc::termios = std::mem::zeroed();
            assert_eq!(libc::tcgetattr(self.keys.as_raw_fd(), &mut now), 0);
            now.c_lflag & libc::ECHO != 0
        }
    }

    fn press(&mut self, keys: &str) {
        self.keys.write_all(keys.as_bytes()).expect("the keys");
    }

    fn code(&mut self) -> Option<i32> {
        let until = Instant::now() + Duration::from_secs(20);
        while Instant::now() < until {
            if let Some(status) = self.child.try_wait().expect("the program") {
                return status.code();
            }
            thread::sleep(Duration::from_millis(10));
        }
        panic!("still running:\n{}", self.screen());
    }
}

impl Drop for OnTerminal {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

#[test]
fn on_a_terminal_the_program_alone_is_the_menu() {
    let one = entry(1, "DE one", "DE");
    let (_, daemon) = serve(Service {
        entries: vec![one.clone()],
        now: up(&one),
        ..Service::default()
    });
    let socket = daemon.socket_path();

    // Enter leaves
    let mut menu = OnTerminal::start(&[], &socket, &[]);
    menu.wait_for("Number (Enter to quit): ");
    assert!(
        menu.screen()
            .contains("\u{1b}[32mConnected\u{1b}[0m: DE one"),
        "{}",
        menu.screen()
    );
    menu.press("\n");
    assert_eq!(menu.code(), Some(0));

    // Ctrl+C leaves, on a line of its own
    let mut menu = OnTerminal::start(&[], &socket, &[("NO_COLOR", "1")]);
    menu.wait_for("Number (Enter to quit): ");
    assert!(!menu.screen().contains('\u{1b}'), "{}", menu.screen());
    menu.press("\u{3}");
    assert_eq!(menu.code(), Some(130));
    assert!(menu.screen().ends_with('\n'), "{:?}", menu.screen());

    // a router has one mode, and is not asked for it
    let mut connect = OnTerminal::start(&["connect"], &socket, &[("GHOSTLANE_PROFILE", "router")]);
    connect.wait_for("To stop it:");
    assert_eq!(connect.code(), Some(0));
    assert!(
        !connect.screen().contains("How should"),
        "{}",
        connect.screen()
    );
}

/// The terminal itself writes back what is typed: a link would stay on the
/// screen, in its scrollback and in a recording of the session.
#[test]
fn a_pasted_link_is_not_seen_on_the_terminal() {
    let (service, daemon) = serve(Service {
        now: state("idle"),
        ..Service::default()
    });
    let socket = daemon.socket_path();
    let mut menu = OnTerminal::start(&[], &socket, &[]);
    menu.wait_for("Number (Enter to quit): ");
    menu.press("3\n");
    menu.wait_for("it is not shown here (Enter to go back): ");
    menu.press(&format!("{LINK}\n"));
    menu.wait_for("added Home");
    assert!(!menu.screen().contains("secret"), "{}", menu.screen());
    // the other questions show what is typed, as before
    menu.press("9\n");
    menu.wait_for("Number (Enter to quit): 9");
    menu.press("\n");
    assert_eq!(menu.code(), Some(0));

    let mut add = OnTerminal::start(&["add", "-"], &socket, &[]);
    add.wait_for("it is not shown here");
    add.press(&format!("{LINK}\n"));
    add.wait_for("To connect:  ");
    assert_eq!(add.code(), Some(0));
    assert!(!add.screen().contains("secret"), "{}", add.screen());
    let asked = service.lock().expect("the service").asked.clone();
    let sources: Vec<&str> = asked.iter().map(|r| r.source.as_str()).collect();
    assert_eq!(sources, [LINK, LINK]);

    // Ctrl+C at the question: the shell gets a terminal that shows what is typed
    let mut left = OnTerminal::start(&["add", "-"], &socket, &[]);
    left.wait_for("it is not shown here");
    assert!(!left.echoes());
    left.press("\u{3}");
    assert_eq!(left.code(), Some(130));
    assert!(left.echoes());
    assert_eq!(verbs(&service), ["add", "add"]);
}

#[test]
fn a_connect_on_a_terminal_can_be_left_to_the_service() {
    let one = entry(1, "DE one", "DE");
    let (service, daemon) = serve(Service {
        entries: vec![one.clone()],
        now: trying(&one, ""),
        ..Service::default()
    });
    let mut connect = OnTerminal::start(&["connect", "DE"], &daemon.socket_path(), &[]);
    connect.wait_for("trying DE one ...");
    connect.press("\u{3}");
    assert_eq!(connect.code(), Some(130));
    connect.wait_for("The service goes on without you.");
    assert_eq!(verbs(&service), ["connect"], "nothing was disconnected");
}
