// What the collect step (scripts/speed.mjs), the page /benchmarks/ and the home
// page share: the known names, and how a number is written.

/** An engine is said by its place here in the long measurement's files. */
export const ENGINES = ['ghostlane', 'singbox', 'xray', 'mihomo', 'previous'];
export const TITLES = { ghostlane: 'Ghostlane', singbox: 'sing-box', xray: 'Xray-core', mihomo: 'mihomo', previous: 'Ghostlane' };
/** The four that are shown side by side. */
export const FOUR = ['ghostlane', 'singbox', 'xray', 'mihomo'];

/**
 * The protocols, in the order of the page. Their names are the same in every
 * language; `note` names what the language has to add (see the page's words).
 */
export const PROTOCOLS = {
  vpn: { name: 'VLESS + Reality', note: 'vpn' },
  reality: { name: 'VLESS + Reality' },
  plain: { name: 'VLESS + Reality', note: 'plain' },
  xhttp: { name: 'VLESS + XHTTP + Reality' },
  hysteria2: { name: 'Hysteria 2' },
  websocket: { name: 'VLESS + WebSocket + TLS' },
  httpupgrade: { name: 'VLESS + HTTPUpgrade + TLS (WebTunnel)' },
  grpc: { name: 'VLESS + gRPC + Reality' },
  trojan: { name: 'Trojan + TLS' },
  vmess: { name: 'VMess' },
  shadowsocks: { name: 'Shadowsocks 2022' },
  tuic: { name: 'TUIC' },
  anytls: { name: 'AnyTLS' },
  wireguard: { name: 'WireGuard' },
  amneziawg: { name: 'AmneziaWG' },
  masque: { name: 'MASQUE' },
  relay: { name: 'Hysteria 2', note: 'relay' },
  olcrtc: { name: 'olcRTC', note: 'olcrtc' },
  lists: { name: 'VLESS + Reality', note: 'lists' },
};

/** The numbers of the map, and which way is better: 1 more, -1 less. */
export const NUMBERS = {
  down: 1, up: 1, many: 1, page: -1, start: -1, down_cpu: -1, up_cpu: -1, many_cpu: -1, mem: -1, open: -1, many_wait: -1,
  call: -1, far_page: -1, far: 1, far_cpu: -1, open_cpu: -1,
};

/** The numbers a release is held to the one before it in. */
export const STEP = ['many', 'down', 'up', 'page', 'down_cpu', 'up_cpu', 'many_cpu', 'mem', 'open'];
/**
 * And those that came after 1.0.567, with the engines taking turns at who starts first. The start is among them: an
 * engine that starts where a large program has just ended has two milliseconds more, and until then that was always
 * the new release.
 */
export const STEP_LATER = ['start', 'call', 'far_page', 'far', 'far_cpu', 'open_cpu'];

/** A ratio up to this is called level. */
export const LEVEL = 1.03;

/** `share` is how often a try of ours beats one of theirs. Ahead takes three of four; behind, less than half. */
export function state(ratio, share) {
  if (ratio > LEVEL && share > 0.75) return 'ahead';
  if (ratio < 0.97 && share < 0.5) return 'behind';
  return 'level';
}

/** What a release changed in a number. Nine pairs of ten for either side: a step stays in every release after it. */
export function change(ratio, share) {
  if (ratio > LEVEL && share >= 0.9) return 'better';
  if (ratio < 0.97 && share <= 0.1) return 'worse';
  return 'same';
}

// Persian technical writing keeps the digits of the charts and the tables.
const LOCALES = { en: 'en-US', ru: 'ru-RU', fa: 'en-US' };

/** A number with as many digits as its size needs. */
export function number(value, lang = 'en') {
  if (value === null || value === undefined) return '–';
  const digits = value >= 100 ? 0 : value >= 10 ? 1 : value >= 1 ? 1 : 2;
  return value.toLocaleString(LOCALES[lang] ?? 'en-US', { maximumFractionDigits: digits });
}

/** How many times better: ×1.8 */
export function times(ratio, lang = 'en') {
  const digits = ratio >= 9.95 ? 0 : ratio < 1.15 ? 2 : 1;
  return `×${ratio.toLocaleString(LOCALES[lang] ?? 'en-US', { maximumFractionDigits: digits, minimumFractionDigits: digits })}`;
}

/** Whether the release 1.0.N is `last` or older. */
export const upTo = (version, last) => version.localeCompare(last, 'en', { numeric: true }) <= 0;

/** The highest value of a list of numbers, or null. */
export const highest = (values) => values.reduce((most, v) => (most === null || v > most ? v : most), null);
