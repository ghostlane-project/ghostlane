//! The tun of the console: an interface the daemon makes for the engine, which
//! takes it by name and serves it itself. It is persistent, so it stands while
//! one engine goes and the next comes, and what is routed into it meanwhile
//! goes nowhere. The rules that send the host's traffic into it are this
//! crate's (`Manager::install_tun_rules`), and they are taken out before the
//! interface is.

use std::ffi::CString;
use std::fs::OpenOptions;
use std::net::Ipv4Addr;
use std::os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use crate::{names, Manager};

pub const TUN_NAME: &str = "ghostlane0";
const TUN_MTU: libc::c_int = 1500;
const TUN_IPV4_ADDRESS: Ipv4Addr = Ipv4Addr::new(10, 0, 88, 88);

const TUNSETIFF: u32 = 0x4004_54ca;
const TUNSETPERSIST: u32 = 0x4004_54cb;
const TUNSETOWNER: u32 = 0x4004_54cc;

pub struct Tun {
    manager: Arc<Manager>,
    /// The number the kernel gave the interface: another one is not ours.
    index: u32,
    names_note: Option<&'static str>,
    /// The rules are this tun's to take out: not before they are put in, and
    /// not once another interface is to stand behind them.
    owns_rules: AtomicBool,
}

pub(crate) fn index_of(name: &str) -> Option<u32> {
    let name = CString::new(name).ok()?;
    // SAFETY: a valid NUL-terminated name.
    let index = unsafe { libc::if_nametoindex(name.as_ptr()) };
    (index != 0).then_some(index)
}

fn request_for(name: &str) -> libc::ifreq {
    // SAFETY: an all-zero ifreq is a valid one.
    let mut request: libc::ifreq = unsafe { std::mem::zeroed() };
    // the last byte stays zero
    for (to, from) in request.ifr_name[..libc::IFNAMSIZ - 1]
        .iter_mut()
        .zip(name.bytes())
    {
        *to = from as libc::c_char;
    }
    request
}

fn failed(what: &str) -> String {
    format!("{what}: {}", std::io::Error::last_os_error())
}

/// A persistent tun of the name for the user `uid`, held by nobody.
fn make(uid: u32) -> Result<(), String> {
    let device = OpenOptions::new()
        .read(true)
        .write(true)
        .open("/dev/net/tun")
        .map_err(|e| format!("open /dev/net/tun: {e}"))?;
    let fd = device.as_raw_fd();
    let mut request = request_for(TUN_NAME);
    request.ifr_ifru.ifru_flags = (libc::IFF_TUN | libc::IFF_NO_PI) as libc::c_short;
    // SAFETY: each request is given the argument it reads.
    unsafe {
        if libc::ioctl(fd, TUNSETIFF as _, &mut request) < 0 {
            return Err(failed("make the tun"));
        }
        if libc::ioctl(fd, TUNSETOWNER as _, uid as libc::c_ulong) < 0 {
            return Err(failed("give the tun to its user"));
        }
        if libc::ioctl(fd, TUNSETPERSIST as _, 1 as libc::c_ulong) < 0 {
            return Err(failed("keep the tun"));
        }
    }
    Ok(())
}

