// The pictures: what each stands on, what it says and which screens it shows.
// Lengths are units of the picture (`units` across), written as rem.

const GROUNDS = {
  lime: { css: 'radial-gradient(120% 70% at 12% 0%,#D6FF75 0%,#B5F23D 50%,#94D61C 100%)', words: '#07080D', under: '#2B3A07', bar: '#6FA80A' },
  indigo: { css: 'radial-gradient(120% 70% at 12% 0%,#98A3FF 0%,#6675FF 50%,#3F4DD8 100%)', words: '#FFFFFF', under: '#E9ECFF', bar: '#2B36B4' },
  amber: { css: 'radial-gradient(120% 70% at 12% 0%,#FFD894 0%,#FFB547 50%,#F09012 100%)', words: '#07080D', under: '#4A3005', bar: '#B36500' },
  night: { css: 'radial-gradient(120% 70% at 12% 0%,#363F66 0%,#1A1F33 50%,#0B0D16 100%)', words: '#F2F4FA', under: '#B4BCD2', bar: '#8390FF' },
  paper: { css: 'radial-gradient(120% 70% at 88% 0%,#FFFFFF 0%,#E9EDF8 50%,#C9D2EA 100%)', words: '#0B0D14', under: '#4A5168', bar: '#6675FF' },
};
const LIME = '#B5F23D';

/** The app's own chart of a session, large and faint: the brand's one ornament. It fades out under the words. */
function bars(page, { ground, top, height, opacity = 0.2 }) {
  const heights = [3, 3, 14, 30, 34, 30, 5, 4, 4, 58, 72, 64, 80, 70, 88, 76, 66, 84, 92, 78, 70, 86, 96, 82, 74, 90, 100, 88];
  const each = page.units / heights.length;
  return `<div style="position:absolute;left:0;right:0;top:${top}rem;height:${height}rem;opacity:${opacity};-webkit-mask-image:linear-gradient(100deg,transparent 38%,#000 92%)">`
    + heights.map((h, i) => `<i style="position:absolute;bottom:0;left:${i * each + each * 0.2}rem;width:${each * 0.6}rem;height:${h}%;border-radius:${each}rem;background:${GROUNDS[ground].bar}"></i>`).join('')
    + '</div>';
}

function words(page, { ground, caption, under, size = 60, bright, top = 42, left = 27 }) {
  const g = GROUNDS[ground];
  const n = typeof size === 'number' ? size : size[page.language];
  let text = page.say(caption);
  const mark = bright && page.say(bright);
  if (mark) text = text.replace(mark, `<span style="color:${LIME}">${mark}</span>`);
  const lines = page.say(caption).split('\n').length;
  return `<h1 style="left:${left}rem;top:${top}rem;font-size:${n}rem;color:${g.words}">${text}</h1>`
    + (under ? `<p style="left:${left + 1.5}rem;top:${top + lines * n * 0.98 + 13}rem;font-size:18.5rem;color:${g.under}">${page.say(under)}</p>` : '');
}

const on = (ground, inner) => `<div class="all" style="background:${GROUNDS[ground].css}">${inner}</div>`;

/** A phone nearly as wide as the picture, running off its bottom, under the words. */
function one(page, { ground, look, screen, from = 0, top = 292, side = 24, lift, turn, more = '', ...said }) {
  return on(ground, bars(page, { ground, top: 30, height: 340 }) + words(page, { ground, ...said })
    + page.phone({ screen, look, width: page.units - 2 * side, left: side, top, from, lift, turn }) + more);
}

/** On a shorter picture a screen starts at its heading: what is said is under it. */
const low = (page) => page.tall < 860;
const atHeading = (page, screen, look) => page.place(screen, look, 'heading')[1] - 22;
/** Just over the card whose first row is `first`. */
const atCard = (page, screen, look) => page.place(screen, look, 'first')[1] - 78;

