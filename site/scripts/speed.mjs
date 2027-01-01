// What the releases' pages hold of the measurements, made ready for the site:
// the page /benchmarks/, the block on the home page and the pictures of the
// README. Run after collect.mjs (npm run collect).
//
//   node scripts/speed.mjs
//
// For the newest forty v1.0.N tags it asks for ghostlane-speed-results.json
// (the release's table), ghostlane-speed-series.json (the long measurement,
// second by second) and ghostlane-speed-hours.json (every engine for hours,
// minute by minute). SPEED_DATA=<folder> reads <folder>/1.0.N/<file> instead,
// and its folders count as versions, tagged or not. A release without a file
// has none; without any, the page and the links to it are left out.
//
// A file is data of a measurement: nothing of it reaches the site but numbers
// and the names this script knows. Everything it writes is ignored by git.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ENGINES, FOUR, LEVEL, NUMBERS, PROTOCOLS, STEP, STEP_LATER, change, highest, state } from '../src/speed-shared.mjs';
import { THEMES, card } from './speed-cards.mjs';

export const MAX_VERSIONS = 40;
/** The charts beside the other engines show so many of the newest releases; the progress of our own goes back to the first. */
export const MAX_BESIDE = 12;
/** What the first release with a table was measured beside. */
const BEFORE_THE_FIRST = '1.0.557';
export const FILES = { table: 'ghostlane-speed-results.json', series: 'ghostlane-speed-series.json', hours: 'ghostlane-speed-hours.json' };
const REPO = 'https://github.com/ghostlane-project/ghostlane';
/** What the method is, said by docs/speed.md and the scripts; speed.test.mjs holds them to it. */
export const METHOD = { sites: 1.8, limit: 50, connections: 500, page: 64, apart: '1.0.564', away: 40, line: 300, loses: 200,
  // what a minute of the hours is made of (scripts/speed/hours.py): pages, seconds of eight downloads and of an upload, new connections
  minute: { pages: 20, down: 4, up: 2, opened: 50 } };
/** Of the hours, the page draws one value for so many minutes. */
export const EVERY = 5;
const MIB = 1.048576;
// the map's number, and what the release's table calls it
const TABLE = {
  down: 'down_gbit', up: 'up_gbit', many: 'many_gbit', page: 'page_ms', start: 'start_ms',
  down_cpu: 'down_cpu', up_cpu: 'up_cpu', many_cpu: 'many_cpu', mem: 'peak_mib', open: 'open_mib',
  call: 'call_ms', far_page: 'far_page_ms', far: 'far_mbit', far_cpu: 'far_cpu', open_cpu: 'open_cpu',
};
// the table's numbers that are not in the map: shown among all the numbers
const ALSO = { rest: 'rest_mib', starting: 'starting_mib' };
// with the large list only the start and the memory are measured
const LISTS_TABLE = { mem: 'rest_mib', starting: 'starting_mib', start: 'start_ms' };
// the numbers that a release keeps in the history
const HISTORY = ['many', 'down', 'up', 'down_cpu', 'mem', 'open', 'page'];
const VERSION = /^1\.0\.\d{1,5}$/;
const RUN = /^https:\/\/github\.com\/ghostlane-project\/ghostlane\/actions\/runs\/\d{1,20}$/;
const ENGINE_VERSION = /^\d[0-9A-Za-z.-]{0,30}$/;

const finite = (v) => typeof v === 'number' && Number.isFinite(v) && v >= 0;
const object = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const own = (table, key) => Object.prototype.hasOwnProperty.call(table, key);

export function median(values) {
  if (!values.length) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const half = sorted.length >> 1;
  return sorted.length % 2 ? sorted[half] : (sorted[half - 1] + sorted[half]) / 2;
}

const round = (value, digits = 4) => (value === null ? null : Number(value.toPrecision(digits)));

