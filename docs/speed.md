# How the speed table is made, and how to repeat it

Every release page has a table, *How fast it is*: Ghostlane's engine beside
three other engines many clients are built on, and beside the release before.
An engine is the part of an app that carries the traffic; Ghostlane has one of
its own, written in Rust ([xray-rust](https://github.com/ghostlane-project/xray-rust)).
Nobody should have to take our word for it, so everything that makes it is here.

The measurements are also a page of the site,
[ghostlane-project.github.io/benchmarks](https://ghostlane-project.github.io/benchmarks/):
memory with a large list of sites and under load, speed and processor time, every
protocol as a map and as charts over time, and one release after another. It is
built from the files that hang on the releases' pages,
`ghostlane-speed-results.json` (the table) and, where a release has it,
`ghostlane-speed-series.json` ([the long measurement](#the-long-measurement), made by
[`scripts/speed/series.py`](../scripts/speed/series.py) and
[`series_page.py`](../scripts/speed/series_page.py)) and, where it has them,
`ghostlane-speed-hours.json` ([every engine for hours](#hours), made by the workflow
*Speed for hours* in `speed-hours.yml`, started by hand).
[`site/scripts/speed.mjs`](../site/scripts/speed.mjs) collects them; the points of
the charts are then at `/benchmarks/data/<version>/<protocol>.json` and the
pictures of the releases at `/benchmarks-card/<version or latest>/`.

## Run it yourself

On a Linux computer (x86-64, four processor threads or more, Linux 5.14,
Python 3.8) that has nothing else to do:

```bash
git clone --depth 1 https://github.com/ghostlane-project/ghostlane
sudo python3 ghostlane/scripts/speed/speed.py run --quick   # one protocol, five minutes
sudo python3 ghostlane/scripts/speed/speed.py run           # everything, about two hours
```

It downloads the four engines from their own projects' releases, holds each to
its sha256 and Ghostlane also to its signature, measures them and prints the
table. The folder `ghostlane-speed` then has every try, and the settings and the
log of every program. To measure the release a table is about, take that release's
own script: the command under the table does.

Root is needed for the counters (cgroups) and for a second network inside your
computer. The engines and the servers run as you, not as root, and the files are
yours. That network and the three system settings it changes are taken back at the
end, also when you stop it half way; then the table has what was finished.

Without a computer: fork the repository, open *Actions*, choose *Speed* and
press *Run workflow*. It is the same workflow, on the same kind of machine, that
measures our releases. *lines* there takes a few protocols instead of all, and *pin* a
commit of [the core](https://github.com/ghostlane-project/xray-rust): that commit is then
built and held against the release.

| File | What it is |
| --- | --- |
| [`scripts/speed/speed.py`](../scripts/speed/speed.py) | downloads, starts, loads and measures |
| [`scripts/speed/lines.py`](../scripts/speed/lines.py) | the settings every engine and every server gets |
| [`scripts/speed/engines.json`](../scripts/speed/engines.json) | which versions, from where, with their sums |
| [`scripts/speed/card.py`](../scripts/speed/card.py) | makes the table out of the numbers |
| `ghostlane-speed-results.json` on a release's page | every single try behind its table |

## What is measured

For every protocol one server runs, its project's own or that of the engine most people
serve it with, and the engines take turns as its
client, five times each: another one first every time, and the rest forwards and
backwards in turn, so that none always starts where the same one has ended. The server and
what the engines fetch stand in a network of their own, a network namespace at the
other end of a cable that is in the kernel alone (`veth`), as on another computer.
An engine has one processor thread to itself, and the kernel's work on its packets
is on it too. What loads it runs on the thread beside it. The server has another
core, and the work on its packets is there. (Up to 1.0.564 the server was on the
same network as the engine, `127.0.0.1`, where the two do some of each other's work:
do not hold a table of then against one of now.)

One turn starts the engine twice. First: its start, the first answer, a rest,
and 500 connections held open. Then, fresh again: one download, one upload, and
eight downloads at once with a small page fetched again and again beside them.
The page's server and its reader send small pieces at once, as web servers and
browsers do. (Up to 1.0.564 they did not, and a page took 40 ms longer through
any engine: as long as a system puts an acknowledgment off.)
Once more with the largest public routing lists loaded, each engine reading them
in the compact form its project has for that: there only the start and the memory
count.

In the first three tries each engine is started three times more, for what large loads on
a short cable do not show:

- **New connections.** Thirty-two at a time are opened, asked one thing and closed, again
  and again. Told is the engine's processor time for a thousand of them: a page of today
  opens dozens.
- **A call.** 200 small packets a second (UDP, 160 bytes) go to the other end and back
  beside eight downloads. Told is how late the slowest of a hundred is; one that is lost
  counts as a whole second late. What waits here waits inside the engine, as the cable has
  room for everything.
- **A server far away.** The same server over a line that is 40 ms there and back, carries
  300 Mbit/s and loses one packet of 200, each way (`netem` on a router of its own, a third
  network). Told is how long a page of 64 KB takes, connection and all, how much of the
  line one download gets in eleven seconds, and the engine's processor time for a gigabyte
  of it: at the speed of a home line packets come one by one, and an engine cannot work on
  many at once as it does on the cable. The systems of the servers send by BBR there, as
  most people set up theirs. BBR stops for a moment every ten seconds, so a shorter time
  would have that in it for one engine and not for another. A computer without `netem` or
  BBR leaves these three out.

What the engines carry is TLS 1.3, as nearly all of a person's traffic is: a
real handshake, two short exchanges, and after them records of the right shape
full of random bytes.
That matters for VLESS with the Vision flow, where an engine may stop encrypting
what is encrypted already. The line *not HTTPS inside* is the same without it.

**WireGuard and AmneziaWG** carry packets, not connections, so without the rights of the
system every engine makes the connections itself, as it does inside a phone's app. WireGuard's
server is Linux itself, which works on its packets on every processor, the engine's too, a
little for all of them alike. AmneziaWG has the settings the 3x-ui panel
fills in for a new server (version 3.1), and its project's own server, which comes as source
alone. The line is left out unless that server is here:

```bash
go install github.com/amnezia-vpn/amneziawg-go/v3@v3.1.20261221
sudo install ~/go/bin/amneziawg-go /usr/local/bin/
```

**VPN mode** is how most people use such an app: the engine has no port. The
system hands it the packets of programs that know of no proxy, and it makes
connections out of them and packets out of the answers. The line is VLESS + Reality
again. Each engine has its own way of doing that, as its documentation sets it up;
Ghostlane's app makes the interface and its engine takes it without any right of
its own.

- **Speed** is what came through in those seconds. No real line is in it, so it
  is far above any home connection. It says how much of the processor is left.
  The program that measures has a limit of its own: what it moves with no engine
  between is measured first and told beside the table. Speeds near that are equal.
- **Processor time** is the system's own count for that one program.
- **Memory** is what the engine itself holds (anonymous memory). A phone counts
  that against a VPN: an iPhone gives it 50 MB and stops one that takes more.

**Ghostlane's own transports** stand in a table of their own: no other engine has them, so
they are held against the release before. *Hysteria 2 through a TURN relay* has
[coturn](https://github.com/coturn/coturn) between the engine and the server, taken from the
system's packages: `sudo apt install coturn` before the script, or the line is left out.
*olcRTC inside a video call* needs a call and is measured on GitHub alone: the job starts a
Jitsi Meet of its own, with a server of ours in the room. That Jitsi's certificate is the
job's own, so both engines are built once more there, from the core their releases name, to
trust it. The call's server stands between and sets the speed: read the processor time and
the memory.

The number in the table is the middle one of the tries. The best of a row is
bold, whoever it belongs to, and so is every other within three per cent of it.
A dash says that the engine does not have the protocol or did not start.

On GitHub every protocol is measured on a machine of its own, so compare across
a row and not down a column.

## The long measurement

The table is made of four seconds here and four there. Whether an engine keeps its pace, how its memory
grows and how long a download stands still takes longer to see, so once a release is out every engine is
loaded for minutes, and looked at ten times a second: half a minute of one download, half a minute of one
upload, a minute of eight downloads with the small page beside them, 500 connections that open, stay and
go, and thirty starts. Twice for every engine, on the same servers and networks as the table. The points
are what the charts of the [benchmarks page](https://ghostlane-project.github.io/benchmarks/) show.

On your computer, after `speed.py` has made its folder with the engines:

```bash
cd ghostlane-speed
sudo python3 -I ../ghostlane/scripts/speed/series.py measure --engines engines \
  --ghostlane ghostlane/ghostlane-engine --lines reality --tries 1 --out results.json
python3 -I ../ghostlane/scripts/speed/series_page.py --version 1.0.N --out series.json results.json
```

In a fork it is the workflow *Speed in motion*.

Ahead and behind are said there by one rule for all: the middle value is more than three per cent better
or worse, and it stays so in more than three of four pairs of points. What is between is level.

## Hours

A program that holds little in the first minute may hold much after a day. So each engine also runs for five
hours on a machine of its own, and every minute of them is the same: twenty small pages one after another,
eight downloads for four seconds, an upload for two, fifty connections that open, stay for two seconds and go,
then silence until the minute is over. Written down for every minute are the memory at the end of the silence,
the most the engine held, how long a page took, and what failed.

It is the workflow *Speed for hours*, by hand, here and in a fork. On your computer, in the folder of the long
measurement:

```bash
sudo HOURS=5 python3 -I ../ghostlane/scripts/speed/hours.py measure --engines engines \
  --ghostlane ghostlane/ghostlane-engine --only ghostlane --lines reality --tries 1 --out hours.json
python3 -I ../ghostlane/scripts/speed/hours_file.py --version 1.0.N --out ghostlane-speed-hours.json hours.json
```

`--only` names one engine: `ghostlane`, `xray`, `singbox` or `mihomo`.

## What it is not

It measures engines, not apps: the interface, the system's VPN and the network
are not in it. The builds are the ones for Linux: Ghostlane's is built from the
source every Ghostlane app is built from, and is not the same file. Inside a phone
app any engine may be told to hold less memory, at the price of more work. Linux
also lets an engine hand a stream it need not touch any more to the kernel, and
not all of them do that on every system, so take the order from here and not the
numbers.

Two runs may land on different processors, so numbers of two releases do not
compare. The release before is therefore measured again beside the new one, and
*Against the release before* is from one run.

Every engine has the settings its own documentation gives, with nothing tuned:
`scripts/speed/lines.py` holds them all. If one of them is set up badly there,
or the comparison is unfair to one, please open an issue: we would rather lose a
row than show a wrong one.

## Before a release

1. `python3 -I scripts/speed/speed.py pins > new.json` prints `engines.json`
   with the newest release of each project. Look at it, put it in place, commit.
2. The job `speed` of the release does the rest. Its summary begins with what
   became worse or better.

A release goes out only when no number in it is worse than the release before had, nor
than another engine has. Worse means more than three per cent, and that even the best of
our tries is behind the middle one of the other. One measurement can be wrong, so what
looks worse is measured once more on the same machine, with nine tries, and holds the
release when it is worse again. A number we decide to have worse stands in
[`accepted.json`](../scripts/speed/accepted.json) with its reason, for one version alone.
A protocol that failed twice, or not once worked, while another engine carries it holds
the release as well; one failed try among several is told. So does a measurement that
did not take place: the failed jobs are run again.

