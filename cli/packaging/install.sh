#!/bin/sh
# ghostlane-cli installer for any Linux.
#   curl -fsSL https://github.com/ghostlane-project/ghostlane/releases/download/<tag>/install.sh | sh
# Flags: --version V  --base-url URL  --family deb|rpm|apk|pacman|tar  --no-service
# Every download is checked against SHA256SUMS, and SHA256SUMS against the
# release signing key below; a mismatch stops the install.
set -eu

VERSION="${GHOSTLANE_VERSION:-__VERSION__}"
BASE_URL="${GHOSTLANE_BASE_URL:-}"
FAMILY="${GHOSTLANE_FAMILY:-}"
ROOT="${GHOSTLANE_INSTALL_ROOT:-}"
# The init system that runs here, by its runtime directory; an install into
# another root has none.
systemd_dir="$ROOT/run/systemd/system"
openrc_dir="$ROOT/run/openrc"
NO_SERVICE=0
REPO="ghostlane-project/ghostlane"

PUBKEY_PEM='-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEAz252wYKYdbLzn/fyN1ZvGt7oTDNZTNJrWosR8/L+S/0=
-----END PUBLIC KEY-----'

usage() {
  cat <<'USAGE'
ghostlane-cli installer for any Linux.
  curl -fsSL https://github.com/ghostlane-project/ghostlane/releases/download/<tag>/install.sh | sh
Flags:
  --version V      the release to install (default: this script's release)
  --base-url URL   a mirror serving that release's assets (needs --version)
  --family F       deb | rpm | apk | pacman | tar (default: from /etc/os-release)
  --no-service     do not enable or start the service (the tarball only: a
                   package starts it itself)
Every download is checked against SHA256SUMS, and SHA256SUMS against the
release signing key embedded in the script; a mismatch stops the install.
USAGE
}

die() { echo "install.sh: $*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || die "$1 is required"; }

fetch() { # url dest
  if command -v curl >/dev/null 2>&1; then curl -fsSL -o "$2" "$1"
  elif command -v wget >/dev/null 2>&1; then wget -qO "$2" "$1"
  else die "curl or wget is required"; fi
}

while [ $# -gt 0 ]; do
  case "$1" in
    --version) VERSION="$2"; shift 2 ;;
    --base-url) BASE_URL="$2"; shift 2 ;;
    --family) FAMILY="$2"; shift 2 ;;
    --no-service) NO_SERVICE=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown flag $1" >&2; exit 2 ;;
  esac
done

# What becomes root for one command here. Asked before anything is fetched: a
# system set up with a password for root may have neither.
raise=""
if [ "$(id -u)" -ne 0 ] && [ -z "$ROOT" ]; then
  if command -v sudo >/dev/null 2>&1; then raise=sudo
  elif command -v doas >/dev/null 2>&1; then raise=doas
  else die "this needs root, and there is no sudo or doas here: become root first (su -), then run it again"; fi
fi
as_root() { ${raise:+"$raise"} "$@"; }

arch="${GHOSTLANE_ARCH:-}"
if [ -z "$arch" ]; then
  case "$(uname -m)" in
    x86_64|amd64) arch=amd64 ;;
    aarch64|arm64) arch=arm64 ;;
    armv7l|armv7|armhf) arch=arm7 ;;
    *) die "unsupported architecture $(uname -m)" ;;
  esac
fi

if [ -z "$FAMILY" ]; then
  FAMILY=tar
  if [ -r /etc/os-release ]; then
    # read in a subshell: os-release sets VERSION and would clobber ours
    ids=$(. /etc/os-release 2>/dev/null; echo "${ID:-} ${ID_LIKE:-}")
    case " $ids " in
      *" debian "*|*" ubuntu "*) FAMILY=deb ;;
      *" rhel "*|*" fedora "*|*" centos "*|*" rocky "*|*" almalinux "*|*" suse "*|*" opensuse "*) FAMILY=rpm ;;
      *" alpine "*) FAMILY=apk ;;
      *" arch "*) FAMILY=pacman ;;
    esac
  fi
fi

if [ "$VERSION" = "__VERSION__" ] && [ -n "$BASE_URL" ]; then
  die "a mirror serves one release: pass --version with --base-url"
fi
if [ "$VERSION" = "__VERSION__" ]; then
  need curl
  VERSION=$(curl -fsSL "https://api.github.com/repos/$REPO/releases?per_page=10" \
    | grep -o '"tag_name": *"v[^"]*"' | head -1 | sed 's/.*"v\([^"]*\)"/\1/') || true
  [ -n "$VERSION" ] || die "could not find a release; pass --version"
