// A browser that draws a page to the pixel: started once, asked over its own
// protocol, no packages. A picture's size is the page's, whatever window it has.
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

export async function browser(command) {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'pictures-browser-'));
  const child = spawn(command, [
    '--headless=new', '--no-sandbox', '--disable-gpu', '--hide-scrollbars', '--allow-file-access-from-files',
    // One tile for the largest picture: a wide shadow is drawn tile by tile, and the seams showed.
    '--default-tile-width=6144', '--default-tile-height=6144',
    '--force-color-profile=srgb', '--remote-debugging-address=127.0.0.1', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank',
  ], { stdio: ['ignore', 'ignore', 'pipe'] });
  const address = await new Promise((found, failed) => {
    let said = '';
    child.stderr.on('data', (chunk) => {
      said += chunk;
      const at = said.match(/DevTools listening on (ws:\S+)/);
      if (at) found(at[1]);
    });
    child.on('error', failed);
    child.on('exit', () => failed(new Error(`the browser ended:\n${said}`)));
  });

  const socket = new WebSocket(address);
  await new Promise((open, failed) => { socket.onopen = open; socket.onerror = failed; });
  const waiting = new Map();
  let last = 0;
  socket.onmessage = ({ data }) => {
    const answer = JSON.parse(data);
    const at = waiting.get(answer.id);
    if (!at) return;
    waiting.delete(answer.id);
    if (answer.error) at.failed(new Error(answer.error.message)); else at.done(answer.result);
  };
  const ask = (method, params = {}, sessionId) => new Promise((done, failed) => {
    const id = ++last;
    waiting.set(id, { done, failed });
    socket.send(JSON.stringify({ id, method, params, sessionId }));
  });

  const { targetInfos } = await ask('Target.getTargets');
  const { targetId } = targetInfos.find((target) => target.type === 'page');
  const { sessionId } = await ask('Target.attachToTarget', { targetId, flatten: true });
  await ask('Page.enable', {}, sessionId);

  return {
    /** The page at `url`, `width` by `height` pixels, as a PNG: with an alpha channel only where `clear` asks for one. */
    async draw(url, width, height, clear = false) {
      await ask('Emulation.setDefaultBackgroundColorOverride', clear ? { color: { r: 0, g: 0, b: 0, a: 0 } } : {}, sessionId);
      await ask('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false }, sessionId);
      await ask('Page.navigate', { url }, sessionId);
      const ready = `(async () => {
        while (document.readyState !== 'complete' || !document.body?.dataset.picture) await new Promise((r) => setTimeout(r, 20));
        await document.fonts.ready;
        await Promise.all([...document.images].map((i) => i.decode()));
        return location.href;
      })()`;
      for (let tries = 0; ; tries++) {
        const { result, exceptionDetails } = await ask('Runtime.evaluate', { expression: ready, awaitPromise: true, returnByValue: true }, sessionId)
          .catch((lost) => ({ exceptionDetails: lost }));
        if (!exceptionDetails && result.value === url) break;
        if (tries > 20) throw new Error(`${url}: ${exceptionDetails?.exception?.description ?? exceptionDetails?.message ?? result?.value}`);
        await new Promise((r) => setTimeout(r, 50));
      }
      const { data } = await ask('Page.captureScreenshot', { format: 'png', clip: { x: 0, y: 0, width, height, scale: 1 } }, sessionId);
      return Buffer.from(data, 'base64');
    },
    async close() {
      const gone = new Promise((ended) => child.on('exit', ended));
      child.removeAllListeners('exit');
      child.on('exit', () => {});
      await ask('Browser.close').catch(() => {});
      socket.close();
      await Promise.race([gone, new Promise((r) => setTimeout(r, 3000))]);
      child.kill();
      fs.rmSync(profile, { recursive: true, force: true, maxRetries: 5 });
    },
  };
}
