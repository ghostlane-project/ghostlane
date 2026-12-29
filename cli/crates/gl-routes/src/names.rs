//! Names in tun mode. systemd-resolved binds a question to the link its
//! resolver belongs to, so it passes by the tun's rules and leaves by the
//! network's own link. It has to be told to ask through the tun:
//! `ghostlane-names.service` does that, as root, when the device of the
//! service's tun appears; a daemon that runs as root tells it itself. It
//! forgets when the device goes.

use std::io::Read as _;
use std::path::Path;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

/// How long the unit is waited for, and how often resolved is asked meanwhile.
const WAIT: Duration = Duration::from_secs(3);
const STEP: Duration = Duration::from_millis(100);
/// How long one `resolvectl` may take: a D-Bus that hangs must not hang the
/// connect.
const BOUND: Duration = Duration::from_secs(2);
/// The line for the log when resolved was not told.
pub(crate) const NOT_TOLD: &str = "names are still asked of the network's own resolver, outside the tunnel: systemd-resolved was not told to ask through ghostlane0. As root, while ghostlane.service runs, run `systemctl enable --now ghostlane-names.service`; `resolvectl status ghostlane0` shows what it was told";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Failed {
    /// There is no `resolvectl`.
    Missing,
    /// It did not end within its bound.
    Hung,
    /// It ran and said no.
    Refused,
}

/// What is asked of the machine.
pub(crate) trait System {
    fn resolved_here(&self) -> bool;
    fn root(&self) -> bool;
    fn own_netns(&self) -> bool;
    /// `resolvectl` with `args`, within `bound`: what it printed.
    fn resolvectl(&mut self, args: &[&str], bound: Duration) -> Result<String, Failed>;
    /// Time passed since some moment of its own.
    fn elapsed(&self) -> Duration;
    fn pause(&mut self, time: Duration);
}

/// Waits for resolved to ask through `device`: none when it does, or when
/// there is nothing to say; else the line for the log.
pub(crate) fn through_tunnel(system: &mut impl System, device: &str) -> Option<&'static str> {
    if !system.resolved_here() {
        return None;
    }
    if system.root() {
        // In a network namespace of its own (a container, a test) there is
        // nothing to tell of the machine's names.
        if !system.own_netns() {
            return None;
        }
        for args in [
            ["dns", device, "1.1.1.1"],
            ["domain", device, "~."],
            ["default-route", device, "true"],
        ] {
            if system.resolvectl(&args, BOUND).is_err() {
                return Some(NOT_TOLD);
            }
        }
        return None;
    }
    let until = system.elapsed() + WAIT;
    loop {
        let left = until.saturating_sub(system.elapsed()).max(STEP);
        match system.resolvectl(&["domain", device], left.min(BOUND)) {
            Ok(said) if said.split_whitespace().any(|word| word == "~.") => return None,
            Err(Failed::Missing | Failed::Hung) => return Some(NOT_TOLD),
            _ => {}
        }
        if system.elapsed() >= until {
            return Some(NOT_TOLD);
        }
        system.pause(STEP);
    }
}

/// `resolvectl` with `args`, bounded: what it printed, if it said yes.
pub fn resolvectl(args: &[&str]) -> Option<String> {
    run_bounded("resolvectl", args, BOUND).ok()
}

/// `program` with `args`, ended if it runs longer than `bound`: what it printed.
fn run_bounded(program: &str, args: &[&str], bound: Duration) -> Result<String, Failed> {
    let mut child = Command::new(program)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .map_err(|e| match e.kind() {
            std::io::ErrorKind::NotFound => Failed::Missing,
            _ => Failed::Refused,
        })?;
    let until = Instant::now() + bound;
    let status = loop {
        match child.try_wait() {
            Ok(Some(status)) => break status,
            Ok(None) if Instant::now() < until => std::thread::sleep(Duration::from_millis(10)),
            _ => {
                let _ = child.kill();
                let _ = child.wait();
                return Err(Failed::Hung);
            }
        }
    };
    if !status.success() {
        return Err(Failed::Refused);
    }
    // a few lines: they fit the pipe, so nothing waited for a reader
    let mut said = String::new();
    if let Some(mut out) = child.stdout.take() {
        out.read_to_string(&mut said).map_err(|_| Failed::Refused)?;
    }
    Ok(said)
}

/// This machine.
pub(crate) struct Machine(Instant);

impl Machine {
    pub(crate) fn new() -> Machine {
        Machine(Instant::now())
    }
}

impl System for Machine {
    fn resolved_here(&self) -> bool {
        Path::new("/run/systemd/resolve").is_dir()
    }

    fn root(&self) -> bool {
        // SAFETY: geteuid has no arguments and cannot fail.
        unsafe { libc::geteuid() == 0 }
    }

    fn own_netns(&self) -> bool {
        let of = |process: &str| std::fs::read_link(format!("/proc/{process}/ns/net")).ok();
        of("1").is_some_and(|first| of("self") == Some(first))
    }

    fn resolvectl(&mut self, args: &[&str], bound: Duration) -> Result<String, Failed> {
        run_bounded("resolvectl", args, bound)
    }

    fn elapsed(&self) -> Duration {
        self.0.elapsed()
    }

