//! What the program gives the daemon: the real list fetch, the engine child
//! of the pin, the tun, the liveness probe, and the loop that serves the
//! control socket from the daemon's one thread.
//!
//! The state machine (`state.rs`) asks for three things and this file answers
//! them with the program's own parts:
//!
//! - a room (`start_engine`): `ghostlane-engine` with a room session, its
//!   SOCKS port behind a login of this start;
//! - the front (`start_front`): a core in a process of its own whose inbound
//!   is the probe's (and, in proxy mode, the proxy the person asked for), its
//!   way out the line itself (VLESS, over TCP or XHTTP, and Hysteria2) or the
//!   SOCKS port of the engine in front of it (a room); in tun mode it serves
//!   the tun (`gl_routes::tun`) itself, beside that inbound;
//! - the probe: one request through a SOCKS port.
//!
//! Proxy mode is the core's own inbound. No other program stands in front.

use std::net::{IpAddr, SocketAddr};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex, PoisonError};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use coreconfig::spec::{HttpDisguise, Hysteria2, Noise, PortHop, Relay, Vless};
use coreconfig::{
    build_plan, download_name, pin_download, pin_host, text::is_ip_literal, Amnezia, AnyTls,
    Keepalive, Masque, Own, Plan, RealityKeys, SocksLogin, Spec, Tls, Transport, Tuic, WireGuard,
};
use gl_links::NativeLine;
use gl_routes::tun::TUN_NAME;
use gocompat::time::Timestamp;
use serde_json::{json, Value};
use ureq::config::Config;
use ureq::unversioned::resolver::{DefaultResolver, ResolvedSocketAddrs, Resolver};
use ureq::unversioned::transport::{DefaultConnector, NextTimeout};
use ureq::ResponseExt as _;

use super::clock::Clock;
use super::links::{self, Device, FetchError};
use super::routes::{RulesRoutes, Tun};
use super::through;
use super::Via;
use super::{names, scrub, Daemon, Deps, Engine, Front, FrontParams, Glance, OlcrtcParams};
use crate::engine::{self as engine_child, Options};
use crate::ipc::{self, Request, Response, Status};
use crate::store::{Headers, UserInfo};

/// The tag of the proxy's own inbound beside the probe's (`in`).
const USER_TAG: &str = "in-user";

/// The most a list may be.
const MAX_BODY: usize = 4 << 20;

/// What a list host's sentence may be, in characters.
const ANNOUNCE_MAX: usize = 200;

type Log = Arc<dyn Fn(&str) + Send + Sync>;

/// What `run` is told.
#[derive(Clone)]
pub struct Settings {
    pub state_dir: PathBuf,
    pub probe_url: String,
    pub version: String,
}

/// The log: standard error, one line each, the secrets scrubbed.
pub fn stderr_log() -> Log {
    Arc::new(|line| eprintln!("{} {}", Timestamp::now().to_rfc3339(), scrub::scrub(line)))
}

// ---------------------------------------------------------------------------
// crypt1

/// The crypt1 decryptor of this build: none without the key it is built with.
pub fn decryptor() -> Option<super::Decrypt> {
    let master = option_env!("GHOSTLANE_CRYPT_KEY_V1").and_then(gl_links::parse_key)?;
    Some(Box::new(gl_links::crypt1_decryptor(master)))
}

// ---------------------------------------------------------------------------
// The lines, as a core is started from them

fn tcp_or_xhttp(line: gl_links::Transport) -> Transport {
    if line.kind == "xhttp" {
        Transport::Xhttp {
            path: line.path,
            host: line.host,
            mode: line.mode,
            extra: line.extra,
        }
    } else {
        Transport::Tcp
    }
}

fn non_empty(text: &str) -> Option<String> {
    (!text.is_empty()).then(|| text.to_string())
}

/// The line a link says, as the builder takes it.
pub fn spec_from_link(raw: &str) -> Result<Spec, String> {
    if raw.starts_with("vless://") {
        let line = gl_links::parse_vless(raw).map_err(|e| e.to_string())?;
        return Ok(Spec::Vless(Vless {
            uuid: line.uuid,
            host: line.host,
            port: line.port,
            sni: line.sni,
            public_key: line.public_key,
            short_id: line.short_id,
            fingerprint: line.fingerprint,
            flow: non_empty(&line.flow),
            transport: tcp_or_xhttp(line.transport),
            tag: line.label,
            plain: line.plain,
            insecure: line.insecure,
            alpn: line.alpn,
            encryption: non_empty(&line.encryption),
            disguise: line.disguise.map(|header| HttpDisguise {
                hosts: header.hosts,
                paths: header.paths,
            }),
            spider_x: line.spider_x,
            mldsa65_verify: line.mldsa65_verify,
            pin: line.pin,
            verify_name: line.verify_name,
            fragment: line.fragment,
        }));
    }
    if raw.starts_with("hysteria2://") || raw.starts_with("hy2://") {
        let line = gl_links::parse_hy2(raw).map_err(|e| e.to_string())?;
        return Ok(Spec::Hysteria2(Hysteria2 {
            password: line.password,
            host: line.host,
            port: line.port,
            sni: line.sni,
            obfs_password: non_empty(&line.obfs_password),
            insecure: line.insecure,
            tag: line.label,
            cert_pin_sha256: non_empty(&line.pin_sha256),
            gecko: line.gecko,
            hop: line.hop.map(|hop| PortHop {
                ports: hop.ports,
                interval: hop.interval,
            }),
            relay: line.relay.map(|relay| Relay {
                service: relay.service,
                room: relay.room,
                resolvers: Vec::new(),
            }),
            noise: line.noise.map(|noise| Noise {
                settings: noise.settings,
                before_salamander: noise.before_salamander,
            }),
            verify_name: line.verify_name,
        }));
    }
    match gl_links::parse_native(raw) {
        Some(line) => Ok(native_spec(line.map_err(|e| e.to_string())?)),
        None => Err("this line cannot be connected by this version".to_string()),
    }
}

/// A TUIC, AnyTLS, WireGuard or MASQUE line, as the builder takes it.
fn native_spec(line: NativeLine) -> Spec {
    let tls = |sni, insecure, fingerprint, alpn, pin, verify_name| Tls {
        sni,
        insecure,
        fingerprint,
        alpn,
        pin,
        verify_name,
    };
    match line {
        NativeLine::Tuic(line) => Spec::Tuic(Tuic {
            uuid: line.uuid,
            password: line.password,
            host: line.host,
            port: line.port.into(),
            tls: tls(
                line.sni,
                line.insecure,
                None,
                line.alpn,
                line.pin,
                line.verify_name,
            ),
            congestion: line.congestion,
            udp_relay_mode: line.udp_relay_mode,
            zero_rtt: line.zero_rtt,
            tag: line.label,
        }),
        NativeLine::AnyTls(line) => Spec::AnyTls(AnyTls {
            password: line.password,
            host: line.host,
            port: line.port.into(),
            tls: tls(
                line.sni,
                line.insecure,
                line.fingerprint,
                line.alpn,
                line.pin,
                None,
            ),
            reality: line.public_key.map(|public_key| RealityKeys {
                public_key,
                short_id: line.short_id,
                spider_x: line.spider_x,
                mldsa65_verify: line.mldsa65_verify,
            }),
            tag: line.label,
        }),
        NativeLine::WireGuard(line) => Spec::WireGuard(WireGuard {
            secret_key: line.private_key,
            host: line.host,
            port: line.port.into(),
            public_key: line.public_key,
            preshared_key: line.preshared_key,
            addresses: line.addresses,
            allowed_ips: line.allowed_ips,
            keepalive: line.keepalive.map(Keepalive::from),
            mtu: line.mtu,
            reserved: line
                .reserved
                .map(|bytes| bytes.into_iter().map(i32::from).collect()),
            dns: line.dns,
            amnezia: line.amnezia.map(|values| Amnezia {
                jc: values.jc,
                jmin: values.jmin,
                jmax: values.jmax,
                s1: values.s1,
                s2: values.s2,
                s3: values.s3,
                s4: values.s4,
                h1: values.h1,
                h2: values.h2,
                h3: values.h3,
                h4: values.h4,
                i1: values.i1,
                i2: values.i2,
                i3: values.i3,
                i4: values.i4,
                i5: values.i5,
                header_protection_key: values.header_protection_key,
                content_padding_addition: values.content_padding_addition,
                rekey_after_time: values.rekey_after_time,
                rekey_timeout: values.rekey_timeout,
                reject_after_time: values.reject_after_time,
                keepalive_timeout: values.keepalive_timeout,
                max_handshake_attempts: values.max_handshake_attempts,
                random_trailers: values.random_trailers,
                disable_cookies: values.disable_cookies,
            }),
            tag: line.label,
        }),
        NativeLine::Masque(line) => Spec::Masque(Masque {
            host: line.host,
            port: line.port.into(),
            tls: tls(line.sni, line.insecure, None, line.alpn, line.pin, None),
            path: line.path,
            authority: line.authority,
            user: line.user,
            password: line.password,
            headers: line.headers.into_iter().collect(),
            tag: line.label,
        }),
    }
}

