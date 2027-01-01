// The charts of /benchmarks/: time series of the long measurement, loaded when
// they come into view, and the small charts of one number release by release.
// A chart is left to right in every language. An engine is told by its colour
// and by its line (solid, dashed, dotted) or its mark (dot, square, triangle).
import React, { useEffect, useRef, useState } from 'react';
import { ENGINES, FOUR, TITLES, number, times, upTo } from '../speed-shared.mjs';

const DASH = { ghostlane: undefined, singbox: '7 4', xray: '2 3', mihomo: '10 3 2 3', previous: '16 6' };
const colorOf = (engine) => `var(--gl-e-${engine})`;

/** The mark of a dot chart, at x, y. */
function mark(engine, x, y, r) {
  if (engine === 'singbox') return `M${x - r} ${y - r}h${2 * r}v${2 * r}h${-2 * r}z`;
  if (engine === 'xray') return `M${x} ${y - r * 1.3}l${r * 1.2} ${r * 2.1}h${-r * 2.4}z`;
  if (engine === 'mihomo') return `M${x} ${y - r * 1.4}l${r * 1.4} ${r * 1.4}l${-r * 1.4} ${r * 1.4}l${-r * 1.4} ${-r * 1.4}z`;
  if (engine === 'previous') return `M${x - r} ${y - r}l${2 * r} ${2 * r}m0 ${-2 * r}l${-2 * r} ${2 * r}`;
  return `M${x - r} ${y}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`;
}

export function Legend({ engines, previous, dots }) {
  return (
    <ul className="bm-legend">
      {engines.map((engine) => (
        <li key={engine}>
          <svg width="34" height="10" viewBox="0 0 34 10" aria-hidden="true">
            {dots
              ? <path d={mark(engine, 17, 5, 3.5)} fill={colorOf(engine)} stroke={colorOf(engine)} />
              : <line x1="0" y1="5" x2="34" y2="5" stroke={colorOf(engine)} strokeWidth={engine === 'ghostlane' ? 4 : 2.5} strokeDasharray={DASH[engine]} />}
          </svg>
          {engine === 'previous' ? previous : TITLES[engine]}
        </li>
      ))}
    </ul>
  );
}

// ------------------------------------------------------------- the points

const files = new Map();
function points(version, protocol) {
  const address = `/benchmarks/data/${version}/${protocol}.json`;
  if (!files.has(address)) {
    files.set(address, fetch(address).then((answer) => {
      if (!answer.ok) throw new Error(answer.status);
      return answer.json();
    }).catch((error) => { files.delete(address); throw error; }));
  }
  return files.get(address);
}

/** Whether the element has come near the screen. */
function useSeen(ref) {
  const [seen, setSeen] = useState(false);
  useEffect(() => {
    if (!window.IntersectionObserver) { setSeen(true); return undefined; }
    const watcher = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) { setSeen(true); watcher.disconnect(); }
    }, { rootMargin: '300px' });
    watcher.observe(ref.current);
    return () => watcher.disconnect();
  }, [ref]);
  return seen;
}

function usePoints(version, protocol, wanted) {
  const [state, setState] = useState({});
  useEffect(() => {
    let here = true;
    if (wanted && protocol) {
      points(version, protocol)
        .then((data) => here && setState({ protocol, data }))
        .catch(() => here && setState({ protocol, failed: true }));
    }
    return () => { here = false; };
  }, [version, protocol, wanted]);
  return state.protocol === protocol ? state : {};
}

// ------------------------------------------------------------ over time

