#!/usr/bin/env bash
# The OpenWrt packages of the router client (openspec change
# ghostlane-router-client, task 3.2), made offline from a stub router tarball:
#
#   - make-ipk.sh <arch> <tarball> <out> openwrt writes one .ipk per OpenWrt
#     architecture name (opkg installs a package only when its Architecture is
#     in the device's list): ghostlane_<version>_<name>.ipk. The outer archive
#     is a gzipped tar of debian-binary, data.tar.gz, control.tar.gz; the
#     control file names the package, the version and the architecture and
#     depends on nothing; the config is a conffile; the files sit under /usr/bin,
#     /etc/init.d and /etc/ghostlane with their modes;
#   - make-apk.sh makes the same for apk-tools 3 (the ADB format, `apk mkpkg`),
#     with the scripts post-install, post-upgrade and pre-deinstall;
#   - the procd init script has the lines procd needs, mirrors what S99ghostlane
#     starts (the arguments, the environment), and parses;
#   - release.yml's build-cli-router makes, checks and uploads them, and
#     installs each into an OpenWrt root filesystem under qemu-user.
#
#   scripts/p6-tests/openwrt-package.sh [root]    root defaults to the repository
# Needs bash, tar, gzip, python3 and sh. The .apk half needs apk-tools 3:
# APK=<path>, or `apk` on PATH, or the pinned static one (install-apk-tools.sh,
# needs the network); OPENWRT_REQUIRE_APK=1 makes a missing one a failure.
# shellcheck disable=SC2015,SC2012,SC2013 # file names here are our own and have no spaces
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
pk="$root/cli/packaging/router"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
fail=0
bad() { echo "FAIL $*"; fail=1; }
ok() { echo "ok   $*"; }

IPK_ARCHES_MIPSEL="mipsel_24kc mipsel_74kc"
IPK_ARCHES_AARCH64="aarch64_cortex-a53 aarch64_cortex-a72 aarch64_cortex-a76 aarch64_generic"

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
for arch in mipsel aarch64; do
  tar -C "$stage" -czf "$work/ghostlane-cli-1.0.900-router-$arch.tar.gz" .
done

arches_of() { case "$1" in mipsel) echo "$IPK_ARCHES_MIPSEL" ;; aarch64) echo "$IPK_ARCHES_AARCH64" ;; esac; }

# --- the procd init script ---------------------------------------------------
init="$pk/ghostlane.procd"
if [ ! -f "$init" ]; then
  bad "no $init"
else
  for want in '^#!/bin/sh /etc/rc.common' '^USE_PROCD=1' '^START=99' '^STOP=' 'procd_open_instance' \
    'procd_set_param command' 'procd_set_param respawn' 'procd_set_param stdout 1' 'procd_set_param stderr 1' \
    'procd_set_param file' 'procd_close_instance' '^reload_service' 'GHOSTLANE_PROFILE=router' \
    '/usr/bin/ghostlane' '/etc/ghostlane/ghostlane.conf' '--connect' '--mode proxy' 'chmod 700'; do
    grep -Eq -- "$want" "$init" || bad "the procd script has no line for: $want"
  done
  sh -n "$init" || bad "the procd script does not parse"
  # what S99ghostlane exports must reach the daemon too
  for v in GHOSTLANE_STATE_DIR GHOSTLANE_PROXY_LISTEN GHOSTLANE_PROXY_PORT GHOSTLANE_PROXY_USER GHOSTLANE_PROXY_PASS \
    GHOSTLANE_SUBSCRIPTION; do
    grep -q "$v" "$init" || bad "the procd script does not pass $v"
  done
  ok "the procd script: rc.common, USE_PROCD, START=99, command, respawn, log, file, reload, the S99 arguments and environment"
fi
oc="$pk/ghostlane.openwrt.conf"
if [ -f "$oc" ]; then
  for v in $(sed -n 's/^\(GHOSTLANE_[A-Z_]*\)=.*/\1/p' "$pk/ghostlane.conf" | grep -v '^GHOSTLANE_LOG$'); do
    grep -q "^$v=" "$oc" || bad "the OpenWrt config has no $v"
  done
  grep -q '/opt' "$oc" && bad "the OpenWrt config names /opt"
  grep -q '^GHOSTLANE_STATE_DIR=/etc/ghostlane$' "$oc" || bad "the OpenWrt config's state directory is not /etc/ghostlane"
  ok "the OpenWrt config: the same settings as the Entware one, under /etc"
