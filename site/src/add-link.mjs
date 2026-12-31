// What the page `/add/` makes of its own address. A messenger's button takes web
// addresses only, so a provider's button leads here, with the list's address
// behind `#`: a browser keeps that part to itself, and no server sees it.

/** What the app adds from a link: a list's address, one server, or a link of its own. */
const ADDS = /^(https?|vless|vmess|trojan|ss|hysteria2|hy2|socks5?|olcrtc|ghostlane):\/\/[^\s]+$/i;

/**
 * The app's link for the text behind `#`, written as it is or percent-encoded,
 * with the host a list comes from; null when there is nothing the app would add.
 */
export function addLink(hash) {
  const written = hash.replace(/^#/, '').trim();
  let text = written;
  if (!/^[a-z0-9]+:\/\//i.test(written)) {
    try {
      text = decodeURIComponent(written).trim();
    } catch {
      return null;
    }
  }
  if (!ADDS.test(text)) return null;
  if (/^ghostlane:/i.test(text)) return { text, open: text, host: null };
  const open = `ghostlane://add/${encodeURIComponent(text)}`;
  if (!/^https?:/i.test(text)) return { text, open, host: null };
  try {
    return { text, open, host: new URL(text).host };
  } catch {
    return null;
  }
}
