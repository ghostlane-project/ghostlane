// A browser asks for a picture once. When the connection breaks off just then,
// which on a VPN that is changing servers it does, an empty frame stays until
// the page is opened again. So a picture of ours that did not come is asked for
// three times more, each time a little later.
const WAITS = [1_000, 4_000, 15_000];

export function watchPictures(doc, later = (act, wait) => setTimeout(act, wait)) {
  const asked = new WeakMap();
  const again = (img) => {
    const n = asked.get(img) ?? 0;
    const url = new URL(img.src, doc.baseURI);
    if (n >= WAITS.length || url.origin !== new URL(doc.baseURI).origin) return;
    asked.set(img, n + 1);
    later(() => {
      // Another address, so that the browser does not answer from its failure.
      url.searchParams.set('again', n + 1);
      img.src = url.href;
    }, WAITS[n]);
  };
  // An error of a picture does not bubble: it is heard on its way down.
  doc.addEventListener('error', (event) => {
    if (event.target.tagName === 'IMG') again(event.target);
  }, true);
  for (const img of doc.images) if (img.complete && img.src && img.naturalWidth === 0) again(img);
}

if (typeof document !== 'undefined') watchPictures(document);
