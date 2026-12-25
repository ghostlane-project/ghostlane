//! The menu: `ghostlane` alone on a terminal, and `ghostlane connect` without
//! a place. Numbered lines and ordinary line input, nothing that needs more
//! of a terminal: it works over a slow session, on a serial console and with
//! busybox. Every item asks the service what its command asks it.
//!
//! An empty line, or the end of the input, goes back one step and out of the
//! menu at its top. A link is a credential: the program never prints one back,
//! and where it asks for one it has the terminal not show it either. At the
//! other questions the terminal shows what is typed, a link pasted there too.

use std::path::Path;

use crate::commands::{line_name, no_answer, print_list, refusal, usage};
use crate::ipc::{self, EntryView, Request, Response, Status, SubscriptionView};
use crate::progress;
use crate::terminal::{plain, width, Shell, Tone, Unseen};

const ITEMS: &[&str] = &[
    "Connect",
    "Disconnect",
    "Add a list or a server (it asks for the link)",
    "Show the servers",
    "Refresh the lists",
    "Remove a list or a server",
    "Help",
];

/// The longest line a terminal hands over (MAX_CANON of Linux, without its
/// line break): what is pasted beyond it is lost without a word.
const LONGEST_LINE: usize = 4095;

/// A step that ends the program: its exit code.
type Leave = u8;

/// The menu, until it is left. Returns the exit code.
pub fn run(shell: &mut Shell<'_>, socket: &Path) -> u8 {
    match menu(shell, socket) {
        Ok(()) => 0,
        Err(code) => code,
    }
}

fn menu(shell: &mut Shell<'_>, socket: &Path) -> Result<(), Leave> {
    loop {
        let status = status(shell, socket)?;
        print_head(shell, &status);
        for (at, item) in ITEMS.iter().enumerate() {
            sayln!(shell.out, "  {}  {item}", at + 1);
        }
        sayln!(shell.out, "  0  Quit");
        let wrong = format!("Type a number from 0 to {}.", ITEMS.len());
        let choice = choose(shell, "Number (Enter to quit): ", &wrong, &|text| {
            if text.contains("://") {
                // a link pasted here is meant for "add"
                return Some(Choice::Link(text.to_string()));
            }
            match number(text) {
                Some(at) if at <= ITEMS.len() => Some(Choice::Item(at)),
                _ if text.eq_ignore_ascii_case("q") => Some(Choice::Item(0)),
                _ => None,
            }
        });
        sayln!(shell.out);
        match choice {
            None | Some(Choice::Item(0)) => return Ok(()),
            Some(Choice::Link(link)) => {
                add_link(shell, socket, link)?;
            }
            Some(Choice::Item(1)) => {
                let request = ask_for("connect");
                // the shell is needed next, to paste the proxy's lines into
                if place_and_connect(shell, socket, request)? == Some(0) {
                    return Ok(());
                }
            }
            Some(Choice::Item(2)) => tell(shell, socket, &ask_for("disconnect"))?,
            Some(Choice::Item(3)) => {
                add(shell, socket)?;
            }
            Some(Choice::Item(4)) => {
                if let Some(answer) = ask_service(shell, socket, &ask_for("list"))? {
                    print_list(shell, &answer.entries, &answer.message);
                }
                pause(shell);
            }
            Some(Choice::Item(5)) => {
                sayln!(shell.out, "Asking for the lists...");
                tell(shell, socket, &ask_for("refresh"))?;
            }
            Some(Choice::Item(6)) => remove(shell, socket, &status.subscriptions)?,
            Some(Choice::Item(_)) => {
                say!(shell.out, "{}", usage());
                pause(shell);
            }
        }
        sayln!(shell.out);
    }
}

enum Choice {
    Item(usize),
    Link(String),
}

/// `ghostlane connect` without a place: asks for what `request` leaves open.
/// Returns the exit code.
pub fn connect(shell: &mut Shell<'_>, socket: &Path, request: Request) -> u8 {
    match place_and_connect(shell, socket, request) {
        Ok(code) => code.unwrap_or(0),
        Err(code) => code,
    }
}

