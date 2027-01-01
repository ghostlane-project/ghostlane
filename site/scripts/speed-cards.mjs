// The picture of a release: four engines in four numbers, as an SVG that stands
// in the repository's README and on the release's page (scripts/speed/card.py).
// It is drawn with the fonts of the reader's own system, and loads nothing.
import { FOUR, TITLES, number } from '../src/speed-shared.mjs';

/** The site's colours, and the engines' in steps that keep 3:1 to each ground. */
export const THEMES = {
  dark: {
    ground: '#0f1117', line: '#262a3b', text: '#e8ecf2', dim: '#969eb4', track: '#161822',
    engines: { ghostlane: '#b5f23d', singbox: '#e76624', xray: '#338ced', mihomo: '#9887ef', previous: '#8d93ab' },
  },
  light: {
    ground: '#ffffff', line: '#dce0ea', text: '#12141c', dim: '#4a5166', track: '#eaedf4',
    engines: { ghostlane: '#467600', singbox: '#b94a0b', xray: '#1768bd', mihomo: '#6750c9', previous: '#5f6780' },
  },
};

const WORDS = {
  en: {
    title: (v) => `Ghostlane ${v} beside other engines`,
    lists: ['Memory with a large', 'list of sites, MB'],
    peak: ['Memory with eight', 'downloads, MB'],
    many: ['Eight downloads', 'at once, Gbit/s'],
    cpu: ['Processor time for', '1 GB down, seconds'],
    better: { less: 'less is better', more: 'more is better' },
    foot: 'Measured on Linux, one processor thread. Open scripts, repeatable:',
  },
  ru: {
    title: (v) => `Ghostlane ${v} рядом с другими движками`,
    lists: ['Память с большим', 'списком сайтов, МБ'],
    peak: ['Память при восьми', 'загрузках, МБ'],
    many: ['Восемь загрузок', 'сразу, Гбит/с'],
    cpu: ['Процессор на 1 ГБ', 'загрузки, секунды'],
    better: { less: 'меньше лучше', more: 'больше лучше' },
    foot: 'Замер на Linux, один поток процессора. Скрипты открыты, можно повторить:',
  },
};

/** The four numbers of the picture: where each is in the summary of a release's table, and which way is better. */
export const PANELS = [
  { key: 'lists', line: 'lists', number: 'rest', better: 'less' },
  { key: 'peak', line: 'reality', number: 'mem', better: 'less' },
  { key: 'many', line: 'reality', number: 'many', better: 'more' },
  { key: 'cpu', line: 'reality', number: 'down_cpu', better: 'less' },
];

const escape = (text) => text.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

/**
 * One picture. `lines` are the middle values of a release's table:
 * {line: {number: {engine: value}}}. A panel with no numbers is left out.
 */
export function card(lang, theme, { version, date, lines }) {
  const words = WORDS[lang];
  const color = THEMES[theme];
  const panels = PANELS.map((p) => ({ ...p, values: lines[p.line]?.[p.number] }))
    .filter((p) => p.values && p.values.ghostlane !== undefined);
  const width = 1200;
  const height = 420;
  const each = (width - 64 - 24 * 3) / 4;
  const font = "system-ui,-apple-system,'Segoe UI',Roboto,'Helvetica Neue',Arial,sans-serif";
  const text = (x, y, value, { size = 18, fill = color.text, weight = 400, anchor = 'start' } = {}) => (
    `<text x="${x}" y="${y}" font-size="${size}" fill="${fill}" font-weight="${weight}" text-anchor="${anchor}">${escape(value)}</text>`);
  const drawn = panels.map((panel, i) => {
    const x = 32 + i * (each + 24);
    const most = Math.max(...FOUR.map((e) => panel.values[e] ?? 0));
    const bars = FOUR.map((engine, j) => {
      const y = 162 + j * 50;
      const value = panel.values[engine];
      const long = value && most ? Math.max(3, (value / most) * each) : 0;
      return [
        text(x, y, TITLES[engine], { size: 16, fill: color.dim, weight: engine === 'ghostlane' ? 700 : 400 }),
        text(x + each, y, value === undefined ? '–' : number(value, lang), { size: 18, weight: 700, anchor: 'end' }),
        `<rect x="${x}" y="${y + 8}" width="${each}" height="10" rx="3" fill="${color.track}"/>`,
        long ? `<rect x="${x}" y="${y + 8}" width="${long.toFixed(1)}" height="10" rx="3" fill="${color.engines[engine]}"/>` : '',
      ].join('');
    }).join('');
    return [
      text(x, 92, words[panel.key][0], { size: 20, weight: 600 }),
      text(x, 116, words[panel.key][1], { size: 20, weight: 600 }),
      text(x, 138, words.better[panel.better], { size: 14, fill: color.dim }),
      bars,
    ].join('');
  }).join('');
  return [
    `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}" font-family="${font}">`,
    `<title>${escape(words.title(version))}</title>`,
    `<rect x="0.5" y="0.5" width="${width - 1}" height="${height - 1}" rx="16" fill="${color.ground}" stroke="${color.line}"/>`,
    text(32, 48, words.title(version), { size: 28, weight: 700 }),
    date ? text(width - 32, 48, date, { size: 18, fill: color.dim, anchor: 'end' }) : '',
    drawn,
    `<line x1="32" x2="${width - 32}" y1="368" y2="368" stroke="${color.line}"/>`,
    text(32, 397, `${words.foot} ghostlane-project.github.io/benchmarks`, { size: 16, fill: color.dim }),
    '</svg>',
    '',
  ].join('');
}
