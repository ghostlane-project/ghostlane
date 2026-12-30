import test from 'node:test';
import assert from 'node:assert/strict';
import { watchPictures } from './pictures-again.mjs';

const HOME = 'https://ghostlane-project.github.io/';

/** A page with its pictures; `later` keeps what was put off, `run` does it. */
function page(...images) {
  const listeners = [];
  const put = [];
  const doc = {
    images,
    baseURI: HOME,
    addEventListener: (kind, act, down) => listeners.push([kind, act, down]),
  };
  watchPictures(doc, (act, wait) => put.push([act, wait]));
  return {
    fail(img) {
      // An error of a picture does not bubble: only a listener on the way down hears it.
      for (const [kind, act, down] of listeners) if (kind === 'error' && down === true) act({ target: img });
    },
    waits: () => put.map(([, wait]) => wait),
    run() { for (const [act] of put.splice(0)) act(); },
  };
}

const picture = (src, more) => ({ tagName: 'IMG', src, complete: true, naturalWidth: 600, ...more });

test('a picture that did not come is asked for again, each time a little later, and not for ever', () => {
  const img = picture(`${HOME}img/phone-dark-en.webp`);
  const p = page(img);
  const waits = [];
  for (let n = 1; n <= 5; n += 1) {
    p.fail(img);
    waits.push(...p.waits());
    p.run();
    if (n <= 3) assert.equal(img.src, `${HOME}img/phone-dark-en.webp?again=${n}`);
  }
  assert.equal(waits.length, 3);
  assert.ok(waits[0] < waits[1] && waits[1] < waits[2]);
  assert.equal(img.src, `${HOME}img/phone-dark-en.webp?again=3`);
});

test('one that failed before the script ran is found too; one still loading and one that came are left alone', () => {
  const failed = picture(`${HOME}img/a.webp`, { naturalWidth: 0 });
  const loading = picture(`${HOME}img/b.webp`, { complete: false, naturalWidth: 0 });
  const here = picture(`${HOME}img/c.webp`);
  const p = page(failed, loading, here);
  p.run();
  assert.equal(failed.src, `${HOME}img/a.webp?again=1`);
  assert.equal(loading.src, `${HOME}img/b.webp`);
  assert.equal(here.src, `${HOME}img/c.webp`);
});

test('only our own pictures are asked for again, and only pictures', () => {
  const foreign = picture('https://example.org/badge.svg');
  const inline = picture('data:image/png;base64,AAAA');
  const script = { tagName: 'SCRIPT', src: `${HOME}assets/main.js` };
  const p = page();
  for (const it of [foreign, inline, script]) p.fail(it);
  assert.deepEqual(p.waits(), []);
});