/// A server named by a hostname is resolved here, on the network the machine
/// has, and written by its address: the core would resolve it through the
/// tunnel it is the other end of.
fn resolved(mut spec: Spec) -> Result<Spec, String> {
    if !is_ip_literal(spec.host()) {
        let address = names::address(spec.host()).ok_or("the server's name does not resolve")?;
        spec = pin_host(&spec, &address.to_string());
    }
    // So is the second server an XHTTP line may take its answers from.
    if let Some(name) = download_name(&spec) {
        let address = names::address(&name).ok_or(
            "the name of the line's second server, the one for downloads, does not resolve",
        )?;
        spec = pin_download(&spec, &address.to_string());
    }
    Ok(spec)
}

/// In a tunnel a relay's names are asked of the public resolvers: the engine's
/// uid is let past the tun, a system resolver's process is not.
fn in_mode(mut spec: Spec, mode: &str) -> Spec {
    if let Spec::Hysteria2(Hysteria2 {
        relay: Some(relay), ..
    }) = &mut spec
    {
        if mode == "tun" {
            relay.resolvers = names::PUBLIC_DNS.iter().map(ToString::to_string).collect();
        }
    }
    spec
}

/// What the proxy's own inbound is.
pub struct UserInbound {
    pub listen: String,
    pub port: u16,
    pub user: String,
    pub pass: String,
}

fn loopback(listen: &str) -> bool {
    listen
        .trim_matches(['[', ']'])
        .parse::<std::net::IpAddr>()
        .is_ok_and(|a| a.is_loopback())
}

/// The line `spec` gives, the probe's inbound (`in`, port and login), the
/// proxy's inbound beside it when there is one, and `through` for its way
/// out when the line is behind a SOCKS port instead of the spec's own.
pub fn core_config(
    spec: &Spec,
    probe_port: u16,
    probe_login: &SocksLogin,
    user: Option<&UserInbound>,
    through: Option<(&str, u16, &str, &str)>,
) -> Result<String, String> {
    let own = Own::Tunnel {
        port: i32::from(probe_port),
        login: probe_login.clone(),
    };
    config_of(spec, own, user, through)
}

/// [`core_config`] for tun mode: the core serves the system's tunnel itself,
/// beside the probe's inbound.
pub fn tunnel_config(
    spec: &Spec,
    probe_port: u16,
    probe_login: &SocksLogin,
    through: Option<(&str, u16, &str, &str)>,
) -> Result<String, String> {
    let own = Own::System {
        port: i32::from(probe_port),
        login: probe_login.clone(),
    };
    config_of(spec, own, None, through)
}

fn config_of(
    spec: &Spec,
    own: Own,
    user: Option<&UserInbound>,
    through: Option<(&str, u16, &str, &str)>,
) -> Result<String, String> {
    let plan = Plan { own, lan: None };
    let text = build_plan(spec, &plan, false).map_err(|e| e.to_string())?;
    if user.is_none() && through.is_none() {
        return Ok(text);
    }
    let mut doc: Value = serde_json::from_str(&text).map_err(|e| format!("core config: {e}"))?;
    if let Some(user) = user {
        if !loopback(&user.listen) && (user.user.is_empty() || user.pass.is_empty()) {
            return Err(format!(
                "a proxy on {} is reachable from the network and needs a login",
                user.listen
            ));
        }
        let mut inbound = doc["inbounds"][0].clone();
        inbound["tag"] = json!(USER_TAG);
        inbound["listen"] = json!(user.listen.trim_matches(['[', ']']));
        inbound["port"] = json!(user.port);
        let mut settings = json!({"udp": true});
        if user.user.is_empty() && user.pass.is_empty() {
            settings["auth"] = json!("noauth");
        } else {
            settings["auth"] = json!("password");
            settings["accounts"] = json!([{"user": user.user, "pass": user.pass}]);
        }
        if !loopback(&user.listen) {
            settings["allowUnauthenticatedLan"] = json!(true);
        }
        inbound["settings"] = settings;
        doc["inbounds"]
            .as_array_mut()
            .ok_or("core config: no inbounds")?
            .push(inbound);
        if let Some(rules) = doc["routing"]["rules"].as_array_mut() {
            for rule in rules {
                if let Some(tags) = rule.get_mut("inboundTag").and_then(Value::as_array_mut) {
                    tags.push(json!(USER_TAG));
                }
            }
        }
    }
    if let Some((host, port, name, pass)) = through {
        let mut server = json!({"address": host, "port": port});
        if !name.is_empty() {
            server["user"] = json!(name);
            server["pass"] = json!(pass);
        }
        doc["outbounds"][0] =
            json!({"tag": coreconfig::LINE, "protocol": "socks", "settings": server});
    }
    Ok(doc.to_string())
}

/// A line the front never dials: the spec the way out is swapped in for.
fn placeholder() -> Spec {
    Spec::Vless(Vless {
        uuid: "00000000-0000-4000-8000-000000000000".to_string(),
        host: "127.0.0.1".to_string(),
        port: 1,
        sni: String::new(),
        public_key: String::new(),
        short_id: String::new(),
        fingerprint: "chrome".to_string(),
        flow: None,
        transport: Transport::Tcp,
        tag: "front".to_string(),
        plain: true,
        insecure: false,
        alpn: Vec::new(),
        encryption: None,
        disguise: None,
        spider_x: None,
        mldsa65_verify: None,
        pin: None,
        verify_name: None,
        fragment: None,
    })
}

fn split_address(address: &str) -> Result<(String, u16), String> {
    let (host, port) = address
        .rsplit_once(':')
        .ok_or_else(|| format!("{address:?} is not host:port"))?;
    let port = port
        .parse::<u16>()
        .map_err(|_| format!("{address:?} has no port"))?;
    Ok((host.trim_matches(['[', ']']).to_string(), port))
}

// ---------------------------------------------------------------------------
// The engine, the front

fn options(state_dir: &Path, log: &Log) -> Result<Options, String> {
    let program = engine_child::locate_here()?;
    let mut options = Options::new(program, state_dir.join("sessions"));
    options.module = engine_child::locate_module_here();
    options.guest_store = Some(state_dir.join("room-guests.json"));
    options.ready_timeout = Duration::from_secs(60);
    options.log = Arc::clone(log);
    Ok(options)
}

/// A core in a process of its own; in tun mode it serves the tun.
struct CoreFront {
    core: engine_child::EngineChild,
}

impl Front for CoreFront {
    fn close(&self) -> Result<(), String> {
        // the tun is not the line's: it stays, and what goes into it goes
        // nowhere until another core takes it
        Engine::stop(&self.core)
    }
}

fn start_front(
    state_dir: &Path,
    log: &Log,
    manager: &Arc<gl_routes::Manager>,
    tun: &Tun,
    uid: u32,
    p: &FrontParams,
) -> Result<Box<dyn Front>, String> {
    let options = options(state_dir, log)?;
    let (_, probe_port) = split_address(&p.probe_listen)?;
    let login = SocksLogin::new(&p.probe_user, &p.probe_pass);
    let serves_tun = p.mode == "tun" && !p.preflight;
    let user = (!p.preflight && p.mode == "proxy").then(|| UserInbound {
        listen: p.proxy_listen.clone(),
        port: p.proxy_port,
        user: p.proxy_user.clone(),
        pass: p.proxy_pass.clone(),
    });
    let (spec, through) = if p.upstream == "socks" {
        let (host, port) = split_address(&p.upstream_addr)?;
        (placeholder(), Some((host, port)))
    } else {
        (in_mode(resolved(spec_from_link(&p.line)?)?, &p.mode), None)
    };
    let through = through.as_ref().map(|(host, port)| {
        (
            host.as_str(),
            *port,
            p.upstream_user.as_str(),
            p.upstream_pass.as_str(),
        )
    });
    let inbound = (p.probe_user.as_str(), p.probe_pass.as_str());
    let core = if serves_tun {
        let text = tunnel_config(&spec, probe_port, &login, through)?;
        tun.stand(manager, uid)?;
        let core = engine_child::start_tunnel(&options, &text, inbound, TUN_NAME)?;
        if let Some(note) = tun.route(Some(uid))? {
            log(note);
        }
        core
    } else {
        let text = core_config(&spec, probe_port, &login, user.as_ref(), through)?;
        engine_child::start_core(&options, &text, Some(inbound), None, None)?
    };
    Ok(Box::new(CoreFront { core }))
}

