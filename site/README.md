# The documentation site

Docusaurus, served at https://ghostlane-project.github.io/. Texts live in `docs/`, never here.

## Putting texts in

1. A page is `docs/site/en/<section>/<page>.md`, its Russian twin the same path under `ru/`. Sections: `guide`, `providers`, `dev` (English only), `whats-new`.
2. The first line `# Title` names the page. The menu's order is `docs/site/en/<section>/_order.json` (a list of page names); a page not listed goes last.
3. `whats-new/1.0.N.md` needs no order (newest first); its first three list points are the home page's news. The overview page is made for you.
4. Link to other pages with relative `.md` links, as GitHub reads them. A link to another file of the repository opens on GitHub; `docs/privacy.md` is taken in as the Privacy page. A missing translation shows the English page.
5. Notes: `> [!NOTE]`, `> [!TIP]`, `> [!CAUTION]`. Keys: `<kbd>Tab</kbd>`. **Bold** is drawn as a button: use it for words on the app's screens only.
6. Tabs by system: `<!-- tabs -->`, then `#### Android`, `#### iPhone` and so on with their text, then `<!-- /tabs -->`.

## Versions

`scripts/collect.mjs` makes a version of `docs/site` for each of the newest ten tags `v1.0.N` that have it. The newest is at the root, older ones under `/1.0.N/`.

The newest version is read from `main` while `main` holds that release's tag, so a corrected sentence reaches the site without a release; older versions come from their tags. Until a release holds `docs/site` the site shows the working tree, as "next" (or under the number in the environment variable `DOCS_VERSION`). A pull request always builds its own tree (`DOCS_WORKING=1`).

The notes of a release that is not out yet go to `docs/site/{en,ru}/whats-new/1.0.N.md` with the release itself: a page there is shown.

## Benchmarks

`/benchmarks/` (all three languages in `src/pages/benchmarks.js`), its menu entry, the three figures on the home page and the pictures the README shows come from the measurements on the releases' pages. `npm run collect` runs `scripts/speed.mjs` after `collect.mjs`: for the newest twelve `v1.0.N` tags it takes `ghostlane-speed-results.json` and `ghostlane-speed-series.json` (a release without a file has none), and writes `src/data/speed.json`, `static/benchmarks/data/` and `static/benchmarks-card/`, all ignored by git. Without any measurement the page and every link to it are left out.

`SPEED_DATA=<folder>` reads `<folder>/1.0.N/<file>` instead of the releases, so a file that is not published yet can be looked at. A file may put only numbers and known names on the site. The texts hold no measured number: they all come from the data. A point of the page's list "What this does not show" goes when it is measured.

## Building

`npm ci --ignore-scripts && npm test && npm run collect && npm run build`, in this folder; the result is `build/`. `.github/workflows/docs-site.yml` does the same on every change, to catch a broken link. The site is published by the workflow of [ghostlane-project.github.io](https://github.com/ghostlane-project/ghostlane-project.github.io), which looks at `main` and the releases once an hour; start it by hand there for a page that must not wait.

The home page is `src/pages/index.js` (all three languages), the look `src/css/custom.css`. Persian (`fa`) is right to left; it has the home page and the Users section, and shows the other pages in English, set left to right, with one Persian line on top (`src/theme/DocItem/Content`; the last part of `custom.css` puts the mirrored sides back there). The fonts in `static/fonts/` are cut from the app's, and the Persian letters from Noto Sans Arabic, which the app's files do not hold (see `OFL.txt`). The search plugin has no Persian: there it looks for plain words. `package.json` holds `rtlcss` at a version that mirrors the page, and `scripts/mirrored.mjs` fails a build that came out unmirrored.

## Pictures

The screens in `docs/site/pictures/` and `static/img/` are the app's own, drawn with made-up servers. To make them again for a release, from the repository's root:

1. `OLCBOX_RENDER_DIR=$PWD/sharedUI/build/look OLCBOX_RENDER_FONTS=<folder with a colour emoji font and Noto Sans Arabic> ./gradlew :sharedUI:jvmTest --tests '*DocsPictures*'`;
2. `python3 -I site/scripts/pictures.py` (Pillow with raqm, fontTools with brotli; another folder of renders may be given to it).
