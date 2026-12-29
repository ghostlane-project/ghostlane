//! What a person sees of the time the service takes: a connect, which line is
//! tried, why one did not work and what to do once one is up, and a request
//! whose answer is long in coming. The service does the work whether anybody
//! looks or not, so a connect is read from its status, which it answers while
//! it works.

use std::path::Path;
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};

use crate::commands::{goes_on, line_name, no_answer, print_exports, proxy_login};
use crate::ipc::{self, CallError, ProxyView, Request, Response, Status};
use crate::terminal::{self, plain, Shell, Tone};

/// How a router's own tools are pointed at the proxy.
const ROUTERS: &str = "https://github.com/ghostlane-project/ghostlane/blob/main/docs/routers.md";

/// How often the service is asked, and how long a person is kept.
pub struct Pace {
    pub ask: Duration,
    /// A sign of life where one line takes long.
    pub still: Duration,
    /// After this the terminal is given back. The service goes on: a country
    /// may have many lines, and a dead one takes up to a minute.
    pub limit: Duration,
}

impl Default for Pace {
    fn default() -> Pace {
        Pace {
            ask: Duration::from_millis(500),
            still: Duration::from_secs(10),
            limit: Duration::from_secs(180),
        }
    }
}

/// How long a request may take before a person is told that it does. A list
/// that is fetched takes a second or two; one whose host does not answer takes
/// half a minute, and so does whatever comes while a line is being brought up:
/// the service finishes that step first.
const QUIET: Duration = Duration::from_secs(4);

/// Asks the service, and gives a person a sign of life while it does not answer.
pub fn ask(shell: &mut Shell<'_>, socket: &Path, request: &Request) -> Result<Response, CallError> {
    ask_at(shell, socket, request, QUIET)
}

pub fn ask_at(
    shell: &mut Shell<'_>,
    socket: &Path,
    request: &Request,
    quiet: Duration,
) -> Result<Response, CallError> {
    if !shell.asks {
        return ipc::call(socket, request);
    }
    let started = Instant::now();
    let (sender, answer) = mpsc::channel();
    let (path, request) = (socket.to_path_buf(), request.clone());
    thread::spawn(move || {
        let _ = sender.send(ipc::call(&path, &request));
    });
    loop {
        match answer.recv_timeout(quiet) {
            Ok(answer) => return answer,
            Err(mpsc::RecvTimeoutError::Timeout) => sayln!(
                shell.out,
                "  still waiting for the service ({} s)",
                started.elapsed().as_secs()
            ),
            Err(mpsc::RecvTimeoutError::Disconnected) => {
                return Err(CallError::Exchange("the service was not asked".to_string()));
            }
        }
    }
}

/// Tells how the connect that was just asked for goes. 0 when a line is up,
/// or when the service is left to go on with it.
pub fn follow(shell: &mut Shell<'_>, socket: &Path) -> u8 {
    follow_at(shell, socket, &Pace::default())
}

pub fn follow_at(shell: &mut Shell<'_>, socket: &Path, pace: &Pace) -> u8 {
    let _following = terminal::Following::start();
    let again = shell.machine.again();
    let started = Instant::now();
    let mut told = started;
    let mut trying = String::new();
    let mut reason = String::new();
    // whether the reason of the line being tried was said
    let mut said = true;
    loop {
        let request = Request {
            verb: "status".to_string(),
            ..Request::default()
        };
        let status = match ipc::call(socket, &request) {
            Ok(response) => response.status.unwrap_or_default(),
            Err(err) => return no_answer(shell, &err, socket, "status", &[]),
        };
        if status.state == "up" {
            print_up(shell, &status);
            if status.names_outside {
                let head = shell.paint(Tone::Bad, "up, names go outside");
                sayln!(shell.out, "\n{head}: {}", crate::commands::NAMES_OUTSIDE);
                return 4;
            }
            return 0;
        }
        if status.state != "connecting" && status.state != "failed" {
            sayln!(shell.out, "The connection was stopped.");
            return 1;
        }
        let failed = status.state == "failed";
        let line = status.line.as_ref();
        let moved = line.map_or(failed, |line| line.id != trying);
        if status.last_error != reason || (moved && !said) {
            reason.clone_from(&status.last_error);
            if !reason.is_empty() {
                let why = shell.paint(Tone::Bad, "did not work");
                sayln!(shell.out, "  {why}: {}", plain(&reason));
            }
            said = true;
        }
        if failed {
            print_failed(shell, &status);
            return 1;
        }
        if let Some(line) = line.filter(|_| moved) {
            sayln!(shell.out, "  trying {} ...", line_name(line));
            trying.clone_from(&line.id);
            said = false;
            told = Instant::now();
        } else if told.elapsed() >= pace.still {
            sayln!(
                shell.out,
                "  still trying ({} s)",
                started.elapsed().as_secs()
            );
            told = Instant::now();
        }
        if started.elapsed() >= pace.limit {
            sayln!(
                shell.out,
                "Not up yet. The service goes on trying; see how it does with:\n  {again}ghostlane status"
            );
            return 0;
        }
        thread::sleep(pace.ask);
    }
}

