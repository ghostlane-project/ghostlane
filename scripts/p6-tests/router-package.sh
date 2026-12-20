#!/usr/bin/env bash
# The router package (openspec change ghostlane-router-client, tasks 2 and 3):
#
#   - make-ipk.sh turns a router tarball into an Entware .ipk: the ipkg
#     layout opkg reads (a gzipped tar of debian-binary, data.tar.gz and
#     control.tar.gz), Entware's architecture name (mipsel-3.4, aarch64-3.10),
#     the files under /opt with their modes, the config as a conffile, and the
#     same bytes from the same input; a tarball missing a file is refused;
#   - S99ghostlane starts the daemon in the router profile with the settings
#     of its config file (the state directory, the proxy, a subscription to
#     connect at start), says it runs, and stops it; a daemon that dies at
#     once is reported with its log;
#   - release.yml's router legs build both architectures, run K1 on every
#     router asset (the UPX engine unpacked first), run the programs under
#     qemu-user, make the .ipk from the tarball, and sign only in a signed run;
#   - the router scripts parse and shellcheck has nothing to say.
#
#   scripts/p6-tests/router-package.sh [root]    root defaults to the repository
# Needs bash, tar, gzip, python3 and sh; shellcheck when it is installed.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
pk="$root/cli/packaging/router"
work="$(mktemp -d)"
cleanup() {
  [ ! -f "$work/prefix/run.pid" ] || kill "$(cat "$work/prefix/run.pid")" 2>/dev/null || true
  rm -rf "$work"
}
trap cleanup EXIT
fail=0
bad() { echo "FAIL $*"; fail=1; }
ok() { echo "ok   $*"; }

# --- a router tarball as build-router.sh makes one -------------------------
stage="$work/stage"
mkdir -p "$stage"
for f in ghostlane ghostlane-engine; do
  printf '#!/bin/sh\necho %s 0.0.1\n' "$f" > "$stage/$f"
  chmod 0755 "$stage/$f"
done
cp "$pk/S99ghostlane" "$pk/ghostlane.conf" "$stage/"
echo "# guide" > "$stage/routers.md"
echo "licence" > "$stage/LICENSE"
echo "copyright" > "$stage/COPYRIGHT"
tar -C "$stage" -czf "$work/ghostlane-cli-1.0.900-router-mipsel.tar.gz" .
cp "$work/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/ghostlane-cli-1.0.900-router-aarch64.tar.gz"

# --- the .ipk ----------------------------------------------------------------
for arch in mipsel aarch64; do
  case "$arch" in mipsel) want=mipsel-3.4 ;; aarch64) want=aarch64-3.10 ;; esac
  SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" "$arch" "$work/ghostlane-cli-1.0.900-router-$arch.tar.gz" "$work/out" > /dev/null
  ipk="$work/out/ghostlane-cli-1.0.900-router-$arch.ipk"
  [ -s "$ipk" ] || { bad "$arch: make-ipk.sh wrote no $ipk"; continue; }
  if python3 -I - "$ipk" "$want" <<'PY'
import io, sys, tarfile
ipk, want = sys.argv[1:3]
outer = tarfile.open(ipk, "r:gz")
names = outer.getnames()
assert names == ["./debian-binary", "./data.tar.gz", "./control.tar.gz"], names
assert outer.extractfile("./debian-binary").read() == b"2.0\n"
control = tarfile.open(fileobj=io.BytesIO(outer.extractfile("./control.tar.gz").read()), mode="r:gz")
text = control.extractfile("./control").read().decode()
fields = dict(line.split(": ", 1) for line in text.splitlines() if ": " in line and not line.startswith(" "))
assert fields["Package"] == "ghostlane", fields
assert fields["Version"] == "1.0.900-1", fields
assert fields["Architecture"] == want, fields
assert control.extractfile("./conffiles").read() == b"/opt/etc/ghostlane/ghostlane.conf\n"
for script in ("./postinst", "./prerm"):
    assert control.getmember(script).mode & 0o111, script
data = tarfile.open(fileobj=io.BytesIO(outer.extractfile("./data.tar.gz").read()), mode="r:gz")
modes = {m.name: (m.mode & 0o7777, m.uid, m.gid) for m in data.getmembers() if m.isfile()}
want_files = {
    "./opt/bin/ghostlane": 0o755,
    "./opt/bin/ghostlane-engine": 0o755,
    "./opt/etc/init.d/S99ghostlane": 0o755,
    "./opt/etc/ghostlane/ghostlane.conf": 0o600,
    "./opt/share/doc/ghostlane/routers.md": 0o644,
    "./opt/share/doc/ghostlane/LICENSE": 0o644,
    "./opt/share/doc/ghostlane/COPYRIGHT": 0o644,
}
assert set(modes) == set(want_files), sorted(modes)
for name, mode in want_files.items():
    assert modes[name] == (mode, 0, 0), (name, oct(modes[name][0]), modes[name][1:])