const FRAMES = {
  '01-video-call': (page) => {
    const y = low(page) ? 298 : 304;
    return on('lime', bars(page, { ground: 'lime', top: 30, height: 380, opacity: 0.3 })
      + words(page, {
        ground: 'lime',
        caption: { en: 'A tunnel\ninside a\nvideo call', ru: 'Туннель\nвнутри\nвидеозвонка' },
        under: { en: 'olcRTC carries your traffic as a call', ru: 'olcRTC ведёт трафик как звонок' },
        size: { en: 63, ru: 58 },
      })
      + page.phone({ screen: 'servers', look: 'light', width: 300, left: 190, top: y - 14, turn: 'rotate(9deg)' })
      + page.phone({ screen: 'rooms', look: 'dark', width: 324, left: 44, top: y + 48, turn: 'rotate(-6deg)', lift: [{ part: 'strip', by: 1.2, dx: 5, dy: 4 }] }));
  },
  '02-website': (page) => one(page, {
    ground: 'indigo', look: 'light', screen: 'servers', lift: [{ part: 'card', by: 1.13 }],
    from: low(page) ? atHeading(page, 'servers', 'light') : 0,
    caption: { en: 'A tunnel that\nlooks like\na website', ru: 'Туннель,\nпохожий\nна сайт' },
    under: { en: 'WebTunnel. Also Reality, Hysteria2, XHTTP', ru: 'WebTunnel, а ещё Reality, Hysteria2, XHTTP' },
    size: { en: 59, ru: 60 },
  }),
  '03-countries': (page) => one(page, {
    ground: 'amber', look: 'dark', screen: 'groups', lift: [{ part: 'first', by: 1.12 }],
    from: low(page) ? atCard(page, 'groups', 'dark') : 0,
    caption: { en: 'A country\nfor every\nservice', ru: 'Каждому\nсервису\nсвоя страна' },
    under: { en: 'Video through one, chats through another', ru: 'Видео через одну, чаты через другую' },
    size: { en: 61, ru: 57 },
  }),
  '04-dark-light': (page) => {
    const width = 372;
    const left = (page.units - width) / 2;
    const top = 196;
    const tall = (width / page.size('servers', 'dark')[0]) * page.size('servers', 'dark')[1];
    // One line down the middle, a little aslant: over the ground, and over the phone on it.
    const x = (y) => page.units * (0.548 - 0.13 * (y / page.tall));
    const cut = (l, t, h, w) => `polygon(${x(t) - l}rem 0,${w}rem 0,${w}rem ${h}rem,${x(t + h) - l}rem ${h}rem)`;
    const size = page.language === 'ru' ? 43 : 64;
    const frame = 12;
    return on('night', bars(page, { ground: 'night', top: 30, height: 300, opacity: 0.12 })
      + `<div class="all" style="background:${GROUNDS.paper.css};clip-path:${cut(0, 0, page.tall, page.units)}"></div>`
      + `<h1 style="left:27rem;top:50rem;font-size:${size}rem;color:#F2F4FA">${page.say({ en: 'Dark', ru: 'Тёмная' })}</h1>`
      + `<p style="left:28.5rem;top:${50 + size + 10}rem;font-size:21rem;color:#B4BCD2">${page.say({ en: 'at night', ru: 'ночью' })}</p>`
      + `<h1 style="right:27rem;top:50rem;font-size:${size}rem;color:#0B0D14;text-align:right">${page.say({ en: 'Light', ru: 'Светлая' })}</h1>`
      + `<p style="right:28.5rem;top:${50 + size + 10}rem;font-size:21rem;color:#4A5168">${page.say({ en: 'by day', ru: 'днём' })}</p>`
      + page.phone({ screen: 'servers', look: 'dark', width, left, top })
      + `<div style="position:absolute;left:${left - frame}rem;top:${top - frame}rem;width:${width + 2 * frame}rem;height:${tall + 2 * frame}rem;clip-path:${cut(left - frame, top - frame, tall + 2 * frame, width + 2 * frame)}">`
      + page.phone({ screen: 'servers', look: 'light', width, left: frame, top: frame }) + '</div>');
  },
  '05-another-way': (page) => {
    // On a low one from the list's own title on, so that what the app says stays in the picture.
    const from = low(page) ? page.place('other', 'dark', 'card')[1] - 170 : atHeading(page, 'other', 'dark');
    const width = page.units - 48;
    const under = page.place('other', 'dark', 'card')[3];
    return one(page, {
      ground: 'indigo', look: 'dark', screen: 'other', from,
      caption: { en: 'One is down?\nIt takes\nthe next', ru: 'Сервер упал?\nВозьмёт\nдругой' },
      under: { en: 'Smart connect finds a server that answers', ru: 'Умное подключение само найдёт рабочий' },
      size: { en: 59, ru: 57 },
      more: page.piece({ screen: 'moved', look: 'dark', part: 'message', width: 416, left: 12, top: 292 + (under - from) * (width / page.size('other', 'dark')[0]) + 16, corner: 8 }),
    });
  },
  '06-seats': (page) => one(page, {
    ground: 'night', look: 'light', screen: 'rooms', lift: [{ part: 'card', by: 1.13 }], from: atHeading(page, 'rooms', 'light'),
    caption: { en: 'See the\nseats before\nyou join', ru: 'Видно,\nгде есть\nместа' }, bright: { en: 'seats', ru: 'места' },
    under: { en: 'Every room says how full it is', ru: 'Каждая комната пишет, сколько свободно' },
    size: { en: 61, ru: 60 },
  }),
  '07-rules': (page) => one(page, {
    ground: 'indigo', look: 'dark', screen: 'routing',
    caption: { en: 'Choose\nwhat goes\nthrough', ru: 'Решайте,\nчто идёт\nчерез VPN' },
    under: { en: 'Your own rules for sites and addresses', ru: 'Свои правила для сайтов и адресов' },
    size: { en: 61, ru: 60 },
  }),
  '08-kill-switch': (page) => on('lime', bars(page, { ground: 'lime', top: 30, height: 340, opacity: 0.3 })
    + words(page, {
      ground: 'lime',
      caption: { en: 'VPN drops?\nNothing\ngets out', ru: 'VPN пропал?\nНичего\nне утечёт' },
      under: { en: 'The kill switch holds your traffic back', ru: 'Kill switch придержит трафик' },
      size: { en: 61, ru: 58 },
    })
    + page.phone({ screen: 'servers', look: 'dark', width: 392, left: 24, top: 292 })
    + page.piece({ screen: 'more', look: 'dark', part: 'kill', width: 412, left: 14, top: 292 + 176, corner: 18 })),
  '09-no-account': (page) => one(page, {
    ground: 'night', look: 'light', screen: 'disclosure', from: page.place('disclosure', 'light', 'sheet')[1],
    caption: { en: 'No account.\nNo analytics.\nNo ads.', ru: 'Без аккаунта.\nБез аналитики.\nБез рекламы.' }, bright: { en: 'No ads.', ru: 'Без рекламы.' },
    under: { en: 'It says how it works before it connects', ru: 'И сразу говорит, как всё устроено' },
    size: { en: 59, ru: 53 },
  }),
  '10-your-list': (page) => one(page, {
    ground: 'amber', look: 'dark', screen: 'add', from: page.place('add', 'dark', 'sheet')[1] - (low(page) ? 118 : 210),
    lift: [{ part: 'scan', by: 1.12, dx: -6, dy: -6 }, { part: 'paste', by: 1.12, dx: 6 }, { part: 'file', by: 1.12, dx: -6, dy: 6 }],
    caption: { en: 'Bring your\nown server\nlist', ru: 'Ваш список\nсерверов\nв одно нажатие' },
    under: { en: 'Scan a code, paste a link or open a file', ru: 'QR-код, ссылка или файл' },
    size: { en: 61, ru: 50 },
  }),
};

