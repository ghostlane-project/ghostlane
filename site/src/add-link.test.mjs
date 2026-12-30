import assert from 'node:assert/strict';
import test from 'node:test';
import { addLink } from './add-link.mjs';

const LIST = 'https://sub.example.com/abc?token=a%2Bb&x=1';

test('a list goes to the app whole, written as it is or percent-encoded', () => {
  const open = `ghostlane://add/${encodeURIComponent(LIST)}`;
  assert.deepEqual(addLink(`#${LIST}`), { text: LIST, open, host: 'sub.example.com' });
  assert.deepEqual(addLink(`#${encodeURIComponent(LIST)}`), { text: LIST, open, host: 'sub.example.com' });
});

test('one server and an encrypted link go the same way, with no host to show', () => {
  const server = 'vless://id@203.0.113.9:443?security=reality#DE%20%C2%B7%20XHTTP';
  assert.deepEqual(addLink(`#${server}`), { text: server, open: `ghostlane://add/${encodeURIComponent(server)}`, host: null });
  const hidden = 'ghostlane://crypt2/abc_-123';
  assert.deepEqual(addLink(`#${hidden}`), { text: hidden, open: hidden, host: null });
});

test('anything else is no link: nothing, a word, a script, a broken escape, an address with a space', () => {
  for (const hash of ['', '#', '#top', '#javascript:alert(1)', '#javascript%3Aalert(1)', '#data:text/html,x', '#%E0%A4%A', '#https://', '#https://a b', '#file:///etc/passwd']) {
    assert.equal(addLink(hash), null, hash);
  }
});