// ---------------------------------------------------------------------------
// The list fetch

fn one_line(text: &str) -> String {
    let mut out = String::new();
    let mut gap = false;
    for c in text.chars() {
        if matches!(c, '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}' | '\u{200e}' | '\u{200f}' | '\u{061c}' | '\u{feff}')
        {
            continue;
        }
        if c.is_whitespace() || c.is_control() {
            gap = !out.is_empty();
            continue;
        }
        if gap {
            out.push(' ');
            gap = false;
        }
        out.push(c);
        if out.chars().count() > ANNOUNCE_MAX {
            break;
        }
    }
    out.chars()
        .take(ANNOUNCE_MAX)
        .collect::<String>()
        .trim_end()
        .to_string()
}

/// The host's sentence as it may be shown: none for "0" and for one whose
/// base64 did not decode.
fn announce_text(text: &str) -> String {
    let text = text.trim();
    let encoded = text
        .get(..7)
        .is_some_and(|p| p.eq_ignore_ascii_case("base64:"));
    if text == "0" || encoded {
        String::new()
    } else {
        one_line(text)
    }
}

fn headers_of(parsed: gl_links::Headers) -> Headers {
    Headers {
        title: parsed.title,
        update_interval_hours: i64::from(parsed.update_interval_hours),
        user_info: parsed.user_info.map(|info| UserInfo {
            upload: info.upload,
            download: info.download,
            total: info.total,
            expire: info.expire,
        }),
        support_url: parsed.support_url,
        web_page_url: parsed.web_page_url,
        announce: parsed.announce,
        refusal: parsed.refusal,
        seller: gl_links::SellerControls::default(),
    }
}

/// Finds a list's host by a function of its name.
#[derive(Debug)]
struct ListHosts(fn(&str) -> Vec<IpAddr>);

impl Resolver for ListHosts {
    fn resolve(
        &self,
        uri: &ureq::http::Uri,
        _config: &Config,
        _timeout: NextTimeout,
    ) -> Result<ResolvedSocketAddrs, ureq::Error> {
        // Never named in the error: the URL is the credential.
        let port = uri
            .scheme()
            .zip(uri.authority())
            .and_then(|(scheme, authority)| DefaultResolver::host_and_port(scheme, authority))
            .and_then(|at| at.rsplit(':').next()?.parse().ok());
        let (Some(host), Some(port)) = (uri.host(), port) else {
            return Err(ureq::Error::HostNotFound);
        };
        let mut found = self.empty();
        for address in (self.0)(host) {
            if found.try_push(SocketAddr::new(address, port)).is_err() {
                break;
            }
        }
        if found.is_empty() {
            return Err(ureq::Error::HostNotFound);
        }
        Ok(found)
    }
}

/// The client lists are asked for with. Their hosts are asked, as a server's
/// name is, of the machine's resolver and, when that one does not know them or
/// keeps silent, of the public ones.
fn list_client() -> ureq::Agent {
    list_client_asking(names::addresses_of)
}

fn list_client_asking(hosts: fn(&str) -> Vec<IpAddr>) -> ureq::Agent {
    let config = ureq::Agent::config_builder()
        .http_status_as_error(false)
        .timeout_global(Some(Duration::from_secs(30)))
        .build();
    ureq::Agent::with_parts(config, DefaultConnector::default(), ListHosts(hosts))
}

/// The list asked through the line: see [`through`].
fn fetch_through(
    via: &Via,
    user_agent: &str,
    url: &str,
    device: &Device,
) -> Result<(Vec<u8>, Headers), FetchError> {
    let door = through::Door::open(via)
        .map_err(|e| FetchError::other(format!("list: through the line: {e}")))?;
    let proxy = ureq::Proxy::new(door.url())
        .map_err(|e| FetchError::other(format!("list: through the line: {e}")))?;
    let config = ureq::Agent::config_builder()
        .http_status_as_error(false)
        .timeout_global(Some(Duration::from_secs(30)))
        .proxy(Some(proxy))
        .build();
    // the door is on loopback: no name is asked for here
    fetch(
        &ureq::Agent::new_with_config(config),
        user_agent,
        url,
        device,
    )
}

/// Whether a name asked of this system goes into the tun: one nobody has
/// cached, asked of systemd-resolved, comes back with an address of the tun's
/// made-up range. With no systemd-resolved, programs ask their resolvers with
/// sockets the rules take, and there is nothing to ask.
fn names_go_inside(times: u32) -> bool {
    if resolvectl(&["status"]).is_none() {
        return true;
    }
    for attempt in 0..times {
        if attempt > 0 {
            std::thread::sleep(Duration::from_millis(500));
        }
        let mut random = [0u8; 8];
        let _ = std::fs::File::open("/dev/urandom")
            .and_then(|mut file| std::io::Read::read_exact(&mut file, &mut random));
        let name = format!("gl-{:x}.example.com", u64::from_ne_bytes(random));
        if resolvectl(&["query", &name])
            .is_some_and(|said| said.contains(" 198.18.") || said.contains(" 198.19."))
        {
            return true;
        }
    }
    false
}

/// What `resolvectl` said, when it ran and succeeded within 3 s.
fn resolvectl(args: &[&str]) -> Option<String> {
    let mut child = std::process::Command::new("resolvectl")
        .args(args)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::null())
        .spawn()
        .ok()?;
    let until = std::time::Instant::now() + Duration::from_secs(3);
    loop {
        match child.try_wait() {
            Ok(Some(status)) if status.success() => break,
            Ok(None) if std::time::Instant::now() < until => {
                std::thread::sleep(Duration::from_millis(20));
            }
            _ => {
                let _ = child.kill();
                let _ = child.wait();
                return None;
            }
        }
    }
    // short enough for the pipe's buffer: read after it ended
    let mut said = String::new();
    std::io::Read::read_to_string(&mut child.stdout.take()?, &mut said).ok()?;
    Some(said)
}

/// Asks a list host for its list, naming `device`.
pub fn fetch(
    agent: &ureq::Agent,
    user_agent: &str,
    url: &str,
    device: &Device,
) -> Result<(Vec<u8>, Headers), FetchError> {
    // A list asked over https is answered over https all the way: a redirect to
    // plain http is refused before anything is sent over it.
    let mut request = agent
        .get(url)
        .config()
        .https_only(scheme_is_https(url))
        .build()
        .header("User-Agent", user_agent)
        .header("Accept", "text/plain, */*");
    for (name, value) in
        gl_links::device_headers(&device.id, &device.os, &device.os_version, &device.model)
    {
        request = request.header(name, value);
    }
    // an error of the client never carries the URL: the URL is the credential
    let mut response = request
        .call()
        .map_err(|e| FetchError::other(format!("list: fetch: {e}")))?;
    let status = response.status().as_u16();
    let pairs: Vec<(String, String)> = response
        .headers()
        .iter()
        .filter_map(|(name, value)| {
            value
                .to_str()
                .ok()
                .map(|v| (name.as_str().to_string(), v.to_string()))
        })
        .collect();
    // A seller's controls are believed from an answer that came over https all
    // the way: the address asked and the one that answered, after any redirect.
    let secure = scheme_is_https(url) && scheme_is_https(&response.get_uri().to_string());
    answer_of(status, &pairs, secure, || {
        let body = response
            .body_mut()
            .with_config()
            .limit(MAX_BODY as u64 + 1)
            .read_to_vec()
            .map_err(|e| FetchError::other(format!("list: {e}")))?;
        if body.len() > MAX_BODY {
            return Err(FetchError::other(format!(
                "list: body over {MAX_BODY} bytes"
            )));
        }
        Ok(body)
    })
}

