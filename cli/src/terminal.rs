//! Who is at the other end of a command line, and what this machine calls
//! things: whether questions may be asked, the few colours, a link that is
//! not to be seen, the table of the servers, and the commands of this
//! machine's init system, so that a next step works as it is printed.

use std::io::{self, BufRead, Write};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::thread;

use signal_hook::consts::SIGINT;
use signal_hook::iterator::Signals;

use crate::commands;

/// What a command line reads from and writes to.
pub struct Shell<'a> {
    pub input: &'a mut dyn BufRead,
    pub out: &'a mut dyn Write,
    pub err: &'a mut dyn Write,
    /// stdin and stdout are both a terminal, so a person reads this: a
    /// question may be asked, and what takes time is told as it goes. A pipe,
    /// a cron job and a script get neither.
    pub asks: bool,
    pub colour: bool,
    pub machine: Machine,
}

/// The few things colour says.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Tone {
    Good,
    Wait,
    Bad,
    Strong,
}

impl Shell<'_> {
    pub fn paint(&self, tone: Tone, text: &str) -> String {
        if !self.colour || text.is_empty() {
            return text.to_string();
        }
        let code = match tone {
            Tone::Good => 32,
            Tone::Wait => 33,
            Tone::Bad => 31,
            Tone::Strong => 1,
        };
        format!("\u{1b}[{code}m{text}\u{1b}[0m")
    }
}

/// Whether a connect is being followed: what Ctrl+C leaves behind then.
static FOLLOWING: AtomicBool = AtomicBool::new(false);

/// Says that a connect is followed for as long as it lives.
pub struct Following;

impl Following {
    pub fn start() -> Following {
        FOLLOWING.store(true, Ordering::SeqCst);
        Following
    }
}

impl Drop for Following {
    fn drop(&mut self) {
        FOLLOWING.store(false, Ordering::SeqCst);
    }
}

/// The terminal's settings from before what is typed was hidden, for as long as
/// it is: whoever ends the program then has to put them back.
static HIDDEN: Mutex<Option<libc::termios>> = Mutex::new(None);

fn hidden() -> MutexGuard<'static, Option<libc::termios>> {
    HIDDEN.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Keeps what is typed off the screen for as long as it lives. The terminal
/// itself writes back what is typed, so a pasted link, which is a credential,
/// would stay on the screen and in every record of the session. The terminal
/// goes on reading whole lines, as for a password: nothing else of it changes.
pub struct Unseen(());

impl Unseen {
    pub fn start() -> Unseen {
        let mut before = hidden();
        if before.is_none() {
            // SAFETY: tcgetattr writes into the zeroed struct it is given, and
            // refuses what is not a terminal; tcsetattr only reads it.
            unsafe {
                let mut now: libc::termios = std::mem::zeroed();
                if libc::tcgetattr(libc::STDIN_FILENO, &mut now) == 0 {
                    let mut quiet = now;
                    quiet.c_lflag &= !libc::ECHO;
                    // Enter still begins a new line
                    quiet.c_lflag |= libc::ECHONL;
                    if libc::tcsetattr(libc::STDIN_FILENO, libc::TCSANOW, &quiet) == 0 {
                        *before = Some(now);
                    }
                }
            }
        }
        Unseen(())
    }

    /// Whether the terminal took it: the question says so.
    pub fn holds(&self) -> bool {
        hidden().is_some()
    }
}

impl Drop for Unseen {
    fn drop(&mut self) {
        show_typing();
    }
}

fn show_typing() {
    if let Some(before) = hidden().take() {
        // SAFETY: tcsetattr reads the settings tcgetattr gave.
        unsafe { libc::tcsetattr(libc::STDIN_FILENO, libc::TCSANOW, &before) };
    }
}

/// Makes Ctrl+C end the program on a line of its own, and say what goes on
/// without it: it stops the watching, not the service. For the program on a
/// terminal, not for `run`, whose signals are the daemon's.
pub fn leave_on_interrupt() {
    // without it Ctrl+C still ends the program, as it ends any other
    let Ok(mut signals) = Signals::new([SIGINT]) else {
        return;
    };
    thread::spawn(move || {
        if signals.forever().next().is_none() {
            return;
        }
        // the shell after this one would get a terminal that shows nothing
        show_typing();
        let words = if FOLLOWING.load(Ordering::SeqCst) {
            format!(
                "\nThe service goes on without you. See it with:\n  {}ghostlane status\n",
                Machine::here().again()
            )
        } else {
            "\n".to_string()
        };
        let mut out = io::stdout();
        let _ = out.write_all(words.as_bytes());
        let _ = out.flush();
        // as a shell counts a program Ctrl+C ended: 128 and the signal
        std::process::exit(130);
    });
}