else bad "no $oc"; fi

# --- the .ipk ----------------------------------------------------------------
for cpu in mipsel aarch64; do
  tb="$work/ghostlane-cli-1.0.900-router-$cpu.tar.gz"
  rm -rf "$work/out-$cpu"
  if ! SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" "$cpu" "$tb" "$work/out-$cpu" openwrt > "$work/ipk-$cpu.log" 2>&1; then
    bad "$cpu: make-ipk.sh openwrt failed: $(cat "$work/ipk-$cpu.log")"
    continue
  fi
  got="$(cd "$work/out-$cpu" && ls | sort | tr '\n' ' ')"
  want="$(for a in $(arches_of "$cpu"); do echo "ghostlane_1.0.900_$a.ipk"; done | sort | tr '\n' ' ')"
  if [ "$got" = "$want" ]; then ok "$cpu: one .ipk per architecture name: $got"; else bad "$cpu: files are '$got', want '$want'"; fi
  for a in $(arches_of "$cpu"); do
    ipk="$work/out-$cpu/ghostlane_1.0.900_$a.ipk"
    [ -s "$ipk" ] || continue
    if python3 -I - "$ipk" "$a" <<'PY'
import io, sys, tarfile
ipk, want = sys.argv[1:3]
outer = tarfile.open(ipk, "r:gz")
names = outer.getnames()
assert names == ["./debian-binary", "./data.tar.gz", "./control.tar.gz"], names
assert outer.extractfile("./debian-binary").read() == b"2.0\n"
control = tarfile.open(fileobj=io.BytesIO(outer.extractfile("./control.tar.gz").read()), mode="r:gz")
assert sorted(n for n in control.getnames() if n != ".") == ["./conffiles", "./control", "./postinst", "./prerm"], control.getnames()
text = control.extractfile("./control").read().decode()
fields = dict(line.split(": ", 1) for line in text.splitlines() if ": " in line and not line.startswith(" "))
assert fields["Package"] == "ghostlane", fields
assert fields["Version"] == "1.0.900-r1", fields
assert fields["Architecture"] == want, fields
assert fields.get("Depends", "").strip() == "", fields
assert int(fields["Installed-Size"]) > 0, fields
assert control.extractfile("./conffiles").read() == b"/etc/ghostlane/ghostlane.conf\n"
for script in ("./postinst", "./prerm"):
    m = control.getmember(script)
    assert m.mode & 0o755 == 0o755 and m.uid == 0 and m.gid == 0, (script, oct(m.mode))
post = control.extractfile("./postinst").read().decode()
pre = control.extractfile("./prerm").read().decode()
assert post.startswith("#!/bin/sh\n") and pre.startswith("#!/bin/sh\n")
assert "IPKG_INSTROOT" in post and "enable" in post, post
assert "IPKG_INSTROOT" in pre and "stop" in pre and "disable" in pre, pre
data = tarfile.open(fileobj=io.BytesIO(outer.extractfile("./data.tar.gz").read()), mode="r:gz")
modes = {m.name: (m.mode & 0o7777, m.uid, m.gid) for m in data.getmembers() if m.isfile()}
want_files = {
    "./usr/bin/ghostlane": 0o755,
    "./usr/bin/ghostlane-engine": 0o755,
    "./etc/init.d/ghostlane": 0o755,
    "./etc/ghostlane/ghostlane.conf": 0o600,
    "./usr/share/doc/ghostlane/routers.md": 0o644,
    "./usr/share/doc/ghostlane/LICENSE": 0o644,
    "./usr/share/doc/ghostlane/COPYRIGHT": 0o644,
}
assert set(modes) == set(want_files), sorted(modes)
for name, mode in want_files.items():
    assert modes[name] == (mode, 0, 0), (name, oct(modes[name][0]), modes[name][1:])
