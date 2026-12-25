//! The Linux CLI's skeleton: the command line, the state files and the
//! control socket, as the Go program in this directory has them.
//!
//! The program is the Go CLI rewritten around one Rust core: the same
//! commands and flags, the same files under the state directory, the same
//! lines on the control socket, so that either program can be put in place
//! of the other. What connects a line (the engine, the tun, the daemon's
//! state machine, the list parser) comes in its own crates under `crates/`.

/// Writes to the terminal like Go's `fmt.Fprint`: a write that fails is not
/// the command's failure.
macro_rules! say {
    ($out:expr, $($arg:tt)*) => {{
        let _ = write!($out, $($arg)*);
    }};
}

/// The same with a line break after it.
macro_rules! sayln {
    ($out:expr) => {{
        let _ = writeln!($out);
    }};
    ($out:expr, $($arg:tt)*) => {{
        let _ = writeln!($out, $($arg)*);
    }};
}

pub mod commands;
pub mod daemon;
pub mod engine;
pub mod ipc;
pub mod menu;
pub mod progress;
pub mod shell_files;
pub mod store;
pub mod terminal;