/** A wall of the app's own cards, aslant: every room and its seats, dark on the left of `split` and light on the right. */
function wall(page, { left, top, columns, width, gap = 13, turn = -8, dark = columns, shift = [0, -58, -22, -84, -40, -66], skip = () => false, start = 0 }) {
  const rooms = ['DE', 'NL', 'FR', 'SE', 'FI', 'PL', 'ES', 'IT', 'CH', 'GB'];
  let out = '';
  for (let column = 0; column < columns; column++) {
    const look = column < dark ? 'dark' : 'light';
    const step = page.tallness({ screen: 'wall', look, part: 'DE', width }) + gap;
    const rows = Math.ceil((page.tall - top + 200) / step) + 2;
    for (let row = 0; row < rows; row++) {
      if (skip(column, row)) continue;
      out += page.piece({
        screen: 'wall', look, part: rooms[(row * 3 + column * 4 + start) % rooms.length], width, cls: 'flat',
        left: left + column * (width + gap), top: top + (shift[column % shift.length] * width) / 360 + row * step, corner: 14,
      });
    }
  }
  return `<div style="position:absolute;inset:0;transform:rotate(${turn}deg)">${out}</div>`;
}

const CALL = { en: 'A tunnel inside\na video call', ru: 'Туннель внутри\nвидеозвонка' };
const CALL3 = { en: 'A tunnel\ninside a\nvideo call', ru: 'Туннель\nвнутри\nвидеозвонка' };
const centred = (page, { top, size, text, color = '#07080D' }) =>
  `<h1 style="left:0;right:0;top:${top}rem;text-align:center;font-size:${typeof size === 'number' ? size : size[page.language]}rem;color:${color}">${page.say(text)}</h1>`;