fi
if [ -z "$BASE_URL" ]; then
  BASE_URL="https://github.com/$REPO/releases/download/v$VERSION"
fi

case "$FAMILY" in
  deb) asset="ghostlane-cli-$VERSION-linux-$arch.deb" ;;
  rpm) asset="ghostlane-cli-$VERSION-linux-$arch.rpm" ;;
  apk) asset="ghostlane-cli-$VERSION-linux-$arch.apk" ;;
  pacman) asset="ghostlane-cli-$VERSION-linux-$arch.pkg.tar.zst" ;;
  tar) asset="ghostlane-cli-$VERSION-linux-$arch.tar.gz" ;;
  *) die "unknown family $FAMILY" ;;
esac

need openssl
need sha256sum
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
echo "ghostlane-cli $VERSION ($FAMILY, $arch) from $BASE_URL"
fetch "$BASE_URL/ghostlane-cli-$VERSION-SHA256SUMS" "$tmp/SHA256SUMS"
fetch "$BASE_URL/ghostlane-cli-$VERSION-SHA256SUMS.sig" "$tmp/SHA256SUMS.sig"
fetch "$BASE_URL/$asset" "$tmp/$asset"

pub="$tmp/pub.pem"
if [ -n "${GHOSTLANE_PUBKEY_FILE:-}" ]; then cp "$GHOSTLANE_PUBKEY_FILE" "$pub"; else printf '%s\n' "$PUBKEY_PEM" > "$pub"; fi
openssl pkeyutl -verify -pubin -inkey "$pub" -rawin -in "$tmp/SHA256SUMS" -sigfile "$tmp/SHA256SUMS.sig" >/dev/null 2>&1 \
  || die "signature of SHA256SUMS does not verify; refusing to install"
expected=$(grep " $asset\$" "$tmp/SHA256SUMS" | awk '{print $1}')
[ -n "$expected" ] || die "$asset is not in SHA256SUMS"
actual=$(sha256sum "$tmp/$asset" | awk '{print $1}')
[ "$expected" = "$actual" ] || die "checksum mismatch for $asset; refusing to install"
echo "signature and checksum verified"

case "$FAMILY" in
  deb) as_root dpkg -i "$tmp/$asset" ;;
  rpm) as_root rpm -U --replacepkgs "$tmp/$asset" ;;
  apk) as_root apk add --allow-untrusted "$tmp/$asset" ;;
  pacman) as_root pacman -U --noconfirm "$tmp/$asset" ;;
  tar)
    stage="$tmp/stage"; mkdir -p "$stage"; tar -C "$stage" -xzf "$tmp/$asset"
    as_root install -d "$ROOT/usr/local/bin" "$ROOT/etc/systemd/system" "$ROOT/usr/local/share/doc/ghostlane-cli"
    # the program and the core's engine, which it looks for beside its own file
    for f in ghostlane ghostlane-engine; do
      as_root install -m 0755 "$stage/$f" "$ROOT/usr/local/bin/$f"
    done
    # a release whose tun needs hev beside the program carries it
    if [ -f "$stage/ghostlane-hev" ]; then
      as_root install -m 0755 "$stage/ghostlane-hev" "$ROOT/usr/local/bin/ghostlane-hev"
    fi
    # the external module's program, when the release carries one, beside them
    if [ -f "$stage/ghostlane-ext" ]; then
      as_root install -m 0755 "$stage/ghostlane-ext" "$ROOT/usr/local/bin/ghostlane-ext"
    fi
    sed 's#/usr/bin/ghostlane#/usr/local/bin/ghostlane#' "$stage/ghostlane.service" > "$tmp/unit"
    as_root install -m 0644 "$tmp/unit" "$ROOT/etc/systemd/system/ghostlane.service"
    # the unit that has systemd-resolved ask through the tun; the tarball of an
    # earlier release has none
    if [ -f "$stage/ghostlane-names.service" ]; then
      as_root install -m 0644 "$stage/ghostlane-names.service" "$ROOT/etc/systemd/system/ghostlane-names.service"
    fi
    for f in README.md LICENSE COPYRIGHT; do
      [ -f "$stage/$f" ] && as_root install -m 0644 "$stage/$f" "$ROOT/usr/local/share/doc/ghostlane-cli/$f"
    done
    # the completions and the man page, where the shells and man look for what
    # is installed by hand; the tarball of an earlier release has none
    if [ -d "$stage/shell" ]; then
      share="$ROOT/usr/local/share"
      as_root install -d "$share/bash-completion/completions" "$share/zsh/site-functions" "$share/fish/vendor_completions.d" "$share/man/man1"
      as_root install -m 0644 "$stage/shell/ghostlane.bash" "$share/bash-completion/completions/ghostlane"
      as_root install -m 0644 "$stage/shell/_ghostlane" "$share/zsh/site-functions/_ghostlane"
      as_root install -m 0644 "$stage/shell/ghostlane.fish" "$share/fish/vendor_completions.d/ghostlane.fish"
      as_root install -m 0644 "$stage/shell/ghostlane.1" "$share/man/man1/ghostlane.1"
    fi
    # an OpenRC host (Alpine) gets the init script, pointed at the installed binary
    if command -v openrc-run >/dev/null 2>&1 && [ -f "$stage/ghostlane.openrc" ]; then
      sed 's#command=/usr/bin/ghostlane#command=/usr/local/bin/ghostlane#' "$stage/ghostlane.openrc" > "$tmp/openrc"
      as_root install -d "$ROOT/etc/init.d"
      as_root install -m 0755 "$tmp/openrc" "$ROOT/etc/init.d/ghostlane"
    fi
    if [ -z "$ROOT" ]; then
      getent group ghostlane >/dev/null 2>&1 || as_root groupadd -r ghostlane 2>/dev/null || as_root addgroup -S ghostlane
      getent passwd ghostlane >/dev/null 2>&1 || as_root useradd -r -g ghostlane -d /var/lib/ghostlane -s /sbin/nologin ghostlane 2>/dev/null \
        || as_root adduser -S -G ghostlane -h /var/lib/ghostlane -s /sbin/nologin ghostlane
    fi
    if [ "$NO_SERVICE" -eq 0 ] && [ -d "$systemd_dir" ]; then
      as_root systemctl daemon-reload
      # enabled only: the device starts it
      if [ -f "$ROOT/etc/systemd/system/ghostlane-names.service" ]; then
        as_root systemctl enable ghostlane-names.service || true
      fi
      as_root systemctl enable --now ghostlane.service || true
    elif [ "$NO_SERVICE" -eq 0 ] && [ -d "$openrc_dir" ] && [ -f "$ROOT/etc/init.d/ghostlane" ]; then
      as_root rc-update add ghostlane default || true; as_root rc-service ghostlane start || true
    fi
    ;;
