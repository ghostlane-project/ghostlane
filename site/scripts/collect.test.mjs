import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { alerts, collect, firstPoints, links, releaseVersions, seoOf, treeSource } from './collect.mjs';

function scratch(files) {
  const repo = fs.mkdtempSync(path.join(os.tmpdir(), 'collect-'));
  const put = (name, text) => {
    fs.mkdirSync(path.dirname(path.join(repo, name)), { recursive: true });
    fs.writeFileSync(path.join(repo, name), text);
  };
  for (const [name, text] of Object.entries(files)) put(name, text);
  const git = (...args) => execFileSync('git', ['-C', repo, '-c', 'user.name=t', '-c', 'user.email=t@example.com', ...args],
    { stdio: 'ignore' });
  git('init', '-q', '-b', 'main');
  const commit = (tag) => {
    git('add', '-A');
    git('commit', '-q', '-m', 'x', '--allow-empty');
    if (tag) git('tag', tag);
  };
  return { repo, put, git, commit, site: path.join(repo, 'site') };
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
  assert.match(read(path.join(ru, 'dev/build.md')), /^only_english: "Эта страница есть только на английском\."$/m);
  assert.match(read(path.join(ru, 'guide/install.md')), /# Установка/);
  const fa = path.join(site, 'i18n/fa/docusaurus-plugin-content-docs/current');
  assert.match(read(path.join(fa, 'guide/install.md')), /فقط به انگلیسی/);
  assert.match(read(path.join(fa, 'providers/start.md')), /# Start/);
  assert.deepEqual(news.en, { version: '1.0.10', points: ['ten'], english: false });
  const { links: entry } = JSON.parse(read(path.join(site, 'src/data/site.json')));
  assert.equal(entry['whats-new'], '/whats-new/');
  assert.equal(entry.add, '/guide/install/');
  assert.equal(fs.existsSync(path.join(site, 'versions.json')), false);
});

test('a page shown in English says so to the site, and its text stays as it is', () => {
  const { repo, site, commit } = scratch(DOCS);
  commit();
  collect({ repo, site, warn: () => {} });
  const page = (lang, name) => read(path.join(site, `i18n/${lang}/docusaurus-plugin-content-docs/current/${name}.md`));
  const start = page('fa', 'providers/start');
  assert.match(start, /^only_english: ".+فقط به انگلیسی.+"$/m);
  assert.match(start, /^sidebar_class_name: "gl-english"$/m);
  const body = (text) => text.split('\n---\n')[1];
  assert.equal(body(start), body(read(path.join(site, 'docs/providers/start.md'))));
  // The menu says Privacy in the reader's language, over a page in English.
  assert.match(page('fa', 'guide/privacy'), /^only_english: /m);
  assert.doesNotMatch(page('fa', 'guide/privacy'), /sidebar_class_name/);
  // The menu's line of a release is its number.
  assert.match(page('fa', 'whats-new/1.0.10'), /^only_english: /m);
  assert.doesNotMatch(page('fa', 'whats-new/1.0.10'), /sidebar_class_name/);
  // A page in the reader's own language is not marked, nor an English one in English.
  assert.doesNotMatch(page('ru', 'guide/install'), /only_english|sidebar_class_name/);
  assert.doesNotMatch(read(path.join(site, 'docs/providers/start.md')), /only_english|sidebar_class_name/);
});

test("English points under a Persian heading of What's new read left to right", () => {
  const { repo, site, commit } = scratch(DOCS);
  commit();
  collect({ repo, site, warn: () => {} });
  const overview = (lang) => read(path.join(site, `i18n/${lang}/docusaurus-plugin-content-docs/current/whats-new/index.md`));
  assert.match(overview('fa'), /^## \[نسخهٔ 1\.0\.10\]\(\.\/1\.0\.10\.md\)\n\n<div lang="en" dir="ltr">\n\n- ten\n\n<\/div>$/m);
  assert.doesNotMatch(read(path.join(site, 'docs/whats-new/index.md')), /<div/);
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
  collect({ repo, site, warn: () => {}, env: {} });
  assert.match(read(path.join(site, 'versioned_docs/version-1.0.4/guide/add.md')), /# Add 4/);
  assert.equal(JSON.parse(read(path.join(site, 'versions.json')))[0], '1.0.13');
});

test('a page has words for search engines, its menu keeps the heading', () => {
  const words = seoOf('ru', 'guide', 'install', '# Установка');
  assert.match(words.title, /Ghostlane/);
  assert.equal(words.sidebar_label, 'Установка');
  assert.equal(seoOf('fa', 'providers', 'start', '# Start').title, seoOf('en', 'providers', 'start', '# Start').title);
  assert.match(seoOf('en', 'whats-new', '1.0.560', '# 1.0.560').title, /1\.0\.560/);
});

test('an English page shown in another language leads to that language\'s heading', () => {
  const { repo } = scratch({
    'docs/site/en/guide/add.md': '# Add\n\n## A link\n',
    'docs/site/fa/guide/add.md': '# افزودن\n\n## یک پیوند\n',
    'docs/site/en/providers/start.md': '# Start\n',
  });
  const options = {
    from: 'docs/site/en/providers/start.md', to: 'providers/start.md', lang: 'fa',
    source: treeSource(repo), assets: new Map(),
  };
  assert.equal(links('[a](../guide/add.md#a-link)', options), '[a](../guide/add.md#یک-پیوند)');
});

test('the home page takes the first three points as plain words', () => {
  assert.deepEqual(firstPoints('# t\n\n- a **b** [c](d)\n- `e`\n- f\n- g\n'), ['a b c', 'e', 'f']);
});

const add = (site, version) => read(path.join(site, `versioned_docs/version-${version}/guide/add.md`));

test('the newest release is read from main while main holds its tag', () => {
  const { repo, site, put, commit } = scratch(DOCS);
  commit('v1.0.1');
  put('docs/site/en/guide/add.md', '# Add, released\n');
  commit('v1.0.2');
  put('docs/site/en/guide/add.md', '# Add, corrected\n');
  commit();
  put('docs/site/en/guide/add.md', '# Add, not committed\n');
  collect({ repo, site, warn: () => {}, env: {} });
  assert.match(add(site, '1.0.2'), /# Add, corrected/);
  assert.match(add(site, '1.0.1'), /# Add\n/);
});

test('a file of the repository is linked by the name GitHub has for the branch or the tag', () => {
  const { repo, site, put, git, commit } = scratch(DOCS);
  commit('v1.0.1');
  put('docs/site/en/guide/add.md', '# Add\n\n[the readme](../../../../README.md)\n');
  commit('v1.0.2');
  commit('v1.0.3');
  const linked = (version) => /\]\((.*README\.md)\)/.exec(add(site, version))?.[1];
  const github = 'https://github.com/ghostlane-project/ghostlane/blob';
  collect({ repo, site, warn: () => {}, env: {} });
  assert.equal(linked('1.0.3'), `${github}/main/README.md`);
  assert.equal(linked('1.0.2'), `${github}/v1.0.2/README.md`);
  // As a clone has it: the branch it fetched, beside its own.
  git('update-ref', 'refs/remotes/origin/main', 'refs/heads/main');
  collect({ repo, site, warn: () => {}, env: {} });
  assert.equal(linked('1.0.3'), `${github}/main/README.md`);
});

test('a release main does not hold is read from its tag', () => {
  const { repo, site, put, git, commit } = scratch(DOCS);
  commit();
  git('checkout', '-q', '-b', 'side');
  put('docs/site/en/guide/add.md', '# Add, released\n');
  commit('v1.0.2');
  git('checkout', '-q', 'main');
  put('docs/site/en/guide/add.md', '# Add, on main alone\n');
  commit();
  collect({ repo, site, warn: () => {}, env: {} });
  assert.match(add(site, '1.0.2'), /# Add, released/);
});

test('before a release holds the documents, the working tree has the number it is given', () => {
  const { repo, site, commit } = scratch(DOCS);
  commit();
  const next = () => JSON.parse(read(path.join(site, 'src/data/site.json'))).next;
  collect({ repo, site, warn: () => {}, env: {} });
  assert.equal(next(), 'next');
  collect({ repo, site, warn: () => {}, env: { DOCS_VERSION: '1.0.561' } });
  assert.equal(next(), '1.0.561');
});

test('a pull request builds its own tree, whatever is released', () => {
  const { repo, site, put, commit } = scratch(DOCS);
  commit('v1.0.1');
  put('docs/site/en/guide/add.md', '# Add, proposed\n');
  const { versions } = collect({ repo, site, warn: () => {}, env: { DOCS_WORKING: '1' } });
  assert.deepEqual(versions, []);
  assert.match(read(path.join(site, 'docs/guide/add.md')), /# Add, proposed/);
});

// Two documents that are shipped with the program as well: the site shows each as pages.
const SHIPPED = {
  ...DOCS,
  'docs/routers.md': `# On a router

The [command line](cli.md) is the same program. See [OpenWrt](#openwrt).

\`\`\`sh
# not a heading
opkg install gl-<version>.ipk   # of the release <tag>
## nor this
\`\`\`

## Keenetic

It is \`gl-<version>.ipk\`.

### With a stick

See [the port](#the-port).

## OpenWrt

Its [settings](#settings), [a stick](#with-a-stick).

### Settings

Text.

## The port

Text.
`,
  'docs/routers.ru.md': `# На роутере

[OpenWrt](#роутеры-openwrt).

## Keenetic

Текст.

### С флешкой

Смотрите [порт](#порт).

## Роутеры OpenWrt

Текст.

### Настройки

Текст.

## Порт

Текст.
`,
  'docs/cli.md': '# On Linux\n\nA router: [OpenWrt](routers.md#openwrt), [its settings](routers.md#settings).\n',
  'docs/site/en/routers/_pages.json': JSON.stringify([
    { page: 'start', from: 'docs/routers.md', parts: ['', 'The port'] },
    { page: 'keenetic', from: 'docs/routers.md', parts: ['Keenetic'] },
    { page: 'openwrt', from: 'docs/routers.md', parts: ['OpenWrt'], title: { en: 'An OpenWrt router', ru: 'Роутер с OpenWrt' } },
    { page: 'linux', from: 'docs/cli.md', parts: [''] },
  ]),
  'docs/site/en/guide/install.md': '# Install\n\nA router: [here](../../../routers.md), [settings](../../../routers.md#settings).\n',
  'docs/site/ru/guide/install.md': '# Установка\n\n[Роутер](../../../routers.md), [настройки](../../../routers.md#settings).\n',
};

test('a document shipped with the program is shown as pages, and its links lead from one to the other', () => {
  const { repo, site, commit } = scratch(SHIPPED);
  commit();
  const said = [];
  collect({ repo, site, warn: (m) => said.push(m), env: { DOCS_WORKING: '1' } });
  const menus = JSON.parse(read(path.join(site, 'sidebars.generated.json')));
  assert.deepEqual(menus.routers, ['routers/start', 'routers/keenetic', 'routers/openwrt', 'routers/linux']);
  assert.equal(JSON.parse(read(path.join(site, 'src/data/site.json'))).links.routers, '/routers/start/');
  const page = (name, lang) => read(path.join(site, lang ? `i18n/${lang}/docusaurus-plugin-content-docs/current` : 'docs', `${name}.md`));

  assert.match(page('routers/start'), /^# On a router$/m);
  assert.match(page('routers/start'), /\[command line\]\(\.\/linux\.md\).*\[OpenWrt\]\(\.\/openwrt\.md\)/);
  assert.match(page('routers/start'), /# not a heading\n.*<version>.*\n## nor this\n```\n\n## The port\n/);
  assert.match(page('routers/start'), /edit\/main\/docs\/routers\.md/);
  assert.match(page('routers/keenetic'), /^# Keenetic\n[^]*^## With a stick\n\nSee \[the port\]\(\.\/start\.md#the-port\)/m);
  assert.doesNotMatch(page('routers/keenetic'), /OpenWrt|The port$/m);
  assert.match(page('routers/openwrt'), /^# An OpenWrt router$/m);
  assert.match(page('routers/openwrt'), /\[settings\]\(#settings\), \[a stick\]\(\.\/keenetic\.md#with-a-stick\)/);
  assert.match(page('routers/linux'), /\[OpenWrt\]\(\.\/openwrt\.md\), \[its settings\]\(\.\/openwrt\.md#settings\)/);
  assert.match(page('guide/install'), /\[here\]\(\.\.\/routers\/start\.md\), \[settings\]\(\.\.\/routers\/openwrt\.md#settings\)/);

  // In Russian: the twin beside the document, cut at the same places; where there is none, the English page.
  assert.match(page('routers/keenetic', 'ru'), /^## С флешкой\n\nСмотрите \[порт\]\(\.\/start\.md#порт\)/m);
  assert.match(page('routers/openwrt', 'ru'), /^# Роутер с OpenWrt$/m);
  assert.match(page('routers/openwrt', 'ru'), /edit\/main\/docs\/routers\.ru\.md/);
  assert.match(page('guide/install', 'ru'), /\[Роутер\]\(\.\.\/routers\/start\.md\), \[настройки\]\(\.\.\/routers\/openwrt\.md#настройки\)/);
  assert.match(page('routers/linux', 'ru'), /только на английском[^]*\[its settings\]\(\.\/openwrt\.md#настройки\)/);
  assert.match(page('routers/openwrt', 'fa'), /فقط به انگلیسی[^]*## Settings/);
  assert.ok(said.some((m) => m.includes('routers/linux: no ru text')), said.join('\n'));
});

test('the commands of a release name that release', () => {
  const { repo, site, put, commit } = scratch(SHIPPED);
  commit('v1.0.8');
  put('docs/site/en/guide/add.md', '# Add\n\n```text\nGhostlane/<version>\n```\n');
  commit('v1.0.9');
  collect({ repo, site, warn: () => {}, env: {} });
  const page = (version, name) => read(path.join(site, `versioned_docs/version-${version}/${name}.md`));
  assert.match(page('1.0.9', 'routers/start'), /opkg install gl-1\.0\.9\.ipk {3}# of the release v1\.0\.9/);
  assert.match(page('1.0.8', 'routers/start'), /gl-1\.0\.8\.ipk/);
  assert.match(page('1.0.9', 'guide/add'), /Ghostlane\/1\.0\.9\n/);
  assert.match(page('1.0.9', 'routers/keenetic'), /`gl-<version>\.ipk`/, 'a sentence speaks of any version');
});

test('a part of a shipped document that is on no page, or on two, stops the build', () => {
  const pages = JSON.parse(SHIPPED['docs/site/en/routers/_pages.json']);
  const with_ = (list) => scratch({ ...SHIPPED, 'docs/site/en/routers/_pages.json': JSON.stringify(list) });
  const run = ({ repo, site, commit }) => { commit(); collect({ repo, site, warn: () => {}, env: { DOCS_WORKING: '1' } }); };
  assert.throws(() => run(with_(pages.filter((p) => p.page !== 'keenetic'))), /docs\/routers\.md: "Keenetic" is on no page/);
  assert.throws(() => run(with_([...pages, { page: 'again', from: 'docs/routers.md', parts: ['OpenWrt'] }])), /"OpenWrt" is on two pages/);
  assert.throws(() => run(with_([...pages, { page: 'other', from: 'docs/routers.md', parts: ['Asus'] }])), /docs\/routers\.md has no "Asus"/);
});

test('a release without the section has no menu for it', () => {
  const { repo, site, put, commit } = scratch(DOCS);
  commit('v1.0.1');
  for (const [name, text] of Object.entries(SHIPPED)) put(name, text);
  commit('v1.0.2');
  collect({ repo, site, warn: () => {}, env: {} });
  const menu = (v) => JSON.parse(read(path.join(site, `versioned_sidebars/version-${v}-sidebars.json`)));
  assert.equal(menu('1.0.1').routers, undefined);
  assert.equal(menu('1.0.2').routers.length, 4);
});
