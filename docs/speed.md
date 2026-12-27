# How the speed table is made, and how to repeat it

Every release page has a table, *How fast it is*: Ghostlane's engine beside
three other engines many clients are built on, and beside the release before.
Nobody should have to take our word for it, so everything that makes it is here.

## Run it yourself

On a Linux computer (x86-64, four processor threads or more, Python 3.8) that
has nothing else to do:

```bash
git clone --depth 1 https://github.com/ghostlane-project/ghostlane
sudo python3 ghostlane/scripts/speed/speed.py run --quick   # one protocol, ten minutes
sudo python3 ghostlane/scripts/speed/speed.py run           # everything, about two hours
```

It downloads the four engines from their own projects' releases, holds each to
its sha256, measures them and prints the table. The folder `ghostlane-speed`
then has every try, and the settings and the log of every program. Root is
needed for the counters (cgroups) and for an address on `lo`; the address and
the one system setting it changes are put back at the end.

Without a computer: fork the repository, open *Actions*, choose *Speed* and
press *Run workflow*. It is the same workflow, on the same kind of machine, that
measures our releases.

| File | What it is |
| --- | --- |
| [`scripts/speed/speed.py`](../scripts/speed/speed.py) | downloads, starts, loads and measures |
| [`scripts/speed/lines.py`](../scripts/speed/lines.py) | the settings every engine and every server gets |
| [`scripts/speed/engines.json`](../scripts/speed/engines.json) | which versions, from where, with their sums |
| [`scripts/speed/card.py`](../scripts/speed/card.py) | makes the table out of the numbers |
| `ghostlane-speed-results.json` on a release's page | every single try behind its table |

## What is measured

For every protocol one official server runs on the same machine, and the
engines take turns as its client, five times each, the order moving on by one
every time. An engine has one processor thread to itself. What loads it runs on
the thread beside it, the server on another core.

One turn is: the start, the first answer, a rest, one download, one upload,
eight downloads at once with a small page fetched again and again beside them,
and 500 connections held open. Once more with the largest public routing lists
loaded: there only the start and the memory count.

What the engines carry is TLS 1.3, as nearly all of a person's traffic is: a
real handshake, and after it records of the right shape full of random bytes.
That matters for VLESS with the Vision flow, where an engine may stop encrypting
what is encrypted already. The line *not HTTPS inside* is the same without it.

- **Speed** is what came through in those seconds. No network is in it, so it
  is far above any home connection. It says how much of the processor is left.
- **Processor time** is the system's own count for that one program.
- **Memory** is what the engine itself holds (anonymous memory). A phone counts
  that against a VPN: an iPhone gives it 50 MB and stops one that takes more.

The number in the table is the middle one of the tries. The best of a row is
bold, whoever it belongs to, and so is every other within three per cent of it.
A dash says that the engine does not have the protocol or did not start.

## What it is not

It measures engines, not apps: the interface, the system's VPN and the network
are not in it. The builds are the ones for Linux; inside a phone app the same
engine may be told to hold less memory, at the price of more work. Two runs may land on different processors, so numbers of two
releases do not compare. The release before is therefore measured again beside
the new one, and *Against the release before* is from one run.

Every engine has the settings its own documentation gives, with nothing tuned:
`scripts/speed/lines.py` holds them all. If one of them is set up badly there,
or the comparison is unfair to one, please open an issue: we would rather lose a
row than show a wrong one.

## Before a release

1. `python3 -I scripts/speed/speed.py pins > new.json` prints `engines.json`
   with the newest release of each project. Look at it, put it in place, commit.
2. The job `speed` of the release does the rest. Its summary begins with what
   became worse or better. Worse stops nothing: somebody looks at it. A protocol
   that no longer works while another engine carries it holds the release.