fn scheme_is_https(url: &str) -> bool {
    url.get(..8)
        .is_some_and(|p| p.eq_ignore_ascii_case("https://"))
}

/// What a host's answer comes to: its list, a refusal of this device, or a
/// failure. The flags of a refusal are read whatever the status (a panel writes
/// them on a 404), and then its body is never read; what a panel writes in place
/// of a list, or in words on a 403 (`gl_links::answer_refusal`), is read from
/// the body. A refusal is final: the caller asks nothing again.
fn answer_of(
    status: u16,
    pairs: &[(String, String)],
    secure: bool,
    read_body: impl FnOnce() -> Result<Vec<u8>, FetchError>,
) -> Result<(Vec<u8>, Headers), FetchError> {
    let refs: Vec<(&str, &str)> = pairs
        .iter()
        .map(|(n, v)| (n.as_str(), v.as_str()))
        .collect();
    let mut headers = answer_headers(&refs, secure);
    if !headers.refusal.is_empty() {
        headers.announce = announce_text(&headers.announce);
        return Err(FetchError::Refused {
            kind: headers.refusal.clone(),
            announce: headers.announce.clone(),
            headers: Box::new(headers),
        });
    }
    let failed = || Err(FetchError::other(format!("list: HTTP {status}")));
    if status != 200 && status != 403 {
        return failed();
    }
    let body = read_body()?;
    if let Some(refused) = gl_links::answer_refusal(status, &refs, &body) {
        headers.refusal = refused.kind.clone();
        headers.announce = refused.reason.clone();
        return Err(FetchError::Refused {
            kind: refused.kind,
            announce: refused.reason,
            headers: Box::new(headers),
        });
    }
    if status != 200 {
        return failed();
    }
    // a list may say in its own lines what its host's headers do not
    let decrypt = decryptor();
    let said = gl_links::said_with(&refs, &links::decoded_text(&body, decrypt.as_deref()));
    if said.len() > refs.len() {
        let said: Vec<(&str, &str)> = said.iter().map(|(n, v)| (n.as_str(), v.as_str())).collect();
        headers = answer_headers(&said, secure);
    }
    Ok((body, headers))
}

/// What an answer's headers say. A list that names no interval is asked every
/// hour.
fn answer_headers(refs: &[(&str, &str)], secure: bool) -> Headers {
    let mut headers = headers_of(gl_links::parse_headers(refs));
    headers.seller = gl_links::seller_controls(refs, secure);
    let said = refs.iter().any(|(name, value)| {
        name.eq_ignore_ascii_case("profile-update-interval")
            && value.trim().parse::<i32>().is_ok_and(|hours| hours > 0)
    });
    if !said {
        headers.update_interval_hours = 1;
    }
    headers
}

fn kernel_release() -> String {
    // SAFETY: uname writes into the zeroed struct it is given.
    let mut name: libc::utsname = unsafe { std::mem::zeroed() };
    if unsafe { libc::uname(&mut name) } != 0 {
        return String::new();
    }
    let bytes: Vec<u8> = name
        .release
        .iter()
        .take_while(|c| **c != 0)
        .map(|c| *c as u8)
        .collect();
    String::from_utf8_lossy(&bytes).into_owned()
}

// ---------------------------------------------------------------------------
// The daemon's deps

/// Puts the external module's probe in the slot when this build carries its
/// program (`ghostlane-ext` beside this program): a provider is the module's
/// when the program's `check-config` takes a room on it, asked once per name. A
/// build without the program leaves the slot empty, and a line of a provider
/// this program does not carry is refused as it always was.
fn install_module(state_dir: &Path) {
    let Some(program) = engine_child::locate_module_here() else {
        return;
    };
    let dir = state_dir.join("sessions");
    let answers: Mutex<std::collections::BTreeMap<String, bool>> = Mutex::default();
    links::install_module_probe(Some(Box::new(move |provider: &str| {
        let mut answers = answers.lock().unwrap_or_else(PoisonError::into_inner);
        *answers
            .entry(provider.to_string())
            .or_insert_with(|| engine_child::module_accepts(&program, &dir, provider))
    })));
}

/// Everything the daemon is given, with the program's own parts.
pub fn deps(settings: &Settings, log: Log) -> Deps {
    let state_dir = settings.state_dir.clone();
    install_module(&state_dir);
    let rules = RulesRoutes::new(Arc::clone(&log));
    let manager = rules.manager();
    let tun = rules.tun();
    // SAFETY: getuid cannot fail.
    let uid = unsafe { libc::getuid() };
    let agent = list_client();
    let user_agent = format!("Ghostlane-cli/{} (linux)", settings.version);
    let probe_url = settings.probe_url.clone();

    let start_engine = {
        let (state_dir, log) = (state_dir.clone(), Arc::clone(&log));
        Box::new(
            move |params: &OlcrtcParams| -> Result<Box<dyn Engine>, String> {
                let mut options = options(&state_dir, &log)?;
                if params.tun {
                    // before the tun is up: it changes what the machine says
                    options.dns = Some(names::engine_dns());
                }
                let login = engine_child::random_login()?;
                // a line of a provider this program does not carry is the external
                // module's: its program runs the same session
                let room = if links::is_carried(&params.line.provider) {
                    engine_child::start_room(&options, params, login, None)?
                } else {
                    let state = state_dir.join(engine_child::MODULE_STATE_DIR);
                    engine_child::start_external(&options, params, login, None, &state)?
                };
                Ok(Box::new(room) as Box<dyn Engine>)
            },
        )
    };
    let start_front_dep = {
        let (state_dir, log) = (state_dir.clone(), Arc::clone(&log));
        Box::new(move |params: &FrontParams| {
            start_front(&state_dir, &log, &manager, &tun, uid, params)
        })
    };
    let clock: Clock = Arc::new(Timestamp::now);
    let logf = Arc::clone(&log);
    Deps {
        config_path: state_dir.join("config.yaml"),
        state_dir: state_dir.clone(),
        socket_path: None,
        fetch: Box::new(move |url, device, via| match via {
            Some(via) => fetch_through(via, &user_agent, url, &device),
            None => fetch(&agent, &user_agent, url, &device),
        }),
        names_inside: Box::new(names_go_inside),
        device: Device {
            os: "Linux".to_string(),
            os_version: kernel_release(),
            model: "PC".to_string(),
            ..Device::default()
        },
        decrypt: decryptor(),
        start_engine,
        start_front: start_front_dep,
        routes: Box::new(rules),
        probe: Box::new(move |address, user, pass| {
            engine_child::socks_probe(address, user, pass, &probe_url)
        }),
        probe_inbound: Box::new(engine_child::probe_inbound),
        clock,
        advance: Box::new(|_| {}),
        logf: Box::new(move |line| logf(line)),
        uid: uid as i32,
        fetch_delay_ms: 0,
        stop_delay_ms: 0,
        confirm_timeout_ms: 45_000,
        probe_interval_ms: 30_000,
        probe_failures: 3,
        retry_min_ms: 10_000,
        retry_max_ms: 300_000,
        version: crate::commands::version_info(),
    }
}

// ---------------------------------------------------------------------------
// systemd

/// Tells systemd (Type=notify) the daemon serves; nothing elsewhere.
pub fn notify_ready() {
    use std::os::linux::net::SocketAddrExt as _;
    use std::os::unix::ffi::OsStrExt as _;
    use std::os::unix::net::{SocketAddr, UnixDatagram};

    let Some(path) = std::env::var_os("NOTIFY_SOCKET").filter(|p| !p.is_empty()) else {
        return;
    };
    let Ok(socket) = UnixDatagram::unbound() else {
        return;
    };
    let bytes = path.as_bytes();
    if let Some(name) = bytes.strip_prefix(b"@") {
        // an abstract socket
        if let Ok(address) = SocketAddr::from_abstract_name(name) {
            let _ = socket.send_to_addr(b"READY=1", &address);
        }
    } else {
        let _ = socket.send_to(b"READY=1", Path::new(&path));
    }
}

// ---------------------------------------------------------------------------
// The loop

enum Message {
    Call(Request, Sender<Response>),
    Stop,
}