/// Whether colour is for this terminal: not with `NO_COLOR` (no-color.org:
/// set to anything), and not on one that says it has none.
pub fn wants_colour(terminal: bool, getenv: &dyn Fn(&str) -> String) -> bool {
    let term = getenv("TERM");
    terminal && getenv("NO_COLOR").is_empty() && !term.is_empty() && term != "dumb"
}

/// A name or a sentence from a list or a provider, as it may be printed: its
/// control characters would move the cursor or recolour the terminal, and its
/// direction characters would turn the line round.
pub fn plain(text: &str) -> String {
    text.chars()
        .filter(|&c| c == '\n' || !(c.is_control() || gl_links::is_direction_mark(c)))
        .collect()
}

/// The columns a text takes on a terminal. A flag is two characters of one
/// column each; other emoji and the East Asian scripts take two.
pub fn width(text: &str) -> usize {
    text.chars()
        .map(|c| match u32::from(c) {
            0x300..=0x36f | 0x200b..=0x200f | 0x2060 | 0xfe00..=0xfe0f => 0,
            0x1100..=0x115f
            | 0x2e80..=0xa4cf
            | 0xac00..=0xd7a3
            | 0xf900..=0xfaff
            | 0xff01..=0xff60
            | 0x1f300..=0x1faff => 2,
            _ => 1,
        })
        .sum()
}

/// Lays rows out under a heading. A column nobody has anything in is left
/// out, and no line ends in blanks.
pub fn table(heading: &[&str], rows: &[Vec<String>]) -> Vec<String> {
    let columns: Vec<(usize, usize)> = (0..heading.len())
        .filter(|&at| rows.iter().any(|row| !row[at].is_empty()))
        .map(|at| {
            let widest = rows.iter().map(|row| width(&row[at])).max();
            (at, widest.unwrap_or(0).max(width(heading[at])))
        })
        .collect();
    let line = |cell: &dyn Fn(usize) -> String| {
        let mut out = String::new();
        for &(at, wide) in &columns {
            let text = cell(at);
            out.push_str(&text);
            out.push_str(&" ".repeat(wide + 2 - width(&text)));
        }
        out.trim_end().to_string()
    };
    let mut lines = vec![line(&|at| heading[at].to_string())];
    lines.extend(rows.iter().map(|row| line(&|at| row[at].clone())));
    lines
}

/// This machine and the person's place on it.
#[derive(Clone, Copy)]
pub struct Machine {
    uid: u32,
    /// The command that made this run root's (`sudo`, `doas`), if one did.
    raised: &'static str,
    router: bool,
    exists: fn(&str) -> bool,
}

/// Where the programs a next step names are looked for; the last is Entware's.
const PROGRAM_DIRS: &[&str] = &[
    "/usr/bin",
    "/bin",
    "/usr/sbin",
    "/sbin",
    "/usr/local/bin",
    "/opt/bin",
];

impl Machine {
    pub fn new(uid: u32, getenv: &dyn Fn(&str) -> String, exists: fn(&str) -> bool) -> Machine {
        let raised = if uid != 0 {
            ""
        } else if !getenv("SUDO_USER").is_empty() {
            "sudo "
        } else if !getenv("DOAS_USER").is_empty() {
            "doas "
        } else {
            ""
        };
        Machine {
            uid,
            raised,
            router: commands::is_router(getenv),
            exists,
        }
    }

    pub fn here() -> Machine {
        // SAFETY: geteuid cannot fail.
        let uid = unsafe { libc::geteuid() };
        Machine::new(
            uid,
            &|name| std::env::var(name).unwrap_or_default(),
            |path| std::path::Path::new(path).exists(),
        )
    }

