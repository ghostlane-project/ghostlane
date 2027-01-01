import fs from 'node:fs';
import path from 'node:path';
import type { Config } from '@docusaurus/types';
import type * as Preset from '@docusaurus/preset-classic';
import { themes } from 'prism-react-renderer';
import tabs from './src/remark/tabs.mjs';

const GITHUB = 'https://github.com/ghostlane-project/ghostlane';

// Written by scripts/collect.mjs: which releases are built as versions.
const data = path.join(__dirname, 'src/data/site.json');
if (!fs.existsSync(data)) throw new Error('run "node scripts/collect.mjs" first');
const { versions, next, links } = JSON.parse(fs.readFileSync(data, 'utf8')) as {
  versions: string[];
  next: string;
  links: Record<string, string>;
};

// The newest release is served at the root, older ones under their number.
// Before there is a release with documents, the working state is the only one.
const released = versions.length > 0;
const versionOptions = released
  ? {
      includeCurrentVersion: false,
      lastVersion: versions[0],
      versions: Object.fromEntries(versions.map((v, i) => [v, {
        label: v,
        path: i === 0 ? '' : v,
        banner: i === 0 ? 'none' as const : 'unmaintained' as const,
      }])),
    }
  : {
      lastVersion: 'current',
      versions: { current: { label: next, banner: 'none' as const } },
    };

// The search plugin has no Persian. There it looks for plain words, and lunr's
// own trimmer, which takes every letter outside A to Z for punctuation, has to
// be taught the letters of other scripts. The other languages have their own.
const persian = process.env.DOCUSAURUS_CURRENT_LOCALE === 'fa';
if (persian) {
  const lunr = require('lunr');
  const edges = /^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu;
  const trim = (token: { update: (f: (s: string) => string) => unknown }) => token.update((s) => s.replace(edges, ''));
  lunr.Pipeline.registerFunction(trim, 'trimmer-any-script');
  lunr.trimmer = trim;
}

const config: Config = {
  title: 'Ghostlane',
  tagline: 'An open-source VPN app for the servers your provider gives you',
  url: 'https://ghostlane-project.github.io',
  baseUrl: '/',
  trailingSlash: true,
  organizationName: 'ghostlane-project',
  projectName: 'ghostlane-project.github.io',
  favicon: 'img/favicon.png',
  onBrokenLinks: 'throw',
  onBrokenAnchors: 'throw',
  i18n: {
    defaultLocale: 'en',
    locales: ['en', 'ru', 'fa'],
    localeConfigs: {
      // Each language says its own address: the Persian one is built apart
      // (package.json), and a build of one language would else put it at the root.
      en: { label: 'English', baseUrl: '/' },
      ru: { label: 'Русский', baseUrl: '/ru/' },
      fa: { label: 'فارسی', direction: 'rtl', baseUrl: '/fa/' },
    },
  },
  markdown: {
    format: 'detect',
    // The comments that mark the tabs must reach the remark plugin.
    mdx1Compat: { comments: false },
    hooks: { onBrokenMarkdownLinks: 'throw', onBrokenMarkdownImages: 'throw' },
  },
  // Without scripts every tab's text is on the page, one after another.
  headTags: [{
    tagName: 'noscript',
    attributes: {},
    innerHTML: '<style>[role="tabpanel"][hidden]{display:block !important}[role="tablist"]{display:none !important}.gl-tabname{display:block !important;font-weight:600}</style>',
  }],
  clientModules: [require.resolve('./src/search-landmark.js'), require.resolve('./src/pictures-again.mjs')],
  presets: [[
    'classic',
    {
      docs: {
        routeBasePath: '/',
        sidebarPath: './sidebars.ts',
        numberPrefixParser: false,
        breadcrumbs: false,
        showLastUpdateTime: true,
        remarkPlugins: [tabs],
        ...versionOptions,
      },
      blog: false,
      theme: { customCss: ['./src/css/custom.css', './src/css/benchmarks.css'] },
      // Without a measurement of any release there is no page about them (scripts/speed.mjs).
      pages: { exclude: ['**/_*.{js,jsx,ts,tsx,md,mdx}', '**/_*/**', '**/*.test.{js,jsx,ts,tsx}', '**/__tests__/**', ...(links.benchmarks ? [] : ['**/benchmarks.js'])] },
      sitemap: { lastmod: null, changefreq: null, priority: null },
    } satisfies Preset.Options,
  ]],
  themes: [[
    require.resolve('@easyops-cn/docusaurus-search-local'),
    {
      hashed: true,
      language: persian ? ['en'] : ['en', 'ru'],
      indexBlog: false,
      indexPages: false,
      docsRouteBasePath: '/',
      highlightSearchTermsOnTargetPage: false,
      explicitSearchResultPath: true,
      searchBarShortcutHint: false,
    },
  ]],
  themeConfig: {
    image: `img/og-${process.env.DOCUSAURUS_CURRENT_LOCALE || 'en'}.png`,
    colorMode: { defaultMode: 'dark', respectPrefersColorScheme: true },
    navbar: {
      title: 'Ghostlane',
      logo: { alt: '', src: 'img/icon.png', width: 28, height: 28 },
      items: [
        { type: 'docSidebar', sidebarId: 'guide', label: 'Users', position: 'left' },
        ...(links.benchmarks ? [{ to: links.benchmarks, label: 'Benchmarks', position: 'left' as const }] : []),
        // A menu entry for a section the newest release does not have would stop the build.
        ...(links.routers ? [{ type: 'docSidebar', sidebarId: 'routers', label: 'Routers', position: 'left' as const }] : []),
        { type: 'docSidebar', sidebarId: 'providers', label: 'Providers', position: 'left' },
        { type: 'docSidebar', sidebarId: 'dev', label: 'Developers', position: 'left' },
        { type: 'docSidebar', sidebarId: 'whats-new', label: "What's new", position: 'left' },
        { type: 'docsVersionDropdown', position: 'right', className: 'gl-version' },
        { type: 'localeDropdown', position: 'right' },
      ],
    },
    footer: {
      links: [
        ...[
          ['Users', links.guide], ['Benchmarks', links.benchmarks], ['Routers', links.routers], ['Providers', links.providers], ['Developers', links.dev],
          ["What's new", links['whats-new']], ['Privacy', links.privacy],
        ].filter(([, to]) => to).map(([label, to]) => ({ label: label as string, to })),
        { label: 'GitHub', href: GITHUB },
      ],
    },
    tableOfContents: { minHeadingLevel: 2, maxHeadingLevel: 3 },
    prism: {
      theme: themes.github,
      darkTheme: themes.vsDark,
      additionalLanguages: ['bash', 'json', 'kotlin', 'properties', 'powershell'],
    },
  } satisfies Preset.ThemeConfig,
};

export default config;