/// Its address, its MTU, and up.
fn set_up() -> Result<(), String> {
    // SAFETY: a plain socket, owned at once.
    let socket = unsafe {
        let fd = libc::socket(libc::AF_INET, libc::SOCK_DGRAM | libc::SOCK_CLOEXEC, 0);
        if fd < 0 {
            return Err(failed("a socket"));
        }
        OwnedFd::from_raw_fd(fd)
    };
    let set = |code: u32, request: &mut libc::ifreq, what: &str| {
        // SAFETY: an interface request the kernel reads and writes.
        if unsafe { libc::ioctl(socket.as_raw_fd(), code as _, request) } < 0 {
            return Err(failed(what));
        }
        Ok(())
    };
    let address = |of: Ipv4Addr| {
        let mut request = request_for(TUN_NAME);
        let value = libc::sockaddr_in {
            sin_family: libc::AF_INET as libc::sa_family_t,
            sin_port: 0,
            sin_addr: libc::in_addr {
                s_addr: u32::from_ne_bytes(of.octets()),
            },
            sin_zero: [0; 8],
        };
        // SAFETY: a sockaddr_in is what an AF_INET address of an ifreq holds,
        // and is as long as the sockaddr it is written over.
        unsafe {
            std::ptr::addr_of_mut!(request.ifr_ifru.ifru_addr)
                .cast::<libc::sockaddr_in>()
                .write_unaligned(value);
        }
        request
    };
    set(
        libc::SIOCSIFADDR as u32,
        &mut address(TUN_IPV4_ADDRESS),
        "give the tun its address",
    )?;
    set(
        libc::SIOCSIFNETMASK as u32,
        &mut address(Ipv4Addr::BROADCAST),
        "give the tun its mask",
    )?;
    let mut request = request_for(TUN_NAME);
    request.ifr_ifru.ifru_mtu = TUN_MTU;
    set(libc::SIOCSIFMTU as u32, &mut request, "set the tun's MTU")?;
    let mut request = request_for(TUN_NAME);
    set(libc::SIOCGIFFLAGS as u32, &mut request, "read the tun")?;
    // SAFETY: the flags are what SIOCGIFFLAGS wrote.
    unsafe { request.ifr_ifru.ifru_flags |= libc::IFF_UP as libc::c_short };
    set(libc::SIOCSIFFLAGS as u32, &mut request, "bring the tun up")
}

impl Tun {
    /// Makes the interface for the user `uid`, whom the engine runs as; one of
    /// the name left behind is taken away first. No traffic goes into it
    /// before [`Tun::route`].
    pub fn make(manager: Arc<Manager>, uid: u32) -> Result<Tun, String> {
        if let Some(left) = index_of(TUN_NAME) {
            manager
                .remove_link(left)
                .map_err(|e| format!("take the old {TUN_NAME} away: {e}"))?;
        }
        make(uid)?;
        let index = index_of(TUN_NAME).ok_or_else(|| format!("no device {TUN_NAME}"))?;
        let tun = Tun {
            manager,
            index,
            names_note: None,
            owns_rules: AtomicBool::new(false),
        };
        set_up()?;
        // Its routes stay while no engine holds it, when it has no carrier.
        for family in ["ipv4", "ipv6"] {
            let _ = std::fs::write(
                format!("/proc/sys/net/{family}/conf/{TUN_NAME}/ignore_routes_with_linkdown"),
                "0",
            );
        }
        Ok(tun)
    }

    /// Sees that names are asked through the tun and puts the rules in; the
    /// second time does nothing. `bypass_uid` is the engine's user, whose own
    /// traffic keeps the main table. To be called once the engine holds the
    /// interface: names that are not asked through it are no failure
    /// ([`Tun::names_note`]).
    pub fn route(&mut self, bypass_uid: Option<u32>) -> Result<(), String> {
        if self.owns_rules.load(Ordering::SeqCst) {
            return Ok(());
        }
        // before the rules: no name leaves in the gap
        self.names_note = names::through_tunnel(&mut names::Machine::new(), TUN_NAME);
        self.manager
            .install_tun_rules(TUN_NAME, bypass_uid)
            .map_err(|e| format!("tun rules: {e}"))?;
        self.owns_rules.store(true, Ordering::SeqCst);
        if let (None, Some(uid)) = (self.names_note, bypass_uid) {
            self.manager.hold_names(uid, TUN_NAME);
        }
        Ok(())
    }

    /// A line for the log, when names are still asked outside the tunnel.
    pub fn names_note(&self) -> Option<&'static str> {
        self.names_note
    }

    /// Whether the interface made here still stands.
    pub fn alive(&self) -> bool {
        index_of(TUN_NAME) == Some(self.index)
    }

    /// Leaves the rules: what they take is refused until another interface
    /// stands behind them.
    pub fn abandon(self) {
        self.owns_rules.store(false, Ordering::SeqCst);
    }

    /// The rules out first, then the interface: nothing is left pointing at a
    /// device that is gone.
    pub fn close(&self) -> Result<(), String> {
        let rules = if self.owns_rules.swap(false, Ordering::SeqCst) {
            self.manager.remove_tun_rules()
        } else {
            Ok(())
        };
        if self.alive() {
            self.manager
                .remove_link(self.index)
                .map_err(|e| format!("take {TUN_NAME} away: {e}"))?;
        }
        rules.map_err(|e| format!("tun rules: {e}"))
    }
}

impl Drop for Tun {
    fn drop(&mut self) {
        let _ = self.close();
    }
}