/// The place, the mode, and the connect with its progress: the exit code it
/// comes to, or none when a question was left.
fn place_and_connect(
    shell: &mut Shell<'_>,
    socket: &Path,
    mut request: Request,
) -> Result<Option<u8>, Leave> {
    let list = Request {
        subscription: request.subscription.clone(),
        ..ask_for("list")
    };
    let mut answer = match ask_service(shell, socket, &list)? {
        Some(answer) => answer,
        None => return Ok(Some(1)),
    };
    if answer.entries.is_empty() && answer.message.is_empty() {
        sayln!(shell.out, "There are no servers yet.");
        if !add(shell, socket)? {
            return Ok(None);
        }
        sayln!(shell.out);
        answer = match ask_service(shell, socket, &list)? {
            Some(answer) => answer,
            None => return Ok(Some(1)),
        };
    }
    let entries = answer.entries;
    if !entries.iter().any(usable) {
        // the notes and the daemon's words say why none can be used
        print_list(shell, &entries, &answer.message);
        if !entries.is_empty() {
            sayln!(shell.out, "None of them can be connected.");
        }
        return Ok(Some(1));
    }
    let Some(place) = pick_place(shell, &entries) else {
        return Ok(None);
    };
    request.selector = place;
    // a router has one answer, its proxy, and is not asked
    if request.mode.is_empty() && !shell.machine.router() {
        let root = status(shell, socket)?.runs_as_root;
        if !pick_mode(shell, &mut request, root) {
            return Ok(None);
        }
    }
    sayln!(shell.out);
    let Some(answer) = ask_service(shell, socket, &request)? else {
        return Ok(Some(1));
    };
    sayln!(shell.out, "{}", plain(&answer.message));
    Ok(Some(progress::follow(shell, socket)))
}

fn usable(entry: &EntryView) -> bool {
    entry.problem.is_empty()
}

/// A country by its number or its code, or one server: the selector.
fn pick_place(shell: &mut Shell<'_>, entries: &[EntryView]) -> Option<String> {
    let found: Vec<&EntryView> = entries.iter().filter(|entry| usable(entry)).collect();
    if let [only] = found.as_slice() {
        sayln!(shell.out, "The only server: {}", line_name(only));
        return Some(selector_of(only, entries));
    }
    let mut countries: Vec<(&str, usize)> = Vec::new();
    for entry in &found {
        if entry.country.is_empty() {
            continue;
        }
        match countries
            .iter_mut()
            .find(|(code, _)| *code == entry.country)
        {
            Some((_, count)) => *count += 1,
            None => countries.push((&entry.country, 1)),
        }
    }
    if countries.is_empty() {
        return pick_server(shell, entries);
    }
    let names: Vec<String> = countries
        .iter()
        .map(|(code, _)| match country_name(code) {
            Some(name) => format!("{name} ({code})"),
            None => (*code).to_string(),
        })
        .collect();
    let widest = names.iter().map(|name| width(name)).max().unwrap_or(0);
    sayln!(
        shell.out,
        "Where to? A country tries its servers one after another."
    );
    for (at, (name, (_, count))) in names.iter().zip(&countries).enumerate() {
        let servers = if *count == 1 { "server" } else { "servers" };
        sayln!(
            shell.out,
            "  {:>2}  {name}{}  {count} {servers}",
            at + 1,
            " ".repeat(widest - width(name))
        );
    }
    let last = countries.len() + 1;
    sayln!(shell.out, "  {last:>2}  One server from the list");
    let wrong = format!("Type a number from 1 to {last}.");
    let place = choose(shell, "Number (Enter to go back): ", &wrong, &|text| {
        if let Some((code, _)) = countries
            .iter()
            .find(|(code, _)| code.eq_ignore_ascii_case(text))
        {
            return Some(Some((*code).to_string()));
        }
        match number(text) {
            Some(at) if at == last => Some(None),
            Some(at) if at > 0 => countries.get(at - 1).map(|c| Some(c.0.to_string())),
            _ => None,
        }
    })?;
    match place {
        Some(country) => Some(country),
        None => {
            sayln!(shell.out);
            pick_server(shell, entries)
        }
    }
}