/** Both looks of the strip as one, cut aslant down the middle. */
function halves(page, { width, left, top, turn = '' }) {
  const tall = page.tallness({ screen: 'wall', look: 'dark', part: 'strip', width });
  // The dark one casts the shadow for both.
  const half = (look, clip) => `<div class="bare" style="position:absolute;inset:0;clip-path:${clip}">${page.piece({ screen: 'wall', look, part: 'strip', width, left: 0, top: 0, corner: 16 })}</div>`;
  return `<div style="position:absolute;left:${left}rem;top:${top}rem;width:${width}rem;height:${tall}rem;transform:${turn || 'none'}">`
    + page.piece({ screen: 'wall', look: 'dark', part: 'strip', width, left: 0, top: 0, corner: 16 })
    + half('light', 'polygon(56% -30%,130% -30%,130% 130%,47% 130%)') + '</div>';
}

const ART = {
  // The product page's header: the phone shows the middle, 1646 by 661 of these pixels; the name and the line stand under it.
  header: (page) => on('lime', wall(page, { left: -175, top: -210, columns: 6, width: 218, dark: 3, turn: -8 })
    + halves(page, { width: 384, left: (page.units - 384) / 2, top: (page.tall - 109) / 2, turn: 'rotate(-8deg)' })),
  // A search result: the phrase, and a phone of each look rising beside the session.
  search: (page) => found(page, { phone: 250, side: 28, top: 150, words: page.tall * 0.262, size: { en: 58, ru: 52 }, strip: 344 }),
  universal: (page) => found(page, { phone: 320, side: 26, top: 116, words: page.tall * 0.27, size: { en: 62, ru: 58 }, strip: 384 }),
  feature: (page) => on('lime', bars(page, { ground: 'lime', top: -20, height: 330, opacity: 0.3 })
    + page.phone({ screen: 'servers', look: 'light', width: 236, left: 474, top: 26, turn: 'rotate(9deg)' })
    + page.phone({ screen: 'rooms', look: 'dark', width: 250, left: 344, top: 70, turn: 'rotate(-6deg)', lift: [{ part: 'strip', by: 1.2, dx: 8 }] })
    + heading(page, { left: 32, top: { en: 72, ru: 82 }, size: { en: 53, ru: 43 }, text: CALL3 })),
  // The launcher of a television shows this alone: it says whose it is.
  banner: (page) => on('lime', bars(page, { ground: 'lime', top: -10, height: 340, opacity: 0.3 })
    + page.phone({ screen: 'servers', look: 'light', width: 250, left: 452, top: 46, turn: 'rotate(9deg)' })
    + page.phone({ screen: 'rooms', look: 'dark', width: 264, left: 326, top: 96, turn: 'rotate(-6deg)', lift: [{ part: 'strip', by: 1.2, dx: 8 }] })
    + page.icon({ size: 74, left: 40, top: 96 }) + heading(page, { left: 38, top: 190, size: 50, text: 'Ghostlane' })),
  // What a link to the repository shows.
  social: (page) => on('lime', bars(page, { ground: 'lime', top: -10, height: 300, opacity: 0.3 })
    + page.phone({ screen: 'servers', look: 'light', width: 236, left: 470, top: 34, turn: 'rotate(9deg)' })
    + page.phone({ screen: 'rooms', look: 'dark', width: 250, left: 342, top: 80, turn: 'rotate(-6deg)', lift: [{ part: 'strip', by: 1.2, dx: 8 }] })
    + page.icon({ size: 46, left: 33, top: 40 }) + heading(page, { left: 88, top: 47, size: 32, text: 'Ghostlane' })
    + heading(page, { left: 32, top: { en: 112, ru: 118 }, size: { en: 50, ru: 42 }, text: CALL3 })),
  // The top of the README: a computer's window and a phone, one of each look.
  hero: (page) => rounded(26, on('lime', bars(page, { ground: 'lime', top: -20, height: 400, opacity: 0.26 })
    + desk(page, { look: 'light', width: 548, left: 414, top: 60 })
    + page.phone({ screen: 'rooms', look: 'dark', width: 226, left: 746, top: 112, turn: 'rotate(4deg)' })
    + page.icon({ size: 62, left: 46, top: 52 }) + heading(page, { left: 120, top: 63, size: 42, text: 'Ghostlane' })
    + heading(page, { left: 45, top: { en: 154, ru: 158 }, size: { en: 62, ru: 53 }, text: CALL3 })
    + note(page, { left: 47, top: { en: 358, ru: 342 }, size: 18, text: { en: 'iPhone, Android, Windows,\nMac and Linux', ru: 'iPhone, Android, Windows,\nMac и Linux' } }))),
  'hero-phone': (page) => rounded(20, on('lime', bars(page, { ground: 'lime', top: -10, height: 330, opacity: 0.26 })
    + page.icon({ size: 46, left: 26, top: 28 }) + heading(page, { left: 82, top: 35, size: 32, text: 'Ghostlane' })
    + heading(page, { left: 25, top: 96, size: { en: 58, ru: 53 }, text: CALL3 })
    + desk(page, { look: 'light', width: 392, left: 24, top: 296 })
    + page.phone({ screen: 'rooms', look: 'dark', width: 176, left: 246, top: 336, turn: 'rotate(4deg)' }))),
};

