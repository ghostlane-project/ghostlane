#!/usr/bin/env bash
# The CLI's installer and package scripts (cli/packaging), as the Go program's
# install_test.go held them: the tarball path installs the program, the engine
# and hev from a mirror once the signature and the checksum verify, and refuses
# a tampered sums file or tarball; --help works from a pipe; a mirror needs
# --version; the package scripts leave the service alone on an upgrade and
# stop it on a removal (systemd and OpenRC); the tarball path installs the
# OpenRC script where openrc-run exists; the completions and the man page are
# in every package and work; the next steps that are printed can be typed, once,
# and only where there is a service to take them.
#
#   scripts/p6-tests/cli-install.sh [root]     root defaults to the repository
# Needs bash, openssl, python3, tar and sh.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
pk="$root/cli/packaging"
work="$(mktemp -d)"
server_pid=""
cleanup() { [ -z "$server_pid" ] || kill "$server_pid" 2>/dev/null || true; rm -rf "$work"; }
trap cleanup EXIT
fail=0
bad() { echo "FAIL $*"; fail=1; }

# a throwaway release key
openssl genpkey -algorithm ed25519 -out "$work/key.pem" 2>/dev/null
openssl pkey -in "$work/key.pem" -pubout -out "$work/pub.pem" 2>/dev/null

# a tarball as the release makes one
stage="$work/stage"; mkdir -p "$stage"
for f in ghostlane ghostlane-engine ghostlane-hev; do
  printf '#!/bin/sh\necho %s 0.0.1\n' "$f" > "$stage/$f"; chmod 0755 "$stage/$f"
done
printf '[Unit]\nExecStart=/usr/bin/ghostlane run\n' > "$stage/ghostlane.service"
printf '#!/sbin/openrc-run\ncommand=/usr/bin/ghostlane\n' > "$stage/ghostlane.openrc"
printf '[Service]\nExecStart=/usr/bin/resolvectl dns ghostlane0 1.1.1.1\n' > "$stage/ghostlane-names.service"
for f in README.md LICENSE COPYRIGHT; do echo x > "$stage/$f"; done
cp -r "$pk/shell" "$stage/shell"
site="$work/site"; mkdir -p "$site"
tar -C "$stage" -czf "$site/ghostlane-cli-0.0.1-linux-amd64.tar.gz" .
# and a package, for a package manager that only runs its script (below)
echo x > "$site/ghostlane-cli-0.0.1-linux-amd64.deb"
( cd "$site" && sha256sum ghostlane-cli-0.0.1-linux-amd64.* > ghostlane-cli-0.0.1-SHA256SUMS )
openssl pkeyutl -sign -inkey "$work/key.pem" -rawin -in "$site/ghostlane-cli-0.0.1-SHA256SUMS" -out "$site/ghostlane-cli-0.0.1-SHA256SUMS.sig"
cp "$site/ghostlane-cli-0.0.1-SHA256SUMS" "$work/sums.good"
cp "$site/ghostlane-cli-0.0.1-linux-amd64.tar.gz" "$work/tgz.good"

python3 -I -u -m http.server 0 --bind 127.0.0.1 --directory "$site" > "$work/server.log" 2>&1 &
server_pid=$!
port=""
for _ in $(seq 100); do
  port="$(sed -n 's/.*port \([0-9]*\).*/\1/p' "$work/server.log" | head -n 1)"
  [ -n "$port" ] && break
  sleep 0.1
done
[ -n "$port" ] || { echo "FAIL the asset server did not start"; cat "$work/server.log"; exit 1; }
base="http://127.0.0.1:$port"