esac

if [ "$FAMILY" != tar ]; then
  # The package's own script has said whether the service runs, and what to type
  # next or where its log is: a second word from here could only contradict it.
  echo "ghostlane-cli $VERSION is installed."
  exit 0
fi

# The next step, as it is typed here: the service takes commands from root and
# the group ghostlane, so whoever used sudo to install needs it again.
again="${raise:+$raise }"
if [ -z "$again" ]; then
  if [ -n "${SUDO_USER:-}" ]; then again="sudo "; elif [ -n "${DOAS_USER:-}" ]; then again="doas "; fi
fi
run=ghostlane
# sudo has a PATH of its own, on some systems without /usr/local/bin
if ! as_root sh -c 'command -v ghostlane' >/dev/null 2>&1; then run=/usr/local/bin/ghostlane; fi

# How the service does: how it is started here, whether it runs, and its log.
if [ -d "$systemd_dir" ]; then
  start="systemctl enable --now ghostlane.service"
  log="journalctl -u ghostlane -n 50"
  running() { systemctl is-active --quiet ghostlane.service; }
elif [ -d "$openrc_dir" ] && [ -f "$ROOT/etc/init.d/ghostlane" ]; then
  start="rc-service ghostlane start"
  log="tail -n 50 /var/log/ghostlane.log"
  running() { as_root rc-service ghostlane status >/dev/null 2>&1; }
else
  start="$run run"
  log=""
  running() { false; }
fi
if running; then
  echo "ghostlane is installed and running."
elif [ "$NO_SERVICE" -eq 0 ] && [ -n "$log" ]; then
  echo "ghostlane is installed, and its service did not start. Its log says why:"
  echo "  $again$log"
  exit 1
else
  echo "ghostlane is installed, and its service does not run yet. Start it first:"
  echo "  $again$start"
  if [ -z "$log" ]; then
    echo "This system has no systemd or OpenRC: leave that open and go on in another terminal,"
    echo "or have your init system run it. Run by root, it leaves root's own programs out of --tun."
  fi
fi
echo "Next, a menu that asks for your provider's link and connects:"
echo "  $again$run"
echo "or the same by commands (the first asks for the link, so that it stays out of the"
echo "shell's history and the system's log):"
echo "  $again$run add -"
echo "  $again$run connect"
