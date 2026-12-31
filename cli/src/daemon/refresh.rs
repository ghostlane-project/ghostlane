//! A list fetched again: when the next fetch is due, what a fetch keeps of
//! the answer, and what a changed list does to the line that is up.

use super::links::{self, Entry, FetchError};
use super::state::{inline_body, is_near, millis_to_time, not_opened, scrub_string};
use super::{Daemon, Device, Phase};
use crate::store::{self, Cache, Headers};

const HOUR_MS: i64 = 3_600_000;
/// The first wait after a fetch that failed. It doubles with each further
/// failure, up to the list's own interval: a router that starts before its
/// network is soon asked again, and a dead host is not asked all day.
const RETRY_MS: i64 = 300_000;

/// When a list is to be asked next.
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct Due {
    pub(crate) at: i64,
    failures: u32,
}

/// What a host answered: the list, or none when it turned this device away.
type Answer = (Option<Vec<u8>>, Headers);

impl Daemon {
    /// A list is asked every `profile-update-interval` hours, one when the
    /// list says none.
    fn period_ms(&self, sub_url: &str) -> i64 {
        let hours = self
            .cfg
            .subscriptions
            .iter()
            .find(|sub| sub.url == sub_url)
            .map_or(1, |sub| sub.interval_hours);
        hours.max(1).saturating_mul(HOUR_MS)
    }

    /// Gives every list a time: its last fetch and its interval, or now for one
    /// never fetched. A cache is read once, for a list that has no time yet.
    pub(crate) fn plan_refreshes(&mut self) {
        if !self.run_active {
            return;
        }
        let subs = &self.cfg.subscriptions;
        self.due
            .retain(|url, _| subs.iter().any(|sub| &sub.url == url));
        let now = self.now_ms();
        let urls: Vec<String> = subs
            .iter()
            .filter(|sub| inline_body(&sub.url).is_none())
            .map(|sub| sub.url.clone())
            .collect();
        for url in urls {
            // a clock that was set back would leave a list waiting for years
            let latest = now.saturating_add(self.period_ms(&url));
            if let Some(due) = self.due.get_mut(&url) {
                due.at = due.at.min(latest);
                continue;
            }
            let at = match store::load_cache(&self.deps.state_dir, &url) {
                Ok(Some(cache)) => {
                    (cache.fetched_at.unix() * 1000).saturating_add(self.period_ms(&url))
                }
                _ => now,
            };
            self.due.insert(
                url,
                Due {
                    at: at.min(latest),
                    failures: 0,
                },
            );
        }
    }

    /// The next time a list is due. None while a line is being stopped: a
    /// refresh then would start what is being taken down. None while one is
    /// being connected either: the list would be asked beside the line, and the
    /// line would wait for the answer. Once a line has failed the list is asked
    /// before the next: it may hold the servers that work.
    pub(crate) fn next_refresh_at(&self) -> Option<i64> {
        if !self.run_active || self.stop_until.is_some() || self.is_connecting() {
            return None;
        }
        self.due.values().map(|due| due.at).min()
    }

    fn is_connecting(&self) -> bool {
        self.loop_
            .as_ref()
            .is_some_and(|connect| match connect.phase {
                Phase::Confirm => true,
                Phase::Resolve | Phase::TryNext => !connect.failed,
                Phase::Up | Phase::Backoff(_) => false,
            })
    }

    /// Fetches the one list that has waited longest past its time, if any: one
    /// a step, so that requests are answered between two slow hosts.
    pub(crate) fn refresh_due(&mut self) {
        let now = self.now_ms();
        if self.next_refresh_at().is_none_or(|at| at > now) {
            return;
        }
        let Some(url) = self
            .due
            .iter()
            .min_by_key(|(_, due)| due.at)
            .map(|(url, _)| url.clone())
        else {
            return;
        };
        let kept = |cache: &Cache| (cache.body.clone(), cache.headers.refusal.clone());
        let before = store::load_cache(&self.deps.state_dir, &url)
            .ok()
            .flatten()
            .map(|cache| kept(&cache));
        match self.fetch_into(&url) {
            Ok(cache) => self.after_refresh(before != Some(kept(&cache))),
            Err(err) => self.log(&format!("refresh {}: {err}", store::mask_url(&url))),
        }
    }