/// One server by the number it has in `ghostlane list`.
fn pick_server(shell: &mut Shell<'_>, entries: &[EntryView]) -> Option<String> {
    let found: Vec<EntryView> = entries.iter().filter(|e| usable(e)).cloned().collect();
    print_list(shell, &found, "");
    choose(
        shell,
        "Number of the server (Enter to go back): ",
        "Type one of the numbers in front of the servers.",
        &|text| {
            let at = i64::try_from(number(text)?).ok()?;
            let entry = found.iter().find(|entry| entry.index == at)?;
            Some(selector_of(entry, entries))
        },
    )
}

/// What `connect` is asked for one server: its name, which status then shows,
/// or its number where the name would mean something else.
fn selector_of(entry: &EntryView, entries: &[EntryView]) -> String {
    let name = &entry.label;
    let named = entries.iter().filter(|other| other.label == *name).count();
    if named == 1 && !name.is_empty() && name.trim() == name && name.parse::<usize>().is_err() {
        name.clone()
    } else {
        entry.index.to_string()
    }
}

/// How the tunnel is used, in plain words. False when the question was left.
/// `root`: the service runs as root, and the tunnel leaves out what root runs.
fn pick_mode(shell: &mut Shell<'_>, request: &mut Request, root: bool) -> bool {
    let (tun, kill_switch) = if root {
        (
            "The whole machine, except what root runs (the service runs as root here)",
            "The same, and only root's traffic outside the tunnel while it is down (kill switch)",
        )
    } else {
        (
            "The whole machine: everything goes through the tunnel, SSH keeps working",
            "The whole machine, and nothing outside the tunnel while it is down (kill switch)",
        )
    };
    sayln!(shell.out, "\nHow should it work?");
    sayln!(
        shell.out,
        "   1  A proxy on this machine: only the programs you point at it use the tunnel"
    );
    sayln!(shell.out, "   2  {tun}");
    sayln!(shell.out, "   3  {kill_switch}");
    let mode = choose(
        shell,
        "Number (Enter to go back): ",
        "Type a number from 1 to 3.",
        &|text| number(text).filter(|at| (1..=3).contains(at)),
    );
    let Some(mode) = mode else { return false };
    request.mode = if mode == 1 { "proxy" } else { "tun" }.to_string();
    request.kill_switch = mode == 3;
    true
}

/// Asks for a link until one is added; false when the question was left.
fn add(shell: &mut Shell<'_>, socket: &Path) -> Result<bool, Leave> {
    loop {
        let Some(link) = ask_link(shell) else {
            return Ok(false);
        };
        if add_link(shell, socket, link)? {
            return Ok(true);
        }
    }
}

/// Asks for a link, out of sight where the terminal can do that. None when the
/// question was left.
pub(crate) fn ask_link(shell: &mut Shell<'_>) -> Option<String> {
    let unseen = Unseen::start();
    let shown = if unseen.holds() {
        "; it is not shown here"
    } else {
        ""
    };
    ask(
        shell,
        &format!("Paste the link your provider gave you{shown} (Enter to go back): "),
    )
}

/// Whether a link that was typed is not whole; says so when it is not.
pub(crate) fn was_cut(shell: &mut Shell<'_>, link: &str) -> bool {
    let cut = link.len() >= LONGEST_LINE;
    if cut {
        sayln!(
            shell.out,
            "This link is longer than a terminal takes in one line ({LONGEST_LINE} characters), so it is\nnot whole. Save it to a file and add it from there:\n  {}ghostlane add - < link.txt",
            shell.machine.again()
        );
    }
    cut
}

fn add_link(shell: &mut Shell<'_>, socket: &Path, link: String) -> Result<bool, Leave> {
    if was_cut(shell, &link) {
        return Ok(false);
    }
    sayln!(shell.out, "Adding it...");
    let request = Request {
        source: link,
        ..ask_for("add")
    };
    match ask_service(shell, socket, &request)? {
        Some(answer) => {
            sayln!(shell.out, "{}", plain(&answer.message));
            Ok(true)
        }
        None => Ok(false),
    }
}

