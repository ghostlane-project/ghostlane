// Puts the stores' pictures, the App Store's header and the README's pictures
// together from the app's own screens. See README.md here.
//
//   node tools/store-pictures/make.mjs --screens <dir> --out <dir> [--chrome <path>] [--only <words>]
//
// <screens> is what StoreScreensRenderTest wrote. No packages: a page a picture,
// drawn by a browser that is told to take its screenshot.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { browser } from './browser.mjs';
import { PICTURES } from './pictures.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const REPO = path.resolve(HERE, '../..');

function option(name, fallback) {
  const at = process.argv.indexOf(`--${name}`);
  return at < 0 ? fallback : process.argv[at + 1];
}

const screens = path.resolve(option('screens') ?? 'screens');
const out = path.resolve(option('out') ?? 'pictures');
const only = option('only');
const chrome = option('chrome') ?? process.env.CHROME ?? 'google-chrome';
const places = JSON.parse(fs.readFileSync(path.join(screens, 'screens.json'), 'utf8'));
const url = (file) => pathToFileURL(file).href;

const FONTS = path.join(REPO, 'sharedUI/src/commonMain/composeResources/font');
const OWN = path.join(HERE, 'fonts');
const face = (family, weight, file, range) => `@font-face{font-family:'${family}';font-weight:${weight};src:url('${url(file)}')${range ? `;unicode-range:${range}` : ''}}`;
const CYRILLIC = 'U+0400-04FF,U+2116';
const LATIN = 'U+0000-02FF,U+2000-2115,U+2117-2BFF';
/** The edge of a phone, in units: a solid plate under the screen, so that a turned one shows no gap between the two. */
const RIM = 1.6;

const CSS = [
  face('Display', 700, path.join(FONTS, 'space_grotesk_bold.ttf'), LATIN),
  face('Display', 700, path.join(OWN, 'Onest.ttf'), CYRILLIC),
  face('Body', 500, path.join(FONTS, 'ibm_plex_sans_medium.ttf')),
  face('Body', 600, path.join(FONTS, 'ibm_plex_sans_semi_bold.ttf')),
  face('Mono', 500, path.join(FONTS, 'ibm_plex_mono_medium.ttf')),
].join('\n');

/** What a picture's page is drawn with. A unit is `picture.width / picture.units` pixels; 1rem is a unit. */
class Page {
  constructor(picture, language) {
    Object.assign(this, picture);
    this.language = language;
    this.unit = this.width / this.units;
    this.tall = this.height / this.unit;
  }

  say(words) { return typeof words === 'string' ? words : words[this.language]; }

  key(name, look, system = this.system) { return `${name}-${look}-${this.language}-${system ?? 'ios'}`; }

  /** Where a part of a screen is, in points of that screen. */
  place(name, look, part, system) {
    const at = places[this.key(name, look, system)]?.[part];
    if (!at) throw new Error(`no ${part} on ${this.key(name, look, system)}`);
    return at;
  }

  size(name, look, system) { return places[this.key(name, look, system)].size; }

  source(name, look, system) { return url(path.join(screens, `screen-${this.key(name, look, system)}.png`)); }

  /**
   * A phone: a screen as a card `width` units across, its corner at (`left`,
   * `top`), and over it the parts of that screen in `lift`, larger than they are.
   * `from`, `to`: what of the screen shows, in points from its top. `turn` is a
   * CSS transform about the middle of the card, and turns the lifted parts too.
   */
  phone({ screen, look, system, width, left, top, from = 0, to, turn = '', lift = [], z = 0 }) {
    const [w, h] = this.size(screen, look, system);
    const scale = width / w;
    const tall = ((to ?? h) - from) * scale;
    const source = this.source(screen, look, system);
    const parts = lift.map(({ part, by = 1.12, dx = 0, dy = 0, corner = 15, spread = 0 }) => {
      const [l, t, r, b] = (Array.isArray(part) ? part : this.place(screen, look, part, system)).map((v, i) => v + (i < 2 ? -spread : spread));
      const s = scale * by;
      const x = ((l + r) / 2) * scale - ((r - l) * s) / 2 + dx;
      const y = ((t + b) / 2 - from) * scale - ((b - t) * s) / 2 + dy;
      return `<div class="lift ${look}" style="left:${x}rem;top:${y}rem;width:${(r - l) * s}rem;height:${(b - t) * s}rem;border-radius:${(corner + spread) * s}rem">`
        + `<img src="${source}" style="width:${w * s}rem;margin:${-t * s}rem 0 0 ${-l * s}rem"></div>`;
    }).join('');
    return `<div class="phone" style="left:${left}rem;top:${top}rem;width:${width}rem;height:${tall}rem;z-index:${z};transform:${turn || 'none'}">`
      + `<div class="rim ${look}" style="border-radius:${40 * scale + RIM}rem"></div>`
      + `<div class="screen" style="border-radius:${40 * scale}rem"><img src="${source}" style="width:${width}rem;margin-top:${-from * scale}rem"></div>${parts}</div>`;
  }