/** What each chart takes from a try, and how it is drawn. */
const KINDS = {
  down: { of: (t) => t.d.map((r) => [r[0], r[1]]), unit: 'gbit' },
  up: { of: (t) => t.u.map((r) => [r[0], r[1]]), unit: 'gbit' },
  many: { of: (t) => t.m.map((r) => [r[0], r[1]]), unit: 'gbit' },
  page: { of: (t) => t.p, unit: 'ms', dots: true, log: true },
  start: { of: (t) => t.s.map((v, n) => [n, v]), unit: 'ms', dots: true },
  down_cpu: { of: (t) => t.d.map((r) => [r[0], r[2]]), unit: 'cpu' },
  up_cpu: { of: (t) => t.u.map((r) => [r[0], r[2]]), unit: 'cpu' },
  many_cpu: { of: (t) => t.m.map((r) => [r[0], r[2]]), unit: 'cpu' },
  mem: { of: (t) => t.g, unit: 'mb', logFrom: 200 },
  open: { of: (t) => t.o.map((r) => [r[0], r[2]]), unit: 'mb', logFrom: 200 },
  many_wait: { of: (t) => t.m.map((r) => [r[0], r[3]]), unit: 'ms', log: true },
};
const NAMES = { g: 'mem', o: 'open' };
/**
 * Memory over hours: x is in hours, a point for every `step` of them. The axis has a mark at every hour, the pointer
 * and the keys go from point to point, and with nothing pointed at the last values are said.
 */
const overHours = (step, length, words) => ({
  of: (t) => t,
  unit: 'mb',
  length,
  marks: Array.from({ length: Math.floor(length) + 1 }, (_, i) => i),
  snap: (x) => Math.min(length, Math.max(step, Math.round(x / step) * step)),
  mark: (x) => `${x} ${words.units.h}`,
  moment: (x) => {
    const minutes = Math.round(x * 60);
    return `${Math.floor(minutes / 60)} ${words.units.h} ${minutes % 60} ${words.units.min}`;
  },
  rest: [`${length} ${words.units.h}`, (list) => list.at(-1)?.[1]],
});

const nice = (v) => {
  const p = 10 ** Math.floor(Math.log10(v));
  return [1, 1.5, 2, 3, 4, 5, 6, 8, 10].map((x) => x * p).find((x) => x >= v) ?? v;
};

