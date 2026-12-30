// Puts the documents of docs/ where Docusaurus reads them: the working state,
// and one version for every release tag that has docs/site. See site/README.md.
//
//   node scripts/collect.mjs
//
// DOCS_VERSION is the number of the release being made, shown while no release
// holds docs/site. DOCS_WORKING=1 builds the working tree alone, which is how a
// pull request gets its own pages built and their links checked.
//
// Everything it writes is generated and ignored by git.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const LANGS = ['en', 'ru', 'fa'];
export const SECTIONS = ['guide', 'providers', 'dev', 'whats-new'];
export const MAX_VERSIONS = 10;
const GITHUB = 'https://github.com/ghostlane-project/ghostlane';
const PRIVACY = 'docs/privacy.md';
const ONLY_ENGLISH = {
  ru: { dev: 'Эта страница есть только на английском.', other: 'Эта страница пока есть только на английском.' },
  fa: { dev: 'این صفحه فقط به انگلیسی است.', other: 'این صفحه فعلاً فقط به انگلیسی است.' },
};
// Sections that are English on purpose in that language: no warning for them.
const ENGLISH_ON_PURPOSE = { ru: ['dev'], fa: ['dev', 'providers', 'whats-new'] };
const PRIVACY_LABEL = { en: 'Privacy', ru: 'Конфиденциальность', fa: 'حریم خصوصی' };
const ALERTS = { NOTE: 'note', TIP: 'tip', IMPORTANT: 'warning', WARNING: 'warning', CAUTION: 'warning' };
const IMAGE = /\.(png|jpe?g|webp|gif|svg)$/i;

function git(repo, args, encoding = 'utf8') {
  return execFileSync('git', ['-C', repo, ...args], {
    encoding, maxBuffer: 64 * 1024 * 1024, stdio: ['ignore', 'pipe', 'ignore'],
  });
}

/** The files of the working tree. */
export function treeSource(repo) {
  return {
    ref: 'main',
    exists: (file) => fs.existsSync(path.join(repo, file)),
    read: (file) => fs.readFileSync(path.join(repo, file)),
    date(file) {
      try { return git(repo, ['log', '-1', '--format=%cI', '--', file]).trim() || null; } catch { return null; }
    },
  };
}

/** The files as they were at a tag. */
export function tagSource(repo, ref) {
  const files = new Set(git(repo, ['ls-tree', '-r', '-z', '--name-only', ref]).split('\0').filter(Boolean));
  const dirs = new Set();
  for (const file of files) {
    for (let d = path.posix.dirname(file); d !== '.'; d = path.posix.dirname(d)) dirs.add(d);
  }
  return {
    ref,
    exists: (file) => files.has(file) || dirs.has(file),
    read: (file) => git(repo, ['show', `${ref}:${file}`], 'buffer'),
    date(file) {
      return git(repo, ['log', '-1', '--format=%cI', ref, '--', file]).trim() || null;
    },
  };
}

/** Numbers of the newest release tags that hold docs/site, newest first. */
export function releaseVersions(repo, max = MAX_VERSIONS) {
  let tags;
  try { tags = git(repo, ['tag', '--list', 'v1.0.*']).split('\n'); } catch { return []; }
  const numbered = tags
    .map((tag) => /^v1\.0\.(\d+)$/.exec(tag.trim()))
    .filter(Boolean)
    .map((m) => Number(m[1]))
    .sort((a, b) => b - a);
  const found = [];
  for (const n of numbered) {
    if (found.length === max) break;
    try {
      git(repo, ['cat-file', '-e', `v1.0.${n}:docs/site`]);
      found.push(`1.0.${n}`);
    } catch { /* this release has no documents of the site */ }
  }
  return found;
}

/**
 * `main`, when it holds the release `version`: the newest release's pages are
 * read from there, so that a corrected sentence does not wait for a release.
 */
export function mainHolding(repo, version) {
  for (const ref of ['refs/remotes/origin/main', 'refs/heads/main']) {
    try {
      git(repo, ['merge-base', '--is-ancestor', `v${version}`, ref]);
      git(repo, ['cat-file', '-e', `${ref}:docs/site`]);
      return ref;
    } catch { /* no such branch here, or the release is not on it */ }
  }
  return null;
}

