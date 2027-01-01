import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {
  commandsOf, count, download, homeOf, hoursOf, METHOD, progress, readHours, readSeries, readTable, releases, share, stepOf, summary, tableMap, versionsOf, write,
} from './speed.mjs';
import { THEMES, card } from './speed-cards.mjs';
import { change, number, state, times } from '../src/speed-shared.mjs';

const root = path.resolve(import.meta.dirname, '../..');

// ---------------------------------------------------------- made-up releases

const tries = (values, n = 5) => ({ tries: Array.from({ length: n }, () => ({ ...values })), failed: 0, error: null });
const engine = (many, mib, cpu) => tries({
  many_gbit: many, down_gbit: many, up_gbit: many, page_ms: 50, down_cpu: cpu, rest_mib: mib, peak_mib: mib, open_mib: mib * 2, start_ms: 20,
});

const TABLE = {
  version: '1.0.900',
  run: 'https://github.com/ghostlane-project/ghostlane/actions/runs/1',
  engines: { ghostlane: { title: 'Ghostlane' }, xray: { title: '<b>', version: '26.1.1' }, singbox: { version: '<script>' } },
  parts: [
    { machine: 'made up', lines: { reality: { ghostlane: engine(20, 5, 1), xray: engine(10, 10, 2), singbox: engine(5, 20, 4) } } },
    { lines: {
      lists: {
        ghostlane: tries({ rest_mib: 10, starting_mib: 10, start_ms: 700 }),
        xray: tries({ rest_mib: 40, starting_mib: 150, start_ms: 300 }),
      },
      '<script>': { ghostlane: engine(1, 1, 1) },
    } },
  ],
};

const rows = [[0.5, 20, 0.3, 2], [1, 20, null, 2]];
const oneTry = (mib) => ({ s: [10, 11], d: rows, u: rows, m: rows, p: [[1, 9]], g: [[1, mib], [2, mib * 2]], o: [[0, 0, 1], [1, 500, mib * 3]] });
const SERIES = {
  version: '1.0.901',
  run: 'https://github.com/ghostlane-project/ghostlane/actions/runs/2',
  engines: { ghostlane: '1.0.901', xray: '26.1.1', previous: '1.0.900', evil: '1' },
  lines: [
    { id: 'grpc', name: '<img>', machine: '<img>', map: {
      down: { now: 20, best: [2, 10, 2, 1], before: [4, 20, 1, 0.5] },
      mem: { now: 5, best: [2, 50, 10, 1], before: null },
      page: { now: 5, best: [9, 50, 10, 1] },
      '<img>': { now: 1, best: [2, 1, 1, 1] },
    }, e: { 0: [oneTry(4)], 2: [oneTry(400)], 7: [oneTry(1)] } },
    { id: 'nonsense', map: {}, e: { 0: [oneTry(1)] } },
    { id: 'trojan', map: {}, e: { 2: [oneTry(1)] } },
  ],
};

function scratch(folders) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'speed-'));
  for (const [name, value] of Object.entries(folders)) {
    const file = path.join(dir, name);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, typeof value === 'string' ? value : JSON.stringify(value));
  }
  return dir;
}

const site = () => scratch({ 'src/data/site.json': { links: { guide: '/guide/' } } });
const data = () => scratch({
  '1.0.900/ghostlane-speed-results.json': TABLE,
  '1.0.901/ghostlane-speed-series.json': SERIES,
});

const read = (dir, name) => JSON.parse(fs.readFileSync(path.join(dir, name), 'utf8'));

// --------------------------------------------------------------------- tests

test('ahead: more than 3 % and three of four pairs; behind: more than 3 % and more often beaten than not', () => {
  assert.equal(state(1.04, 0.8), 'ahead');
  assert.equal(state(1.02, 1), 'level');
  assert.equal(state(1.5, 0.75), 'level');
  assert.equal(state(0.9, 0.1), 'behind');
  assert.equal(state(0.9, 0.49), 'behind');
  assert.equal(state(0.9, 0.5), 'level');
  assert.equal(share([2, 2], [1, 2], true), 0.75);
  assert.equal(share([2, 2], [1, 2], false), 0.25);
});

