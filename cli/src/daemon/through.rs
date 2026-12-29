//! A list asked through the line that is up. The exit finds the host's name
//! and makes the connection: nothing of the request, the name included, is on
//! the way out. A door on loopback turns ureq's `CONNECT` into one of the
//! line's SOCKS5, for as long as the one fetch.

use std::io::{self, Read as _, Write as _};
use std::net::{Ipv4Addr, Shutdown, TcpListener, TcpStream, ToSocketAddrs as _};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::Duration;

use super::Via;

/// How long one request head, and the line's answer to it, are waited for.
const LIMIT: Duration = Duration::from_secs(30);

pub(crate) struct Door {
    url: String,
    closed: Arc<AtomicBool>,
}

impl Door {
    pub(crate) fn open(via: &Via) -> io::Result<Door> {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))?;
        listener.set_nonblocking(true)?;
        let port = listener.local_addr()?.port();
        let mut secret = [0u8; 16];
        std::fs::File::open("/dev/urandom")?.read_exact(&mut secret)?;
        let token: String = secret.iter().map(|b| format!("{b:02x}")).collect();
        let expected = format!("Basic {}", base64(format!("ghostlane:{token}").as_bytes()));
        let closed = Arc::new(AtomicBool::new(false));
        let (flag, via) = (Arc::clone(&closed), via.clone());
        thread::spawn(move || {
            while !flag.load(Ordering::SeqCst) {
                match listener.accept() {
                    Ok((client, _)) => {
                        let (expected, via) = (expected.clone(), via.clone());
                        thread::spawn(move || {
                            let _ = carry(client, &expected, &via);
                        });
                    }
                    Err(_) => thread::sleep(Duration::from_millis(10)),
                }
            }
        });
        Ok(Door {
            url: format!("http://ghostlane:{token}@127.0.0.1:{port}"),
            closed,
        })
    }

    /// The door as a proxy's address, its login included.
    pub(crate) fn url(&self) -> &str {
        &self.url
    }
}

impl Drop for Door {
    fn drop(&mut self) {
        self.closed.store(true, Ordering::SeqCst);
    }
}

fn carry(mut client: TcpStream, expected: &str, via: &Via) -> Result<(), String> {
    let text = |e: io::Error| e.to_string();
    client.set_nonblocking(false).map_err(text)?;
    client.set_read_timeout(Some(LIMIT)).map_err(text)?;
    let mut head = Vec::new();
    let mut byte = [0u8; 1];
    while !head.ends_with(b"\r\n\r\n") {
        if head.len() > 8192 || client.read(&mut byte).map_err(text)? == 0 {
            return Err("no request".to_string());
        }
        head.push(byte[0]);
    }
    let head = String::from_utf8_lossy(&head);
    let mut lines = head.lines();
    let target = lines
        .next()
        .and_then(|first| first.strip_prefix("CONNECT "))
        .and_then(|rest| rest.split_whitespace().next())
        .ok_or("not a CONNECT")?;
    let allowed = lines.any(|line| {
        line.split_once(':').is_some_and(|(name, value)| {
            name.eq_ignore_ascii_case("proxy-authorization") && value.trim() == expected
        })
    });
    if !allowed {
        return Err("not ours".to_string());
    }
    let (host, port) = target.rsplit_once(':').ok_or("no port")?;
    let host = host.trim_start_matches('[').trim_end_matches(']');
    let port: u16 = port.parse().map_err(|_| "no port")?;
    let at = via
        .address
        .to_socket_addrs()
        .map_err(text)?
        .next()
        .ok_or("no line")?;
    let mut line = TcpStream::connect_timeout(&at, Duration::from_secs(5)).map_err(text)?;
    line.set_read_timeout(Some(LIMIT)).map_err(text)?;
    let login = (!via.user.is_empty()).then_some((via.user.as_str(), via.pass.as_str()));
    crate::engine::socks_connect(&mut line, host, port, login)?;
    client
        .write_all(b"HTTP/1.1 200 Connection established\r\n\r\n")
        .map_err(text)?;
    let (mut from_line, mut to_client) = (
        line.try_clone().map_err(text)?,
        client.try_clone().map_err(text)?,
    );
    thread::spawn(move || {
        let _ = io::copy(&mut from_line, &mut to_client);
        let _ = to_client.shutdown(Shutdown::Write);
    });
    let _ = io::copy(&mut client, &mut line);
    let _ = line.shutdown(Shutdown::Write);
    Ok(())
}

fn base64(data: &[u8]) -> String {
    const ABC: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::new();
    for chunk in data.chunks(3) {
        let n = chunk
            .iter()
            .enumerate()
            .fold(0u32, |n, (at, b)| n | u32::from(*b) << (16 - 8 * at));
        for at in 0..4 {
            if at <= chunk.len() {
                out.push(ABC[(n >> (18 - 6 * at) & 63) as usize] as char);
            } else {
                out.push('=');
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn base64_as_it_is_written() {
        assert_eq!(base64(b"ghostlane:1"), "Z2hvc3RsYW5lOjE=");
        assert_eq!(base64(b"ab"), "YWI=");
        assert_eq!(base64(b"a"), "YQ==");
    }
}
