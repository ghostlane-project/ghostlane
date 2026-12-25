//! The completions for bash, zsh and fish and the man page, written from the
//! program's own table of commands (`commands::VERBS`) and its help. What the
//! packages install is in `packaging/shell`, made by the test
//! `the_packaged_shell_files_are_these` with `GHOSTLANE_WRITE_SHELL_FILES`
//! set, and held to this module by the same test: a new command or flag that
//! is not in them fails it. The program itself never calls this.

use std::fmt::Write as _;

use crate::commands::{flags_of, usage, Flag, Takes, VERBS};

/// The files, by the names the packages take them from `packaging/shell`.
pub fn files() -> [(&'static str, String); 4] {
    [
        ("ghostlane.bash", bash()),
        ("_ghostlane", zsh()),
        ("ghostlane.fish", fish()),
        ("ghostlane.1", man()),
    ]
}

const MADE: &str = "Made from the program's own commands by cli/src/shell_files.rs.";

fn names() -> String {
    let names: Vec<&str> = VERBS.iter().map(|verb| verb.name).collect();
    names.join(" ")
}

pub fn bash() -> String {
    let mut text = format!(
        r#"# bash completion for ghostlane. {MADE}
_ghostlane() {{
    local IFS=$' \t\n'
    local cur=${{COMP_WORDS[COMP_CWORD]}} prev=${{COMP_WORDS[COMP_CWORD - 1]}} words=
    COMPREPLY=()
    if [ "$COMP_CWORD" -eq 1 ]; then
        COMPREPLY=($(compgen -W "{} help --help --version" -- "$cur"))
        return
    fi
    case "${{COMP_WORDS[1]}} $prev" in
"#,
        names()
    );
    // what completes a flag's value, and after which command and flag it does
    let mut actions: Vec<(String, Vec<String>)> = Vec::new();
    for verb in VERBS {
        for flag in flags_of(verb) {
            let offer = |what: &str| format!("COMPREPLY=($(compgen {what} -- \"$cur\")); return");
            // a name with a space in it is one name
            let named = |what: &str| {
                format!(
                    "compopt -o filenames 2>/dev/null; IFS=$'\\n'; {}",
                    offer(what)
                )
            };
            let action = match flag.takes {
                Takes::Nothing => continue,
                Takes::File => named("-f"),
                Takes::Directory => named("-d"),
                Takes::Word(words) => offer(&format!("-W \"{}\"", words.join(" "))),
                Takes::Text(_) => "return".to_string(),
            };
            let after = format!("'{} --{}'", verb.name, flag.name);
            match actions.iter_mut().find(|(known, _)| *known == action) {
                Some((_, all)) => all.push(after),
                None => actions.push((action, vec![after])),
            }
        }
    }
    for (action, after) in actions {
        let _ = writeln!(
            text,
            "        {})\n            {action} ;;",
            after.join(" | ")
        );
    }
    text.push_str("    esac\n    case \"${COMP_WORDS[1]}\" in\n");
    for verb in VERBS {
        let flags: Vec<String> = flags_of(verb)
            .iter()
            .map(|flag| format!("--{}", flag.name))
            .collect();
        let _ = writeln!(
            text,
            "        {}) words='{}' ;;",
            verb.name,
            flags.join(" ")
        );
    }
    let _ = writeln!(text, "        help) words='{}' ;;", names());
    text.push_str(
        r#"    esac
    COMPREPLY=($(compgen -W "$words" -- "$cur"))
}
complete -F _ghostlane ghostlane
"#,
    );
    text
}

/// A text inside single quotes of zsh or bash.
fn in_quotes(text: &str) -> String {
    text.replace('\'', "'\\''")
}

pub fn zsh() -> String {
    let mut text = format!(
        r#"#compdef ghostlane
# {MADE}
_ghostlane() {{
    local -a verbs
    verbs=(
"#
    );
    for verb in VERBS {
        let summary = in_quotes(&verb.summary.replace('\\', "\\\\").replace(':', "\\:"));
        let _ = writeln!(text, "        '{}:{summary}'", verb.name);
    }
    text.push_str(
        r#"        'help:The help, or the details of one command'
    )
    if (( CURRENT == 2 )); then
        _describe -t commands 'ghostlane command' verbs
        return
    fi
    local verb=${words[2]}
    shift words
    (( CURRENT-- ))
    case $verb in
"#,
    );
    for verb in VERBS {
        let _ = write!(text, "        {})\n            _arguments", verb.name);
        for flag in flags_of(verb) {
            let explained = flag
                .usage
                .replace('\\', "\\\\")
                .replace('[', "\\[")
                .replace(']', "\\]");
            let takes = match flag.takes {
                Takes::Nothing => String::new(),
                Takes::File => ":file:_files".to_string(),
                Takes::Directory => ":directory:_files -/".to_string(),
                Takes::Word(words) => format!(":{}:({})", flag.name, words.join(" ")),
                Takes::Text(what) => format!(":{what}: "),
            };
            let _ = write!(
                text,
                " \\\n                '--{}[{}]{takes}'",
                flag.name,
                in_quotes(&explained)
            );
        }
        if !verb.argument.is_empty() {
            let what = verb.argument.trim_matches(['<', '>']);
            let _ = write!(text, " \\\n                '1:{what}: '");
        }
        text.push_str("\n            ;;\n");
    }
    text.push_str(
        r#"        help)
            _describe -t commands 'ghostlane command' verbs
            ;;
    esac
}
_ghostlane "$@"
"#,
    );
    text
}

pub fn fish() -> String {
    let quoted = |text: &str| text.replace('\\', "\\\\").replace('\'', "\\'");
    let mut text = format!("# {MADE}\ncomplete -c ghostlane -f\n");
    for verb in VERBS {
        let _ = writeln!(
            text,
            "complete -c ghostlane -n __fish_use_subcommand -a {} -d '{}'",
            verb.name,
            quoted(verb.summary)
        );
    }
    text.push_str(
        "complete -c ghostlane -n __fish_use_subcommand -a help -d 'The help, or the details of one command'\n",
    );
    text.push_str(
        "complete -c ghostlane -n __fish_use_subcommand -l version -d 'Print the version'\n",
    );
    for verb in VERBS {
        for flag in flags_of(verb) {
            let takes = match flag.takes {
                Takes::Nothing => String::new(),
                Takes::File => " -r -F".to_string(),
                Takes::Directory => " -x -a '(__fish_complete_directories)'".to_string(),
                Takes::Word(words) => format!(" -x -a '{}'", words.join(" ")),
                Takes::Text(_) => " -x".to_string(),
            };
            let _ = writeln!(
                text,
                "complete -c ghostlane -n '__fish_seen_subcommand_from {}' -l {}{takes} -d '{}'",
                verb.name,
                flag.name,
                quoted(flag.usage)
            );
        }
    }
    let _ = writeln!(
        text,
        "complete -c ghostlane -n '__fish_seen_subcommand_from help' -a '{}'",
        names()
    );
    text
}

/// A text as roff prints it back: a hyphen that can be copied, no control
/// line made by a dot or a quote at its start, and what is not ASCII by its
/// code point, since a page's encoding is the reader's guess.
fn roff(text: &str) -> String {
    let mut out = String::new();
    for (at, line) in text.lines().enumerate() {
        if at > 0 {
            out.push('\n');
        }
        if line.starts_with(['.', '\'']) {
            out.push_str("\\&");
        }
        for ch in line.chars() {
            match ch {
                '\\' => out.push_str("\\e"),
                '-' => out.push_str("\\-"),
                '\'' => out.push_str("\\(aq"),
                '`' => out.push_str("\\(ga"),
                '^' => out.push_str("\\(ha"),
                '~' => out.push_str("\\(ti"),
                ch if ch.is_ascii() => out.push(ch),
                ch => {
                    let _ = write!(out, "\\[u{:04X}]", u32::from(ch));
                }
            }
        }
    }
    out
}

/// A text as it stands: the help is laid out already.
fn as_it_stands(text: &str) -> String {
    format!(".nf\n{}\n.fi\n", roff(text.trim_end()))
}

fn flag_entry(flag: &Flag) -> String {
    let takes = match flag.takes {
        Takes::Nothing => String::new(),
        Takes::File => " <path>".to_string(),
        Takes::Directory => " <dir>".to_string(),
        Takes::Word(words) => format!(" {}", words.join("|")),
        Takes::Text(what) => format!(" <{what}>"),
    };
    let default = if flag.default.is_empty() {
        String::new()
    } else {
        format!(" (default: {})", flag.default)
    };
    format!(
        ".TP\n.B {}\n{}\n",
        roff(&format!("--{}{takes}", flag.name)),
        roff(&format!("{}{default}", flag.usage))
    )
}

pub fn man() -> String {
    let mut text = format!(
        r#".\" {}
.TH GHOSTLANE 1 "" "Ghostlane" "User Commands"
.SH NAME
ghostlane \- VPN client for Linux servers and routers
.SH SYNOPSIS
.B ghostlane
.br
.B ghostlane
.I command
.RI [ arguments ]
.RI [ flags ]
.SH DESCRIPTION
"#,
        MADE.replace('\\', "\\e")
    );
    text.push_str(&as_it_stands(&usage()));
    text.push_str(".SH COMMANDS\n");
    for verb in VERBS {
        let _ = writeln!(text, ".SS {}", roff(verb.name));
        text.push_str(&as_it_stands(verb.help));
        for flag in flags_of(verb) {
            text.push_str(&flag_entry(&flag));
        }
    }
    text.push_str(".SH EXIT STATUS\n");
    for (code, meaning) in EXIT_CODES {
        let _ = write!(text, ".TP\n.B {code}\n{}\n", roff(meaning));
    }
    text.push_str(".SH FILES\n");
    for (path, what) in FILES {
        let _ = write!(text, ".TP\n.I {}\n{}\n", roff(path), roff(what));
    }
    text.push_str(".SH ENVIRONMENT\n");
    for (name, what) in ENVIRONMENT {
        let _ = write!(text, ".TP\n.B {}\n{}\n", roff(name), roff(what));
    }
    let _ = write!(
        text,
        ".SH SEE ALSO\n{}\n",
        roff("https://github.com/ghostlane-project/ghostlane/blob/main/docs/cli.md")
    );
    text
}

const EXIT_CODES: &[(&str, &str)] = &[
    ("0", "done"),
    ("1", "refused or failed"),
    ("2", "a command line that says nothing usable"),
    (
        "3",
        "the service is not running, or does not take commands from this user",
    ),
];

const FILES: &[(&str, &str)] = &[
    (
        "/run/ghostlane/ghostlane.sock",
        "the control socket, open to root and the group ghostlane",
    ),
    (
        "/var/lib/ghostlane/config.yaml",
        "what is added and selected; the lists' addresses in it are credentials",
    ),
];

const ENVIRONMENT: &[(&str, &str)] = &[
    (
        "GHOSTLANE_SOCKET",
        "the control socket, where --socket names none",
    ),
    (
        "GHOSTLANE_STATE_DIR",
        "the state directory of run, where --state-dir names none",
    ),
    (
        "GHOSTLANE_PROFILE",
        "router: the paths and the menu of a router",
    ),
    ("NO_COLOR", "set to anything: no colour"),
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_command_and_flag_is_in_every_file() {
        for (name, text) in files() {
            for verb in VERBS {
                assert!(text.contains(verb.name), "{name}: {}", verb.name);
                let flags = flags_of(verb);
                assert_eq!(
                    flags.len(),
                    verb.flags.len(),
                    "{}: a flag nobody reads",
                    verb.name
                );
                for flag in flags {
                    let written = match name {
                        "ghostlane.fish" => format!("-l {} ", flag.name),
                        "ghostlane.1" => roff(&format!("--{}", flag.name)),
                        _ => format!("--{}", flag.name),
                    };
                    assert!(text.contains(&written), "{name}: {} {written}", verb.name);
                }
            }
        }
    }

    #[test]
    fn a_line_of_the_page_is_never_a_request() {
        assert_eq!(
            roff(".hidden 'x'\n'y -z \\"),
            "\\&.hidden \\(aqx\\(aq\n\\&\\(aqy \\-z \\e"
        );
        assert_eq!(
            roff("\u{1f1e9}\u{1f1ea} DE \u{b7} \u{2026}"),
            "\\[u1F1E9]\\[u1F1EA] DE \\[u00B7] \\[u2026]"
        );
    }
}