    fn pause(&mut self, time: Duration) {
        std::thread::sleep(time);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A machine whose resolved knows the tun from the `told_at`th asking.
    struct Fake {
        resolved: bool,
        root: bool,
        own_netns: bool,
        told_at: Option<usize>,
        fails: Option<Failed>,
        asked: usize,
        ran: Vec<String>,
        now: Duration,
    }

    fn fake() -> Fake {
        Fake {
            resolved: true,
            root: false,
            own_netns: true,
            told_at: Some(1),
            fails: None,
            asked: 0,
            ran: Vec::new(),
            now: Duration::ZERO,
        }
    }

    impl System for Fake {
        fn resolved_here(&self) -> bool {
            self.resolved
        }
        fn root(&self) -> bool {
            self.root
        }
        fn own_netns(&self) -> bool {
            self.own_netns
        }
        fn resolvectl(&mut self, args: &[&str], bound: Duration) -> Result<String, Failed> {
            assert!(bound > Duration::ZERO && bound <= BOUND, "{bound:?}");
            self.ran.push(args.join(" "));
            if let Some(how) = self.fails {
                if how == Failed::Hung {
                    self.now += bound;
                }
                return Err(how);
            }
            if args.len() == 2 {
                self.asked += 1;
                let told = self.told_at.is_some_and(|at| self.asked >= at);
                return Ok(format!(
                    "Link 7 (ghostlane0):{}\n",
                    if told { " ~." } else { "" }
                ));
            }
            Ok(String::new())
        }
        fn elapsed(&self) -> Duration {
            self.now
        }
        fn pause(&mut self, time: Duration) {
            self.now += time;
        }
    }

    const ASK: &str = "domain ghostlane0";

    #[test]
    fn without_resolved_nothing_is_run() {
        for root in [false, true] {
            let mut machine = Fake {
                resolved: false,
                root,
                ..fake()
            };
            assert_eq!(through_tunnel(&mut machine, "ghostlane0"), None);
            assert!(machine.ran.is_empty(), "{:?}", machine.ran);
        }
    }

    #[test]
    fn root_tells_resolved_itself() {
        let mut machine = Fake {
            root: true,
            ..fake()
        };
        assert_eq!(through_tunnel(&mut machine, "ghostlane0"), None);
        assert_eq!(
            machine.ran,
            [
                "dns ghostlane0 1.1.1.1",
                "domain ghostlane0 ~.",
                "default-route ghostlane0 true"
            ]
        );
    }

    #[test]
    fn root_that_is_refused_says_so() {
        let mut machine = Fake {
            root: true,
            fails: Some(Failed::Refused),
            ..fake()
        };
        assert_eq!(through_tunnel(&mut machine, "ghostlane0"), Some(NOT_TOLD));
    }

    #[test]
    fn root_in_another_network_touches_nothing() {
        let mut machine = Fake {
            root: true,
            own_netns: false,
            told_at: None,
            ..fake()
        };
        assert_eq!(through_tunnel(&mut machine, "ghostlane0"), None);
        assert!(machine.ran.is_empty(), "{:?}", machine.ran);
    }

    #[test]
    fn the_services_user_waits_for_the_unit() {
        let mut machine = Fake {
            told_at: Some(3),
            ..fake()
        };
        assert_eq!(through_tunnel(&mut machine, "ghostlane0"), None);
        assert_eq!(machine.ran, [ASK, ASK, ASK]);
        assert_eq!(machine.now, STEP * 2);
    }

    #[test]
    fn an_answer_that_never_comes_is_said_after_three_seconds() {
        let mut machine = Fake {
            told_at: None,
            ..fake()
        };
        assert_eq!(through_tunnel(&mut machine, "ghostlane0"), Some(NOT_TOLD));
        assert_eq!(machine.now, WAIT);
        assert!(machine.ran.iter().all(|ran| ran == ASK));
    }

    #[test]
    fn a_missing_resolvectl_is_said_at_once() {
        {
            let mut machine = Fake {
                fails: Some(Failed::Missing),
                ..fake()
            };
            assert_eq!(through_tunnel(&mut machine, "ghostlane0"), Some(NOT_TOLD));
            assert_eq!((machine.ran.len(), machine.now), (1, Duration::ZERO));
        }
    }

    #[test]
    fn a_hung_resolvectl_is_asked_once() {
        {
            let mut machine = Fake {
                fails: Some(Failed::Hung),
                ..fake()
            };
            assert_eq!(through_tunnel(&mut machine, "ghostlane0"), Some(NOT_TOLD));
            assert_eq!((machine.ran.len(), machine.now), (1, BOUND));
        }
    }

    #[test]
    fn a_program_is_read_and_is_not_waited_past_its_bound() {
        let long = Duration::from_secs(10);
        assert_eq!(
            run_bounded("sh", &["-c", "echo said"], long),
            Ok("said\n".to_string())
        );
        assert_eq!(
            run_bounded("sh", &["-c", "exit 1"], long),
            Err(Failed::Refused)
        );
        assert_eq!(
            run_bounded("ghostlane-no-such-program", &[], long),
            Err(Failed::Missing)
        );
        let started = Instant::now();
        assert_eq!(
            run_bounded("sleep", &["20"], Duration::from_millis(200)),
            Err(Failed::Hung)
        );
        assert!(started.elapsed() < long, "waited for a hung program");
    }
}