/** The README's part about services: each with its country on one phone, and what goes where on the other. */
const SERVICES = {
  caption: { en: 'A country\nfor every\nservice', ru: 'Каждому\nсервису\nсвоя страна' },
  under: {
    en: 'YouTube through Finland, Claude\nthrough the Netherlands, all at once',
    ru: 'YouTube через Финляндию, Claude\nчерез Нидерланды, и всё сразу',
  },
};
ART.services = (page) => rounded(26, on('night', bars(page, { ground: 'night', top: -20, height: 420, opacity: 0.14 })
  + page.phone({ screen: 'flows', look: 'light', width: 284, left: 704, top: 64, turn: 'rotate(4deg)' })
  + page.phone({ screen: 'services', look: 'dark', width: 300, left: 402, top: 34, turn: 'rotate(-3deg)', from: atCard(page, 'services', 'dark'), lift: [{ part: 'first', by: 1.12, dx: -4 }] })
  + heading(page, { left: 46, top: { en: 92, ru: 96 }, size: { en: 70, ru: 60 }, text: SERVICES.caption, color: '#F2F4FA' })
  + note(page, { left: 49, top: { en: 322, ru: 298 }, size: 20, text: SERVICES.under, color: '#B4BCD2' })));
ART['services-phone'] = (page) => rounded(20, on('night', bars(page, { ground: 'night', top: -10, height: 330, opacity: 0.14 })
  + page.phone({ screen: 'services', look: 'dark', width: 384, left: 28, top: 286, from: atCard(page, 'services', 'dark'), lift: [{ part: 'first', by: 1.1 }] })
  + heading(page, { left: 25, top: 30, size: { en: 62, ru: 56 }, text: SERVICES.caption, color: '#F2F4FA' })
  + note(page, { left: 27, top: { en: 226, ru: 210 }, size: 18, text: SERVICES.under, color: '#B4BCD2' })));

/** The app in a computer's window: under a bar with its three buttons, whoever's computer it is. */
function desk(page, { look, width, left, top }) {
  const bar = 24;
  const ground = look === 'light' ? '#E3E7F3' : '#161822';
  const dots = ['#F0605A', '#F5BE4F', '#61C454'].map((c, i) => `<i style="position:absolute;left:${13 + i * 14}rem;top:${bar / 2 - 4}rem;width:8rem;height:8rem;border-radius:8rem;background:${c}"></i>`).join('');
  const [w, h] = page.size('window', look);
  return `<div class="card ${look}" style="inset:auto;left:${left}rem;top:${top}rem;width:${width}rem;height:${bar + (h * width) / w}rem;border-radius:13rem;background:${ground}">${dots}`
    + `<img src="${page.source('window', look)}" style="width:${width}rem;margin-top:${bar}rem"></div>`;
}

