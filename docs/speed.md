# How the speed table is made

Every release page has a table, *How fast it is*: Ghostlane's engine beside
three other engines many clients are built on, and beside the release before.
`.github/workflows/speed.yml` makes it from the program that release has just
built, on GitHub's machines. The code is in `scripts/speed`.

## What is measured

For every protocol one official server runs on the same machine, and the
engines take turns as its client, five times each, the order moving on by one
every time. An engine has one processor thread to itself. What loads it runs on
the thread beside it, the server on another core.

One turn is: the start, the first answer, a rest, one download, one upload,
eight downloads at once with a small page fetched again and again beside them,
and 500 connections held open. Once more with the largest public routing lists
loaded: there only the start and the memory count.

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
are not in it. Two runs may land on different processors, so numbers of two
releases do not compare. The release before is therefore measured again beside
the new one, and *Against the release before* is from one run.

Every engine has the settings its own documentation gives, with nothing tuned:
`scripts/speed/lines.py` holds them all. If one of them is set up badly there,
please open an issue.

## Before a release

1. `python3 -I scripts/speed/speed.py pins > new.json` prints `engines.json`
   with the newest release of each project. Look at it, put it in place, commit.
2. The job `speed` of the release does the rest. Its summary begins with what
   became worse or better. Worse stops nothing: somebody looks at it. A protocol
   that no longer works while another engine carries it holds the release.

To measure a release that is out: run the workflow *Speed* with its version. On
a spare machine, as root (it puts an address on `lo` and makes cgroups):

```bash
python3 -I scripts/speed/speed.py fetch engines
sudo python3 -I scripts/speed/speed.py measure --engines engines \
  --ghostlane ./ghostlane-engine --out results.json
python3 -I scripts/speed/card.py 1.0.0 https://example.com results.json
```
