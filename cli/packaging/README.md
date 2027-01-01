# ghostlane: Ghostlane for Linux servers

One program, one service. It connects the lines of your subscription: an
olcRTC room (a tunnel inside a video call: Jitsi, SaluteJazz, VK Calls, MTS
Link, DION, Kontur Talk, VK Teams, Bitrix24, Telemost), VLESS Reality, XHTTP, Hysteria2,
TUIC, AnyTLS, WireGuard, AmneziaWG or MASQUE, with failover between them, and routes the machine through the tunnel.

    ghostlane                           # a menu: paste your provider's link, pick a server, connect
    ghostlane add -                     # asks for the link: your subscription (plain or encrypted), or one olcrtc:// / vless:// / hy2:// line
    ghostlane list                      # every line, with its country and carrier
    ghostlane connect DE --proxy        # SOCKS5 + HTTP on 127.0.0.1:1080, no privileges
    ghostlane connect DE --tun          # the whole machine through the tunnel
    ghostlane connect DE --tun --kill-switch   # …and refuse traffic outside it while no line is up
    ghostlane status                    # state, line, proxy lines to paste
    ghostlane disconnect
    ghostlane refresh                   # fetch every list again
    ghostlane remove <list>             # a list or a server, by title or address
    ghostlane version

The service takes commands from root and the group `ghostlane`: as another user
write `sudo` in front, or join the group (`sudo usermod -aG ghostlane "$USER"`)
and sign in again. `man ghostlane` holds every command.

Modes. `--proxy` serves a local proxy only; `status` prints the `http_proxy` /
`ALL_PROXY` lines. `--tun` creates `ghostlane0` and routes into it what the
machine opens, private ranges included (an olcRTC room's engine dials those
directly; the other lines carry them to the server). The machine's own
addresses are kept out: SSH and any service on the public IP keep working (a policy rule of their own keeps their
replies on the normal route). IPv6 is refused rather than leaked. Stopping the
service or `disconnect` removes the tun and its rules: traffic flows directly
again, unless `--kill-switch` was given, which keeps the box closed while the
selection stands and no line is up (`disconnect` opens it).

Service. `systemctl status ghostlane`, logs in `journalctl -u ghostlane` (on
Alpine: `rc-service ghostlane status`, `/var/log/ghostlane.log`). The
daemon runs as user `ghostlane` with CAP_NET_ADMIN; its files live under
`/var/lib/ghostlane` (root-only; the config holds your list URL). The
selection survives a reboot: the service reconnects at boot. Beside it
`ghostlane-names.service` runs as root when the service's `ghostlane0` appears and has
systemd-resolved, where it runs, ask names through the tunnel
(`resolvectl status ghostlane0` shows it).

Lines. `connect DE` tries the country's lines in the list's order (relay lines
after the direct ones); a line that does not answer within a minute, or three
failed liveness probes in a row, moves it to the next; the last working line is
tried first next time.
`connect 6` names one line by its number in `list`.

Not supported: VLESS over grpc/ws/httpupgrade, trojan, shadowsocks,
vmess, socks5; IPv6 through the tunnel. Full guide:
https://github.com/ghostlane-project/ghostlane/blob/main/docs/cli.md

Licence: MIT. Source and issues:
https://github.com/ghostlane-project/ghostlane