assert not [m for m in data.getmembers() if m.name.startswith("./opt")], "something under /opt"
conf = data.extractfile("./etc/ghostlane/ghostlane.conf").read().decode()
assert "GHOSTLANE_STATE_DIR=/etc/ghostlane" in conf
PY
    then ok "$a: opkg's layout, Architecture $a, no Depends, conffile, scripts, files under /usr and /etc with their modes"; else bad "$a: the .ipk's layout"; fi
  done
  first="$work/out-$cpu/ghostlane_1.0.900_$(arches_of "$cpu" | cut -d' ' -f1).ipk"
  cp "$first" "$work/first.ipk"
  SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" "$cpu" "$tb" "$work/out-$cpu" openwrt > /dev/null
  if cmp -s "$first" "$work/first.ipk"; then ok "$cpu: the same input makes the same .ipk"; else bad "$cpu: two runs made two different .ipk files"; fi
done
# the Entware package is still what it was
SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-ipk.sh" mipsel "$work/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/entware" > /dev/null
if [ "$(ls "$work/entware")" = "ghostlane-cli-1.0.900-router-mipsel.ipk" ]; then ok "without the flavour, make-ipk.sh still makes the Entware package only"; else bad "the Entware package's name changed: $(ls "$work/entware")"; fi
if bash "$pk/make-ipk.sh" mipsel "$work/ghostlane-cli-1.0.900-router-mipsel.tar.gz" "$work/x" plan9 > /dev/null 2>&1; then
  bad "an unknown flavour made a package"
else ok "an unknown flavour is refused"; fi

# --- the .apk ----------------------------------------------------------------
apk="${APK:-}"
[ -n "$apk" ] || apk="$(command -v apk || true)"
if [ -z "$apk" ] && sh "$pk/install-apk-tools.sh" "$work/apk-tools" > "$work/apk-install.log" 2>&1; then apk="$work/apk-tools/apk"; fi
if [ -n "$apk" ] && ! "$apk" --version 2>/dev/null | grep -q '^apk-tools 3'; then apk=""; fi
if [ -z "$apk" ]; then
  if [ "${OPENWRT_REQUIRE_APK:-}" = 1 ]; then bad "no apk-tools 3 to make the .apk with"; else echo "skip the .apk half: no apk-tools 3 (APK=<path> or the network for install-apk-tools.sh)"; fi
else
  for cpu in mipsel aarch64; do
    tb="$work/ghostlane-cli-1.0.900-router-$cpu.tar.gz"
    rm -rf "$work/apk-$cpu"
    if ! APK="$apk" SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-apk.sh" "$cpu" "$tb" "$work/apk-$cpu" > "$work/apk-$cpu.log" 2>&1; then
      bad "$cpu: make-apk.sh failed: $(cat "$work/apk-$cpu.log")"
      continue
    fi
    got="$(cd "$work/apk-$cpu" && ls | sort | tr '\n' ' ')"
    want="$(for a in $(arches_of "$cpu"); do echo "ghostlane_1.0.900_$a.apk"; done | sort | tr '\n' ' ')"
    if [ "$got" = "$want" ]; then ok "$cpu: one .apk per architecture name: $got"; else bad "$cpu: files are '$got', want '$want'"; fi
    for a in $(arches_of "$cpu"); do
      f="$work/apk-$cpu/ghostlane_1.0.900_$a.apk"
      [ -s "$f" ] || continue
      # ADB, not Alpine's v2 tarball: the file starts with the magic "ADB"
      if [ "$(head -c 3 "$f")" != "ADB" ]; then bad "$a: the .apk is not in the ADB format"; continue; fi
      "$apk" adbdump "$f" > "$work/dump.txt" 2>&1 || { bad "$a: apk adbdump cannot read the file"; continue; }
      d="$work/dump.txt"
      grep -q '^  name: ghostlane$' "$d" && grep -q '^  version: 1.0.900-r1$' "$d" && grep -q "^  arch: $a\$" "$d" || bad "$a: name, version or arch is wrong"
      grep -q '^  depends' "$d" && bad "$a: the .apk depends on something"
      for s in post-install post-upgrade pre-deinstall; do grep -q "^  $s: |" "$d" || grep -q "$s" "$d" || bad "$a: no $s script"; done
      for p in usr/bin/ghostlane usr/bin/ghostlane-engine etc/init.d/ghostlane etc/ghostlane/ghostlane.conf; do
        n="$(basename "$p")"
        grep -q "name: $n\$" "$d" || bad "$a: no $p"
      done
      # root owns every entry, and the init script and programs are executable
      if grep -E '^ *user: ' "$d" | grep -vq 'user: root'; then bad "$a: an entry is not owned by root"; fi
      python3 -I - "$d" <<'PY' || bad "$a: modes in the .apk"