fn remove(shell: &mut Shell<'_>, socket: &Path, all: &[SubscriptionView]) -> Result<(), Leave> {
    if all.is_empty() {
        sayln!(
            shell.out,
            "Nothing is added, so there is nothing to remove."
        );
        return Ok(());
    }
    for (at, view) in all.iter().enumerate() {
        sayln!(shell.out, "  {:>2}  {}", at + 1, name_of(view));
    }
    let wrong = format!("Type a number from 1 to {}.", all.len());
    let picked = choose(shell, "Number (Enter to go back): ", &wrong, &|text| {
        number(text)
            .and_then(|at| at.checked_sub(1))
            .filter(|at| *at < all.len())
    });
    let Some(view) = picked.map(|at| &all[at]) else {
        return Ok(());
    };
    let (needle, taken) = needle_of(view, all);
    let others = if taken > 1 {
        format!(" {taken} have this name, and all of them go.")
    } else {
        String::new()
    };
    let question = format!(
        "Remove {}?{others} Type y to remove, Enter to keep: ",
        name_of(view)
    );
    let sure = ask(shell, &question)
        .is_some_and(|text| text.eq_ignore_ascii_case("y") || text.eq_ignore_ascii_case("yes"));
    if !sure {
        sayln!(shell.out, "Nothing is removed.");
        return Ok(());
    }
    let request = Request {
        subscription: needle,
        ..ask_for("remove")
    };
    tell(shell, socket, &request)
}

fn name_of(view: &SubscriptionView) -> String {
    if view.url == ipc::INLINE_VIEW || view.title.is_empty() {
        plain(&first_of(&view.title, &view.url))
    } else {
        format!("{}  {}", plain(&view.title), plain(&view.url))
    }
}

fn first_of(one: &str, other: &str) -> String {
    if one.is_empty() { other } else { one }.to_string()
}

/// The name `remove` is asked for one of them, and how many it takes: the
/// daemon goes by the title or by how an address begins, so two lists of one
/// provider may share either.
fn needle_of(view: &SubscriptionView, all: &[SubscriptionView]) -> (String, usize) {
    let takes = |needle: &str| {
        all.iter()
            .filter(|other| {
                other.title == needle
                    || (other.url != ipc::INLINE_VIEW && other.url.starts_with(needle))
            })
            .count()
    };
    [&view.title, &view.url]
        .into_iter()
        .filter(|name| !name.is_empty() && *name != ipc::INLINE_VIEW)
        .map(|name| (name.clone(), takes(name)))
        .min_by_key(|(_, count)| *count)
        .unwrap_or_default()
}

/// The state in a line or two.
fn print_head(shell: &mut Shell<'_>, status: &Status) {
    let line = status.line.as_ref().map(line_name).unwrap_or_default();
    let place = plain(&status.selector);
    let (tone, head, rest) = match status.state.as_str() {
        "up" => {
            let how = match &status.proxy {
                Some(proxy) => format!("proxy at {} (SOCKS5 and HTTP)", proxy.socks),
                None if status.runs_as_root => {
                    "the whole machine goes through it, except what root runs".to_string()
                }
                None => "the whole machine goes through it".to_string(),
            };
            (Tone::Good, "Connected", format!(": {line}\n{how}"))
        }
        "connecting" if line.is_empty() => (Tone::Wait, "Connecting", format!(" to {place}")),
        "connecting" => (
            Tone::Wait,
            "Connecting",
            format!(" to {place}, trying {line}"),
        ),
        "failed" => {
            let why = plain(&status.last_error);
            (Tone::Bad, "Not connected", format!(" to {place}: {why}"))
        }
        _ => {
            let added = match status.subscriptions.as_slice() {
                [] => "nothing is added yet, start with 3".to_string(),
                [one] => format!("added: {}", name_of(one)),
                many => format!("{} lists and servers are added", many.len()),
            };
            (Tone::Strong, "Not connected", format!("; {added}"))
        }
    };
    let head = shell.paint(tone, head);
    sayln!(shell.out, "{head}{rest}\n");
}

fn ask_for(verb: &str) -> Request {
    Request {
        verb: verb.to_string(),
        ..Request::default()
    }
}