/** The big pictures of the App Store: the middle of each is what every device shows. */
function found(page, { phone, side, top, words, size, strip }) {
  return on('lime', bars(page, { ground: 'lime', top: 0, height: page.tall * 0.62, opacity: 0.28 })
    + page.phone({ screen: 'rooms', look: 'dark', width: phone, left: -side, top, turn: 'rotate(-10deg)' })
    + page.phone({ screen: 'servers', look: 'light', width: phone, left: page.units - phone + side, top, turn: 'rotate(10deg)' })
    + centred(page, { top: words, size, text: CALL })
    + halves(page, { width: strip, left: (page.units - strip) / 2, top: words + 142 }));
}

const by = (page, value) => (typeof value === 'number' ? value : value[page.language]);
const heading = (page, { left, top, size, text, color = '#07080D' }) =>
  `<h1 style="left:${left}rem;top:${by(page, top)}rem;font-size:${by(page, size)}rem;color:${color}">${page.say(text)}</h1>`;
const note = (page, { left, top, size, text, color = '#2B3A07' }) =>
  `<p style="left:${left}rem;top:${by(page, top)}rem;font-size:${by(page, size)}rem;color:${color}">${page.say(text)}</p>`;
const rounded = (corner, inner) => `<div style="position:absolute;inset:0;border-radius:${corner}rem;overflow:hidden">${inner}</div>`;

/** The README's own buttons, as tall as the stores' badges above them, with room around each: on a phone one stands under the other. */
const button = ({ ground, words, edge, sign, text }) => (page) =>
  `<div style="position:absolute;inset:7rem;border-radius:9rem;background:${ground};box-shadow:0 0 0 .5rem ${edge};display:flex;align-items:center;justify-content:center;gap:${9}rem;color:${words}">`
  + `<svg width="${20 * page.unit}" height="${20 * page.unit}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">${sign}</svg>`
  + `<span style="font-family:Display;font-weight:700;font-size:${page.language === 'ru' ? 16.5 : 17}rem;letter-spacing:-.02em;white-space:nowrap">${page.say(text)}</span></div>`;
const HEART = '<path fill="currentColor" stroke="none" d="M12 21s-7.5-4.7-10-9.3C.2 8.300 1.600 4 5.700 3.300 8.300 2.900 10.700 4.100 12 6.300c1.300-2.200 3.700-3.400 6.300-3 4.100.700 5.500 5 3.700 8.400C19.500 16.300 12 21 12 21z"/>';
const BOOK = '<path d="M12 6.500C10.200 5 7.500 4.300 3 4.300v14c4.500 0 7.200.7 9 2.200 1.800-1.500 4.500-2.200 9-2.200v-14c-4.500 0-7.200.7-9 2.200zM12 6.500v14"/>';
/** The card in the README's part about money, and the one word on it a person presses. */
const SUPPORT = {
  title: { en: 'Free for everyone.', ru: 'Бесплатно для всех.' },
  bright: { en: 'Kept going by you.', ru: 'Живёт благодаря вам.' },
  text: {
    en: 'Gifts go to test phones, the servers\nevery release is checked on, and audits.',
    ru: 'Деньги идут на телефоны для проверки, серверы,\nна которых проверяется каждый выпуск, и аудит.',
  },
  press: { en: 'Support it', ru: 'Поддержать' },
  how: { en: 'once or monthly', ru: 'разово или каждый месяц' },
};
const press = (page, { left, top, width, height, size }) =>
  `<div style="position:absolute;left:${left}rem;top:${top}rem;width:${width}rem;height:${height}rem;border-radius:${height * 0.18}rem;background:${LIME};color:#07080D;display:flex;align-items:center;justify-content:center;gap:${size * 0.36}rem">`
  + `<svg width="${size * page.unit}" height="${size * page.unit}" viewBox="0 0 24 24">${HEART}</svg>`
  + `<span style="font-family:Display;font-weight:700;font-size:${size}rem;letter-spacing:-.02em;white-space:nowrap">${page.say(SUPPORT.press)}</span></div>`;
const support = (corner, inner) => (page) =>
  `<div style="position:absolute;inset:1rem;border-radius:${corner}rem;background:#0F1117;box-shadow:0 0 0 1rem #2A2D42">${inner(page)}</div>`;