function TimeChart({ data, kind, spec, engines, title, words, lang, previous, height = 200 }) {
  const box = useRef(null);
  const [width, setWidth] = useState(0);
  const [at, setAt] = useState(null);
  useEffect(() => {
    const measure = () => setWidth(box.current.clientWidth);
    measure();
    if (!window.ResizeObserver) return undefined;
    const watcher = new ResizeObserver(measure);
    watcher.observe(box.current);
    return () => watcher.disconnect();
  }, []);
  const {
    of, unit, dots, log: always, logFrom, length: span, marks, snap = (v) => v, mark: said, moment: momentOf, rest,
  } = spec ?? KINDS[kind];
  const sets = engines.filter((e) => data[e]).map((engine) => [engine, data[engine].map((t) => of(t).filter((p) => p[1] !== null))]);
  const all = sets.flatMap(([, tries]) => tries.flat());
  // the room is held before the chart is drawn, so that a scroll to it lands
  if (!all.length) return <div ref={box} className="bm-chart" />;
  const values = all.map((p) => p[1]);
  const most = Math.max(...values);
  const log = always || (logFrom && most > logFrom);
  const runs = Math.max(...sets.map(([, tries]) => tries.length));
  const length = span ?? (Math.max(...all.map((p) => p[0])) * 1.01 || 1);
  const gap = length * 0.05;
  const left = 46;
  const right = 6;
  const top = 8;
  const bottom = 20;
  const W = Math.max(width, 200);
  const x = (v, run) => left + ((v + run * (length + gap)) / (runs * length + (runs - 1) * gap)) * (W - left - right);
  const high = log ? 10 ** Math.ceil(Math.log10(most)) : nice(most * 1.02);
  const low = log ? 10 ** Math.floor(Math.log10(Math.max(0.1, Math.min(...values)))) : 0;
  const y = (v) => (log
    ? top + ((Math.log10(high) - Math.log10(Math.max(v, low))) / (Math.log10(high) - Math.log10(low) || 1)) * (height - top - bottom)
    : top + (1 - v / high) * (height - top - bottom));
  const ticks = log
    ? Array.from({ length: Math.round(Math.log10(high / low)) + 1 }, (_, i) => low * 10 ** i)
    : [0, high / 2, high];
  const end = (run) => (kind === 'start' ? `${Math.round(length) + 1}` : `${Math.round(length)} ${words.units.s}`);
  const near = (list, value) => list.reduce((best, p) => (!best || Math.abs(p[0] - value) < Math.abs(best[0] - value) ? p : best), null);
  const rows = at ? sets.map(([engine, tries]) => [engine, near(tries[at.run] ?? [], at.x)]).filter(([, p]) => p) : [];
  const moment = at && (momentOf?.(at.x) ?? (kind === 'start' ? `${words.units.start} ${Math.round(at.x) + 1}` : `${Math.round(at.x)} ${words.units.s}`));
  // with nothing pointed at: what the whole chart comes to, of memory its highest point
  const sum = unit === 'mb' ? 'most' : 'middle';
  const sums = sets.map(([engine, tries]) => {
    const found = tries.flat().map((p) => p[1]).sort((a, b) => a - b);
    return [engine, rest ? rest[1](tries[0]) : found[sum === 'most' ? found.length - 1 : found.length >> 1]];
  }).filter(([, value]) => value !== undefined);
  const move = (event) => {
    const rect = event.currentTarget.getBoundingClientRect();
    const f = ((event.clientX - rect.left - left) / (W - left - right)) * (runs * length + (runs - 1) * gap);
    const run = Math.max(0, Math.min(runs - 1, Math.floor(f / (length + gap))));
    setAt({ run, x: snap(Math.max(0, Math.min(length, f - run * (length + gap)))) });
  };
  const key = (event) => {
    const step = length / (event.shiftKey ? 10 : 60);
    const from = at ?? { run: 0, x: 0 };
    let { run, x: to } = from;
    if (event.key === 'ArrowRight') to += step;
    else if (event.key === 'ArrowLeft') to -= step;
    else if (event.key === 'Home') { run = 0; to = 0; }
    else if (event.key === 'End') { run = runs - 1; to = length; }
    else if (event.key === 'Escape') { setAt(null); return; }
    else return;
    event.preventDefault();
    if (to > length && run < runs - 1) { run += 1; to = 0; }
    if (to < 0 && run > 0) { run -= 1; to = length; }
    setAt({ run, x: snap(Math.max(0, Math.min(length, to))) });
  };
  const label = `${title}${words.comma}${words.units[unit]}`;
  return (
    <div ref={box} className="bm-chart" dir="ltr" style={{ minHeight: height }}>
      {width > 0 && (
        <svg
          width={W}
          height={height}
          viewBox={`0 0 ${W} ${height}`}
          role="img"
          aria-label={label}
          tabIndex={0}
          onPointerMove={move}
          onPointerDown={move}
          onPointerLeave={() => setAt(null)}
          onKeyDown={key}
          onBlur={() => setAt(null)}
        >
          {ticks.map((v) => (
            <g key={v}>
              <line className="bm-grid-line" x1={left} x2={W - right} y1={y(v)} y2={y(v)} />
              <text x={left - 6} y={y(v) + 4} textAnchor="end">{number(v, lang)}</text>
            </g>
          ))}
          {Array.from({ length: runs }, (_, run) => (
            <g key={run}>
              {marks ? marks.map((v) => (
                <text key={v} x={x(v, run)} y={height - 4} textAnchor={v === 0 ? 'start' : v === length ? 'end' : 'middle'}>{said(v)}</text>
              )) : (
                <>
                  <text x={x(0, run)} y={height - 4}>{kind === 'start' ? '1' : `0 ${words.units.s}`}</text>
                  <text x={x(length, run)} y={height - 4} textAnchor="end">{end(run)}</text>
                </>
              )}
              {run > 0 && <line className="bm-grid-line" x1={x(-gap / 2, run)} x2={x(-gap / 2, run)} y1={top} y2={height - bottom} />}
            </g>
          ))}
          {[...sets].reverse().map(([engine, tries]) => tries.map((list, run) => (dots
            ? <path key={`${engine}${run}`} d={list.map(([a, b]) => mark(engine, +x(a, run).toFixed(1), +y(b).toFixed(1), 2.2)).join('')} fill={colorOf(engine)} stroke={colorOf(engine)} strokeWidth="0.8" fillOpacity="0.8" />
            : <path key={`${engine}${run}`} d={list.map(([a, b], i) => `${i ? 'L' : 'M'}${x(a, run).toFixed(1)} ${y(b).toFixed(1)}`).join('')} fill="none" stroke={colorOf(engine)} strokeWidth={engine === 'ghostlane' ? 2.4 : 1.5} strokeDasharray={DASH[engine]} strokeLinejoin="round" />)))}
          {at && <line className="bm-cursor" x1={x(at.x, at.run)} x2={x(at.x, at.run)} y1={top} y2={height - bottom} />}
        </svg>
      )}
      <div className="bm-tip" aria-live={at ? 'polite' : 'off'}>
        <b>{at ? moment : rest?.[0] ?? words.units[sum]}</b>
        {(at ? rows.map(([engine, p]) => [engine, p[1]]) : sums).map(([engine, value]) => (
          <span key={engine}><i style={{ background: colorOf(engine) }} />{engine === 'previous' ? previous : TITLES[engine]} {number(value, lang)}</span>
        ))}
      </div>
    </div>
  );
}