/** The anchors of a document's headings, in order, as the site makes them. */
function anchorsOf(text) {
  const found = [];
  outsideFences(text, (line) => {
    const heading = /^#{1,6}[ \t]+(.*?)[ \t#]*$/.exec(line)?.[1];
    if (heading !== undefined) {
      found.push(heading.replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1').replace(/[`*]/g, '').toLowerCase()
        .replace(/[^\p{L}\p{M}\p{N}\p{Pc}\- ]/gu, '').replace(/ /g, '-'));
    }
    return line;
  });
  return found;
}

/**
 * An English page shown in another language may lead into a translated one:
 * there the anchor is that of the heading in the same place.
 */
function translatedAnchor(source, lang, page, anchor) {
  const own = `docs/site/${lang}/${page}`;
  const english = `docs/site/en/${page}`;
  if (!source.exists(own) || !source.exists(english)) return anchor;
  const at = anchorsOf(source.read(english).toString('utf8')).indexOf(anchor);
  return at < 0 ? anchor : anchorsOf(source.read(own).toString('utf8'))[at] ?? anchor;
}

/** Calls `edit` on every line that is not inside a code fence. */
function outsideFences(text, edit) {
  let fence = null;
  return text.split('\n').map((line) => {
    const mark = /^\s*(`{3,}|~{3,})/.exec(line)?.[1];
    if (fence) {
      if (mark && mark[0] === fence[0] && mark.length >= fence.length) fence = null;
      return line;
    }
    if (mark) { fence = mark; return line; }
    return edit(line);
  }).join('\n');
}

/** GitHub's `> [!NOTE]` blocks become the site's notes. */
export function alerts(text) {
  const out = [];
  let open = false;
  let fence = null;
  for (const line of text.split('\n')) {
    if (open) {
      const quoted = /^> ?(.*)$/.exec(line) ?? /^>(.*)$/.exec(line);
      if (quoted) { out.push(quoted[1]); continue; }
      out.push('', ':::', '');
      open = false;
    }
    const mark = /^\s*(`{3,}|~{3,})/.exec(line)?.[1];
    if (fence) {
      if (mark && mark[0] === fence[0] && mark.length >= fence.length) fence = null;
    } else if (mark) {
      fence = mark;
    } else {
      const alert = /^> ?\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*$/.exec(line);
      if (alert) {
        out.push(`:::${ALERTS[alert[1]]}`, '');
        open = true;
        continue;
      }
    }
    out.push(line);
  }
  if (open) out.push('', ':::', '');
  return out.join('\n');
}

/**
 * Rewrites the relative links of one document.
 *
 * `from` is where it lies in the repository, `to` where it is written below the
 * version's folder. A link to another page of the same language stays relative,
 * a picture is copied along, any other file of the repository is opened on
 * GitHub. A link to nothing is an error: it is broken on GitHub too.
 */
export function links(text, { from, to, lang, source, assets }) {
  const root = `docs/site/${lang}/`;
  const resolve = (target) => {
    if (/^([a-z][a-z0-9+.-]*:|#|\/\/)/i.test(target)) return target;
    const [file, anchor] = target.split('#');
    let hash = anchor === undefined ? '' : `#${anchor}`;
    const at = path.posix.normalize(path.posix.join(path.posix.dirname(from), decodeURI(file)));
    const here = (page) => {
      const relative = path.posix.relative(path.posix.dirname(to), page);
      return `${relative.startsWith('.') ? relative : `./${relative}`}${hash}`;
    };
    if (at === PRIVACY) return here('guide/privacy.md');
    // A page of this language, or of English where the translation has none yet.
    for (const tree of [root, 'docs/site/en/']) {
      if (at.startsWith(tree) && at.endsWith('.md')) {
        const page = at.slice(tree.length);
        if (lang !== 'en' && from.startsWith('docs/site/en/') && anchor !== undefined) {
          hash = `#${translatedAnchor(source, lang, page, anchor)}`;
        }
        if (source.exists(at) || source.exists(`docs/site/en/${page}`)) return here(page);
      }
    }
    const other = /^docs\/site\/(en|ru|fa)\/(.+)\.md$/.exec(at);
    if (other && source.exists(at)) {
      return `pathname://${other[1] === 'en' ? '' : `/${other[1]}`}/${other[2]}/${hash}`;
    }
    if (at.startsWith('..') || !source.exists(at)) throw new Error(`${from}: broken link to ${target}`);
    if (IMAGE.test(at)) {
      const name = `_assets/${at.replace(/\//g, '-')}`;
      assets.set(name, at);
      return here(name);
    }
    // GitHub knows a branch by its name alone, not by where this clone keeps it.
    return `${GITHUB}/blob/${source.ref.replace(/^refs\/(heads|remotes\/origin)\//, '')}/${at}${hash}`;
  };
  return outsideFences(text, (line) => line
    // [text](target "title"), pictures too; code spans are left as they are
    .split(/(`+[^`]*`+)/)
    .map((part, i) => (i % 2 ? part : part
      .replace(/(\]\()(<[^>]*>|[^)\s]+)((?:\s+"[^"]*")?\))/g,
        (_, a, target, b) => a + resolve(target.replace(/^<|>$/g, '')) + b)
      .replace(/^(\s*\[[^\]^]+\]:\s+)(\S+)/, (_, a, target) => a + resolve(target))))
    .join(''));
}

function frontMatter(text, extra) {
  const lines = Object.entries(extra).filter(([, v]) => v !== undefined)
    .map(([k, v]) => `${k}: ${JSON.stringify(v)}`);
  if (text.startsWith('---\n')) return `---\n${lines.join('\n')}\n${text.slice(4)}`;
  return `---\n${lines.join('\n')}\n---\n\n${text}`;
}

function noteUnderTitle(text, note) {
  const block = `\n\n:::note\n\n${note}\n\n:::\n`;
  const title = /^# .*$/m.exec(text);
  if (!title) return block + text;
  const end = title.index + title[0].length;
  return text.slice(0, end) + block + text.slice(end);
}

// The title and description a search engine shows for each page (seo.json).
// A language without its own words for a page shows the English text there, and
// takes the English words with it.
const SEO = JSON.parse(fs.readFileSync(new URL('../seo.json', import.meta.url), 'utf8'));
const NOTES = {
  en: (v) => [`Ghostlane ${v}: what is new`, `What changed in version ${v} of the Ghostlane VPN app.`],
  ru: (v) => [`Ghostlane ${v}: что нового`, `Что изменилось в версии ${v} VPN-приложения Ghostlane.`],
};

/** Front matter for search engines; the menu keeps the page's own heading. */
export function seoOf(lang, section, page, text) {
  const key = `${section}/${page}`;
  const words = section === 'whats-new' && page !== 'index'
    ? (NOTES[lang] ?? NOTES.en)(page)
    : SEO[lang]?.[key] ?? SEO.en[key];
  if (!words) return {};
  const heading = /^# (.*)$/m.exec(text)?.[1].replace(/[*`]/g, '').trim();
  return { title: words[0], description: words[1], sidebar_label: heading };
}

const newestFirst = (a, b) => b.localeCompare(a, 'en', { numeric: true });

/** The pages of a section, in the order of its menu. */
export function pagesOf(source, list, section, warn) {
  const found = new Set();
  for (const lang of LANGS) {
    for (const file of list(`docs/site/${lang}/${section}`)) found.add(file.replace(/\.md$/, ''));
  }
  if (section === 'whats-new') {
    const versions = [...found].filter((p) => /^\d+\.\d+\.\d+$/.test(p)).sort(newestFirst);
    return ['index', ...versions];
  }
  const orderFile = `docs/site/en/${section}/_order.json`;
  const order = source.exists(orderFile) ? JSON.parse(source.read(orderFile)) : [];
  for (const page of order) {
    if (!found.has(page)) throw new Error(`${orderFile} names ${page}, and there is no such page`);
  }
  const rest = [...found].filter((p) => !order.includes(p)).sort();
  if (rest.length) warn(`${section}: not in _order.json, put at the end: ${rest.join(', ')}`);
  return [...order, ...rest];
}

/** The first `count` points of a page, as plain words. */
export function firstPoints(text, count = 3) {
  return text.split('\n')
    .filter((line) => /^[-*] /.test(line))
    .slice(0, count)
    .map((line) => line.slice(2)
      .replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1')
      .replace(/\*\*|`/g, '')
      .trim());
}

const OVERVIEW = {
  en: { title: "What's new", lead: 'What changed in each version, newest first.', version: 'Version' },
  ru: { title: 'Что нового', lead: 'Что изменилось в каждой версии, новые сверху.', version: 'Версия' },
  fa: { title: 'تازه‌ها', lead: 'آنچه در هر نسخه تغییر کرده، تازه‌ترین در بالا. متن تغییرها به انگلیسی است.', version: 'نسخهٔ' },
};

function overview(lang, versions) {
  const words = OVERVIEW[lang];
  const blocks = versions.map(({ version, points }) =>
    `## [${words.version} ${version}](./${version}.md)\n\n${points.map((p) => `- ${p}`).join('\n')}`);
  return `# ${words.title}\n\n${words.lead}\n\n${blocks.join('\n\n')}\n`;
}

function write(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, data);
}

/** Writes one state of the documents. Returns its menus and its latest news. */
function collectState(source, list, outputs, warn) {
  const menus = {};
  const news = {};
  const assets = Object.fromEntries(LANGS.map((l) => [l, new Map()]));
  const releases = Object.fromEntries(LANGS.map((l) => [l, []]));

  const put = (lang, section, page, from, extra, note) => {
    const to = `${section}/${page}.md`;
    let text = source.read(from).toString('utf8').replace(/\r\n/g, '\n');
    text = alerts(links(text, { from, to, lang, source, assets: assets[lang] }));
    if (note) text = noteUnderTitle(text, note);
    // A page without a date would send Docusaurus to ask git about a file git
    // has never seen; a document not committed yet is dated now.
    const date = source.date(from) ?? new Date().toISOString();
    write(path.join(outputs[lang], to), frontMatter(text, {
      ...seoOf(lang, section, page, text),
      custom_edit_url: `${GITHUB}/edit/main/${from}`,
      last_update: { date },
      ...extra,
    }));
    return text;
  };

  for (const section of SECTIONS) {
    let pages = pagesOf(source, list, section, warn);
    if (section === 'guide' && source.exists(PRIVACY) && !pages.includes('privacy')) pages = [...pages, 'privacy'];
    const written = [];
    for (const page of pages) {
      if (section === 'whats-new' && page === 'index') continue;
      for (const lang of LANGS) {
        const own = page === 'privacy' && section === 'guide'
          && !source.exists(`docs/site/en/guide/privacy.md`)
          ? PRIVACY
          : `docs/site/${lang}/${section}/${page}.md`;
        let from = own;
        let note = null;
        if (lang !== 'en' && (!source.exists(from) || from === PRIVACY)) {
          from = from === PRIVACY ? PRIVACY : `docs/site/en/${section}/${page}.md`;
          note = section === 'dev' ? ONLY_ENGLISH[lang].dev : ONLY_ENGLISH[lang].other;
          if (!ENGLISH_ON_PURPOSE[lang].includes(section) && from !== PRIVACY) warn(`${section}/${page}: no ${lang} text, English is shown`);
        }
        if (!source.exists(from)) throw new Error(`${from} is missing`);
        const label = from === PRIVACY ? { sidebar_label: PRIVACY_LABEL[lang] } : {};
        const text = put(lang, section, page, from, label, note);
        if (section === 'whats-new') releases[lang].push({ version: page, points: firstPoints(text) });
      }
      written.push(page);
    }
    if (section === 'whats-new') {
      for (const lang of LANGS) {
        const own = `docs/site/${lang}/whats-new/index.md`;
        if (source.exists(own)) put(lang, section, 'index', own, {}, null);
        else {
          // Dated as the newest page it lists.
          const newest = releases[lang][0]?.version;
          const date = (newest && source.date(`docs/site/en/whats-new/${newest}.md`)) || new Date().toISOString();
          write(path.join(outputs[lang], section, 'index.md'),
            frontMatter(overview(lang, releases[lang]), {
              ...seoOf(lang, section, 'index', overview(lang, releases[lang])), last_update: { date }, custom_edit_url: null,
            }));
        }
        news[lang] = releases[lang][0] ?? null;
      }
      written.unshift('index');
    }
    menus[section] = written.map((page) => `${section}/${page}`);
  }
  for (const lang of LANGS) {
    for (const [name, from] of assets[lang]) write(path.join(outputs[lang], name), source.read(from));
  }
  return { menus, news };
}

/**
 * The addresses the home page and the footer lead to, taken from the menus of
 * the version at the root, so that renaming a page does not break them.
 */
export function entries(menus) {
  const first = Object.fromEntries(SECTIONS.map((s) => [s, menus[s]?.[0] ?? null]));
  const address = (page) => `/${page.replace(/\/index$/, '')}/`;
  const links = Object.fromEntries(Object.entries(first).filter(([, p]) => p).map(([s, p]) => [s, address(p)]));
  const add = menus.guide?.find((p) => p === 'guide/add-servers') ?? first.guide;
  if (add) links.add = address(add);
  if (menus.guide?.includes('guide/privacy')) links.privacy = address('guide/privacy');
  return links;
}

export function collect({ repo, site, warn = (m) => console.warn(`warning: ${m}`), env = process.env }) {
  const translated = LANGS.filter((l) => l !== 'en');
  const i18n = (lang) => path.join(site, `i18n/${lang}/docusaurus-plugin-content-docs`);
  const outputs = (en, folder) => ({ en, ...Object.fromEntries(translated.map((l) => [l, path.join(i18n(l), folder)])) });
  for (const dir of ['docs', 'versioned_docs', 'versioned_sidebars']) {
    fs.rmSync(path.join(site, dir), { recursive: true, force: true });
  }
  fs.rmSync(path.join(site, 'versions.json'), { force: true });
  for (const lang of translated) {
    if (!fs.existsSync(i18n(lang))) continue;
    for (const entry of fs.readdirSync(i18n(lang))) {
      if (entry === 'current' || entry.startsWith('version-')) {
        fs.rmSync(path.join(i18n(lang), entry), { recursive: true, force: true });
      }
    }
  }

  const listTree = (dir) => {
    const at = path.join(repo, dir);
    return fs.existsSync(at) ? fs.readdirSync(at).filter((f) => f.endsWith('.md')) : [];
  };
  const listTag = (ref) => (dir) => git(repo, ['ls-tree', '--name-only', ref, `${dir}/`]).split('\n')
    .filter((f) => f.endsWith('.md')).map((f) => path.posix.basename(f));

  const current = collectState(treeSource(repo), listTree, outputs(path.join(site, 'docs'), 'current'), warn);
  write(path.join(site, 'sidebars.generated.json'), JSON.stringify(current.menus, null, 2));

  const versions = env.DOCS_WORKING ? [] : releaseVersions(repo);
  let news = current.news;
  let menus = current.menus;
  versions.forEach((version, index) => {
    const ref = (index === 0 && mainHolding(repo, version)) || `v${version}`;
    const state = collectState(tagSource(repo, ref), listTag(ref),
      outputs(path.join(site, 'versioned_docs', `version-${version}`), `version-${version}`), warn);
    write(path.join(site, 'versioned_sidebars', `version-${version}-sidebars.json`), JSON.stringify(state.menus, null, 2));
    if (index === 0) ({ news, menus } = state);
  });
  if (versions.length) write(path.join(site, 'versions.json'), JSON.stringify(versions, null, 2));
  const next = env.DOCS_VERSION?.trim() || 'next';
  write(path.join(site, 'src/data/site.json'), JSON.stringify({ versions, next, news, links: entries(menus) }, null, 2));
  return { versions, news };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const site = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const { versions } = collect({ repo: path.resolve(site, '..'), site });
  console.log(versions.length ? `versions: ${versions.join(', ')}` : 'no release has documents yet: the working state only');
}
