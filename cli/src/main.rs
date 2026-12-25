use std::io::{self, IsTerminal as _, Write as _};
use std::process::ExitCode;

use ghostlane_cli::commands;
use ghostlane_cli::terminal::{self, Machine, Shell};

fn main() -> ExitCode {
    // an argument that is not UTF-8 names nothing this program knows
    let args: Vec<String> = std::env::args_os()
        .skip(1)
        .map(|arg| arg.to_string_lossy().into_owned())
        .collect();
    let terminal = io::stdout().is_terminal();
    let asks = terminal && io::stdin().is_terminal();
    if asks && args.first().map(String::as_str) != Some("run") {
        terminal::leave_on_interrupt();
    }
    let code = commands::run_on(
        &args,
        &mut Shell {
            input: &mut io::stdin().lock(),
            out: &mut io::stdout(),
            err: &mut io::stderr(),
            asks,
            colour: terminal::wants_colour(terminal, &|name| {
                std::env::var(name).unwrap_or_default()
            }),
            machine: Machine::here(),
        },
    );
    let _ = io::stdout().flush();
    ExitCode::from(code)
}