/** One chart of the memory section: kind g (the whole run) or o (connections). */
export function LoadChart({ version, protocol, kind, title, words, lang }) {
  const box = useRef(null);
  const seen = useSeen(box);
  const { data, failed } = usePoints(version, protocol, seen);
  return (
    <figure ref={box} className="bm-figurebox">
      <figcaption>{title}{words.comma}{words.units.mb}</figcaption>
      {!data && <p className="bm-dim">{failed ? words.failed : words.loading}</p>}
      {data && <TimeChart key={protocol} data={data} kind={NAMES[kind]} engines={FOUR} title={title} words={words} lang={lang} />}
    </figure>
  );
}

/** The memory of every engine over the hours: {every, minutes, points: {engine: [MB]}}. */
export function HoursChart({ hours, title, words, lang }) {
  const data = Object.fromEntries(Object.entries(hours.points)
    .map(([engine, values]) => [engine, [values.map((v, i) => [Math.min(hours.minutes, (i + 1) * hours.every) / 60, v])]]));
  const engines = FOUR.filter((e) => data[e]);
  return (
    <figure className="bm-figurebox">
      <figcaption>{title}{words.comma}{words.units.mb}</figcaption>
      <Legend engines={engines} />
      <TimeChart data={data} spec={overHours(hours.every / 60, hours.minutes / 60, words)} engines={engines} title={title} words={words} lang={lang} />
    </figure>
  );
}