    /// Every list now, as `ghostlane refresh` asks.
    pub(crate) fn refresh_all(&mut self) {
        let mut longest = 0_i64;
        for sub in self.cfg.subscriptions.clone() {
            if inline_body(&sub.url).is_some() {
                continue;
            }
            longest = longest.max(self.deps.fetch_delay_ms);
            if let Err(err) = self.fetch_into(&sub.url) {
                self.log(&format!("refresh {}: {err}", store::mask_url(&sub.url)));
            }
        }
        // Four fetches of the same delay overlap: one wait, not four.
        if longest > 0 {
            (self.deps.advance)(longest);
        }
        self.after_refresh(true);
    }

    /// Fetches a list, keeps what came of it and says when to ask again.
    pub(crate) fn fetch_into(&mut self, sub_url: &str) -> Result<Cache, FetchError> {
        let result = self.fetch_and_keep(sub_url);
        self.plan_next(sub_url, result.is_ok());
        result
    }

    fn plan_next(&mut self, sub_url: &str, fetched: bool) {
        let period = self.period_ms(sub_url);
        let now = self.now_ms();
        let due = self.due.entry(sub_url.to_string()).or_default();
        let wait = if fetched {
            due.failures = 0;
            period
        } else {
            let wait = RETRY_MS << due.failures.min(16);
            due.failures = due.failures.saturating_add(1);
            wait.min(period)
        };
        due.at = now.saturating_add(wait);
    }

    fn fetch_and_keep(&mut self, sub_url: &str) -> Result<Cache, FetchError> {
        let old = store::load_cache(&self.deps.state_dir, sub_url)
            .ok()
            .flatten();
        let (body, mut headers) = match self.ask_either(sub_url) {
            Ok(answer) if self.would_empty(&answer, old.as_ref()) => {
                Err(FetchError::other("list: the answer holds no server"))
            }
            other => other,
        }
        .inspect_err(|err| {
            self.sub_err
                .insert(sub_url.to_string(), scrub_string(&err.to_string()));
        })?;
        self.sub_err.remove(sub_url);
        // What the seller's headers left before stays unless this answer says
        // the control again.
        let before = old.map(|cache| cache.headers.seller).unwrap_or_default();
        headers.seller = std::mem::take(&mut headers.seller).over(&before);
        let cache = Cache {
            body,
            headers: headers.clone(),
            fetched_at: millis_to_time(self.now_ms()),
        };
        if let Err(err) = store::save_cache(&self.deps.state_dir, sub_url, &cache) {
            return Err(FetchError::Other(err.to_string()));
        }
        for sub in &mut self.cfg.subscriptions {
            if sub.url == sub_url {
                sub.title = headers.title.clone();
                sub.interval_hours = headers.update_interval_hours;
            }
        }
        self.save_config();
        Ok(cache)
    }

    /// The list's own address, and its spare one when that one gives nothing.
    /// A refusal of this device is an answer: nothing else is asked.
    fn ask_either(&mut self, sub_url: &str) -> Result<Answer, FetchError> {
        let spare = self
            .cfg
            .subscriptions
            .iter()
            .find(|sub| sub.url == sub_url)
            .map(|sub| sub.fallback_url.clone())
            .unwrap_or_default();
        let device = self.device();
        let main = self.ask(sub_url, device.clone());
        if spare.is_empty() || main.as_ref().is_ok_and(|answer| self.says(answer)) {
            return main;
        }
        match self.ask(&spare, device) {
            Ok(answer) if self.says(&answer) => Ok(answer),
            _ => main,
        }
    }

