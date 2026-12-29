import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { alerts, collect, firstPoints, links, releaseVersions, treeSource } from './collect.mjs';

function scratch(files) {
  const repo = fs.mkdtempSync(path.join(os.tmpdir(), 'collect-'));
  const put = (name, text) => {
    fs.mkdirSync(path.dirname(path.join(repo, name)), { recursive: true });
    fs.writeFileSync(path.join(repo, name), text);
  };
  for (const [name, text] of Object.entries(files)) put(name, text);
  const git = (...args) => execFileSync('git', ['-C', repo, '-c', 'user.name=t', '-c', 'user.email=t@example.com', ...args],
    { stdio: 'ignore' });
  git('init', '-q');
  const commit = (tag) => {
    git('add', '-A');
    git('commit', '-q', '-m', 'x', '--allow-empty');
    if (tag) git('tag', tag);
  };
  return { repo, put, commit, site: path.join(repo, 'site') };
}

const DOCS = {
  'docs/privacy.md': '# Privacy\n\n[Read me](../README.md)\n',
  'README.md': 'x',
  'docs/site/en/guide/_order.json': '["install", "add"]',
  'docs/site/en/guide/add.md': '# Add\n',
  'docs/site/en/guide/install.md': '# Install\n\nSee [add](add.md#x) and [privacy](../../../privacy.md).\n',
  'docs/site/ru/guide/install.md': '# Установка\n',
  'docs/site/en/providers/start.md': '# Start\n',
  'docs/site/en/dev/build.md': '# Build\n',
  'docs/site/en/whats-new/1.0.9.md': '# 1.0.9\n\n- nine\n',
  'docs/site/en/whats-new/1.0.10.md': '# 1.0.10\n\n- **ten**\n',
};

const read = (file) => fs.readFileSync(file, 'utf8');

test('GitHub notes become the notes of the site, not inside code', () => {
  assert.equal(alerts('> [!TIP]\n> one\n> two\n\nafter'), ':::tip\n\none\ntwo\n\n:::\n\n\nafter');
  assert.equal(alerts('```\n> [!TIP]\n```'), '```\n> [!TIP]\n```');
});

test('links: pages stay, files go to GitHub, a broken one stops the build', () => {
  const { repo } = scratch(DOCS);
  const options = {
    from: 'docs/site/en/guide/install.md', to: 'guide/install.md', lang: 'en',
    source: treeSource(repo), assets: new Map(),
  };
  assert.equal(links('[a](add.md) `[b](none.md)` [c](../../../../README.md#d)', options),
    '[a](./add.md) `[b](none.md)` [c](https://github.com/ghostlane-project/ghostlane/blob/main/README.md#d)');
  assert.throws(() => links('[a](none.md)', options), /broken link/);
});

test('the working state: order, privacy in its place, English where there is no translation', () => {
  const { repo, site, commit } = scratch(DOCS);
  commit();
  const { news } = collect({ repo, site, warn: () => {} });
  const menus = JSON.parse(read(path.join(site, 'sidebars.generated.json')));
  assert.deepEqual(menus.guide, ['guide/install', 'guide/add', 'guide/privacy']);
  assert.deepEqual(menus['whats-new'], ['whats-new/index', 'whats-new/1.0.10', 'whats-new/1.0.9']);
  assert.match(read(path.join(site, 'docs/guide/install.md')), /\[privacy\]\(\.\/privacy\.md\)/);
  assert.match(read(path.join(site, 'docs/guide/privacy.md')), /edit\/main\/docs\/privacy\.md/);
  const ru = path.join(site, 'i18n/ru/docusaurus-plugin-content-docs/current');
  assert.match(read(path.join(ru, 'dev/build.md')), /только на английском/);
  assert.match(read(path.join(ru, 'guide/install.md')), /# Установка/);
  assert.deepEqual(news.en, { version: '1.0.10', points: ['ten'] });
  const { links: entry } = JSON.parse(read(path.join(site, 'src/data/site.json')));
  assert.equal(entry['whats-new'], '/whats-new/');
  assert.equal(entry.add, '/guide/install/');
  assert.equal(fs.existsSync(path.join(site, 'versions.json')), false);
});

test('versions come from the newest tags that have the documents, at most ten', () => {
  const { repo, site, put, commit } = scratch({ 'README.md': 'x' });
  commit('v1.0.1');
  for (const [name, text] of Object.entries(DOCS)) put(name, text);
  for (let n = 2; n <= 13; n += 1) {
    put('docs/site/en/guide/add.md', `# Add ${n}\n`);
    commit(`v1.0.${n}`);
  }
  commit('v1.0.14-rc1');
  const versions = releaseVersions(repo);
  assert.equal(versions.length, 10);
  assert.equal(versions[0], '1.0.13');
  assert.equal(versions.at(-1), '1.0.4');
  collect({ repo, site, warn: () => {} });
  assert.match(read(path.join(site, 'versioned_docs/version-1.0.4/guide/add.md')), /# Add 4/);
  assert.equal(JSON.parse(read(path.join(site, 'versions.json')))[0], '1.0.13');
});

test('the home page takes the first three points as plain words', () => {
  assert.deepEqual(firstPoints('# t\n\n- a **b** [c](d)\n- `e`\n- f\n- g\n'), ['a b c', 'e', 'f']);
});