/// The longest the loop waits before it reads the clock again. The
/// deadlines the daemon sets (the probe interval, 30 s, and the retry delays,
/// 10 s to 300 s) are wall-clock times, and the thread's timed wait counts on
/// the monotonic clock, which stands still while the machine is suspended.
/// A laptop that slept through a deadline would otherwise wake and sit out
/// the rest of the wait before it probes a line that the sleep has most
/// likely ended; with this cap it looks within 10 s, a third of the probe
/// interval, for six wakes a minute while a deadline is pending. The same
/// cap bounds how long a wall clock that was set back can park the loop. A
/// state with no deadline is not woken at all.
const LONGEST_WAIT: Duration = Duration::from_secs(10);

/// What `status` is answered with while the daemon's thread is inside a step or
/// another request. Bringing a room up holds that thread for up to a minute, a
/// list that does not answer for half of one, and whoever asks in that time
/// asks because it takes long. Empty while the thread can answer itself.
#[derive(Default)]
struct Board(Mutex<Option<Glance>>);

impl Board {
    fn put(&self, glance: Option<Glance>) {
        *self.0.lock().unwrap_or_else(PoisonError::into_inner) = glance;
    }

    /// The daemon as it was when its thread went to work.
    fn status(&self) -> Option<Status> {
        let glance = self
            .0
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .clone();
        glance.map(Glance::status)
    }

    /// Does what may hold the thread, with the daemon as it is now on the
    /// board. The board is empty again before this returns, so that whoever
    /// gets a request's answer next reads a status that has it in it.
    fn during<T>(&self, daemon: &mut Daemon, work: impl FnOnce(&mut Daemon) -> T) -> T {
        /// Also on the way out of a panic: a dead thread leaves no status.
        struct Wiped<'a>(&'a Board);
        impl Drop for Wiped<'_> {
            fn drop(&mut self) {
                self.0.put(None);
            }
        }
        self.put(Some(daemon.glance()));
        let _wiped = Wiped(self);
        work(daemon)
    }
}

/// What the loop does before its next pass.
#[derive(Debug, PartialEq, Eq)]
enum Wait {
    /// A step is due now: take only a message that is already queued.
    Poll,
    /// Nothing is due: sleep until a message comes.
    Block,
    /// Sleep until a message comes or the next deadline.
    Until(Duration),
}

fn wait_for(next: Option<i64>, now: i64) -> Wait {
    match next {
        None => Wait::Block,
        Some(at) if at <= now => Wait::Poll,
        Some(at) => Wait::Until(Duration::from_millis((at - now) as u64).min(LONGEST_WAIT)),
    }
}