/** How often a value of `ours` is better than one of `theirs`; a tie counts half. */
export function share(ours, theirs, more) {
  let better = 0;
  for (const a of ours) for (const b of theirs) better += a === b ? 0.5 : Number((a > b) === more);
  return better / (ours.length * theirs.length);
}

// ---------------------------------------------------------------- the files

const byNumber = (a, b) => b.localeCompare(a, 'en', { numeric: true });

/** The newest versions that may have measurements, newest first. */
export function versionsOf(repo, folder, max = MAX_VERSIONS) {
  const found = new Set();
  try {
    for (const tag of execFileSync('git', ['-C', repo, 'tag', '--list', 'v1.0.*'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).split('\n')) {
      if (VERSION.test(tag.slice(1))) found.add(tag.slice(1));
    }
  } catch { /* no repository here: the folder alone */ }
  if (folder) for (const name of fs.readdirSync(folder)) if (VERSION.test(name)) found.add(name);
  return [...found].sort(byNumber).slice(0, max);
}

function dayOf(repo, version) {
  try {
    const day = execFileSync('git', ['-C', repo, 'log', '-1', '--format=%cs', `v${version}`], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
    return /^\d{4}-\d\d-\d\d$/.test(day) ? day : null;
  } catch { return null; }
}

export const addressOf = (version, name) => `${REPO}/releases/download/v${version}/${name}`;

/** A release's file, or null where the release has none (404). Three tries, then an error that names the address. */
export async function download(address, { request = fetch, pause = (ms) => new Promise((done) => setTimeout(done, ms)) } = {}) {
  let last;
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    try {
      const answer = await request(address, { signal: AbortSignal.timeout(60_000) });
      if (answer.status === 404) return null;
      if (!answer.ok) throw new Error(`HTTP ${answer.status}`);
      return await answer.text();
    } catch (error) {
      last = error;
      if (attempt < 3) await pause(attempt * 2000);
    }
  }
  throw new Error(`${address}: ${last.message}`);
}

function json(text, address) {
  try {
    const found = JSON.parse(text);
    if (object(found)) return found;
  } catch { /* said below */ }
  throw new Error(`${address}: not a measurement's file`);
}

function versionsOfEngines(engines) {
  const out = {};
  for (const engine of ENGINES) {
    const said = engines?.[engine];
    const version = typeof said === 'string' ? said : said?.version;
    if (typeof version === 'string' && ENGINE_VERSION.test(version)) out[engine] = version;
  }
  return out;
}

/** A release's table: {run, engines, lines: {line: {engine: [{number: value}]}}}, memory in MB. */
export function readTable(text, address) {
  const file = json(text, address);
  if (!Array.isArray(file.parts)) throw new Error(`${address}: not a release's table`);
  const lines = {};
  for (const part of file.parts) {
    if (!object(part?.lines)) throw new Error(`${address}: not a release's table`);
    for (const [line, engines] of Object.entries(part.lines)) {
      if (!own(PROTOCOLS, line) || !object(engines)) continue;
      const names = line === 'lists' ? LISTS_TABLE : { ...TABLE, ...ALSO };
      for (const engine of ENGINES) {
        const tries = (Array.isArray(engines[engine]?.tries) ? engines[engine].tries : []).map((one) => {
          const out = {};
          for (const [name, theirs] of Object.entries(names)) {
            if (finite(one?.[theirs])) out[name] = one[theirs] * (theirs.endsWith('_mib') ? MIB : 1);
          }
          return out;
        }).filter((one) => Object.keys(one).length);
        if (tries.length) (lines[line] ??= {})[engine] = tries;
      }
    }
  }
  return {
    run: RUN.test(file.run) ? file.run : null, before: VERSION.test(file.before) ? file.before : null, engines: versionsOfEngines(file.engines), lines,
  };
}

// the rows of a try's series: how long each is, and which values may be missing
const SERIES = { d: [4, [2]], u: [4, [2]], m: [4, [2]], p: [2, []], g: [2, []], o: [3, []] };

function readTry(one) {
  if (!object(one) || !Array.isArray(one.s)) return null;
  const out = { s: one.s.filter(finite) };
  for (const [key, [size, empty]] of Object.entries(SERIES)) {
    if (!Array.isArray(one[key])) return null;
    out[key] = one[key].filter((row) => Array.isArray(row) && row.length === size
      && row.every((v, i) => finite(v) || (v === null && empty.includes(i))));
  }
  return out;
}

function readCell(cell) {
  if (!object(cell) || !finite(cell.now)) return null;
  const rival = (r) => (Array.isArray(r) && Number.isInteger(r[0]) && r[0] > 0 && r[0] < ENGINES.length && r.slice(1, 4).every(finite)
    ? r.slice(0, 4) : null);
  return { now: cell.now, best: rival(cell.best), before: rival(cell.before) };
}

/** The long measurement: {run, engines, protocols: [{id, map, e: {engine: [tries]}}]}. */
export function readSeries(text, address) {
  const file = json(text, address);
  if (!Array.isArray(file.lines)) throw new Error(`${address}: not a long measurement`);
  const protocols = [];
  for (const line of file.lines) {
    if (!object(line) || !own(PROTOCOLS, line.id) || line.id === 'lists' || !object(line.e) || !object(line.map)) continue;
    const e = {};
    ENGINES.forEach((engine, place) => {
      const tries = (Array.isArray(line.e[place]) ? line.e[place] : []).map(readTry).filter(Boolean);
      if (tries.length) e[engine] = tries;
    });
    if (!e.ghostlane) continue;
    const map = {};
    for (const name of Object.keys(NUMBERS)) {
      const cell = readCell(line.map[name]);
      if (cell) map[name] = cell;
    }
    protocols.push({ id: line.id, map, e });
  }
  return { run: RUN.test(file.run) ? file.run : null, engines: versionsOfEngines(file.engines), protocols };
}

// a row of the hours: minute, MB at the end of its silence, the most of the minute, ms of a page, what failed
function minuteOf(row) {
  if (!Array.isArray(row) || row.length !== 5) return false;
  const [minute, rest, most, page, failed] = row;
  return Number.isInteger(minute) && minute >= 0 && minute <= 24 * 60 && finite(rest) && rest > 0 && rest < 1e5
    && [most, page].every((v) => v === null || finite(v)) && finite(failed);
}

/** Every engine for hours: {version, run, line, engines, hours: {engine: [rows]}}. */
export function readHours(text, address) {
  const file = json(text, address);
  if (!VERSION.test(file.version) || !own(PROTOCOLS, file.line) || file.line === 'lists' || !object(file.hours)) {
    throw new Error(`${address}: not a measurement of hours`);
  }
  const hours = {};
  for (const engine of FOUR) {
    const rows = (Array.isArray(file.hours[engine]) ? file.hours[engine] : []).filter(minuteOf);
    // row 0 is the start, before any silence
    if (rows.some((row) => row[0] > 0)) hours[engine] = rows;
  }
  return {
    version: file.version, run: RUN.test(file.run) ? file.run : null, line: file.line, engines: versionsOfEngines(file.engines), hours,
  };
}

// ------------------------------------------------------------- the numbers

/** The middle value of every number of a table: {line: {number: {engine: value}}}. */
export function middles(table) {
  const out = {};
  for (const [line, engines] of Object.entries(table.lines)) {
    for (const [engine, tries] of Object.entries(engines)) {
      for (const name of Object.keys(line === 'lists' ? LISTS_TABLE : { ...TABLE, ...ALSO })) {
        const values = tries.map((one) => one[name]).filter((v) => v !== undefined);
        if (values.length) (((out[line] ??= {})[name] ??= {}))[engine] = round(median(values));
      }
    }
  }
  return out;
}

const cellOf = (now, [engine, value, ratio, part]) => ({ now, best: [ENGINES[engine], value, ratio, state(ratio, part)] });

/** The map out of the long measurement. */
export function seriesMap(series) {
  return series.protocols.map(({ id, map }) => ({
    id,
    cells: Object.fromEntries(Object.entries(map).filter(([, c]) => c.best).map(([name, c]) => [name, cellOf(c.now, c.best)])),
  })).filter((row) => Object.keys(row.cells).length);
}

/** The map out of a release's table, by the same rule. */
export function tableMap(table) {
  const rows = [];
  for (const line of Object.keys(PROTOCOLS)) {
    const engines = table.lines[line];
    if (!engines?.ghostlane) continue;
    const cells = {};
    for (const name of Object.keys(NUMBERS)) {
      const more = NUMBERS[name] > 0;
      const of = (engine) => (engines[engine] ?? []).map((one) => one[name]).filter((v) => v !== undefined);
      const ours = of('ghostlane');
      if (!ours.length) continue;
      let best = null;
      for (const engine of FOUR.slice(1)) {
        const theirs = of(engine);
        if (!theirs.length) continue;
        const was = median(theirs);
        const now = median(ours);
        const ratio = was && now ? (more ? now / was : was / now) : 1;
        if (!best || ratio < best[2]) best = [ENGINES.indexOf(engine), round(was), round(ratio), round(share(ours, theirs, more), 3)];
      }
      if (best) cells[name] = cellOf(round(median(ours)), best);
    }
    if (Object.keys(cells).length) rows.push({ id: line, cells });
  }
  return rows;
}

/** The long measurement's map, and in it what only the release's table measures; `extra` names those numbers. */
export function together(rows, table) {
  const long = new Set(rows.flatMap((row) => Object.keys(row.cells)));
  const extra = Object.keys(NUMBERS).filter((name) => !long.has(name));
  const more = new Map((table ? tableMap(table) : []).map((row) => [row.id, Object.entries(row.cells).filter(([name]) => extra.includes(name))]));
  return { extra, rows: rows.map((row) => ({ ...row, cells: { ...row.cells, ...Object.fromEntries(more.get(row.id) ?? []) } })) };
}

/** How many cells are ahead, level and behind. */
export function count(rows) {
  const out = { ahead: 0, level: 0, behind: 0, total: 0 };
  for (const row of rows) {
    for (const cell of Object.values(row.cells)) {
      out[cell.best[3]] += 1;
      out.total += 1;
    }
  }
  return out;
}

const behindIn = (rows, version, from) => rows.flatMap((row) => Object.entries(row.cells)
  .filter(([, cell]) => cell.best[3] === 'behind')
  .map(([name, cell]) => ({ version, from, line: row.id, number: name, engine: cell.best[0], ours: cell.now, theirs: cell.best[1], ratio: cell.best[2] })));

/** The typical lead of every number: the middle ratio over the protocols. */
export function leads(rows) {
  const out = {};
  for (const name of Object.keys(NUMBERS)) {
    const ratios = rows.map((row) => row.cells[name]?.best[2]).filter((v) => v !== undefined);
    if (ratios.length) out[name] = round(median(ratios), 3);
  }
  return out;
}

/** In how many protocols a number was measured beside others. */
export const measuredIn = (rows, name) => rows.filter((row) => row.cells[name]).length;

/** One release of the history: ours, the best other of the same run, and how many times ours is better. */
export function historyOf(version, table) {
  const values = middles(table);
  const lines = {};
  for (const [line, numbers] of Object.entries(values)) {
    for (const name of HISTORY) {
      const by = numbers[name];
      if (by?.ghostlane === undefined) continue;
      const more = (NUMBERS[name] ?? -1) > 0;
      const others = FOUR.slice(1).filter((e) => by[e] !== undefined);
      if (!others.length) continue;
      const engine = others.reduce((a, b) => ((by[b] > by[a]) === more ? b : a));
      const ratio = by.ghostlane && by[engine] ? (more ? by.ghostlane / by[engine] : by[engine] / by.ghostlane) : 1;
      (lines[line] ??= {})[name] = { ours: by.ghostlane, best: by[engine], engine, ratio: round(ratio, 3) };
    }
  }
  return { version, lines };
}

/**
 * What a release changed: its numbers beside those of the release before it, on
 * the same machine in the same run. {version, before, lines: {line: {number:
 * [now, before, how many times better, 'better' | 'same' | 'worse']}}}, or null.
 */
export function stepOf(version, before, table) {
  const lines = {};
  // a file that names the release before is of the time when the engines take turns
  const numbers = table.before ? [...STEP, ...STEP_LATER] : STEP;
  for (const line of Object.keys(PROTOCOLS)) {
    const engines = table.lines[line];
    for (const name of line === 'lists' ? Object.keys(LISTS_TABLE) : numbers) {
      const of = (engine) => (engines?.[engine] ?? []).map((one) => one[name]).filter((v) => v !== undefined);
      const [ours, theirs] = [of('ghostlane'), of('previous')];
      const [now, was] = [median(ours), median(theirs)];
      if (!now || !was) continue;
      const more = (NUMBERS[name] ?? -1) > 0;
      const ratio = more ? now / was : was / now;
      (lines[line] ??= {})[name] = [round(now), round(was), round(ratio, 3), change(ratio, share(ours, theirs, more))];
    }
  }
  return Object.keys(lines).length ? { version, before, lines } : null;
}

/**
 * The steps, oldest first, and where each number has come by them: how many
 * times better it is than in the release before the first step. The steps are
 * multiplied, as every one is measured against the release the last one ended
 * with; what did not change for certain counts as the same. `all` is the middle
 * of the protocols that every step has; a number that came later begins at its
 * own first step.
 */
export function progress(releasesMeasured) {
  const steps = [];
  for (const release of [...releasesMeasured].reverse()) {
    const step = stepOf(release.version, release.table.before ?? steps.at(-1)?.version ?? BEFORE_THE_FIRST, release.table);
    if (step) steps.push(step);
  }
  if (!steps.length) return null;
  const since = {};
  for (const line of Object.keys(PROTOCOLS)) {
    for (const name of line === 'lists' ? Object.keys(LISTS_TABLE) : [...STEP, ...STEP_LATER]) {
      let at = null;
      const way = steps.map(({ lines }) => {
        const [, , ratio, state_] = lines[line]?.[name] ?? [];
        if (ratio === undefined) return at;
        at = (at ?? 1) * (state_ === 'same' ? 1 : ratio);
        return at;
      });
      if (at !== null) (since[line] ??= {})[name] = way.map((v) => round(v, 3));
    }
  }
  const whole = Object.keys(since).filter((line) => line !== 'lists' && steps.every((step) => step.lines[line]));
  const all = {};
  for (const name of [...STEP, ...STEP_LATER]) {
    const first = Math.min(...whole.map((line) => since[line][name]?.findIndex((v) => v !== null) ?? Infinity));
    const known = whole.filter((line) => since[line][name]?.slice(first).every((v) => v !== null));
    if (known.length) all[name] = steps.map((_, i) => (i < first ? null : round(median(known.map((line) => since[line][name][i])), 3)));
  }
  return { first: steps[0].before, steps, since, all, protocols: whole.length };
}

/** The highest memory of every engine, for each protocol: over the long load, and with connections open. */
export function peaks(series) {
  const out = {};
  for (const { id, e } of series.protocols) {
    for (const [engine, tries] of Object.entries(e)) {
      const over = highest(tries.flatMap((t) => t.g.map((row) => row[1])));
      const open = highest(tries.flatMap((t) => t.o.filter((row) => row[1]).map((row) => row[2])));
      if (over !== null) ((out[id] ??= { g: {}, o: {} }).g)[engine] = over;
      if (open !== null) ((out[id] ??= { g: {}, o: {} }).o)[engine] = open;
    }
  }
  return out;
}

/**
 * The hours as the page draws them: for each engine the middle of the memory at the end of the silence over every
 * EVERY minutes, the first value at minute EVERY. Null without Ghostlane.
 */
export function hoursOf(measured) {
  if (!measured?.hours.ghostlane) return null;
  const { hours, ...about } = measured;
  const minutes = Math.max(...Object.values(hours).flatMap((rows) => rows.map((row) => row[0])));
  const points = Object.fromEntries(Object.entries(hours).map(([engine, rows]) => [engine,
    Array.from({ length: Math.ceil(minutes / EVERY) }, (_, i) => round(median(rows
      .filter(([minute]) => minute > i * EVERY && minute <= (i + 1) * EVERY).map((row) => row[1])), 3))]));
  return { ...about, every: EVERY, minutes, points };
}

/** The commands of docs/speed.md, "Run it yourself". */
export function commandsOf(text) {
  const block = /## Run it yourself[\s\S]*?```bash\n([\s\S]*?)```/.exec(text)?.[1];
  return block ? block.trim().split('\n') : [];
}

/**
 * All the pages say, from the releases measured: [{version, table, series, hours}],
 * newest first. Without any measurement: {version: null}.
 */
export function summary(releases, commands = []) {
  const measured = releases.filter((r) => r.table || r.series);
  if (!measured.length) return { version: null };
  const tables = measured.filter((r) => r.table && Object.keys(r.table.lines).length);
  const tabled = tables[0];
  const long = measured.find((r) => r.series && r.series.protocols.length);
  // the count and the map: of the newest release measured, the long measurement first
  const newest = measured[0];
  const source = newest.series?.protocols.length ? 'series' : 'table';
  const { rows, extra } = source === 'series' ? together(seriesMap(newest.series), newest.table) : { rows: tableMap(newest.table), extra: [] };
  const behind = behindIn(rows, newest.version, source);
  // where the release's table says otherwise than the long measurement, and the large list, which only the table has
  if (source === 'series' && tabled) {
    behind.push(...behindIn(tableMap(tabled.table), tabled.version, 'table')
      .filter((b) => b.line === 'lists' || tabled !== newest || !extra.includes(b.number)));
  }
  return {
    version: newest.version,
    method: METHOD,
    source,
    run: newest[source].run ?? null,
    engines: newest[source].engines,
    counts: count(rows),
    leads: leads(rows),
    map: rows,
    behind,
    table: tabled ? {
      version: tabled.version, run: tabled.table.run, engines: tabled.table.engines, values: middles(tabled.table),
      tries: Math.max(0, ...Object.values(tabled.table.lines).flatMap((l) => Object.values(l).map((t) => t.length))),
    } : null,
    series: long ? { version: long.version, engines: long.series.engines, protocols: long.series.protocols.map((p) => p.id), peaks: peaks(long.series) } : null,
    history: tables.slice(0, MAX_BESIDE).map((r) => historyOf(r.version, r.table)).reverse(),
    progress: progress(tables),
    hours: hoursOf(releases.find((r) => r.hours?.hours.ghostlane)?.hours),
    files: releases.flatMap((r) => Object.entries(FILES).filter(([kind]) => r[kind]).map(([, name]) => ({ version: r.version, name, url: addressOf(r.version, name) }))),
    commands,
  };
}

// --------------------------------------------------------------- the output

/** Reads the releases of `versions`: from `folder`, or from the releases' pages. */
export async function releases(versions, folder, options) {
  const out = [];
  for (const version of versions) {
    const found = { version };
    for (const [kind, name] of Object.entries(FILES)) {
      let text = null;
      let address = addressOf(version, name);
      if (folder) {
        address = path.join(folder, version, name);
        if (fs.existsSync(address)) text = fs.readFileSync(address, 'utf8');
      } else {
        text = await download(address, options);
      }
      if (text !== null) found[kind] = { table: readTable, series: readSeries, hours: readHours }[kind](text, address);
    }
    out.push(found);
  }
  return out;
}

/**
 * The three figures of the home page: memory with the large list and with connections open, ours and the best other of
 * the newest table, and how many times faster one download is in the middle over the protocols.
 */
export function homeOf(data) {
  const values = data.table?.values;
  const figure = (line, name) => {
    const by = values?.[line]?.[name];
    const others = FOUR.slice(1).filter((e) => by?.[e] !== undefined);
    if (by?.ghostlane === undefined || !others.length) return null;
    const engine = others.reduce((a, b) => ((by[b] > by[a]) === NUMBERS[name] > 0 ? b : a));
    return { ours: by.ghostlane, best: by[engine], engine };
  };
  const figures = { lists: figure('lists', 'mem'), open: figure('reality', 'open') };
  const lead = data.leads.down > LEVEL ? { down: data.leads.down, protocols: measuredIn(data.map, 'down'), version: data.version } : null;
  return lead || Object.values(figures).some(Boolean)
    ? { version: data.table?.version ?? data.version, method: data.method, figures, lead } : null;
}

/** Writes what the site is built from, below `site`. */
export function write(site, found, { commands = [], day = () => null } = {}) {
  const data = summary(found, commands);
  const put = (name, text) => {
    const file = path.join(site, name);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, text);
  };
  for (const folder of ['static/benchmarks', 'static/benchmarks-card']) fs.rmSync(path.join(site, folder), { recursive: true, force: true });
  put('src/data/speed.json', `${JSON.stringify(data)}\n`);
  for (const release of found) {
    for (const { id, e } of release.series?.protocols ?? []) {
      put(`static/benchmarks/data/${release.version}/${id}.json`, JSON.stringify(e));
    }
  }
  // the pictures: one folder for every release with a table, and "latest"
  let latest = true;
  for (const release of found) {
    if (!release.table) continue;
    const lines = middles(release.table);
    if (!Object.values(lines).some((numbers) => Object.values(numbers).some((by) => by.ghostlane !== undefined))) continue;
    for (const lang of ['en', 'ru']) {
      for (const theme of Object.keys(THEMES)) {
        const picture = card(lang, theme, { version: release.version, date: day(release.version), lines });
        put(`static/benchmarks-card/${release.version}/card-${lang}-${theme}.svg`, picture);
        if (latest) put(`static/benchmarks-card/latest/card-${lang}-${theme}.svg`, picture);
      }
    }
    latest = false;
  }
  // the menu, the footer and the home page ask site.json what there is, as for a section
  const about = path.join(site, 'src/data/site.json');
  const said = JSON.parse(fs.readFileSync(about, 'utf8'));
  delete said.links.benchmarks;
  delete said.speed;
  if (data.version) {
    said.links.benchmarks = '/benchmarks/';
    said.speed = homeOf(data);
  }
  fs.writeFileSync(about, `${JSON.stringify(said, null, 2)}\n`);
  return data;
}

async function main() {
  const site = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const repo = path.resolve(site, '..');
  const folder = process.env.SPEED_DATA ? path.resolve(process.env.SPEED_DATA) : null;
  const versions = versionsOf(repo, folder);
  const found = await releases(versions, folder);
  const commands = commandsOf(fs.readFileSync(path.join(repo, 'docs/speed.md'), 'utf8'));
  const data = write(site, found, { commands, day: (v) => dayOf(repo, v) });
  if (!data.version) {
    console.log(`speed: no measurements among ${versions.length} versions, no page`);
    return;
  }
  const { ahead, level, behind, total } = data.counts;
  console.log(`speed: ${data.version} (${data.source}), ${ahead} ahead, ${level} level, ${behind} behind of ${total}; `
    + `table ${data.table?.version ?? 'none'}, long measurement ${data.series?.version ?? 'none'}, ${data.history.length} releases in the history`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === fs.realpathSync(process.argv[1])) await main();
