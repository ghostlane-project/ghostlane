// One sitemap for the three languages, each address with its twins (hreflang),
// from the sitemaps Docusaurus writes per language. Run after the build.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const build = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'build');
const LANGS = ['en', 'ru', 'fa'];
const addresses = (lang) => {
  const file = path.join(build, lang === 'en' ? '' : lang, 'sitemap.xml');
  return [...fs.readFileSync(file, 'utf8').matchAll(/<loc>([^<]*)<\/loc>/g)].map((m) => m[1]);
};

// The address without its language: what the twins share.
const bare = (address) => address.replace(/^(https:\/\/[^/]+)\/(ru|fa)(\/|$)/, '$1/');
const pages = new Map();
for (const lang of LANGS) {
  for (const address of addresses(lang)) {
    if (/\/(search|404)\/?$/.test(address)) continue;
    const key = bare(address);
    pages.set(key, { ...pages.get(key), [lang]: address });
  }
}
const urls = [];
for (const twins of pages.values()) {
  const links = Object.entries(twins)
    .map(([lang, href]) => `<xhtml:link rel="alternate" hreflang="${lang}" href="${href}"/>`);
  if (twins.en) links.push(`<xhtml:link rel="alternate" hreflang="x-default" href="${twins.en}"/>`);
  for (const address of Object.values(twins)) urls.push(`<url><loc>${address}</loc>${links.join('')}</url>`);
}
fs.writeFileSync(path.join(build, 'sitemap.xml'), [
  '<?xml version="1.0" encoding="UTF-8"?>',
  '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">',
  ...urls,
  '</urlset>',
  '',
].join('\n'));
console.log(`sitemap: ${urls.length} addresses`);
