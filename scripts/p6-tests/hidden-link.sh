#!/usr/bin/env bash
# The programs a provider copies from docs/providers/ to hide its links
# (`ghostlane://crypt2/…`) make links that open: each hides one address for a key
# pair made here, and what it made is opened by Node's own crypto, by the form
# HiddenLinks.kt reads. And the public key they carry is the one the guide
# prints and the app was built for.
#
#   scripts/p6-tests/hidden-link.sh
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec node - "$root" <<'JS'
const c = require('node:crypto'), fs = require('node:fs'), { execFileSync } = require('node:child_process');
const root = process.argv[2], b64 = (b) => b.toString('base64');
const read = (f) => fs.readFileSync(`${root}/${f}`, 'utf8');
const files = ['sharedUI/src/commonMain/kotlin/org/olcbox/app/crypt/HiddenLinks.kt', 'docs/providers/hide-link.php', 'docs/providers/hide-link.py', 'docs/site/en/providers/encrypted.md'];
const keys = files.map((f) => (read(f).match(/[A-Za-z0-9+/]{43}=/g) || []).join());
if (new Set(keys).size !== 1 || !/^[^,]{44}$/.test(keys[0])) throw new Error(`not one public key: ${files.map((f, i) => `${f}: ${keys[i]}`).join('; ')}`);

const pair = c.generateKeyPairSync('x25519'), own = Buffer.from(pair.publicKey.export({ format: 'jwk' }).x, 'base64url');
const sha = (label, secret) => c.createHash('sha256').update(label).update(secret).digest();
function open(link) {
  const raw = Buffer.from(link.replace(/^ghostlane:\/\/crypt2\//, ''), 'base64url'), theirs = raw.subarray(0, 32);
  const publicKey = c.createPublicKey({ format: 'jwk', key: { kty: 'OKP', crv: 'X25519', x: theirs.toString('base64url') } });
  const secret = Buffer.concat([c.diffieHellman({ privateKey: pair.privateKey, publicKey }), theirs, own]);
  const body = raw.subarray(32, -32), tag = c.createHmac('sha256', sha('ghostlane-crypt2-mac', secret)).update(body).digest();
  if (!tag.equals(raw.subarray(-32))) throw new Error('the tag is another one');
  const aes = c.createDecipheriv('aes-256-cbc', sha('ghostlane-crypt2-enc', secret), body.subarray(0, 16));
  return Buffer.concat([aes.update(body.subarray(16)), aes.final()]).toString();
}
const address = 'https://sub.example.com/s/abc?name=%D0%AF&x=1';
const makers = {
  php: ['php', ['-r', 'require $argv[1]; echo ghostlane_hide_link($argv[2], $argv[3]);', `${root}/docs/providers/hide-link.php`, address, b64(own)]],
  python: ['python3', ['-c', 'import runpy, sys; print(runpy.run_path(sys.argv[1])["hide_link"](sys.argv[2], sys.argv[3]))', `${root}/docs/providers/hide-link.py`, address, b64(own)]],
};
for (const [name, [program, args]] of Object.entries(makers)) {
  if (process.env.HIDDEN_LINK_ONLY && process.env.HIDDEN_LINK_ONLY !== name) continue;
  const link = execFileSync(program, args, { encoding: 'utf8' }).trim();
  if (!/^ghostlane:\/\/crypt2\/[A-Za-z0-9_-]+$/.test(link)) throw new Error(`${name}: not a link: ${link}`);
  if (open(link) !== address) throw new Error(`${name}: opens as ${open(link)}`);
  console.log(`${name}: ok, ${link.length} characters`);
}
JS