test('numbers are written as the language writes them, Persian with the digits of the charts', () => {
  assert.equal(number(5.23, 'ru'), '5,2');
  assert.equal(number(5.23, 'fa'), '5.2');
  assert.equal(number(1880, 'en'), '1,880');
  assert.equal(number(undefined), '–');
  assert.equal(times(1.789), '×1.8');
  assert.equal(times(11.5), '×12');
});

test('the newest forty versions, from the tags and the folder', () => {
  const folder = scratch(Object.fromEntries(Array.from({ length: 44 }, (_, i) => [`1.0.${i + 1}/x`, ''])));
  const found = versionsOf(folder, folder);
  assert.equal(found.length, 40);
  assert.deepEqual(found.slice(0, 3), ['1.0.44', '1.0.43', '1.0.42']);
});

test('a missing file is no error; another failure is tried three times and names the address', async () => {
  const pause = async () => {};
  assert.equal(await download('a', { request: async () => ({ status: 404, ok: false }), pause }), null);
  let asked = 0;
  await assert.rejects(download('https://example.com/f', { request: async () => { asked += 1; return { status: 500, ok: false }; }, pause }),
    /https:\/\/example\.com\/f: HTTP 500/);
  assert.equal(asked, 3);
  const answers = [new Error('reset'), { status: 200, ok: true, text: async () => 'yes' }];
  const later = async () => { const a = answers.shift(); if (a instanceof Error) throw a; return a; };
  assert.equal(await download('a', { request: later, pause }), 'yes');
});

test('nothing of a file reaches the site but numbers and known names', () => {
  const table = readTable(JSON.stringify(TABLE), 'here');
  assert.deepEqual(Object.keys(table.lines).sort(), ['lists', 'reality']);
  assert.deepEqual(table.engines, { xray: '26.1.1' });
  const series = readSeries(JSON.stringify(SERIES), 'here');
  assert.deepEqual(series.protocols.map((p) => p.id), ['grpc']);
  assert.match(series.run, /\/runs\/2$/);
  assert.deepEqual(Object.keys(series.protocols[0].map).sort(), ['down', 'mem', 'page']);
  assert.equal(series.protocols[0].map.page.best, null);
  assert.deepEqual(Object.keys(series.protocols[0].e), ['ghostlane', 'xray']);
  const bad = structuredClone(TABLE);
  bad.run = 'https://evil.example/';
  bad.parts[0].lines.reality.xray.tries[0].many_gbit = '<script>';
  assert.equal(readTable(JSON.stringify(bad), 'here').run, null);
  assert.equal(readSeries(JSON.stringify({ ...SERIES, run: bad.run }), 'here').run, null);
  for (const found of [table, series, readTable(JSON.stringify(bad), 'here')]) assert.ok(!/<|evil/.test(JSON.stringify(found)));
  assert.throws(() => readTable('<html>', 'https://x/y'), /https:\/\/x\/y: not a measurement/);
  assert.throws(() => readSeries('{}', 'here'), /here: not a long measurement/);
});

test('the map of a table, by the same rule, memory in MB', () => {
  const map = tableMap(readTable(JSON.stringify(TABLE), 'here'));
  const reality = map.find((r) => r.id === 'reality').cells;
  assert.deepEqual(reality.many.best, ['xray', 10, 2, 'ahead']);
  assert.deepEqual(reality.mem.best, ['xray', 10.49, 2, 'ahead']);
  assert.equal(reality.page.best[3], 'level');
  const lists = map.find((r) => r.id === 'lists').cells;
  assert.equal(lists.start.best[3], 'behind');
  assert.equal(lists.mem.best[3], 'ahead');
  assert.deepEqual(count(map).behind, 1);
});

// a release whose one protocol does `many` beside the release before, which did `was`
const released = (many, was, more = {}) => ({
  ...TABLE, ...more, parts: [{ lines: { reality: { ghostlane: engine(many, 5, 1), previous: engine(was, 5, 1), xray: engine(10, 10, 2) } } }],
});
const measured = (version, file) => ({ version, table: readTable(JSON.stringify(file), 'here') });

test('what a release changed is held against the one before it, and a small or doubtful step is none', () => {
  const step = stepOf('1.0.2', '1.0.1', measured('1.0.2', released(20, 10)).table);
  assert.deepEqual(step.lines.reality.many, [20, 10, 2, 'better']);
  assert.deepEqual(step.lines.reality.mem, [5.243, 5.243, 1, 'same']);
  assert.ok(!step.lines.reality.start, 'the start depends on who ran just before');
  assert.equal(stepOf('1.0.2', '1.0.1', readTable(JSON.stringify(TABLE), 'here')), null, 'no release before in that run');
  assert.equal(change(1.5, 0.8), 'same');
  assert.equal(change(1.02, 1), 'same');
  assert.equal(change(1.04, 0.9), 'better');
  assert.equal(change(0.5, 0.1), 'worse');
});