fn print_up(shell: &mut Shell<'_>, status: &Status) {
    let head = shell.paint(Tone::Good, "Connected");
    match &status.line {
        Some(line) => sayln!(shell.out, "{head}: {}", line_name(line)),
        None => sayln!(shell.out, "{head}"),
    }
    match &status.proxy {
        Some(proxy) => print_proxy(shell, proxy),
        None => print_tun(shell, status),
    }
    sayln!(
        shell.out,
        "\nIt stays on when you close this window. To stop it:\n  {}ghostlane disconnect",
        shell.machine.again()
    );
}

/// How the proxy is used here. The line was tried before it was called up, so
/// the check is for a person to see it; without curl there is none to offer.
fn print_proxy(shell: &mut Shell<'_>, proxy: &ProxyView) {
    if shell.machine.router() {
        // nobody works in a shell on a router: its own tools use the port
        sayln!(
            shell.out,
            "\nA proxy is open at {} (SOCKS5 and HTTP). Nothing uses it by itself: point the\nrouter's own tools at it, XKeen or Podkop. How that is done:\n  {ROUTERS}",
            proxy.socks
        );
        if proxy.login {
            sayln!(
                shell.out,
                "It asks for the user and the password of its settings."
            );
        }
    } else {
        sayln!(
            shell.out,
            "\nA proxy is open at {} (SOCKS5 and HTTP). Only the programs you point at\nit use the tunnel. For all the programs of one shell, paste into it:",
            proxy.socks
        );
        print_exports(shell, proxy);
    }
    if shell.machine.has("curl") {
        sayln!(
            shell.out,
            "\nCheck it: this prints the address the world sees now.\n  curl -x socks5h://{}{} https://api.ipify.org",
            proxy_login(proxy),
            proxy.socks
        );
    }
}

/// What the whole machine means here. The rules let past what the service's
/// own user sends, or its connections to the servers would go into the tunnel
/// they carry: where that user is root, it is more than the service.
fn print_tun(shell: &mut Shell<'_>, status: &Status) {
    let root = status.runs_as_root;
    if root {
        sayln!(
            shell.out,
            "\nThis machine goes through the tunnel now, except what root runs: the service\nruns as root here, and what its own user sends stays outside. SSH and the\nservices on the machine keep working."
        );
    } else {
        sayln!(
            shell.out,
            "\nEverything on this machine goes through the tunnel now. SSH and the services\non it keep working."
        );
    }
    if status.kill_switch {
        sayln!(
            shell.out,
            "While no line is up, traffic outside the tunnel is refused (kill switch){}.",
            if root { ", but not root's" } else { "" }
        );
    }
    if shell.machine.has("curl") {
        sayln!(
            shell.out,
            "\nCheck it{}: this prints the address the world sees now.\n  curl https://api.ipify.org",
            if root { " as another user than root" } else { "" }
        );
    }
}

fn print_failed(shell: &mut Shell<'_>, status: &Status) {
    let head = shell.paint(Tone::Bad, "Not connected");
    let again = shell.machine.again();
    let goes_on = goes_on(status);
    if goes_on {
        sayln!(
            shell.out,
            "{head}: nothing under {} works now. The service tries again by itself.",
            plain(&status.selector)
        );
    } else {
        sayln!(shell.out, "{head}: nothing was started.");
    }
    if let Some(log) = shell.machine.log() {
        sayln!(shell.out, "Its log says more:\n  {log}");
    }
    if goes_on {
        sayln!(shell.out, "To stop trying:\n  {again}ghostlane disconnect");
    }
}
