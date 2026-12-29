# Security policy

Ghostlane carries other people's traffic. A flaw here can expose what someone went out of
their way to protect, so security reports are treated as the most important work in the
queue.

## Reporting a vulnerability

**Please do not open a public issue.** Use GitHub's private vulnerability reporting on the
repository the flaw is in:

| Repository | What it holds | Report |
| --- | --- | --- |
| ghostlane | the apps, the Linux command, the Mac helper, build and release | [report](https://github.com/ghostlane-project/ghostlane/security/advisories/new) |
| xray-rust | the core that carries traffic in every build, the olcRTC client included | [report](https://github.com/ghostlane-project/xray-rust/security/advisories/new) |
| olcrtc | the olcRTC engine in Go, which servers run | [report](https://github.com/ghostlane-project/olcrtc/security/advisories/new) |

If you do not know which, use the first. The channel is private between you and the
maintainers, takes attachments and becomes a published advisory once a fix ships.

If you cannot use it, write to <securityghostlane@proton.me>.

## What to include

Whatever you have. What helps most: the version and system, what an attacker has to be able
to do first, what they get, and the smallest way to reproduce it. A proof of concept is
welcome and not required. Leave real keys, list links and server addresses out; revoke any
that have leaked.

## What to expect

- An acknowledgement within three days. If you hear nothing in a week, assume the message
  went missing and ping the maintainer publicly without details.
- An assessment within two weeks: whether we agree it is a vulnerability, how serious we
  think it is, and what we intend to do.
- A fix in a release, and a published advisory crediting you unless you would rather stay
  anonymous.

We do not pay bounties today. If the project is funded well enough to, it will be said here
first.

## Scope

In scope: the three repositories above, their release and signing pipelines, and anything
they ship to a user.

Out of scope, though still worth telling us about: the meeting services and relays the
engine speaks to, a provider's own service, and the platforms the app is distributed on. We
can only fix what we ship.

## Disclosure

We ask for time to fix before publication, and we do not ask for silence. Ninety days is our
default; if a fix will take longer we will say so and why, and if it takes less we will
publish sooner. A flaw already being exploited changes the timetable, not the courtesy.

## Known limits

This software hides the shape of a tunnel. It does not make its user anonymous, it cannot
protect someone from an adversary who controls their device, and a meeting service can
always see that a call happened. Those are properties of the design. A report showing that
one of them is worse in practice than stated is very welcome.