/// Asks the service. A refusal is told here, so `None` needs no more words;
/// a service that does not answer ends the program.
fn ask_service(
    shell: &mut Shell<'_>,
    socket: &Path,
    request: &Request,
) -> Result<Option<Response>, Leave> {
    match progress::ask(shell, socket, request) {
        Ok(response) if response.ok => Ok(Some(response)),
        Ok(response) => {
            let why = refusal(shell, &response);
            sayln!(shell.out, "{why}");
            Ok(None)
        }
        Err(err) => Err(no_answer(shell, &err, socket, "", &[])),
    }
}

fn tell(shell: &mut Shell<'_>, socket: &Path, request: &Request) -> Result<(), Leave> {
    if let Some(answer) = ask_service(shell, socket, request)? {
        sayln!(shell.out, "{}", plain(&answer.message));
    }
    Ok(())
}

fn status(shell: &mut Shell<'_>, socket: &Path) -> Result<Status, Leave> {
    let answer = ask_service(shell, socket, &ask_for("status"))?;
    Ok(answer.and_then(|answer| answer.status).unwrap_or_default())
}

/// Gives a long text time to be read before the menu follows it.
fn pause(shell: &mut Shell<'_>) {
    let _ = ask(shell, "\nEnter shows the menu again: ");
}

/// Asks until the answer is one of the choices. None for an empty line.
fn choose<T>(
    shell: &mut Shell<'_>,
    question: &str,
    wrong: &str,
    read: &dyn Fn(&str) -> Option<T>,
) -> Option<T> {
    loop {
        let answer = ask(shell, question)?;
        if let Some(choice) = read(&answer) {
            return Some(choice);
        }
        sayln!(shell.out, "{wrong}");
    }
}

/// Asks one question and reads one line. None for an empty line and at the
/// end of the input.
fn ask(shell: &mut Shell<'_>, question: &str) -> Option<String> {
    say!(shell.out, "{question}");
    let _ = shell.out.flush();
    let mut line = Vec::new();
    let read = shell.input.read_until(b'\n', &mut line);
    if !line.ends_with(b"\n") {
        // Ctrl+D leaves the cursor behind the question
        sayln!(shell.out);
    }
    read.ok()?;
    let answer = unwrapped(&String::from_utf8_lossy(&line));
    (!answer.is_empty()).then_some(answer)
}

/// What was typed, without what a paste brings along: the marks some
/// terminals put around it, and the quotes the help writes around a link.
pub(crate) fn unwrapped(line: &str) -> String {
    let text = line.replace("\u{1b}[200~", "").replace("\u{1b}[201~", "");
    let mut text = text.trim();
    for quote in ['\'', '"'] {
        let inner = text.strip_prefix(quote).and_then(|t| t.strip_suffix(quote));
        text = inner.unwrap_or(text).trim();
    }
    text.to_string()
}

/// A number as it is typed off a numbered line: "2", "2." and "2)".
fn number(text: &str) -> Option<usize> {
    text.trim_end_matches(['.', ')']).parse().ok()
}