/// The daemon's loop: a request is answered before the next step; a step is
/// taken when its deadline has come, at once when it is already due, and the
/// thread sleeps until the next message or deadline otherwise. A state with
/// no deadline (nothing added, or only lines given by hand with nothing to
/// connect) has nothing to poll, so the thread blocks until a request comes.
/// A list has the time it is next to be fetched, and a running line the
/// probe interval. `passes` counts the loop's
/// turns, for the tests; `board` holds the status while a step runs.
fn serve(daemon: &mut Daemon, rx: &Receiver<Message>, board: &Board, passes: &AtomicUsize) {
    loop {
        passes.fetch_add(1, Ordering::Relaxed);
        let gone = |_: mpsc::RecvError| mpsc::RecvTimeoutError::Disconnected;
        let got = match wait_for(daemon.next_deadline(), daemon.now_ms()) {
            Wait::Poll => rx.try_recv().map_err(|e| match e {
                mpsc::TryRecvError::Empty => mpsc::RecvTimeoutError::Timeout,
                mpsc::TryRecvError::Disconnected => mpsc::RecvTimeoutError::Disconnected,
            }),
            Wait::Block => rx.recv().map_err(gone),
            Wait::Until(wait) => rx.recv_timeout(wait),
        };
        match got {
            Ok(Message::Call(request, reply)) => {
                let answer = board.during(daemon, |daemon| daemon.handle(request));
                let _ = reply.send(answer);
            }
            Ok(Message::Stop) | Err(mpsc::RecvTimeoutError::Disconnected) => {
                daemon.stop();
                return;
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {}
        }
        if daemon
            .next_deadline()
            .is_some_and(|at| at <= daemon.now_ms())
        {
            board.during(daemon, Daemon::tick);
        }
    }
}

/// The longest a request waits for its answer.
const CALL_LIMIT: Duration = Duration::from_secs(120);

/// How often a `status` that waits for the daemon's thread looks whether the
/// thread went into a step first.
const LOOK_AGAIN: Duration = Duration::from_millis(50);

/// The daemon's thread and the way to ask it.
pub struct Running {
    tx: Sender<Message>,
    thread: Mutex<Option<JoinHandle<()>>>,
    board: Arc<Board>,
}

impl Running {
    /// Starts the daemon: its deps are made on its own thread, which holds
    /// the state and the clock until `stop`.
    pub fn start(make: impl FnOnce() -> Deps + Send + 'static) -> Running {
        let (tx, rx): (Sender<Message>, Receiver<Message>) = mpsc::channel();
        let board = Arc::new(Board::default());
        let shown = Arc::clone(&board);
        let thread = thread::spawn(move || {
            let mut daemon = Daemon::new(make());
            daemon.run();
            serve(&mut daemon, &rx, &shown, &AtomicUsize::new(0));
        });
        Running {
            tx,
            thread: Mutex::new(Some(thread)),
            board,
        }
    }

    /// One request, answered by the daemon's thread; a `status` by the board
    /// while that thread is at work.
    pub fn call(&self, request: Request) -> Response {
        let on_board = |asks: bool| {
            let status = asks.then(|| self.board.status()).flatten()?;
            Some(Response {
                ok: true,
                status: Some(status),
                ..Response::default()
            })
        };
        let asks_status = request.verb == "status";
        if let Some(answer) = on_board(asks_status) {
            return answer;
        }
        let (reply, answer) = mpsc::channel();
        if self.tx.send(Message::Call(request, reply)).is_err() {
            return ipc::fail("stopping", "the daemon is stopping");
        }
        let until = Instant::now() + CALL_LIMIT;
        loop {
            let left = until.saturating_duration_since(Instant::now());
            let wait = if asks_status {
                left.min(LOOK_AGAIN)
            } else {
                left
            };
            match answer.recv_timeout(wait) {
                Ok(answer) => return answer,
                Err(mpsc::RecvTimeoutError::Timeout) if !left.is_zero() => {}
                Err(_) => return ipc::fail("timeout", "the daemon did not answer in time"),
            }
            if let Some(answer) = on_board(asks_status) {
                return answer;
            }
        }
    }

    /// A clean stop: the line is closed, the rules are taken out.
    pub fn stop(&self) {
        let _ = self.tx.send(Message::Stop);
        let thread = self
            .thread
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .take();
        if let Some(thread) = thread {
            let _ = thread.join();
        }
    }
}

#[cfg(test)]
mod answer_tests {
    use super::*;
    use std::io::{Read as _, Write as _};
    use std::net::TcpListener;

    #[test]
    fn a_list_through_the_line_leaves_its_name_to_the_line() {
        // a SOCKS5 server that keeps the name it was asked and answers a list
        let line = TcpListener::bind("127.0.0.1:0").expect("listen");
        let address = line.local_addr().expect("address").to_string();
        let server = std::thread::spawn(move || {
            let (mut conn, _) = line.accept().expect("accept");
            let mut head = [0u8; 2];
            conn.read_exact(&mut head).expect("hello");
            let mut methods = vec![0u8; usize::from(head[1])];
            conn.read_exact(&mut methods).expect("methods");
            conn.write_all(&[5, 0]).expect("no login");
            let mut request = [0u8; 5];
            conn.read_exact(&mut request).expect("connect");
            assert_eq!(request[3], 3, "a name, not an address");
            let mut name = vec![0u8; usize::from(request[4]) + 2];
            conn.read_exact(&mut name).expect("name");
            name.truncate(name.len() - 2);
            conn.write_all(&[5, 0, 0, 1, 0, 0, 0, 0, 0, 0]).expect("ok");
            let mut got = Vec::new();
            let mut byte = [0u8; 1];
            while !got.ends_with(b"\r\n\r\n") {
                conn.read_exact(&mut byte).expect("request");
                got.push(byte[0]);
            }
            conn.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
                .expect("answer");
            String::from_utf8(name).expect("name")
        });
        let via = Via {
            address,
            user: String::new(),
            pass: String::new(),
        };
        let (body, _) = fetch_through(&via, "test", "http://list.invalid/sub", &Device::default())
            .expect("through the line");
        assert_eq!(body, b"ok");
        assert_eq!(server.join().expect("server"), "list.invalid");
    }

    const PANELS: &str = "../sharedUI/src/commonTest/resources/vectors/panel-answers.json";

    /// A list's host is found by its address and by its name: one that only
    /// others than the machine's resolver know, and one that is this machine's
    /// own. A host nobody can be asked for is said without the URL, which is
    /// the credential.
    #[test]
    fn a_list_is_downloaded_from_a_host_named_either_way() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        thread::spawn(move || {
            for stream in listener.incoming() {
                let mut stream = stream.unwrap();
                let _ = stream.read(&mut [0_u8; 4096]);
                let _ = stream.write_all(
                    b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nlist",
                );
            }
        });
        let agent = list_client();
        let others_know = list_client_asking(|host| {
            assert_eq!(host, "list.example");
            vec![std::net::Ipv4Addr::LOCALHOST.into()]
        });
        for (agent, host) in [
            (&agent, "127.0.0.1"),
            (&agent, "localhost"),
            (&others_know, "list.example"),
        ] {
            let url = format!("http://{host}:{port}/secret");
            let (body, _) = fetch(agent, "test", &url, &Device::default())
                .unwrap_or_else(|_| panic!("no list from {host}"));
            assert_eq!(body, b"list", "{host}");
        }
        let unknown = format!("http://nobody.localhost.{}:{port}/secret", "a".repeat(64));
        match fetch(&agent, "test", &unknown, &Device::default()) {
            Err(FetchError::Other(why)) => assert!(!why.contains("secret"), "{why}"),
            _ => panic!("a host nobody can be asked for answered"),
        }
    }

    const XHTTP_LINK: &str = "vless://00000000-0000-4000-8000-000000000000@203.0.113.9:8444?type=xhttp&security=reality&encryption=none&pbk=AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA&sid=ab12&fp=chrome&sni=yandex.ru&path=/pk&host=yandex.ru&mode=packet-up#DE";

    /// A line `list` takes is one `connect` can start: the slash before the
    /// query and a Hysteria 2 link with no port are read here too.
    #[test]
    fn a_spec_is_made_of_a_link_with_a_slash_or_without_a_port() {
        let spec = spec_from_link("vless://u@192.0.2.1:8443/?security=none").expect("a spec");
        assert!(
            matches!(&spec, Spec::Vless(line) if line.host == "192.0.2.1" && line.port == 8443),
            "{spec:?}"
        );
        let spec = spec_from_link("hysteria2://pw@192.0.2.1/?sni=s.example").expect("a spec");
        assert!(
            matches!(&spec, Spec::Hysteria2(line) if line.host == "192.0.2.1" && line.port == 443),
            "{spec:?}"
        );
    }

    #[test]
    fn a_relay_line_in_a_tunnel_names_who_is_asked_for_its_names() {
        let link = "hysteria2://pw@203.0.113.9:443?sni=s.example&relay=dion:room-abc#DE";
        let login = SocksLogin::new("u", "p");
        let written = |mode: &str| {
            let spec = in_mode(spec_from_link(link).expect("a line"), mode);
            core_config(&spec, 31_000, &login, None, None).expect("a config")
        };
        assert!(!written("proxy").contains("resolvers"));
        assert!(written("tun").contains(r#""resolvers":["77.88.8.8","9.9.9.9","1.1.1.1","#));
    }

    /// In tun mode the core serves the tunnel beside the probe's inbound, a
    /// room's included; the other modes have no tunnel inbound.
    #[test]
    fn a_tunnel_config_has_the_systems_inbound_beside_the_probes() {
        let spec = spec_from_link(XHTTP_LINK).expect("a spec");
        let login = SocksLogin::new("u", "p");
        let protocols = |text: &str| -> Vec<String> {
            let doc: Value = serde_json::from_str(text).expect("json");
            doc["inbounds"]
                .as_array()
                .expect("inbounds")
                .iter()
                .map(|inbound| inbound["protocol"].as_str().expect("protocol").to_owned())
                .collect()
        };
        for through in [None, Some(("127.0.0.1", 31_001, "a", "b"))] {
            let text = tunnel_config(&spec, 31_000, &login, through).expect("a config");
            assert_eq!(protocols(&text), ["socks", "tun"]);
        }
        let text = core_config(&spec, 31_000, &login, None, None).expect("a config");
        assert_eq!(protocols(&text), ["socks"]);
    }

    /// An encrypted line reaches the core as the link says it: the value,
    /// and Vision on XHTTP; with no TLS it may go to a public address.
    #[test]
    fn an_encrypted_link_is_written_with_its_encryption() {
        const ENCRYPTION: &str =
            "mlkem768x25519plus.native.0rtt.QJSw0V3u70mgqRGsIpGLfre2psc4D7dLYtWY94D3SVI";
        let spec = spec_from_link(&format!(
            "vless://u@192.0.2.1:443?security=none&encryption={ENCRYPTION}&flow=xtls-rprx-vision&type=xhttp"
        ))
        .expect("a spec");
        let login = SocksLogin::new("u", "p");
        let text = core_config(&spec, 31_000, &login, None, None).expect("a config");
        let doc: Value = serde_json::from_str(&text).expect("json");
        let user = &doc["outbounds"][0]["settings"]["vnext"][0]["users"][0];
        assert_eq!(user["encryption"], json!(ENCRYPTION));
        assert_eq!(user["flow"], json!("xtls-rprx-vision-udp443"));
    }

    /// The front's own core carries an XHTTP line: the line's stream settings
    /// are on its way out, and the probe's and the user's inbounds are on its
    /// way in, with no SOCKS outbound standing in for the line.
    #[test]
    fn the_front_core_config_of_an_xhttp_link_has_its_stream_and_the_users_inbound() {
        let spec = spec_from_link(XHTTP_LINK).expect("a spec");
        let user = UserInbound {
            listen: "127.0.0.1".to_string(),
            port: 31_080,
            user: String::new(),
            pass: String::new(),
        };
        let login = SocksLogin::new("u", "p");
        let text = core_config(&spec, 31_000, &login, Some(&user), None).expect("a config");
        let doc: Value = serde_json::from_str(&text).expect("json");
        let line = &doc["outbounds"][0];
        assert_eq!(line["tag"], json!(coreconfig::LINE));
        assert_eq!(line["protocol"], json!("vless"));
        let stream = &line["streamSettings"];
        assert_eq!(stream["network"], json!("xhttp"));
        assert_eq!(stream["security"], json!("reality"));
        assert_eq!(stream["xhttpSettings"]["path"], json!("/pk"));
        assert_eq!(stream["xhttpSettings"]["host"], json!("yandex.ru"));
        assert_eq!(stream["xhttpSettings"]["mode"], json!("packet-up"));
        let ports: Vec<u64> = doc["inbounds"]
            .as_array()
            .expect("inbounds")
            .iter()
            .filter_map(|inbound| inbound["port"].as_u64())
            .collect();
        assert_eq!(ports, vec![31_000, 31_080]);
    }

    /// What the program makes of every panel answer the vectors hold: one
    /// decision per answer, a refusal final and its body never offered as a list.
    #[test]
    fn every_panel_answer_is_judged_as_the_vectors_say() {
        let path = Path::new(env!("CARGO_MANIFEST_DIR")).join(PANELS);
        let text =
            std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
        let v: Value = serde_json::from_str(&text).expect("panel-answers.json");
        let mut failures = Vec::new();
        for case in v["cases"].as_array().expect("cases") {
            let name = case["name"].as_str().unwrap_or("?");
            let status = case["status"].as_u64().expect("status") as u16;
            let pairs: Vec<(String, String)> = case["headers"]
                .as_object()
                .expect("headers")
                .iter()
                .map(|(k, v)| (k.clone(), v.as_str().unwrap_or("").to_string()))
                .collect();
            let body = case["body"].as_str().unwrap_or("").as_bytes().to_vec();
            let expect = &case["expect"];
            let got = answer_of(status, &pairs, true, || Ok(body.clone()));
            if let Some(want) = expect["refusal"].as_object() {
                let kind = want["kind"].as_str().unwrap_or("");
                let reason = want["reason"].as_str().unwrap_or("");
                match got {
                    Err(FetchError::Refused {
                        kind: k,
                        announce,
                        headers,
                    }) => {
                        if k != kind || announce != reason || headers.refusal != kind {
                            failures.push(format!(
                                "{name}: refused {k:?} {announce:?}, want {kind} {reason:?}"
                            ));
                        }
                    }
                    other => failures.push(format!("{name}: {other:?}, want a refusal")),
                }
            } else if let Some(code) = expect["rejected"].as_u64() {
                match got {
                    Err(FetchError::Other(why)) if why == format!("list: HTTP {code}") => {}
                    other => failures.push(format!("{name}: {other:?}, want HTTP {code}")),
                }
            } else {
                match got {
                    Ok((served, _)) if served == body => {}
                    other => failures.push(format!("{name}: {other:?}, want the list")),
                }
            }
        }
        assert!(failures.is_empty(), "{}", failures.join("\n"));
    }

    /// The seller's headers are the list's only over https, and the answer that
    /// carries them hands them on with the list.
    #[test]
    fn a_sellers_headers_ride_with_the_list_only_from_an_https_answer() {
        let pairs = vec![
            ("sub-info-text".to_string(), "Renew by 1 Dec".to_string()),
            ("hide-settings".to_string(), "true".to_string()),
        ];
        let (_, headers) = answer_of(200, &pairs, true, || Ok(b"x".to_vec())).expect("a list");
        assert_eq!(headers.seller.hide_settings, Some(true));
        assert_eq!(headers.seller.info.expect("a block").text, "Renew by 1 Dec");
        let (_, headers) = answer_of(200, &pairs, false, || Ok(b"x".to_vec())).expect("a list");
        assert!(headers.seller.is_empty(), "{:?}", headers.seller);
    }

    /// A refusal on a status that is no 2xx never reads the body.
    #[test]
    fn a_refusal_on_a_404_reads_no_body() {
        let pairs = vec![
            ("X-Hwid-Active".to_string(), "true".to_string()),
            ("X-Hwid-Blocked".to_string(), "true".to_string()),
        ];
        let got = answer_of(404, &pairs, true, || panic!("the body was read"));
        assert!(
            matches!(&got, Err(FetchError::Refused { kind, .. }) if kind == "blocked"),
            "{got:?}"
        );
    }

    fn answered(pairs: &[(&str, &str)], secure: bool, body: &str) -> Headers {
        let pairs: Vec<(String, String)> = pairs
            .iter()
            .map(|(n, v)| (n.to_string(), v.to_string()))
            .collect();
        answer_of(200, &pairs, secure, || Ok(body.as_bytes().to_vec()))
            .expect("a list")
            .1
    }

    #[test]
    fn a_list_says_of_itself_what_its_headers_do_not() {
        let body = "#profile-title: Acme\n#profile-update-interval: 6\n\
                    #subscription-userinfo: upload=1; download=2; total=3\n\
                    #sub-info-text: Renew\nvless://a@203.0.113.9:443#DE\n";
        let said = answered(&[], true, body);
        assert_eq!(
            (said.title.as_str(), said.update_interval_hours),
            ("Acme", 6)
        );
        assert_eq!(said.user_info.expect("traffic").total, 3);
        assert_eq!(said.seller.info.expect("a block").text, "Renew");

        // a header of the same name wins, and the body may be base64
        use base64::Engine as _;
        let encoded = base64::engine::general_purpose::STANDARD.encode(body);
        let said = answered(&[("Profile-Title", "Header")], true, &encoded);
        assert_eq!(
            (said.title.as_str(), said.update_interval_hours),
            ("Header", 6)
        );

        // the https rule is the header's own
        let said = answered(&[], false, body);
        assert_eq!(said.title, "Acme");
        assert!(said.seller.is_empty(), "{:?}", said.seller);
    }

    #[test]
    fn a_list_that_says_no_interval_is_asked_every_hour() {
        let line = "vless://a@203.0.113.9:443#DE\n";
        for said in ["", "0", "soon"] {
            let headers = answered(&[("profile-update-interval", said)], true, line);
            assert_eq!(headers.update_interval_hours, 1, "{said:?}");
        }
        let headers = answered(&[("profile-update-interval", "24")], true, line);
        assert_eq!(headers.update_interval_hours, 24);
    }
}

#[cfg(test)]
mod loop_tests {
    use super::*;
    use crate::daemon::cases::LIST_URL;
    use crate::daemon::clock::FakeClock;
    use crate::daemon::engine;
    use crate::progress::{follow_at, Pace};
    use crate::terminal::{Machine, Shell};
    use std::io::Write;

    fn rig_dir() -> PathBuf {
        std::env::temp_dir().join(format!(
            "ghostlane-loop-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_nanos())
                .unwrap_or(0)
        ))
    }

    /// A daemon on the real loop with fake deps: its clock is paused, so only
    /// a step that is due at once ever runs.
    fn start() -> (Running, engine::World, Arc<Mutex<Vec<String>>>, PathBuf) {
        let dir = rig_dir();
        let world = engine::world(engine::fixture("partner-olcbox.txt"));
        let logs = Arc::new(Mutex::new(Vec::<String>::new()));
        let (w, l, d) = (Arc::clone(&world), Arc::clone(&logs), dir.clone());
        let running = Running::start(move || {
            let clock = FakeClock::new();
            engine::deps(
                &w,
                d,
                &clock,
                Box::new(move |line| l.lock().expect("log").push(line.to_string())),
            )
        });
        (running, world, logs, dir)
    }

    fn mode_of(verb: &str) -> String {
        if verb == "connect" {
            "proxy".to_string()
        } else {
            String::new()
        }
    }

    fn ask(running: &Running, verb: &str, selector: &str, source: &str) -> Response {
        running.call(Request {
            verb: verb.to_string(),
            selector: selector.to_string(),
            source: source.to_string(),
            mode: mode_of(verb),
            ..Request::default()
        })
    }

    fn is_up(logs: &Arc<Mutex<Vec<String>>>) -> bool {
        logs.lock()
            .expect("log")
            .iter()
            .any(|l| l.starts_with("up:"))
    }

    fn wait_up(logs: &Arc<Mutex<Vec<String>>>, limit: Duration) -> bool {
        let start = Instant::now();
        while start.elapsed() < limit {
            if is_up(logs) {
                return true;
            }
            thread::sleep(Duration::from_millis(1));
        }
        is_up(logs)
    }

    /// Every stage of a connect is due at once, so the line is up in the time
    /// the stages take, not a wait of 15 ms for each. One fast run shows it: a
    /// connect that waits is slow every time, and a slow runner gets fifty tries.
    #[test]
    fn a_connect_whose_stages_all_succeed_is_up_without_waiting_between_them() {
        let mut best = Duration::MAX;
        for _ in 0..50 {
            let (running, _world, logs, dir) = start();
            assert!(ask(&running, "add", "", LIST_URL).ok);
            let at = Instant::now();
            assert!(ask(&running, "connect", "DE", "").ok);
            assert!(wait_up(&logs, Duration::from_secs(5)), "never up");
            best = best.min(at.elapsed());
            running.stop();
            let _ = std::fs::remove_dir_all(&dir);
            if best < Duration::from_millis(40) {
                return;
            }
        }
        panic!("the best of fifty: {best:?}");
    }

    /// An idle daemon and a connected one whose next probe is far away wake
    /// only a handful of times in 300 ms, not every 15 ms.
    #[test]
    fn an_idle_or_connected_daemon_does_not_wake_every_few_milliseconds() {
        let passes = Arc::new(AtomicUsize::new(0));
        let (tx, rx) = mpsc::channel::<Message>();
        let counted = Arc::clone(&passes);
        let dir = rig_dir();
        let d = dir.clone();
        let world = engine::world(engine::fixture("partner-olcbox.txt"));
        let logs = Arc::new(Mutex::new(Vec::<String>::new()));
        let l = Arc::clone(&logs);
        let thread = thread::spawn(move || {
            let clock = FakeClock::new();
            let mut deps = engine::deps(
                &world,
                d,
                &clock,
                Box::new(move |line| l.lock().expect("log").push(line.to_string())),
            );
            deps.probe_interval_ms = 600_000;
            let mut daemon = Daemon::new(deps);
            daemon.run();
            serve(&mut daemon, &rx, &Board::default(), &counted);
        });
        thread::sleep(Duration::from_millis(300));
        let idle = passes.load(Ordering::Relaxed);
        assert_eq!(idle, 1, "idle passes in 300 ms: {idle}");
        let call = |verb: &str, selector: &str, source: &str| {
            let (reply, answer) = mpsc::channel();
            let request = Request {
                verb: verb.to_string(),
                selector: selector.to_string(),
                source: source.to_string(),
                mode: mode_of(verb),
                ..Request::default()
            };
            tx.send(Message::Call(request, reply)).expect("send");
            answer.recv_timeout(Duration::from_secs(5)).expect("answer")
        };
        assert!(call("add", "", LIST_URL).ok);
        assert!(call("connect", "DE", "").ok);
        assert!(wait_up(&logs, Duration::from_secs(5)), "never up");
        let before = passes.load(Ordering::Relaxed);
        thread::sleep(Duration::from_millis(300));
        let connected = passes.load(Ordering::Relaxed) - before;
        assert!(connected <= 1, "connected passes in 300 ms: {connected}");
        tx.send(Message::Stop).expect("stop");
        thread.join().expect("the loop ends");
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// With no deadline the loop blocks: it neither polls nor wakes on a
    /// timer, and a deadline further off than the longest wait is cut to it,
    /// so the probe interval and the retry delays are each waited in pieces
    /// that end with a look at the clock.
    #[test]
    fn what_the_loop_waits_for_follows_the_deadline() {
        assert_eq!(wait_for(None, 1_000), Wait::Block);
        assert_eq!(wait_for(Some(1_000), 1_000), Wait::Poll);
        assert_eq!(wait_for(Some(900), 1_000), Wait::Poll);
        assert_eq!(
            wait_for(Some(3_000), 1_000),
            Wait::Until(Duration::from_secs(2))
        );
        for deadline in [1_000 + 30_000, 1_000 + 300_000, 1_000 + 3_600_000] {
            let wait = wait_for(Some(deadline), 1_000);
            assert_eq!(wait, Wait::Until(LONGEST_WAIT));
            // A machine that slept through the deadline looks at the clock
            // well inside one probe interval of waking.
            assert!(matches!(wait, Wait::Until(cut) if cut <= Duration::from_secs(10)));
        }
    }

    /// A daemon with no deadline wakes for nothing, and still answers a call
    /// and ends on a stop at once.
    #[test]
    fn a_daemon_with_no_deadline_answers_and_stops_at_once() {
        let passes = Arc::new(AtomicUsize::new(0));
        let (tx, rx) = mpsc::channel::<Message>();
        let counted = Arc::clone(&passes);
        let dir = rig_dir();
        let d = dir.clone();
        let world = engine::world(engine::fixture("partner-olcbox.txt"));
        let thread = thread::spawn(move || {
            let clock = FakeClock::new();
            let deps = engine::deps(&world, d, &clock, Box::new(|_| {}));
            let mut daemon = Daemon::new(deps);
            daemon.run();
            serve(&mut daemon, &rx, &Board::default(), &counted);
        });
        thread::sleep(Duration::from_millis(300));
        assert_eq!(passes.load(Ordering::Relaxed), 1);
        let (reply, answer) = mpsc::channel();
        let at = Instant::now();
        let request = Request {
            verb: "status".to_string(),
            ..Request::default()
        };
        tx.send(Message::Call(request, reply)).expect("send");
        let response = answer.recv_timeout(Duration::from_secs(5)).expect("answer");
        assert!(response.ok);
        assert!(
            at.elapsed() < Duration::from_millis(200),
            "{:?}",
            at.elapsed()
        );
        let at = Instant::now();
        tx.send(Message::Stop).expect("stop");
        thread.join().expect("the loop ends");
        assert!(
            at.elapsed() < Duration::from_millis(200),
            "{:?}",
            at.elapsed()
        );
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// What a program prints, readable while it goes on.
    #[derive(Clone, Default)]
    struct Screen(Arc<Mutex<Vec<u8>>>);

    impl Screen {
        fn text(&self) -> String {
            String::from_utf8_lossy(&self.0.lock().expect("the screen")).into_owned()
        }
    }

    impl Write for Screen {
        fn write(&mut self, part: &[u8]) -> std::io::Result<usize> {
            self.0.lock().expect("the screen").extend(part);
            Ok(part.len())
        }

        fn flush(&mut self) -> std::io::Result<()> {
            Ok(())
        }
    }

    /// A room holds the daemon's one thread for up to a minute. Whoever asked
    /// for it sees meanwhile what is tried and that it goes on: the status is
    /// answered in that time too, over the real socket.
    #[test]
    fn a_connect_is_told_while_the_line_is_brought_up() {
        let dir = rig_dir();
        let world = engine::world(engine::fixture("partner-olcbox.txt"));
        let (up, room) = mpsc::channel::<()>();
        let (w, d) = (Arc::clone(&world), dir.clone());
        let running = Arc::new(Running::start(move || {
            let clock = FakeClock::new();
            let mut deps = engine::deps(&w, d, &clock, Box::new(|_| {}));
            let start = std::mem::replace(
                &mut deps.start_engine,
                Box::new(|_| Err("replaced below".to_string())),
            );
            deps.start_engine = Box::new(move |params| {
                // until the test lets the room come up
                let _ = room.recv();
                start(params)
            });
            deps
        }));
        let socket = dir.join("s.sock");
        let server = ipc::Server::bind(&socket, 0o600).expect("the control socket");
        let stopper = server.stopper();
        let answering = Arc::clone(&running);
        let served = thread::spawn(move || server.serve(move |request| answering.call(request)));

        assert!(ask(&running, "add", "", LIST_URL).ok);
        assert!(ask(&running, "connect", "DE", "").ok);
        let at = Instant::now();
        let line = loop {
            let status = ask(&running, "status", "", "").status.expect("a status");
            // what the connect did is in the first answer after it
            assert_eq!(status.state, "connecting");
            if let Some(line) = status.line {
                break line.label;
            }
            assert!(at.elapsed() < Duration::from_secs(10), "no line is named");
            thread::sleep(Duration::from_millis(1));
        };
        assert!(at.elapsed() < Duration::from_secs(10), "{:?}", at.elapsed());

        let screen = Screen::default();
        let mut out = screen.clone();
        let following = thread::spawn(move || {
            let pace = Pace {
                ask: Duration::from_millis(5),
                still: Duration::from_millis(20),
                limit: Duration::from_secs(60),
            };
            let mut shell = Shell {
                input: &mut std::io::empty(),
                out: &mut out,
                err: &mut std::io::sink(),
                asks: true,
                colour: false,
                machine: Machine::new(0, &|_| String::new(), |_| false),
            };
            follow_at(&mut shell, &socket, &pace)
        });
        let wait_for = |text: &str| {
            let at = Instant::now();
            while !screen.text().contains(text) {
                assert!(
                    at.elapsed() < Duration::from_secs(20),
                    "no {text:?} in:\n{}",
                    screen.text()
                );
                thread::sleep(Duration::from_millis(5));
            }
        };
        wait_for(&format!("  trying {line}"));
        wait_for("  still trying (");
        up.send(()).expect("the room comes up");
        assert_eq!(following.join().expect("the progress"), 0);
        wait_for(&format!("Connected: {line}"));

        drop(up);
        running.stop();
        // the status of a daemon that has stopped is not a memory of it
        assert!(!ask(&running, "status", "", "").ok);
        stopper.stop();
        served.join().expect("the server").expect("its socket");
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// A request that arrives in the middle of a run of steps that are due at
    /// once is answered at its turn, and a stop ends the line.
    #[test]
    fn a_request_and_a_stop_are_served_while_steps_are_due_at_once() {
        let (running, world, logs, dir) = start();
        assert!(ask(&running, "add", "", LIST_URL).ok);
        assert!(ask(&running, "connect", "DE", "").ok);
        for _ in 0..20 {
            let at = Instant::now();
            let answer = ask(&running, "status", "", "");
            assert!(answer.ok && answer.status.is_some());
            assert!(
                at.elapsed() < Duration::from_millis(500),
                "{:?}",
                at.elapsed()
            );
        }
        assert!(wait_up(&logs, Duration::from_secs(5)), "never up");
        running.stop();
        let events = engine::events(&world);
        assert!(events.contains("engine-stop"), "{events}");
        assert!(!ask(&running, "status", "", "").ok);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