test('steps are multiplied from the first release on, and a better one does not hide a worse', () => {
  const found = progress([
    measured('1.0.905', released(30, 20, { before: '1.0.903' })), measured('1.0.902', released(10, 20)), measured('1.0.901', released(20.2, 20)),
  ]);
  assert.equal(found.first, '1.0.557');
  assert.deepEqual(found.steps.map((s) => [s.version, s.before]), [['1.0.901', '1.0.557'], ['1.0.902', '1.0.901'], ['1.0.905', '1.0.903']]);
  assert.deepEqual(found.since.reality.many, [1, 0.5, 0.75]);
  assert.deepEqual(found.all.many, [1, 0.5, 0.75]);
  assert.equal(found.protocols, 1);
  assert.equal(progress([measured('1.0.900', TABLE)]), null);
});

test('a number that came later begins at its own first step', () => {
  const own = (call_ms, start_ms) => ({ ...engine(20, 5, 1), tries: engine(20, 5, 1).tries.map((t) => ({ ...t, call_ms, start_ms })) });
  const later = (version, now, was) => measured(version, { ...TABLE, before: '1.0.901', parts: [{ lines: { reality: { ghostlane: own(now, 10), previous: own(was, 30) } } }] });
  const early = measured('1.0.901', { ...TABLE, parts: [{ lines: { reality: { ghostlane: own(5, 10), previous: own(5, 30) } } }] });
  const found = progress([later('1.0.902', 4, 8), early]);
  assert.ok(!found.steps[0].lines.reality.start, 'who started first told on the start until then');
  assert.deepEqual(found.steps[1].lines.reality.start, [10, 30, 3, 'better']);
  assert.deepEqual(found.since.reality.call, [null, 2]);
  assert.deepEqual(found.all.call, [null, 2]);
  assert.deepEqual(found.all.many, [1, 1]);
  assert.ok(!('far' in found.all));
});

test('what only the table measures stands in the map of the long measurement, and is counted once', () => {
  const more = structuredClone(TABLE);
  more.version = '1.0.901';
  const { lines } = more.parts[0];
  lines.grpc = { ghostlane: tries({ call_ms: 9, down_gbit: 1 }), xray: tries({ call_ms: 3, down_gbit: 2 }) };
  const said = summary([{ version: '1.0.901', series: readSeries(JSON.stringify(SERIES), 'here'), table: readTable(JSON.stringify(more), 'here') }]);
  const cells = said.map.find((row) => row.id === 'grpc').cells;
  assert.deepEqual(cells.call.best, ['xray', 3, 0.3333, 'behind']);
  assert.equal(cells.down.best[3], 'ahead', 'the long measurement says it, where it has the number');
  assert.deepEqual(said.behind.map((b) => [b.from, b.line, b.number]), [['series', 'grpc', 'call'], ['table', 'grpc', 'down'], ['table', 'lists', 'start']]);
});

test('the count comes from the newest release, and another\'s start with the list is still said', async () => {
  const folder = data();
  const found = await releases(['1.0.901', '1.0.900'], folder);
  const said = summary(found, ['a', 'b']);
  assert.equal(said.version, '1.0.901');
  assert.equal(said.source, 'series');
  assert.deepEqual(said.counts, { ahead: 2, level: 0, behind: 0, total: 2 });
  assert.equal(said.leads.mem, 10);
  assert.deepEqual(said.behind.map((b) => [b.version, b.from, b.line, b.number]), [['1.0.900', 'table', 'lists', 'start']]);
  assert.equal(said.table.version, '1.0.900');
  assert.equal(said.table.values.lists.starting.xray, 157.3);
  assert.equal(said.table.values.reality.rest.ghostlane, 5.243);
  assert.deepEqual(said.series.peaks.grpc.g, { ghostlane: 8, xray: 800 });
  assert.deepEqual(said.series.peaks.grpc.o, { ghostlane: 12, xray: 1200 });
  assert.deepEqual(said.history.map((h) => h.version), ['1.0.900']);
  assert.deepEqual(said.history[0].lines.reality.many, { ours: 20, best: 10, engine: 'xray', ratio: 2 });
  assert.equal(said.history[0].lines.reality.mem.ratio, 2);
  assert.deepEqual(said.files.map((f) => f.version), ['1.0.901', '1.0.900']);
});