    /// Whether an answer says anything of the list: servers, or a refusal.
    fn says(&self, (body, _): &Answer) -> bool {
        body.as_ref()
            .is_none_or(|body| links::names_a_server(body, self.decrypt()))
    }

    /// Whether keeping `answer` would take away the servers the list has: an
    /// error page or an empty body answered with a 200.
    fn would_empty(&self, answer: &Answer, old: Option<&Cache>) -> bool {
        !self.says(answer)
            && old
                .and_then(|cache| cache.body.as_ref())
                .is_some_and(|body| links::names_a_server(body, self.decrypt()))
    }

    /// Asks one address.
    fn ask(&mut self, url: &str, device: Device) -> Result<Answer, FetchError> {
        // While a line is up the list is asked through it, never beside it. One
        // on this machine or on the network around it the far end cannot reach,
        // and asking it leaves neither.
        let via = self.cur.as_ref().filter(|_| !is_near(url));
        let via = via.map(|live| super::Via {
            address: live.probe_addr.clone(),
            user: live.probe_user.clone(),
            pass: live.probe_pass.clone(),
        });
        match (self.deps.fetch)(url, device, via.as_ref()) {
            // A list asked for encrypted that does not open is not the list:
            // nothing of it is read or kept.
            Ok((body, _)) if not_opened(url, &body, self.decrypt()) => Err(FetchError::other(
                "list: it should come encrypted and does not open",
            )),
            Ok((body, headers)) => Ok((Some(body), headers)),
            Err(FetchError::Refused {
                kind,
                announce,
                headers,
            }) => {
                self.log(&format!(
                    "list {}: device refused: {}",
                    store::mask_url(url),
                    links::refusal_text(&kind, &announce)
                ));
                let mut headers = *headers;
                headers.refusal = kind;
                headers.announce = announce;
                Ok((None, headers))
            }
            Err(err) => Err(err),
        }
    }

    /// What a fetched list does to the connection. One that `changed` starts a
    /// selection that stands still, or that waits before it tries again, and is
    /// where the next line comes from. The line that is up is compared with the
    /// list each time, changed or not: it may have been connected from the list
    /// before this one. A line whose room or address is another one now is
    /// connected again.
    fn after_refresh(&mut self, changed: bool) {
        let Some(stored) = self.cfg.selection.clone() else {
            return;
        };
        if self.stop_until.is_some() {
            return;
        }
        let now = self.now_ms();
        let Some(connect) = self.loop_.as_mut() else {
            if changed {
                self.start_connect(stored);
            }
            return;
        };
        connect.renewed |= changed;
        if changed && matches!(connect.phase, Phase::Backoff(_)) {
            connect.phase = Phase::Resolve;
            self.next_at = Some(now);
            return;
        }
        let Some(live) = self.cur.as_ref() else {
            return;
        };
        let id = live.entry.id.clone();
        let used = connection_of(&live.entry);
        let all = match self.all_entries(&stored.subscription) {
            Ok(all) => all,
            Err(_) => return,
        };
        if let Some(found) = all.iter().find(|i| i.entry.id == id) {
            if connection_of(&found.entry) != used {
                self.log(&format!(
                    "{}: the line changed (room, key or server), reconnecting",
                    found.entry.label
                ));
                self.start_connect(stored);
            }
        } else {
            self.last_err =
                "the connected line is no longer in the list; still connected".to_string();
        }
    }
}

/// What a connection to the line is made of. Its name and the words under it
/// are not, nor is what only shapes the next connection: a seller who rewrites
/// those does not break this one.
fn connection_of(entry: &Entry) -> String {
    match &entry.olcrtc {
        Some(line) => [
            &line.provider,
            &line.transport,
            &line.room,
            &line.key,
            &line.server_key,
        ]
        .map(String::as_str)
        .join(" "),
        None => gl_links::share::connection_of(&entry.raw)
            .unwrap_or_else(|| entry.raw.split('#').next().unwrap_or("").to_string()),
    }
}