  /** A part of a screen standing by itself, `width` units across. */
  piece({ screen, look, system, part, width, left, top, corner = 15, turn = '', z = 0, cls = 'lift' }) {
    const [w] = this.size(screen, look, system);
    const [l, t, r, b] = this.place(screen, look, part, system);
    const s = width / (r - l);
    return `<div class="${cls} ${look}" style="left:${left}rem;top:${top}rem;width:${width}rem;height:${(b - t) * s}rem;border-radius:${corner * s}rem;z-index:${z};transform:${turn || 'none'}">`
      + `<img src="${this.source(screen, look, system)}" style="width:${w * s}rem;margin:${-t * s}rem 0 0 ${-l * s}rem"></div>`;
  }

  /** The app's icon, `size` units across. */
  icon({ size, left, top }) {
    return `<img src="${url(path.join(REPO, 'androidApp/src/main/res/playstore_icon.png'))}" style="position:absolute;left:${left}rem;top:${top}rem;width:${size}rem;height:${size}rem">`;
  }

  /** How tall that part is at that width. */
  tallness({ screen, look, system, part, width }) {
    const [l, t, r, b] = this.place(screen, look, part, system);
    return ((b - t) * width) / (r - l);
  }

  html() {
    return `<!doctype html><html lang="${this.language}"><meta charset="utf-8"><style>${CSS}
html{font-size:${this.unit}px;-webkit-font-smoothing:antialiased}
*{box-sizing:border-box;margin:0;padding:0}
body{width:${this.width}px;height:${this.height}px;overflow:hidden;position:relative;font-family:Body}
.all{position:absolute;inset:0;overflow:hidden}
.phone{position:absolute}
.rim{position:absolute;inset:-${RIM}rem;background:#1B1F2D;box-shadow:0 0 0 .5rem #474F6B,0 4rem 10rem rgba(5,7,14,.25),0 22rem 50rem rgba(5,7,14,.42)}
.rim.light{background:#FFFFFF;box-shadow:0 0 0 .5rem #B9C2D8,0 4rem 10rem rgba(5,7,14,.16),0 22rem 50rem rgba(5,7,14,.32)}
.card,.lift,.flat,.screen{position:absolute;overflow:hidden}
.flat img{display:block;max-width:none}
.flat{box-shadow:0 .8rem 2.4rem rgba(5,7,14,.22)}
.flat.light{box-shadow:0 .8rem 2.4rem rgba(5,7,14,.14)}
.screen{inset:0}
.card img,.lift img,.screen img{display:block;max-width:none}
.card{box-shadow:0 0 0 ${RIM}rem #1B1F2D,0 0 0 2.1rem #474F6B,0 4rem 10rem rgba(5,7,14,.25),0 22rem 50rem rgba(5,7,14,.42)}
.card.light{box-shadow:0 0 0 ${RIM}rem #FFFFFF,0 0 0 2.1rem #B9C2D8,0 4rem 10rem rgba(5,7,14,.16),0 22rem 50rem rgba(5,7,14,.32)}
.lift{box-shadow:0 0 0 .6rem rgba(181,242,61,.55),0 2rem 6rem rgba(5,7,14,.25),0 12rem 30rem rgba(5,7,14,.42)}
.lift.light{box-shadow:0 0 0 .6rem rgba(74,112,8,.45),0 2rem 6rem rgba(5,7,14,.16),0 12rem 30rem rgba(5,7,14,.30)}
.bare .lift{box-shadow:none}
h1{position:absolute;font-family:Display;font-weight:700;white-space:pre;letter-spacing:-.04em;line-height:.98}
p{position:absolute;font-family:Body;font-weight:500;white-space:pre;line-height:1.3}
${this.css ?? ''}</style><body data-picture="${this.name}">${this.draw(this)}</body></html>`;
  }
}

fs.mkdirSync(out, { recursive: true });
const held = fs.mkdtempSync(path.join(os.tmpdir(), 'pictures-'));
const drawn = await browser(chrome);
try {
  for (const picture of PICTURES) {
    for (const language of picture.languages ?? ['en', 'ru']) {
      const name = `${picture.name}-${language}`;
      if (only && !only.split(',').some((word) => name.includes(word))) continue;
      const file = path.join(held, `${name}.html`);
      fs.writeFileSync(file, new Page(picture, language).html());
      fs.writeFileSync(path.join(out, `${name}.png`), await drawn.draw(url(file), picture.width, picture.height, picture.clear));
      console.log(name, `${picture.width}x${picture.height}`);
    }
  }
} finally {
  await drawn.close();
  fs.rmSync(held, { recursive: true, force: true });
}