/// The countries by name: who picks one from a menu need not know its code.
/// One that is not here is shown by its code.
const COUNTRIES: &[(&str, &str)] = &[
    ("AE", "United Arab Emirates"),
    ("AL", "Albania"),
    ("AM", "Armenia"),
    ("AR", "Argentina"),
    ("AT", "Austria"),
    ("AU", "Australia"),
    ("AZ", "Azerbaijan"),
    ("BE", "Belgium"),
    ("BG", "Bulgaria"),
    ("BR", "Brazil"),
    ("BY", "Belarus"),
    ("CA", "Canada"),
    ("CH", "Switzerland"),
    ("CL", "Chile"),
    ("CN", "China"),
    ("CO", "Colombia"),
    ("CY", "Cyprus"),
    ("CZ", "Czechia"),
    ("DE", "Germany"),
    ("DK", "Denmark"),
    ("EE", "Estonia"),
    ("EG", "Egypt"),
    ("ES", "Spain"),
    ("FI", "Finland"),
    ("FR", "France"),
    ("GB", "United Kingdom"),
    ("GE", "Georgia"),
    ("GR", "Greece"),
    ("HK", "Hong Kong"),
    ("HR", "Croatia"),
    ("HU", "Hungary"),
    ("ID", "Indonesia"),
    ("IE", "Ireland"),
    ("IL", "Israel"),
    ("IN", "India"),
    ("IR", "Iran"),
    ("IS", "Iceland"),
    ("IT", "Italy"),
    ("JP", "Japan"),
    ("KG", "Kyrgyzstan"),
    ("KR", "South Korea"),
    ("KZ", "Kazakhstan"),
    ("LT", "Lithuania"),
    ("LU", "Luxembourg"),
    ("LV", "Latvia"),
    ("MD", "Moldova"),
    ("MX", "Mexico"),
    ("MY", "Malaysia"),
    ("NG", "Nigeria"),
    ("NL", "Netherlands"),
    ("NO", "Norway"),
    ("NZ", "New Zealand"),
    ("PH", "Philippines"),
    ("PL", "Poland"),
    ("PT", "Portugal"),
    ("RO", "Romania"),
    ("RS", "Serbia"),
    ("RU", "Russia"),
    ("SA", "Saudi Arabia"),
    ("SE", "Sweden"),
    ("SG", "Singapore"),
    ("SI", "Slovenia"),
    ("SK", "Slovakia"),
    ("TH", "Thailand"),
    ("TR", "Turkey"),
    ("TW", "Taiwan"),
    ("UA", "Ukraine"),
    ("US", "United States"),
    ("UZ", "Uzbekistan"),
    ("VN", "Vietnam"),
    ("ZA", "South Africa"),
];

fn country_name(code: &str) -> Option<&'static str> {
    let at = COUNTRIES
        .binary_search_by_key(&code, |(code, _)| code)
        .ok()?;
    Some(COUNTRIES[at].1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_countries_are_in_order() {
        assert!(COUNTRIES.windows(2).all(|pair| pair[0].0 < pair[1].0));
        assert_eq!(country_name("DE"), Some("Germany"));
        assert_eq!(country_name("ZA"), Some("South Africa"));
        assert_eq!(country_name("XX"), None);
    }

    #[test]
    fn a_paste_is_taken_without_its_wrapping() {
        let link = "https://sub.example/sub/a/b";
        for typed in [
            format!("{link}\n"),
            format!("  {link} \r\n"),
            format!("'{link}'\n"),
            format!("\"{link}\"\n"),
            format!("\u{1b}[200~{link}\u{1b}[201~\n"),
        ] {
            assert_eq!(unwrapped(&typed), link, "{typed:?}");
        }
        assert_eq!(unwrapped("\n"), "");
    }

    fn view(title: &str, url: &str) -> SubscriptionView {
        SubscriptionView {
            title: title.to_string(),
            url: url.to_string(),
            ..SubscriptionView::default()
        }
    }

    #[test]
    fn a_removal_names_one_where_it_can() {
        let all = [
            view("One", "https://a.example/\u{2026}"),
            view("Two", "https://b.example/\u{2026}"),
            view("Two", "https://c.example/\u{2026}"),
            view("Home", ipc::INLINE_VIEW),
            view("Same", ipc::INLINE_VIEW),
            view("Same", ipc::INLINE_VIEW),
        ];
        let name = |at: usize| needle_of(&all[at], &all);
        assert_eq!(name(0), ("One".to_string(), 1));
        assert_eq!(name(1), ("https://b.example/\u{2026}".to_string(), 1));
        assert_eq!(name(3), ("Home".to_string(), 1));
        assert_eq!(name(5), ("Same".to_string(), 2));
    }

    #[test]
    fn a_server_is_connected_by_its_name_or_else_by_its_number() {
        let entry = |index: i64, label: &str| EntryView {
            index,
            label: label.to_string(),
            ..EntryView::default()
        };
        let all = [
            entry(1, "one"),
            entry(2, "two"),
            entry(3, "two"),
            entry(4, "7"),
        ];
        let selectors: Vec<String> = all.iter().map(|e| selector_of(e, &all)).collect();
        assert_eq!(selectors, ["one", "2", "3", "4"]);
    }
}
