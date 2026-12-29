// The Persian site is mirrored by rtlcss, which the theme calls in a way that
// rtlcss 4.6 no longer answers: the build stays green and every style of ours
// and of the theme stays left to right (the search button then lies over the
// menu button on a phone). package.json holds rtlcss at a version that works;
// this fails the build if the styles come out as they went in.
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

const styles = (dir) =>
  readdirSync(dir).filter((f) => f.endsWith('.css')).map((f) => readFileSync(join(dir, f), 'utf8')).join('\n');
const place = (css) => /\.navbarSearchContainer[\w-]*\{[^}]*?\b(left|right):/.exec(css)?.[1];

const root = process.argv[2] ?? 'build';
const ltr = place(styles(join(root, 'assets/css')));
const rtl = place(styles(join(root, 'fa/assets/css')));
if (ltr !== 'right' || rtl !== 'left') {
  console.error(`The Persian styles are not mirrored: the search stands at "${ltr}" in English and at "${rtl}" in Persian.`);
  process.exit(1);
}
console.log('The Persian styles are mirrored.');