/** Every number of one protocol over time. */
export function ProtocolCharts({ version, protocols, picked, onProtocol, words, lang, previous }) {
  const box = useRef(null);
  const seen = useSeen(box);
  const { data, failed } = usePoints(version, picked.protocol, seen);
  const [off, setOff] = useState(() => new Set(['previous']));
  const toggle = (engine) => setOff((old) => {
    const next = new Set(old);
    if (!next.delete(engine)) next.add(engine);
    return ENGINES.every((e) => next.has(e)) ? old : next;
  });
  const engines = ENGINES.filter((e) => !off.has(e));
  const offered = ENGINES.filter((e) => (e === 'previous' ? previous : true) && (!data || data[e]));
  useEffect(() => {
    if (picked.number && data) document.getElementById(`chart-${picked.number}`)?.scrollIntoView({ block: 'center' });
  }, [picked, data]);
  return (
    <div ref={box} id="charts" className="bm-charts">
      <h3>{words.charts}</h3>
      <p>{words.chartsLead} Ghostlane {version}.</p>
      <p className="bm-pick">
        <label htmlFor="bm-protocol">{words.protocol}</label>
        <select id="bm-protocol" value={picked.protocol} onChange={(e) => onProtocol(e.target.value)}>
          {protocols.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
        </select>
      </p>
      <div className="bm-engines" role="group" aria-label={words.engines}>
        {offered.map((engine) => (
          <button key={engine} type="button" aria-pressed={!off.has(engine)} onClick={() => toggle(engine)} style={{ '--bm-c': colorOf(engine) }}>
            {engine === 'previous' ? previous : TITLES[engine]}
          </button>
        ))}
      </div>
      <Legend engines={engines.filter((e) => offered.includes(e))} previous={previous} />
      {!data && <p className="bm-dim">{failed ? words.failed : words.loading}</p>}
      {data && (
        <div className="bm-two">
          {Object.keys(KINDS).map((kind) => (
            <figure key={`${picked.protocol} ${kind}`} id={`chart-${kind}`} className={`bm-figurebox${picked.number === kind ? ' bm-picked' : ''}`}>
              <figcaption>{words.long[kind]}{KINDS[kind].log ? ' (log)' : ''}</figcaption>
              {KINDS[kind].dots && <Legend engines={engines.filter((e) => data[e])} previous={previous} dots />}
              <TimeChart data={data} kind={kind} engines={engines} title={words.long[kind]} words={words} lang={lang} previous={previous} />
            </figure>
          ))}
        </div>
      )}
    </div>
  );
}

// ------------------------------------------------------- release by release

/** One number, release by release: how many times Ghostlane is better than the best other of the same run. */
export function HistoryChart({ title, label, points, apart, lang }) {
  const say = (p) => `${p.version}: Ghostlane ${number(p.ours, lang)}, ${TITLES[p.engine]} ${number(p.best, lang)} (${times(p.ratio, lang)})`;
  return <RatioChart title={title} label={label} points={points} split={points.findIndex((p) => !upTo(p.version, apart))} say={say} lang={lang} />;
}

/**
 * One number release by release: {version, ratio}, and no ratio where a release
 * has none. The middle line is ×1, and twice as good is as far above it as half
 * as good is below. `split` is the first point after a change of the method.
 */
export function RatioChart({ title, label, points: all, split = -1, say, lang }) {
  const measured = all.filter((p) => p.ratio);
  const [shown, setShown] = useState(null);
  const W = 320;
  const H = 150;
  const left = 40;
  const right = 14;
  const top = 12;
  const bottom = 22;
  const logs = all.map((p) => (p.ratio ? Math.log2(p.ratio) : null));
  const found = logs.filter((v) => v !== null);
  const high = Math.max(0.4, ...found) * 1.15;
  const low = Math.min(-0.4, ...found) * 1.15;
  const x = (i) => (all.length === 1 ? (left + W - right) / 2 : left + (i * (W - left - right)) / (all.length - 1));
  const y = (v) => top + ((high - v) / (high - low)) * (H - top - bottom);
  const current = measured.find((p) => p.version === shown) ?? measured[measured.length - 1];
  let path = '';
  logs.forEach((v, i) => {
    if (v !== null) path += `${path && logs[i - 1] !== null ? 'L' : 'M'}${x(i).toFixed(1)} ${y(v).toFixed(1)}`;
  });
  return (
    <figure className="bm-figurebox">
      <figcaption>{title}</figcaption>
      <div dir="ltr">
        <svg viewBox={`0 0 ${W} ${H}`} role="group" aria-label={label}>
          <line className="bm-level" x1={left} x2={W - right} y1={y(0)} y2={y(0)} />
          <text x={left - 6} y={y(0) + 4} textAnchor="end">×1</text>
          <text x={left - 6} y={top + 8} textAnchor="end">{times(2 ** high, lang)}</text>
          {y(low) - y(0) > 16 && <text x={left - 6} y={H - bottom} textAnchor="end">{times(2 ** low, lang)}</text>}
          {split > 0 && <line className="bm-break" x1={(x(split - 1) + x(split)) / 2} x2={(x(split - 1) + x(split)) / 2} y1={top} y2={H - bottom} />}
          <path d={path} fill="none" stroke={colorOf('ghostlane')} strokeWidth="2" />
          {all.map((p, i) => p.ratio && (
            <g key={p.version}>
              <circle cx={x(i)} cy={y(logs[i])} r="3.5" fill={colorOf('ghostlane')} />
              <circle
                className="bm-hit"
                cx={x(i)}
                cy={y(logs[i])}
                r="12"
                tabIndex={0}
                role="img"
                aria-label={say(p)}
                onPointerEnter={() => setShown(p.version)}
                onPointerDown={() => setShown(p.version)}
                onFocus={() => setShown(p.version)}
              >
                <title>{say(p)}</title>
              </circle>
            </g>
          ))}
          <text x={left} y={H - 6}>{all[0].version}</text>
          {all.length > 1 && <text x={W - right} y={H - 6} textAnchor="end">{all[all.length - 1].version}</text>}
        </svg>
      </div>
      {current && <p className="bm-said"><bdi dir="ltr">{say(current)}</bdi></p>}
    </figure>
  );
}
