#!/usr/bin/env bash
# pack-private.sh <bench-out> <dest>
# Packs the results into one tar, encrypts it with a random key (openssl enc, AES-256-CTR) and encrypts that key with the
# public key in results.pub (RSA-OAEP, SHA-256). <dest> gets results.tar.enc, key.enc and status-summary.txt (no figures).
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
src="${1:?bench-out}"; dest="${2:?dest}"
mkdir -p "$dest"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/r"
for f in bench-results.json bench-results.md bench-evidence.md raw-runs.json sizes.json stock/stock-info.json status-summary.txt; do
  [ ! -f "$src/$f" ] || cp "$src/$f" "$tmp/r/"
done
[ ! -f "$src/work/stock/stock-info.json" ] || cp "$src/work/stock/stock-info.json" "$tmp/r/"
[ ! -d "$src/logs" ] || cp -r "$src/logs" "$tmp/r/logs"
[ ! -d "$src/evidence" ] || cp -r "$src/evidence" "$tmp/r/evidence"
tar -C "$tmp" -cf "$tmp/results.tar" r
# 32 random bytes written as 64 hex characters on one line, so that no byte of it can end the passphrase early
openssl rand -hex 32 | tr -d "\n" > "$tmp/key"
openssl enc -aes-256-ctr -pbkdf2 -salt -in "$tmp/results.tar" -out "$dest/results.tar.enc" -pass "file:$tmp/key"
openssl pkeyutl -encrypt -pubin -inkey "$here/results.pub" -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -in "$tmp/key" -out "$dest/key.enc"
[ ! -f "$src/status-summary.txt" ] || cp "$src/status-summary.txt" "$dest/status-summary.txt"
shred -u "$tmp/key" 2> /dev/null || rm -f "$tmp/key"
ls -l "$dest" | awk '{print $5, $9}' | sed '/^ *$/d' > /dev/null
echo "packed: $(basename "$dest")/results.tar.enc and key.enc"