install_into() { # root dir, extra PATH dir, flags in place of --no-service
  local flags=("${@:3}")
  [ $# -gt 2 ] || flags=(--no-service)
  GHOSTLANE_INSTALL_ROOT="$1" GHOSTLANE_PUBKEY_FILE="$work/pub.pem" GHOSTLANE_ARCH=amd64 PATH="${2:+$2:}$PATH" \
    sh "$pk/install.sh" --version 0.0.1 --base-url "$base" --family tar "${flags[@]}" 2>&1
}

# the tarball path
r="$work/root1"; mkdir -p "$r"
out="$(install_into "$r")" || { bad "install failed: $out"; }
for f in ghostlane ghostlane-engine ghostlane-hev; do
  grep -q "echo $f" "$r/usr/local/bin/$f" 2>/dev/null || bad "$f not installed in /usr/local/bin"
done
grep -q '/usr/local/bin/ghostlane run' "$r/etc/systemd/system/ghostlane.service" 2>/dev/null || bad "the unit does not point at the installed program"
cmp -s "$stage/ghostlane-names.service" "$r/etc/systemd/system/ghostlane-names.service" || bad "the unit for names is not installed as it is in the tarball"
for pair in ghostlane.bash:bash-completion/completions/ghostlane _ghostlane:zsh/site-functions/_ghostlane \
  ghostlane.fish:fish/vendor_completions.d/ghostlane.fish ghostlane.1:man/man1/ghostlane.1; do
  cmp -s "$pk/shell/${pair%%:*}" "$r/usr/local/share/${pair#*:}" || bad "${pair%%:*} not installed as ${pair#*:}"
done

# A next step is typed as it is printed: every one is a command of the program
# a shell reads without a redirect in it, with sudo for whoever installed so.
steps() { # what printed them, "sudo " or "", its output
  local lines
  lines="$(sed -n 's/^  //p' <<<"$3")"
  [ -n "$lines" ] || { bad "$1 prints no next step: $3"; return; }
  while IFS= read -r line; do
    [[ "$line" == "$2"* && "${line#"$2"}" =~ ^(/usr/local/bin/)?ghostlane( |$) ]] || bad "$1 prints a step nobody can type here: $line"
    # what stands outside quotes
    if sed "s/'[^']*'//g" <<<"$line" | grep -q '[<>]'; then bad "$1 prints a step with a redirect in it: $line"; fi
  done <<<"$lines"
  # the link itself is not put into a command: it would stay in the history and
  # in sudo's log
  grep -q "ghostlane add -\$" <<<"$lines" || bad "$1 does not say how a link is added: $lines"
  [ "$(grep -c '^Next, ' <<<"$3")" -eq 1 ] || bad "$1 does not print the next steps once: $3"
}
# A service that does not run yet is started first.
starts_first() { # what printed it, its output
  sed -n '/^Next, /q;p' <<<"$2" | grep -q '^  .*ghostlane run$' || bad "$1 does not say first how the service is started: $2"
}
unset SUDO_USER DOAS_USER
out="$(install_into "$work/root6")"
steps install.sh "" "$out"
starts_first install.sh "$out"
steps install.sh "sudo " "$(SUDO_USER=alice install_into "$work/root7")"
# a user who can become root neither way is told so before anything is fetched
mkdir "$work/bare"; printf '#!/bin/sh\necho 1000\n' > "$work/bare/id"; chmod 0755 "$work/bare/id"
if out="$(PATH="$work/bare" /bin/sh "$pk/install.sh" --version 0.0.1 --base-url "$base" --family tar 2>&1)"; then
  bad "an install without root, sudo and doas went on"
else
  grep -q 'su -' <<<"$out" || bad "an install without root, sudo and doas does not say what to do: $out"
fi

# a tampered sums file, then a tampered tarball
sed 's/0/1/' "$work/sums.good" > "$site/ghostlane-cli-0.0.1-SHA256SUMS"
if out="$(install_into "$work/root2")"; then bad "a tampered SHA256SUMS was accepted"; else grep -q signature <<<"$out" || bad "the refusal of the sums does not say signature: $out"; fi
cp "$work/sums.good" "$site/ghostlane-cli-0.0.1-SHA256SUMS"
python3 -I - "$site/ghostlane-cli-0.0.1-linux-amd64.tar.gz" <<'PY'
import sys
p = sys.argv[1]
b = bytearray(open(p, "rb").read())
b[10] ^= 0xFF
open(p, "wb").write(b)
PY
if out="$(install_into "$work/root3")"; then bad "a tampered tarball was accepted"; else grep -q checksum <<<"$out" || bad "the refusal of the tarball does not say checksum: $out"; fi
cp "$work/tgz.good" "$site/ghostlane-cli-0.0.1-linux-amd64.tar.gz"

# the OpenRC script, where openrc-run exists
fake="$work/fakebin"; mkdir -p "$fake"
for n in openrc-run rc-update rc-service systemctl; do
  printf '#!/bin/sh\necho "%s $*" >> "%s/calls.log"\n' "$n" "$fake" > "$fake/$n"; chmod 0755 "$fake/$n"
done
r="$work/root4"; mkdir -p "$r"
out="$(install_into "$r" "$fake")" || bad "install on an OpenRC host failed: $out"
[ -x "$r/etc/init.d/ghostlane" ] || bad "no init script installed"
grep -q 'command=/usr/local/bin/ghostlane' "$r/etc/init.d/ghostlane" 2>/dev/null || bad "the init script does not point at the installed program"

# Where the service runs, the steps; where it did not start, its log and no
# step that nobody would answer.
r="$work/root8"; mkdir -p "$r/run/systemd/system"
out="$(install_into "$r" "$fake" --family tar)" || bad "install on a systemd host failed: $out"
steps "install.sh over a running service" "" "$out"
grep -q 'installed and running' <<<"$out" || bad "install.sh does not say that the service runs: $out"
grep -q 'enable --now ghostlane.service' "$fake/calls.log" || bad "install.sh did not start the service"
# the unit for names is enabled only: the device starts it
grep -q '^systemctl enable ghostlane-names.service$' "$fake/calls.log" || bad "install.sh did not enable the unit for names"
! grep -q -e 'start ghostlane-names' -e 'now ghostlane-names' "$fake/calls.log" || bad "install.sh started the unit for names"
# and a failure to enable it fails nothing
deaf="$work/deaf"; mkdir "$deaf"
printf '#!/bin/sh\ncase "$*" in *ghostlane-names*) exit 1 ;; esac\n' > "$deaf/systemctl"; chmod 0755 "$deaf/systemctl"
out="$(install_into "$r" "$deaf" --family tar)" || bad "install.sh failed when the unit for names could not be enabled: $out"
grep -q 'installed and running' <<<"$out" || bad "install.sh over a unit for names that could not be enabled: $out"
sick="$work/sick"; mkdir "$sick"
printf '#!/bin/sh\ncase "$1" in is-active|start|enable) exit 1 ;; esac\n' > "$sick/systemctl"; chmod 0755 "$sick/systemctl"
if out="$(install_into "$r" "$sick" --family tar)"; then bad "install.sh is content with a service that did not start"; fi
{ grep -q 'did not start' <<<"$out" && grep -q '^  journalctl' <<<"$out" && ! grep -q '^Next, ' <<<"$out"; } || bad "install.sh over a service that did not start: $out"

# A package's own script speaks for it: install.sh adds no second list of
# steps, and none to a service that did not start.
for d in "$fake" "$sick"; do
  printf '#!/bin/sh\nGHOSTLANE_SYSTEMD_DIR="%s" exec sh "%s/scripts/postinstall.sh"\n' "$r/run/systemd/system" "$pk" > "$d/dpkg"
  chmod 0755 "$d/dpkg"
done
out="$(install_into "$r" "$fake" --family deb)" || bad "install of a package failed: $out"
steps "install.sh with a package" "" "$out"
out="$(install_into "$r" "$sick" --family deb)" || bad "install of a package whose service did not start failed: $out"
{ grep -q 'did not start' <<<"$out" && ! grep -q '^Next, ' <<<"$out" && ! grep -q 'menu' <<<"$out"; } || bad "install.sh with a package whose service did not start: $out"

# --help from a pipe; a mirror needs --version
help="$(sh -s -- --help < "$pk/install.sh" 2>&1)" || bad "--help from a pipe failed"
grep -q -- '--base-url' <<<"$help" && grep -q -- '--version' <<<"$help" || bad "--help from a pipe prints no usage"
if out="$(GHOSTLANE_INSTALL_ROOT="$work/root5" GHOSTLANE_ARCH=amd64 sh "$pk/install.sh" --base-url http://127.0.0.1:9 --family tar --no-service 2>&1)"; then
  bad "a mirror without --version did not fail"
else
  grep -q -- '--version' <<<"$out" || bad "a mirror without --version does not say so: $out"
fi

# the package scripts
calls="$fake/calls.log"
# The scripts are run as a package manager runs them: by a process of its own
# (the inner bash), whose environment says who called it.
run_script() {
  : > "$calls"
  env GHOSTLANE_SYSTEMD_DIR="$SYSTEMD" GHOSTLANE_OPENRC_DIR="$OPENRC" GHOSTLANE_INIT_SCRIPT="$pk/openrc/ghostlane" PATH="$fake:$PATH" \
    CLEARED="${CLEARED:-}" bash -c '
      if [ -n "$CLEARED" ]; then env -i PATH="$PATH" GHOSTLANE_SYSTEMD_DIR="$GHOSTLANE_SYSTEMD_DIR" sh "$@"; else sh "$@"; fi
      exit $?' - "$pk/scripts/$1" "${@:2}" >"$work/said" 2>&1
  cat "$calls"
}
mkdir -p "$work/systemd" "$work/openrc"
# systemd host
SYSTEMD="$work/systemd" OPENRC="/nonexistent/openrc"
c="$(run_script postinstall.sh)"
steps "postinstall on systemd" "" "$(cat "$work/said")"
grep -q '^systemctl enable ghostlane-names.service$' <<<"$c" || bad "postinstall did not enable the unit for names: $c"
! grep -q -e 'start ghostlane-names' -e 'now ghostlane-names' <<<"$c" || bad "postinstall started the unit for names: $c"
mv "$fake/systemctl" "$work/systemctl"; cp "$deaf/systemctl" "$fake/systemctl"
run_script postinstall.sh >/dev/null || bad "postinstall failed when the unit for names could not be enabled"
run_script preremove.sh 0 >/dev/null || bad "preremove failed when the unit for names could not be disabled"
mv "$work/systemctl" "$fake/systemctl"
SUDO_USER=alice run_script postinstall.sh >/dev/null
steps "postinstall by sudo" "sudo " "$(cat "$work/said")"
# apk clears the environment of its scripts, and has the name in its own
DOAS_USER=alice CLEARED=1 run_script postinstall.sh >/dev/null
steps "postinstall by doas and apk" "doas " "$(cat "$work/said")"
# a service that did not start is not said to run
mv "$fake/systemctl" "$work/systemctl"
printf '#!/bin/sh\n[ "$1" != is-active ]\n' > "$fake/systemctl"; chmod 0755 "$fake/systemctl"
run_script postinstall.sh >/dev/null
{ grep -q 'did not start' "$work/said" && ! grep -q 'running' "$work/said"; } || bad "postinstall over a service that did not start: $(cat "$work/said")"
mv "$work/systemctl" "$fake/systemctl"
for arg in 1 upgrade; do
  [ -z "$(run_script preremove.sh "$arg")" ] || bad "preremove on an upgrade ($arg) touched the service"
done
for arg in 0 remove; do
  c="$(run_script preremove.sh "$arg")"
  grep -q 'stop ghostlane.service' <<<"$c" && grep -q 'disable ghostlane.service' <<<"$c" || bad "preremove on a removal ($arg) did not stop and disable: $c"
  grep -q 'disable ghostlane-names.service' <<<"$c" || bad "preremove on a removal ($arg) left the unit for names enabled: $c"
done
# OpenRC host
SYSTEMD="/nonexistent/systemd" OPENRC="$work/openrc"
c="$(run_script postinstall.sh)"
{ grep -q 'rc-update add ghostlane default' <<<"$c" && grep -q 'rc-service ghostlane restart' <<<"$c" && ! grep -q systemctl <<<"$c"; } || bad "postinstall on OpenRC: $c"
for arg in 1 upgrade; do
  [ -z "$(run_script preremove.sh "$arg")" ] || bad "preremove on an upgrade ($arg) touched the service on OpenRC"
done
c="$(run_script preremove.sh 0)"
{ grep -q 'rc-service ghostlane stop' <<<"$c" && grep -q 'rc-update del ghostlane default' <<<"$c"; } || bad "preremove on OpenRC removal: $c"

# neither: the service is run by hand
SYSTEMD="/nonexistent/systemd" OPENRC="/nonexistent/openrc"
run_script postinstall.sh >/dev/null
steps "postinstall without an init system" "" "$(cat "$work/said")"
starts_first "postinstall without an init system" "$(cat "$work/said")"
# the routers' words: no redirect in what is typed
for f in "$pk/router/openwrt-postinst.sh" "$pk/router/make-ipk.sh"; do
  if grep 'echo "Ghostlane:' "$f" | sed "s/'[^']*'//g" | grep -q '<'; then bad "$f prints a step with a redirect in it"; fi
done

# The completions and the man page: in every package of nfpm and in the
# tarball, read by their shells, and offering the program's commands. That they
# are the program's is cli/tests/shell_files.rs.
for f in "$pk"/shell/*; do
  n="$(basename "$f")"
  grep -q -e "src: packaging/shell/$n\$" -e "src: dist/$n.gz\$" "$pk/nfpm.yaml" || bad "nfpm.yaml does not install $n"
done
for p in deb rpm archlinux apk; do
  grep -A 2 'src: packaging/shell/_ghostlane$' "$pk/nfpm.yaml" | grep -q "packager: $p\$" || bad "the zsh completion is not in the $p package"
done
grep -q 'packaging/shell/ghostlane.1 > dist/ghostlane.1.gz' "$root/cli/Makefile" || bad "the Makefile does not make the page nfpm installs"
grep -q 'packaging/shell/\* $$stage/shell/' "$root/cli/Makefile" || bad "the Makefile does not put the shell files into the tarball"
offered() { # the words before the cursor, the last one being typed
  bash -c 'source "$1"; shift; COMP_WORDS=("$@"); COMP_CWORD=$(($# - 1)); _ghostlane; echo "${COMPREPLY[*]}"' - "$pk/shell/ghostlane.bash" "$@"
}
[ "$(offered ghostlane re)" = "refresh remove" ] || bad "bash offers for 're': $(offered ghostlane re)"
[ "$(offered ghostlane connect DE --t)" = "--tun" ] || bad "bash offers for 'connect DE --t': $(offered ghostlane connect DE --t)"
[ "$(offered ghostlane run --mode "")" = "tun proxy" ] || bad "bash offers for 'run --mode': $(offered ghostlane run --mode "")"
[ -z "$(offered ghostlane run --connect "")" ] || bad "bash offers something for a selector it cannot know"
[ "$(offered ghostlane status --socket "$work/said")" = "$work/said" ] || bad "bash offers no file for --socket"
if command -v zsh >/dev/null 2>&1; then zsh -n "$pk/shell/_ghostlane" || bad "zsh does not read its completion"; fi
if command -v fish >/dev/null 2>&1; then fish --no-execute "$pk/shell/ghostlane.fish" || bad "fish does not read its completion"; fi
if command -v groff >/dev/null 2>&1; then
  said="$(groff -man -Tutf8 -ww -z "$pk/shell/ghostlane.1" 2>&1)" || bad "groff does not read the man page"
  [ -z "$said" ] || bad "the man page has faults: $said"
fi

# The unit that names the tun to systemd-resolved: in every package of nfpm, in
# the tarball, verified in CI, and saying what it has to.
for p in deb rpm archlinux apk; do
  grep -A 2 'src: packaging/ghostlane-names.service$' "$pk/nfpm.yaml" | grep -q "packager: $p\$" || bad "the unit for names is not in the $p package"
done
grep -q 'cp -f .*packaging/ghostlane-names.service .*\$\$stage/' "$root/cli/Makefile" || bad "the Makefile does not put the unit for names into the tarball"
grep -q 'systemd-analyze verify .*packaging/ghostlane-names.service' "$root/.github/workflows/pr-checks.yml" || bad "CI does not verify the unit for names"
unit="$pk/ghostlane-names.service"
for want in 'BindsTo=sys-subsystem-net-devices-ghostlane0.device' 'After=sys-subsystem-net-devices-ghostlane0.device' \
  'ConditionPathIsDirectory=/run/systemd/resolve' 'Type=oneshot' 'RemainAfterExit=yes' \
  "ExecCondition=/bin/sh -c 'case \$\$(/usr/bin/systemctl is-active ghostlane.service) in active|activating|reloading) ;; *) exit 1 ;; esac'" \
  'ExecStart=/usr/bin/resolvectl dns ghostlane0 1.1.1.1' 'ExecStart=/usr/bin/resolvectl domain ghostlane0 ~.' \
  'ExecStart=/usr/bin/resolvectl default-route ghostlane0 true' 'WantedBy=sys-subsystem-net-devices-ghostlane0.device'; do
  grep -qxF -- "$want" "$unit" 2>/dev/null || bad "the unit for names lacks $want"
done

sh -n "$pk/openrc/ghostlane" || bad "the OpenRC script does not parse"
for want in '#!/sbin/openrc-run' 'supervisor=supervise-daemon' 'command=/usr/bin/ghostlane' 'command_args="run"' 'command_user="ghostlane:ghostlane"'; do
  grep -qF -- "$want" "$pk/openrc/ghostlane" || bad "the OpenRC script lacks $want"
done
exit "$fail"
