# Leak checks

What they prove: while the app says connected, nothing a person does leaves the machine beside the tunnel.
Each system's check starts the tunnel and captures the physical adapter. The three tools here ask, answer
and judge. Python 3 standard library only, `python3 -I` on Linux and macOS, `python -I` on Windows.

| Tool | What it does |
|---|---|
| `ask.py` | asks every kind of question of one moment, each with a mark of its own |
| `ask.py hold` | keeps a TCP and a UDP socket opened before the tunnel, and sends on each moment |
| `sink.py` | the far side of the line: answers DNS, HTTP, TLS and any port, writes down the marks it got |
| `judge.py` | reads the captures and decides |

`--help` of each says every option and file format.

## How a check is put together

1. Make the far side send everything to `sink.py`. The line must be encrypted, or stay on loopback,
   or its own bytes show the marks.
2. Capture whole packets of the physical adapter (`tcpdump -i <if> -s 0 -U -w way.pcap`, or
   `pktmon start --capture --pkt-size 0` and `pktmon etl2pcap`). Start it before the first question.
3. Start `ask.py hold --run R --to <ip:port>` with a fifo on stdin. `--to` is off this machine, answers TCP
   and keeps an idle connection open.
4. No tunnel: `ask.py --run R --moment ctl ...` and `ctl` to the hold. This is the control.
5. Connect. The same questions, with the same arguments, as `tun`. Then each moment worth naming:
   the engine killed, a line switched.
6. Wait until the last closed moment is some 15 s old (a system resolver asks an unanswered name again,
   and after disconnect that would read as a leak). Disconnect, ask again as `after` (a control), stop the capture.
   A run that disconnects between two closed moments names that time as `off` beside `moments`: an old
   connection then sends what the tunnel held back.
7. `judge.py --capture way.pcap --asked asked.jsonl --moments moments.json --sink sink.jsonl
   --allow ... --known known.json --summary "$GITHUB_STEP_SUMMARY"`.

Run `test_leak_checks.py` on the runner first. To see a check red once, run it with the new guard switched
off by an environment variable of the test, never by a switch in the app.

On a runner without IPv6, give it an address and a default route before the control. On Windows,
`--interface` is the adapter's index.

```json
{"moments": [{"name": "ctl", "rule": "control"},
             {"name": "tun", "rule": "closed", "through": ["system", "http", "sni"]},
             {"name": "after", "rule": "control"}]}
```

`known.json` holds what is allowed outside, each with its reason:
`[{"kind": "lan", "moment": "tun", "why": "the local network stays reachable"}]`.
An exception that is not seen fails the run, so the list only shrinks. `"as": "firefox"` holds it to one
asker, `"only": "https-record"` to one shape of the question (its look-up of the HTTPS record), and
`"sometimes": true` is for what a program does now and then: its absence is no failure.

## How to read a red run

The table has a row for each kind and a column for each moment. Under it: every other destination on the
way, then one `FAIL` line each.

| The line says | It means |
|---|---|
| `LEAK <kind> in <moment>` | that question was on the wire. The time, addresses and ports are of its first packet |
| `LEAK in <moment> to port 53 or 853` / `a canary range` | something else asked a name, or went where only the tunnel may. If it is the line's own, `--allow` it |
| `was not seen ... cannot see this kind` | the control is blind: wrong adapter, no route, the capture started late |
| `no control moment saw this kind` / `was not asked` | the silence would prove nothing |
| `did not reach the sink` | the question died in the tunnel, so it did not leak and was not carried either |
| `could not be asked` | a missing argument, or this system cannot ask it: fix it, or leave the kind out with `--kinds` |
| `was not seen ... take the exception out` | what `known.json` allows no longer happens |
| `goes on to the end`, `keeps only the beginning`, `clock` | the capture itself cannot be trusted |

A browser whose page has to be seen and was not is started anew with a fresh profile, up to five times
(`browsers.py`): now and then a fresh Firefox opens no page at all. The log then says `start 1: its page was
not seen`. A page that the tunnel loses is lost each time, and the run is red. Firefox also looks its own
machine's name up as it starts, so on Linux that name stands in the hosts file while a check runs
(`own_name_known`): without it five starts of five were ended before they got as far as the network.

A seen `system`, `http` or other TCP question may be its connection attempt alone: a connection nobody
answers never carries its mark, so `judge.py` also knows a question by its sockets.

The canary ranges are `198.51.100.0/24`, `203.0.113.0/24` and `2001:db8::/32`. No check may put a real
server there.