import re, sys
text = open(sys.argv[1]).read()
def mode_of(name):
    m = re.search(r"- name: %s\n    acl:\n      mode: (\d+)" % re.escape(name), text) or re.search(r"- name: %s\n        acl:\n          mode: (\d+)" % re.escape(name), text)
    return m.group(1) if m else None
for name, want in (("ghostlane", "0755"), ("ghostlane-engine", "0755"), ("ghostlane.conf", "0600")):
    assert mode_of(name) == want, (name, mode_of(name))
PY
    done
    ok "$cpu: the .apk files are ADB, with name, version, arch, scripts and files"
  done
  first="$work/apk-aarch64/ghostlane_1.0.900_aarch64_generic.apk"
  cp "$first" "$work/first.apk"
  APK="$apk" SOURCE_DATE_EPOCH=1764288000 bash "$pk/make-apk.sh" aarch64 "$work/ghostlane-cli-1.0.900-router-aarch64.tar.gz" "$work/apk-aarch64" > /dev/null
  if cmp -s "$first" "$work/first.apk"; then ok "the same input makes the same .apk"; else bad "two runs made two different .apk files"; fi
fi

# --- the scripts parse -------------------------------------------------------
for f in "$pk/make-ipk.sh" "$pk/make-apk.sh" "$pk/openwrt-common.sh" "$pk/openwrt-check.sh"; do
  bash -n "$f" || bad "$f does not parse"
done
for f in "$pk/openwrt-postinst.sh" "$pk/openwrt-prerm.sh" "$pk/install-apk-tools.sh"; do
  sh -n "$f" || bad "$f does not parse"
done
if command -v shellcheck > /dev/null; then
  shellcheck -x "$pk/make-ipk.sh" "$pk/make-apk.sh" "$pk/openwrt-common.sh" "$pk/openwrt-check.sh" "$0" || bad "shellcheck: the bash scripts"
  shellcheck -s sh "$pk/openwrt-postinst.sh" "$pk/openwrt-prerm.sh" "$pk/install-apk-tools.sh" "$pk/ghostlane.openwrt.conf" || bad "shellcheck: the sh scripts"
  ok "shellcheck: nothing to say"
fi

# --- release.yml -------------------------------------------------------------
release="$root/.github/workflows/release.yml"
job=$(awk '/^  build-cli-router:/{p=1;print;next} /^  [a-z][a-z0-9_-]*:/{if(p)exit} p' "$release")
if [ -z "$job" ]; then
  bad "release.yml has no build-cli-router job"
else
  grep -q 'make-apk.sh' "$pk/build-router.sh" || bad "build-router.sh makes no .apk"
  grep -q 'make-ipk.sh.*openwrt' "$pk/build-router.sh" || bad "build-router.sh makes no OpenWrt .ipk"
  grep -q 'ghostlane_' <<<"$job" || bad "build-cli-router does not name the OpenWrt packages (sums, K1)"
  grep -q 'openwrt-check.sh' <<<"$job" || bad "build-cli-router installs the packages into no OpenWrt root filesystem"
  grep -q 'install-apk-tools.sh' <<<"$job" || bad "build-cli-router does not install apk-tools"
  grep -q 'ghostlane_\*' <<<"$job" || bad "build-cli-router uploads no ghostlane_<version>_<arch> asset"
  grep -q 'ghostlane_\*\.ipk\|ghostlane_\*' <<<"$job" && ok "release.yml's build-cli-router makes, checks (qemu rootfs) and uploads the OpenWrt packages"
fi

if [ "$fail" != 0 ]; then
  echo "openwrt-package: FAILED"
  exit 1
fi
echo "openwrt-package: all passed"
