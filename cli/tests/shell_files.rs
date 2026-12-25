//! The completions and the man page the packages install are the ones the
//! program's commands make (`ghostlane_cli::shell_files`), byte for byte.

use std::fs;
use std::path::Path;

use ghostlane_cli::shell_files::files;

/// With `GHOSTLANE_WRITE_SHELL_FILES` set the files are written instead
/// (`make shell-files`).
#[test]
fn the_packaged_shell_files_are_these() {
    let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("packaging/shell");
    let write = std::env::var_os("GHOSTLANE_WRITE_SHELL_FILES").is_some();
    if write {
        fs::create_dir_all(&dir).expect("the directory of the shell files");
    }
    for (name, text) in files() {
        let path = dir.join(name);
        if write {
            fs::write(&path, text).unwrap_or_else(|err| panic!("{}: {err}", path.display()));
            continue;
        }
        let kept = fs::read_to_string(&path).unwrap_or_default();
        assert!(
            kept == text,
            "{} is not what the commands make now: run make shell-files in cli/ and commit it",
            path.display()
        );
    }
}
