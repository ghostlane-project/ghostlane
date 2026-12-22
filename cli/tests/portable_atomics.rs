//! The router build is mipsel, which has no 64-bit atomics: `AtomicU64` and
//! `AtomicI64` do not exist in std there. Only a release builds for it, so
//! this reads the sources on every run instead: a file that takes one of them
//! from std takes it under `target_has_atomic = "64"`, as `daemon/clock.rs`
//! does, or takes a narrower one.

use std::fs;
use std::path::{Path, PathBuf};

const GATE: &str = "#[cfg(target_has_atomic = \"64\")]";

fn sources(dir: &Path, out: &mut Vec<PathBuf>) {
    for entry in fs::read_dir(dir).unwrap() {
        let path = entry.unwrap().path();
        if path.is_dir() {
            sources(&path, out);
        } else if path.extension().is_some_and(|e| e == "rs") {
            out.push(path);
        }
    }
}

/// The ungated `use` (or path) of a 64-bit atomic of std's, by its line.
fn ungated(text: &str) -> Vec<usize> {
    let mut found = Vec::new();
    let (mut statement, mut start, mut gated) = (String::new(), 0, false);
    for (n, line) in text.lines().enumerate() {
        let code = line.split("//").next().unwrap_or("").trim();
        if code.is_empty() {
            continue;
        }
        if statement.is_empty() {
            start = n + 1;
        }
        statement.push_str(code);
        if code.starts_with("#[") && code.ends_with(']') && statement == code {
            gated |= code == GATE;
            statement.clear();
            continue;
        }
        if !code.ends_with([';', '{', '}'])
            || (statement.starts_with("use ") && !code.ends_with(';'))
        {
            continue;
        }
        let wide = statement.contains("AtomicU64") || statement.contains("AtomicI64");
        if wide && statement.contains("sync::") && statement.contains("atomic") && !gated {
            found.push(start);
        }
        statement.clear();
        gated = false;
    }
    found
}

#[test]
fn the_reader_tells_a_gated_use_from_a_bare_one() {
    assert_eq!(
        ungated("use std::sync::atomic::{AtomicU64, Ordering};\n"),
        [1]
    );
    assert_eq!(
        ungated("use std::sync::{\n    atomic::{AtomicI64, Ordering},\n    Arc,\n};\n"),
        [1]
    );
    assert_eq!(
        ungated("let a = std::sync::atomic::AtomicU64::new(0);\n"),
        [1]
    );
    assert!(ungated(&format!("{GATE}\nuse std::sync::atomic::AtomicI64;\n")).is_empty());
    assert!(ungated("use std::sync::atomic::{AtomicUsize, Ordering};\n").is_empty());
    assert!(ungated("// use std::sync::atomic::AtomicU64;\n").is_empty());
}

#[test]
fn no_source_takes_a_64_bit_atomic_a_router_does_not_have() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR"));
    let mut files = Vec::new();
    sources(&root.join("src"), &mut files);
    for entry in fs::read_dir(root.join("crates")).unwrap() {
        let src = entry.unwrap().path().join("src");
        if src.is_dir() {
            sources(&src, &mut files);
        }
    }
    assert!(
        files.iter().any(|f| f.ends_with("daemon/clock.rs")),
        "the sources were not found"
    );
    let mut found = Vec::new();
    for file in files {
        for line in ungated(&fs::read_to_string(&file).unwrap()) {
            found.push(format!(
                "{}:{line}",
                file.strip_prefix(root).unwrap().display()
            ));
        }
    }
    assert!(
        found.is_empty(),
        "std's 64-bit atomics, which mipsel has not: {found:?}"
    );
}