test('what is written: the summary, a file for each protocol, the pictures and the menu\'s link', async () => {
  const to = site();
  const folder = data();
  write(to, await releases(['1.0.901', '1.0.900'], folder), { day: () => '2027-01-01' });
  assert.equal(read(to, 'src/data/speed.json').version, '1.0.901');
  assert.deepEqual(Object.keys(read(to, 'static/benchmarks/data/1.0.901/grpc.json')), ['ghostlane', 'xray']);
  const about = read(to, 'src/data/site.json');
  assert.equal(about.links.benchmarks, '/benchmarks/');
  assert.equal(about.links.guide, '/guide/');
  assert.equal(about.speed.version, '1.0.900');
  assert.deepEqual(Object.keys(about.speed.figures), ['lists', 'open']);
  assert.equal(about.speed.figures.lists.engine, 'xray');
  // the lead in one download is of the newest measurement; one that is level is not told
  assert.deepEqual(about.speed.lead, { down: 2, protocols: 1, version: '1.0.901' });
  const level = summary(await releases(['1.0.901'], folder));
  assert.equal(homeOf({ ...level, leads: { ...level.leads, down: 1.02 } }), null, 'without a table nothing else is left to say');
  for (const name of ['1.0.900/card-en-dark', '1.0.900/card-ru-light', 'latest/card-en-light', 'latest/card-ru-dark']) {
    const svg = fs.readFileSync(path.join(to, `static/benchmarks-card/${name}.svg`), 'utf8');
    assert.match(svg, /^<svg [^>]*width="1200" height="420"/);
    assert.match(svg, /2027-01-01/);
    assert.match(svg, /Ghostlane 1\.0\.900/);
    assert.ok(!/href=|url\(|<script/.test(svg), 'a picture loads nothing');
    assert.match(svg, /list of sites|списком сайтов/);
    assert.equal(svg.match(/>sing-box</g).length, 4, 'all four panels');
  }
  assert.ok(!fs.existsSync(path.join(to, 'static/benchmarks-card/1.0.901')), 'no table, no picture');
});

test('without any measurement the page and its link are left out', async () => {
  const to = scratch({ 'src/data/site.json': { links: { benchmarks: '/benchmarks/' }, speed: {} } });
  write(to, await releases(['1.0.1'], scratch({ '1.0.1/other': '' })));
  assert.deepEqual(read(to, 'src/data/speed.json'), { version: null });
  assert.deepEqual(read(to, 'src/data/site.json'), { links: {} });
});

// minute m: Ghostlane holds m MB at the end of its silence
const minutes = (mib, n = 12) => [[0, 99, null, null, 0], ...Array.from({ length: n }, (_, i) => [i + 1, mib * (i + 1), mib * 20, 3, 0])];
const HOURS = {
  version: '1.0.901',
  run: 'https://github.com/ghostlane-project/ghostlane/actions/runs/3',
  line: 'reality',
  engines: { ghostlane: '1.0.901', xray: '26.1.1', singbox: '<script>' },
  hours: { ghostlane: minutes(1), xray: minutes(2), evil: minutes(1), mihomo: [[0, 1, null, null, 0]] },
};

test('the hours: one middle value for every five minutes, without the start, and only numbers and known names', () => {
  const found = hoursOf(readHours(JSON.stringify(HOURS), 'here'));
  assert.deepEqual(found, {
    version: '1.0.901', run: HOURS.run, line: 'reality', engines: { ghostlane: '1.0.901', xray: '26.1.1' },
    every: 5, minutes: 12, points: { ghostlane: [3, 8, 11.5], xray: [6, 16, 23] },
  });
  const bad = structuredClone(HOURS);
  bad.run = 'https://evil.example/';
  bad.hours.ghostlane.push([13, '<img>', 1, 1, 0], [14, -1, 1, 1, 0], [1e9, 1, 1, 1, 0], [2.5, 1, 1, 1, 0], [15, 1], null);
  const read_ = hoursOf(readHours(JSON.stringify(bad), 'here'));
  assert.equal(read_.run, null);
  assert.equal(read_.minutes, 12);
  assert.ok(!/<|evil/.test(JSON.stringify(read_)));
  for (const wrong of [{}, { ...HOURS, version: '<b>' }, { ...HOURS, line: 'nonsense' }, { ...HOURS, hours: [] }]) {
    assert.throws(() => readHours(JSON.stringify(wrong), 'here'), /here: not a measurement of hours/);
  }
  assert.equal(hoursOf(readHours(JSON.stringify({ ...HOURS, hours: { xray: minutes(1) } }), 'here')), null);
});

test('the hours come from the newest release that has them, are optional, and are among the files', async () => {
  const folder = data();
  const without = summary(await releases(['1.0.901', '1.0.900'], folder));
  assert.equal(without.hours, null);
  for (const version of ['1.0.899', '1.0.900']) {
    fs.mkdirSync(path.join(folder, version), { recursive: true });
    fs.writeFileSync(path.join(folder, version, 'ghostlane-speed-hours.json'), JSON.stringify({ ...HOURS, version }));
  }
  const said = summary(await releases(['1.0.901', '1.0.900', '1.0.899'], folder));
  assert.equal(said.version, '1.0.901');
  assert.equal(said.hours.version, '1.0.900');
  assert.deepEqual(said.files.filter((f) => f.name === 'ghostlane-speed-hours.json').map((f) => f.version), ['1.0.900', '1.0.899']);
});

test('what the page says of a minute is what scripts/speed/hours.py does', () => {
  const script = fs.readFileSync(path.join(root, 'scripts/speed/hours.py'), 'utf8');
  const { pages, down, up, opened } = METHOD.minute;
  assert.match(script, new RegExp(`^PAGES, DOWN, UP, NEW = ${pages}, ${down}, ${up}, ${opened}$`, 'm'));
});

test('the method the page states is the one the scripts and docs/speed.md state', () => {
  const speed = fs.readFileSync(path.join(root, 'scripts/speed/speed.py'), 'utf8');
  const docs = fs.readFileSync(path.join(root, 'docs/speed.md'), 'utf8');
  const table = fs.readFileSync(path.join(root, 'scripts/speed/card.py'), 'utf8');
  assert.match(speed, new RegExp(`^OPEN = ${METHOD.connections}\\b`, 'm'));
  assert.match(speed, /^PAGE = 1 << 16$/m);
  assert.match(speed, new RegExp(`^ROAD = \\{"rate": "${METHOD.line}mbit", "delay": "${METHOD.away / 2}ms", "loss": "${100 / METHOD.loses}%"`, 'm'));
  assert.equal(METHOD.page, (1 << 16) / 1024);
  assert.ok(docs.includes(`${METHOD.limit} MB`));
  assert.ok(table.includes(`${METHOD.sites} million sites`));
  assert.equal(commandsOf(docs).length, 3);
  assert.ok(docs.replace(/\s+/g, ' ').includes(`(Up to ${METHOD.apart} the server was on the same network`));
});

test('the engines\' colours keep 3:1 to their ground, and the page uses the pictures\' colours', () => {
  const light = (hex) => {
    const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
      .map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  };
  const contrast = (a, b) => { const [x, y] = [light(a), light(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
  const css = fs.readFileSync(path.join(root, 'site/src/css/benchmarks.css'), 'utf8');
  for (const [name, theme] of Object.entries(THEMES)) {
    const ground = name === 'dark' ? ['#07080d', '#0f1117'] : ['#f4f5f9', '#ffffff'];
    const block = new RegExp(`data-theme='${name}'\\][^{]*\\{([^}]*)\\}`).exec(css)[1];
    for (const [engine, color] of Object.entries(theme.engines)) {
      for (const g of ground) assert.ok(contrast(color, g) >= 3, `${name} ${engine} on ${g}: ${contrast(color, g).toFixed(2)}`);
      assert.ok(block.includes(`--gl-e-${engine}: ${color};`), `${name} ${engine} in the style`);
    }
  }
});

test('a picture leaves out what was not measured', () => {
  const svg = card('en', 'dark', { version: '1.0.1', date: null, lines: { reality: { many: { ghostlane: 1 } } } });
  assert.match(svg, /Eight downloads/);
  assert.doesNotMatch(svg, /list of sites/);
});
