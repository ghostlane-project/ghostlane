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

The newest version is read from `main` while `main` holds that release's tag, so a corrected sentence reaches the site without a release; older versions come from their tags. Until a release holds `docs/site` the site shows the working tree, under the number in the repository variable `DOCS_VERSION` (set it to the release being made) or as "next". A pull request always builds its own tree (`DOCS_WORKING=1`).

The notes of a release that is not out yet go to `docs/site/{en,ru}/whats-new/1.0.N.md` with the release itself: a page there is shown.

## Building

`npm ci --ignore-scripts && npm test && npm run collect && npm run build`, in this folder; the result is `build/`. `.github/workflows/docs-site.yml` does the same and publishes from `main` when the secret `DOCS_SITE_KEY` holds a deploy key of the Pages repository.

The home page is `src/pages/index.js` (both languages), the look `src/css/custom.css`. The pictures of the first screen in `static/img/` (`phone-*`, `window-*`) and in `docs/site/pictures/` (`main-*`) are drawn after the app's screen, with made-up servers, so that no real service or address is in them; replace them with renders of the app under the same names. The other pictures of `docs/site/pictures/` are the app's own renders; the fonts in `static/fonts/` are cut from the app's (see `OFL.txt`).