PY
  then ok "$arch: the .ipk is opkg's layout, $want, files under /opt with their modes, the config a conffile"; else bad "$arch: the .ipk's layout"; fi
  cp "$ipk" "$work/first.ipk"
  SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" "$arch" "$work/ghostlane-cli-1.0.900-router-$arch.tar.gz" "$work/out" > /dev/null
  if cmp -s "$ipk" "$work/first.ipk"; then ok "$arch: the same input makes the same .ipk"; else bad "$arch: two runs made two different .ipk files"; fi
done
mkdir -p "$work/short"
tar -C "$stage" -czf "$work/short/ghostlane-cli-1.0.900-router-mipsel.tar.gz" ./ghostlane ./S99ghostlane
if bash "$pk/make-ipk.sh" mipsel "$work/short/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/short" > "$work/short.log" 2>&1; then
  bad "a tarball without the engine made a package"
elif grep -q "has no ghostlane-engine" "$work/short.log"; then ok "a tarball without the engine is refused, by name"; else bad "the refusal does not name the missing file: $(cat "$work/short.log")"; fi
if bash "$pk/make-ipk.sh" mips "$work/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/x" > /dev/null 2>&1; then
  bad "an unknown architecture made a package"
else ok "an unknown architecture is refused"; fi

# --- the init script -------------------------------------------------------
# A fake daemon: records its environment and arguments, then waits; `status`
# answers like the program.
prefix="$work/prefix"
mkdir -p "$prefix/bin" "$prefix/etc/ghostlane"
cat > "$prefix/bin/ghostlane" <<EOF
#!/bin/sh
if [ "\$1" = status ]; then echo "State:     up"; exit 0; fi
{ echo "args=\$*"; env | grep '^GHOSTLANE_' | sort; } > "$prefix/started"
[ -f "$prefix/die" ] && { echo "control socket: address in use" >&2; exit 1; }
exec sleep 300
EOF
chmod 0755 "$prefix/bin/ghostlane"
cat > "$prefix/etc/ghostlane/ghostlane.conf" <<EOF
GHOSTLANE_STATE_DIR=$prefix/state
GHOSTLANE_PROXY_LISTEN=192.168.1.1
GHOSTLANE_PROXY_PORT=1081
GHOSTLANE_PROXY_USER=u
GHOSTLANE_PROXY_PASS=p
GHOSTLANE_SUBSCRIPTION=https://sub.example/sub/a
GHOSTLANE_CONNECT=DE
GHOSTLANE_LOG=$prefix/log/ghostlane.log
EOF
init() { GHOSTLANE_PREFIX="$prefix" GHOSTLANE_PIDFILE="$prefix/run.pid" sh "$pk/S99ghostlane" "$@"; }
if init start > "$work/start.out" 2>&1; then ok "start: $(head -n 1 "$work/start.out")"; else bad "start failed: $(cat "$work/start.out")"; fi
for _ in 1 2 3 4 5; do [ -f "$prefix/started" ] && break; sleep 1; done
if [ -f "$prefix/started" ]; then
  if grep -qx "args=run --connect DE --mode proxy" "$prefix/started" &&
    grep -qx "GHOSTLANE_SUBSCRIPTION=https://sub.example/sub/a" "$prefix/started"; then
    ok "the daemon runs with the config's selection, in proxy mode, and its subscription in the environment, not on the command line"
  else bad "the daemon's arguments: $(head -n 1 "$prefix/started")"; fi
  for want in GHOSTLANE_PROFILE=router "GHOSTLANE_STATE_DIR=$prefix/state" GHOSTLANE_PROXY_LISTEN=192.168.1.1 \
    GHOSTLANE_PROXY_PORT=1081 GHOSTLANE_PROXY_USER=u GHOSTLANE_PROXY_PASS=p; do
    grep -qx "$want" "$prefix/started" || bad "the daemon's environment has no $want"
  done
  ok "the daemon's environment: the router profile, the state directory and the proxy of the config"
  if [ "$(stat -c %a "$prefix/state")" = 700 ]; then ok "the state directory is the owner's alone"; else bad "the state directory is $(stat -c %a "$prefix/state")"; fi
else
  bad "the daemon was not started"
fi
if init status > "$work/status.out" 2>&1 && grep -q "is running" "$work/status.out" && grep -q "State:     up" "$work/status.out"; then
  ok "status: running, and the program's status"
else bad "status: $(cat "$work/status.out")"; fi
if init start > "$work/again.out" 2>&1 && grep -q "already running" "$work/again.out"; then
  ok "a second start starts no second daemon"