    /// What stands before the next `ghostlane` command: who came through sudo
    /// needs it again.
    pub fn again(&self) -> &'static str {
        self.raised
    }

    /// Whether this is a router: its proxy is for the router's own tools, not
    /// for a shell on it.
    pub fn router(&self) -> bool {
        self.router
    }

    /// Whether a program is installed here.
    pub fn has(&self, program: &str) -> bool {
        PROGRAM_DIRS
            .iter()
            .any(|dir| (self.exists)(&format!("{dir}/{program}")))
    }

    /// The program this user becomes root with, for one command. A system set
    /// up with a password for root may have neither sudo nor doas.
    fn raises(&self) -> Option<&'static str> {
        ["sudo", "doas"]
            .into_iter()
            .find(|program| self.has(program))
    }

    /// A command that only root may run, as this user types it.
    pub fn as_root(&self, command: &str) -> String {
        if self.uid == 0 {
            return format!("{}{command}", self.raised);
        }
        match self.raises() {
            Some(raise) => format!("{raise} {command}"),
            // the "-" gives root's own PATH: usermod is not on a user's
            None => format!("su - root -c {}", quoted(command)),
        }
    }

    /// How the service is started here: by systemd, Entware's init script,
    /// OpenWrt's, OpenRC, or by hand where there is none of them.
    pub fn start(&self) -> String {
        let start = if (self.exists)("/run/systemd/system") {
            "systemctl start ghostlane"
        } else if (self.exists)("/opt/etc/init.d/S99ghostlane") {
            "/opt/etc/init.d/S99ghostlane start"
        } else if (self.exists)("/etc/rc.common") {
            "/etc/init.d/ghostlane start"
        } else if (self.exists)("/run/openrc") {
            "rc-service ghostlane start"
        } else {
            "ghostlane run"
        };
        self.as_root(start)
    }

    /// Where the service's log is read here; none where it is run by hand.
    pub fn log(&self) -> Option<String> {
        let log = if (self.exists)("/run/systemd/system") {
            "journalctl -u ghostlane -n 50"
        } else if (self.exists)("/opt/etc/init.d/S99ghostlane") {
            "tail -n 50 /opt/var/log/ghostlane.log"
        } else if (self.exists)("/etc/rc.common") {
            "logread -e ghostlane"
        } else if (self.exists)("/run/openrc") {
            "tail -n 50 /var/log/ghostlane.log"
        } else {
            return None;
        };
        Some(self.as_root(log))
    }

    /// How this user joins the group the control socket belongs to: busybox
    /// (Alpine) has no usermod.
    pub fn join_group(&self) -> String {
        let join = |user: &str| {
            if self.has("usermod") {
                format!("usermod -aG ghostlane {user}")
            } else {
                format!("addgroup {user} ghostlane")
            }
        };
        if self.uid != 0 && self.raises().is_none() {
            // this shell writes the name in: in the one su starts it is root's
            return format!("su - root -c \"{}\"", join("$USER"));
        }
        self.as_root(&join("\"$USER\""))
    }
}