const CARDS = {
  wide: support(24, (page) => heading(page, { left: 50, top: { en: 53, ru: 62 }, size: { en: 58, ru: 50 }, text: SUPPORT.title, color: '#E8ECF2' })
    + heading(page, { left: 50, top: { en: 116, ru: 118 }, size: { en: 58, ru: 50 }, text: SUPPORT.bright, color: LIME })
    + note(page, { left: 51, top: { en: 194, ru: 192 }, size: { en: 27, ru: 24 }, text: SUPPORT.text, color: '#A9B1C6' })
    + press(page, { left: 668, top: 86, width: 280, height: 98, size: by(page, { en: 35, ru: 31 }) })
    + `<p style="left:668rem;width:280rem;top:200rem;text-align:center;font-size:${page.language === 'ru' ? 21 : 23}rem;color:#7F879E">${page.say(SUPPORT.how)}</p>`),
  phone: support(17, (page) => heading(page, { left: 34, top: { en: 54, ru: 56 }, size: { en: 62, ru: 56 }, text: SUPPORT.title, color: '#E8ECF2' })
    + heading(page, { left: 34, top: { en: 122, ru: 118 }, size: { en: 62, ru: 56 }, text: SUPPORT.bright, color: LIME })
    + note(page, { left: 35, top: { en: 200, ru: 198 }, size: { en: 26, ru: 24.5 }, text: SUPPORT.text, color: '#A9B1C6' })
    + press(page, { left: 34, top: 298, width: 280, height: 88, size: by(page, { en: 35, ru: 31 }) })
    + note(page, { left: 338, top: 326, size: { en: 25, ru: 23 }, text: SUPPORT.how, color: '#7F879E' })),
};
const BUTTONS = {
  guide: button({ ground: '#6675FF', words: '#FFFFFF', edge: '#4351DF', sign: BOOK, text: { en: 'Guide', ru: 'Руководство' } }),
  support: button({ ground: '#B5F23D', words: '#07080D', edge: '#8FCB22', sign: HEART, text: { en: 'Support the project', ru: 'Поддержать проект' } }),
};

const set = (prefix, width, height, system, names) => names.map((name) => ({
  name: `${prefix}-${name}`, width, height, units: 440, system, draw: FRAMES[name],
}));

// Google Play takes eight, and on Android it is the system that holds traffic back.
const PLAY = Object.keys(FRAMES).filter((n) => n !== '07-rules' && n !== '08-kill-switch');

export const PICTURES = [
  { name: 'appstore-header-3840x1646', width: 3840, height: 1646, units: 1000, system: 'ios', draw: ART.header },
  { name: 'appstore-search-3840x2560', width: 3840, height: 2560, units: 780, system: 'ios', draw: ART.search },
  { name: 'appstore-universal-5244x2950', width: 5244, height: 2950, units: 1000, system: 'ios', draw: ART.universal },
  { name: 'play-feature-1024x500', width: 1024, height: 500, units: 640, system: 'android', draw: ART.feature },
  { name: 'play-tv-banner-1280x720', width: 1280, height: 720, units: 640, system: 'android', languages: ['en'], draw: ART.banner },
  { name: 'social-1280x640', width: 1280, height: 640, units: 640, system: 'ios', draw: ART.social },
  { name: 'readme-hero', width: 2400, height: 1050, units: 1000, system: 'ios', clear: true, draw: ART.hero },
  { name: 'readme-hero-phone', width: 1320, height: 1650, units: 440, system: 'ios', clear: true, draw: ART['hero-phone'] },
  { name: 'readme-services', width: 2400, height: 1180, units: 1000, system: 'ios', clear: true, draw: ART.services },
  { name: 'readme-services-phone', width: 1320, height: 1740, units: 440, system: 'ios', clear: true, draw: ART['services-phone'] },
  { name: 'button-guide', width: 912, height: 272, units: 228, system: 'ios', clear: true, draw: BUTTONS.guide },
  { name: 'button-support', width: 912, height: 272, units: 228, system: 'ios', clear: true, draw: BUTTONS.support },
  { name: 'readme-support', width: 2560, height: 820, units: 1000, system: 'ios', clear: true, draw: CARDS.wide },
  { name: 'readme-support-phone', width: 1280, height: 820, units: 680, system: 'ios', clear: true, draw: CARDS.phone },
  ...set('appstore-1320x2868', 1320, 2868, 'ios', Object.keys(FRAMES)),
  ...set('appstore-1284x2778', 1284, 2778, 'ios', Object.keys(FRAMES)),
  ...set('appstore-1206x2622', 1206, 2622, 'ios', Object.keys(FRAMES)),
  ...set('play-1440x2560', 1440, 2560, 'android', PLAY),
  ...set('play-tablet-1800x3200', 1800, 3200, 'tablet', PLAY),
];