else bad "second start: $(cat "$work/again.out")"; fi
pid="$(cat "$prefix/run.pid")"
init stop > /dev/null 2>&1
if kill -0 "$pid" 2>/dev/null; then bad "stop left the daemon running"; else ok "stop ends the daemon"; fi
if [ ! -f "$prefix/run.pid" ]; then ok "stop removes the pid file"; else bad "stop left the pid file"; fi
if init status > /dev/null 2>&1; then bad "status of a stopped daemon exits 0"; else ok "status of a stopped daemon exits non-zero"; fi
touch "$prefix/die"
if init start > "$work/die.out" 2>&1; then bad "a daemon that died at once was reported as started"; else
  if grep -q "address in use" "$work/die.out"; then
    ok "a daemon that dies at once is reported with the end of its log"
  else bad "the failed start says: $(cat "$work/die.out")"; fi
fi
rm -f "$prefix/die"

# --- release.yml's router legs ---------------------------------------------
release="$root/.github/workflows/release.yml"
job=$(awk '/^  build-cli-router:/{p=1;print;next} /^  [a-z][a-z0-9_-]*:/{if(p)exit} p' "$release")
if [ -z "$job" ]; then
  bad "release.yml has no build-cli-router job"
else
  for arch in mipsel aarch64; do grep -q "arch: $arch" <<<"$job" || bad "build-cli-router has no $arch leg"; done
  grep -q 'build-ghostlane-router.sh' <<<"$job" || bad "build-cli-router builds no router engine"
  grep -q 'build-router.sh' <<<"$job" || bad "build-cli-router builds no router package"
  grep -q 'check-no-go.sh' <<<"$job" || bad "build-cli-router does not run K1 on the router assets"
  grep -Eq 'upx( -q)? -d' <<<"$job" || bad "build-cli-router runs K1 on the packed engine without unpacking it"
  grep -q 'qemu-' <<<"$job" || bad "build-cli-router runs nothing under qemu-user"
  grep -q "needs.plan.outputs.cli == 'true'" <<<"$job" || bad "build-cli-router does not follow the plan's cli choice"
  awk '/^  publish-nightly:/{p=1} p&&/^    needs:/{n=1} n&&/^      - /{print} n&&/^    [a-z]/&&!/^    needs:/{exit}' "$release" | grep -q 'build-cli-router' ||
    bad "publish-nightly does not wait for build-cli-router"
  ok "release.yml's build-cli-router: both legs, the engine, the package, K1 (UPX unpacked), qemu, the plan"
fi

# --- the scripts parse; shellcheck, when it is here ------------------------
for f in "$pk/build-router.sh" "$pk/make-ipk.sh" "$root/scripts/build-ghostlane-router.sh"; do
  bash -n "$f" || bad "$f does not parse"
done
sh -n "$pk/S99ghostlane" || bad "S99ghostlane does not parse"
sh -n "$pk/install-upx.sh" || bad "install-upx.sh does not parse"
if command -v shellcheck > /dev/null; then
  shellcheck -x "$pk/build-router.sh" "$pk/make-ipk.sh" "$root/scripts/build-ghostlane-router.sh" "$0" || bad "shellcheck: the router scripts"
  shellcheck -s sh "$pk/S99ghostlane" "$pk/install-upx.sh" "$pk/ghostlane.conf" || bad "shellcheck: the init script, the config"
  ok "shellcheck: nothing to say"
fi

# --- the external module's program, when the tarball carries it ----------------
# beside the engine in the Entware and the OpenWrt ipk; the plain tarball above makes
# packages without it (checked by the cases before this one).
stage_ext="$work/stage-ext"
cp -r "$stage" "$stage_ext"
printf '#!/bin/sh\necho module\n' > "$stage_ext/ghostlane-ext"
chmod 0755 "$stage_ext/ghostlane-ext"
tar -C "$stage_ext" -czf "$work/ext-router-mipsel.tar.gz" .
mkdir -p "$work/tb-ext"
cp "$work/ext-router-mipsel.tar.gz" "$work/tb-ext/ghostlane-cli-1.0.900-router-mipsel.tar.gz"
SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" mipsel "$work/tb-ext/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/out-ext" > /dev/null
SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" mipsel "$work/tb-ext/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/out-ext" openwrt > /dev/null
for flavour in entware openwrt; do
  if [ "$flavour" = entware ]; then ipks=("$work"/out-ext/ghostlane-cli-1.0.900-router-mipsel.ipk); want=opt/bin/ghostlane-ext
  else ipks=("$work"/out-ext/ghostlane_1.0.900_*.ipk); want=usr/bin/ghostlane-ext; fi
  if bash "$root/scripts/ext-module.sh" check-files true ghostlane-ext "${ipks[0]}" > /dev/null 2>&1; then
    ok "the $flavour .ipk of a tarball with the external module's program carries $want"
  else bad "the $flavour .ipk lost the external module's program"; fi
done
if bash "$root/scripts/ext-module.sh" check-files false ghostlane-ext "$work/out/ghostlane-cli-1.0.900-router-mipsel.ipk" > /dev/null 2>&1; then
  ok "the .ipk of a tarball without it holds no such file"
else bad "the plain .ipk holds the external module's program"; fi

if [ "$fail" != 0 ]; then
  echo "router-package: FAILED"
  exit 1
fi
echo "router-package: all passed"