/// An argument as a POSIX shell takes it back.
pub fn quoted(argument: &str) -> String {
    let bare = |c: char| c.is_ascii_alphanumeric() || "-_./:=@%+,".contains(c);
    if !argument.is_empty() && argument.chars().all(bare) {
        argument.to_string()
    } else {
        format!("'{}'", argument.replace('\'', "'\\''"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cells(row: &[&str]) -> Vec<String> {
        row.iter().map(|cell| (*cell).to_string()).collect()
    }

    #[test]
    fn a_table_has_no_empty_column_and_no_trailing_blanks() {
        let rows = [
            cells(&["1", "DE", "", "\u{1f1e9}\u{1f1ea} Germany", ""]),
            cells(&["2", "", "", "x", "why not"]),
        ];
        assert_eq!(
            table(&["#", "COUNTRY", "CARRIER", "LABEL", "NOTE"], &rows),
            [
                "#  COUNTRY  LABEL       NOTE",
                "1  DE       \u{1f1e9}\u{1f1ea} Germany",
                "2           x           why not",
            ]
        );
    }

    #[test]
    fn wide_characters_take_two_columns() {
        assert_eq!(width("DE \u{b7} x"), 6);
        assert_eq!(width("\u{1f1e9}\u{1f1ea}"), 2);
        assert_eq!(width("\u{1f680}\u{6771}\u{4eac}"), 6);
        assert_eq!(width("e\u{301}\u{fe0f}"), 1);
    }

    #[test]
    fn colour_is_for_a_terminal_that_has_it_and_a_person_who_wants_it() {
        let env = |term: &'static str, no_colour: &'static str| {
            move |name: &str| match name {
                "TERM" => term.to_string(),
                "NO_COLOR" => no_colour.to_string(),
                _ => String::new(),
            }
        };
        assert!(wants_colour(true, &env("xterm", "")));
        assert!(!wants_colour(false, &env("xterm", "")));
        assert!(!wants_colour(true, &env("xterm", "1")));
        assert!(!wants_colour(true, &env("dumb", "")));
        assert!(!wants_colour(true, &env("", "")));
    }

    #[test]
    fn a_name_cannot_drive_the_terminal() {
        assert_eq!(plain("\u{1b}[31mDE\u{7}\u{9b}x\ny"), "[31mDEx\ny");
    }

    #[test]
    fn the_next_step_is_this_machines() {
        let none = |_: &str| String::new();
        let by_sudo = |name: &str| match name {
            "SUDO_USER" => "alice".to_string(),
            _ => String::new(),
        };
        let systemd = |path: &str| {
            [
                "/run/systemd/system",
                "/usr/sbin/usermod",
                "/usr/bin/sudo",
                "/usr/bin/doas",
            ]
            .contains(&path)
        };
        let user = Machine::new(1000, &none, systemd);
        assert_eq!((user.again(), user.as_root("x").as_str()), ("", "sudo x"));
        assert_eq!(user.start(), "sudo systemctl start ghostlane");
        assert_eq!(user.join_group(), "sudo usermod -aG ghostlane \"$USER\"");
        let raised = Machine::new(0, &by_sudo, systemd);
        assert_eq!(
            (raised.again(), raised.as_root("x").as_str()),
            ("sudo ", "sudo x")
        );
        // a root shell has no sudo to offer, and may not have the program
        let root = Machine::new(0, &none, systemd);
        assert_eq!((root.again(), root.as_root("x").as_str()), ("", "x"));
        assert_eq!(root.log().as_deref(), Some("journalctl -u ghostlane -n 50"));

        let alpine = |path: &str| path == "/run/openrc" || path == "/usr/bin/doas";
        let user = Machine::new(1000, &none, alpine);
        assert_eq!(user.start(), "doas rc-service ghostlane start");
        assert_eq!(user.join_group(), "doas addgroup \"$USER\" ghostlane");
        let entware = Machine::new(0, &none, |path| path == "/opt/etc/init.d/S99ghostlane");
        assert_eq!(entware.start(), "/opt/etc/init.d/S99ghostlane start");
        let openwrt = Machine::new(0, &none, |path| path == "/etc/rc.common");
        assert_eq!(openwrt.log().as_deref(), Some("logread -e ghostlane"));
        let container = Machine::new(0, &none, |_| false);
        assert_eq!(container.start(), "ghostlane run");
        assert_eq!(container.log(), None);
    }

    /// Neither sudo nor doas: a Debian set up with a password for root, a base
    /// Arch. "sudo ..." answered "command not found" there.
    #[test]
    fn without_sudo_the_next_step_is_sus() {
        let bare = |path: &str| path == "/run/systemd/system" || path == "/usr/sbin/usermod";
        let user = Machine::new(1000, &|_| String::new(), bare);
        assert_eq!(user.start(), "su - root -c 'systemctl start ghostlane'");
        // what su runs is one argument, whatever is quoted in it
        assert_eq!(
            user.as_root("ghostlane connect 'DE x'"),
            r"su - root -c 'ghostlane connect '\''DE x'\'''"
        );
        assert_eq!(
            user.join_group(),
            "su - root -c \"usermod -aG ghostlane $USER\""
        );
        assert_eq!(
            user.log().as_deref(),
            Some("su - root -c 'journalctl -u ghostlane -n 50'")
        );
        // who is root needs none of it
        let root = Machine::new(0, &|_| String::new(), bare);
        assert_eq!(root.start(), "systemctl start ghostlane");
    }

    #[test]
    fn a_router_is_known_by_its_profile() {
        let machine = |profile: &'static str| {
            let env = move |name: &str| match name {
                "GHOSTLANE_PROFILE" => profile.to_string(),
                _ => String::new(),
            };
            Machine::new(0, &env, |path| path == "/opt/bin/curl")
        };
        assert!(machine("router").router() && !machine("server").router());
        assert!(machine("router").has("curl") && !machine("router").has("sudo"));
    }

    #[test]
    fn an_argument_goes_back_into_a_shell() {
        assert_eq!(quoted("--tun"), "--tun");
        assert_eq!(quoted("DE \u{b7} SJ"), "'DE \u{b7} SJ'");
        assert_eq!(quoted("it's"), "'it'\\''s'");
        assert_eq!(quoted(""), "''");
    }
}
