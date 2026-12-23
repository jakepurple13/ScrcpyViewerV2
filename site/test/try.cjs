// Checks for the browser version (site/try). Run by hand, not part of CI:
//   npm i --prefix /tmp/pw playwright && npm ci --prefix site/try
//   NODE_PATH=/tmp/pw/node_modules node site/test/try.cjs [name filter]
// Builds the page with its test hooks, serves it on localhost and uses the installed Google Chrome.
// The emulator checks run only with ADBD_PORT set (5581 for an emulator started with -port 5580).
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const { chromium } = require('playwright');

const site = path.resolve(__dirname, '..');
const out = fs.mkdtempSync(path.join(os.tmpdir(), 'try-'));
const filter = process.argv[2] || '';
const checks = [];
const check = (name, fn, opts = {}) => checks.push({ name, fn, opts });
const eq = (got, want, what = 'value') => {
  const g = JSON.stringify(got), w = JSON.stringify(want);
  if (g !== w) throw new Error(`${what}: got ${g}, want ${w}`);
};
const ok = (cond, what) => { if (!cond) throw new Error(what); };
const wait = ms => new Promise(r => setTimeout(r, ms));
/** Polls until fn (run in the page) is truthy. */
const until = (p, fn, arg, what) => p.waitForFunction(fn, arg, { timeout: 6000 }).catch(() => { throw new Error('never happened: ' + (what || fn)); });
const button = (p, name) => p.getByRole('button', { name, exact: true });
const screen = p => p.evaluate(() => tryPage.phone?.screen);
const onScreen = (p, want) => until(p, want => tryPage.phone.screen === want, want, `the phone shows ${want}`);
const settled = async p => { await wait(60); await until(p, () => !document.getAnimations().some(a => a.playState === 'running' && a.effect.getTiming().iterations !== Infinity), null, 'motion ends'); };
const sample = async p => { await button(p, 'Try a sample phone').click(); await until(p, () => document.body.dataset.screen === 'mirroring'); await settled(p); };
/** Clicks the phone's picture at a share of its width and height. */
const tap = async (p, x, y, opts) => { const b = await p.locator('#stage').boundingBox(); await p.mouse.click(b.x + b.width * x, b.y + b.height * y, opts); };
const tapApp = async (p, name) => { const at = await p.evaluate(n => tryPage.phone.iconAt(n), name); await tap(p, at.x, at.y); await onScreen(p, name); };

// ---- Start

check('start: says what it is and offers a phone or the sample', async p => {
  await p.getByRole('heading', { name: 'Your phone, in this tab.' }).waitFor();
  eq(await button(p, 'Connect phone').getAttribute('class'), 'btn filled');
  eq(await button(p, 'Try a sample phone').getAttribute('class'), 'btn outline');
});

for (const missing of ['usb', 'VideoDecoder']) check(`start: without ${missing} the sample comes first`, async p => {
  eq(await button(p, 'Try a sample phone').getAttribute('class'), 'btn filled');
  ok(await button(p, 'Connect phone').isHidden(), 'Connect is hidden');
  const words = await p.locator('#support').innerText();
  ok(/Chrome/.test(words) && /Edge/.test(words), 'names the browsers that work: ' + words);
}, { init: missing === 'usb' ? () => delete Navigator.prototype.usb : () => delete window.VideoDecoder });

check('start: nothing for USB loads before Connect', async p => {
  const files = await p.evaluate(() => performance.getEntriesByType('resource').map(r => new URL(r.name)).filter(u => u.origin === location.origin).map(u => u.pathname).sort());
  eq(files.filter(f => !/icon\.png|favicon/.test(f)), ['/try/style.css', '/try/try.js']);
});

check('start: how to turn on USB debugging', async p => {
  await button(p, 'How to turn it on').click();
  await p.getByRole('dialog').getByText('Tap Build number seven times.').waitFor();
  await p.keyboard.press('Escape');
  await until(p, () => !document.querySelector('dialog[open]'));
  eq(await p.evaluate(() => document.activeElement.textContent), 'How to turn it on');
});

// ---- Layouts

check('layout: the tools panel opens first, folds into the bar, and is remembered', async p => {
  await sample(p);
  const phone = p.locator('#phone'), centre = async () => { const b = await phone.boundingBox(); return b.x + b.width / 2; };
  eq(await p.evaluate(() => document.body.dataset.tools), 'panel');
  ok(await centre() < 500, 'the phone is on the left: ' + await centre());
  ok(await p.locator('#card').isVisible(), 'the card shows');
  await button(p, 'Just the phone').click(); await settled(p);
  ok(Math.abs(await centre() - 600) < 3, 'the phone is in the middle: ' + await centre());
  ok(await p.locator('#card').isHidden(), 'the card is away');
  await p.reload(); await p.waitForFunction(() => window.tryPage); await sample(p);
  eq(await p.evaluate(() => document.body.dataset.tools), 'bar');
  await button(p, 'Show tools').click(); await settled(p);
  eq(await p.evaluate(() => document.body.dataset.tools), 'panel');
}, { width: 1200 });

for (const width of [360, 520, 700, 760, 1200]) check(`layout: everything fits at ${width}`, async p => {
  const inside = async (name, l) => { const b = await l.boundingBox(); ok(b && b.x >= -0.5 && b.x + b.width <= width + 0.5 && b.y + b.height <= 720.5, `${name} is outside at ${width}: ${JSON.stringify(b)}`); };
  const flat = async when => eq(await p.evaluate(() => document.documentElement.scrollWidth), width, `${when} scroll width`);
  await flat('start');
  await inside('Connect', button(p, 'Connect phone'));
  await sample(p);
  await flat('mirroring');
  eq(await p.evaluate(() => document.body.dataset.tools), width < 760 ? 'bar' : 'panel');
  eq(await p.locator('#toggle').isVisible(), width >= 760, 'panel button shown');
  await inside('phone', p.locator('#phone')); await inside('tools', p.locator('#tools')); await inside('Get the app', button(p, 'Get the app').first());
  ok((await p.locator('#phone').boundingBox()).height > 300, 'the phone is big enough to use');
  for (const b of await p.locator('#tools button').all()) { const r = await b.boundingBox(); ok(r.width >= 44 && r.height >= 44, 'a tool is too small to press'); }
  await button(p, 'Rotate').click(); await settled(p); await inside('turned phone', p.locator('#phone')); await flat('turned');
}, { width, height: 720 });

check('layout: crossing 760 changes the tools', async p => {
  await sample(p);
  await p.setViewportSize({ width: 700, height: 720 }); await settled(p);
  eq(await p.evaluate(() => document.body.dataset.tools), 'bar');
  await p.setViewportSize({ width: 1000, height: 720 }); await settled(p);
  eq(await p.evaluate(() => document.body.dataset.tools), 'panel');
}, { width: 1000, height: 720 });

/** Where the phone's middle is on every frame while [change] runs. */
const track = (p, change) => p.evaluate(async id => {
  const at = () => { const b = document.getElementById('phone').getBoundingClientRect(); return b.x + b.width / 2; };
  const seen = [at()];
  document.getElementById(id).click();
  for (let i = 0; i < 80; i++) { await new Promise(requestAnimationFrame); seen.push(at()); }
  return seen;
}, change);
const between = seen => { const a = seen[0], z = seen.at(-1); return seen.filter(x => x > Math.min(a, z) + 5 && x < Math.max(a, z) - 5).length; };

check('motion: the phone glides between the layouts', async p => { await sample(p); ok(between(await track(p, 'toggle')) > 3, 'no frames in between'); }, { width: 1200 });
check('motion: with reduced motion it does not', async p => { await sample(p); eq(between(await track(p, 'toggle')), 0); }, { width: 1200, reducedMotion: 'reduce' });

// ---- The sample phone

check('sample: apps open, and Back, Home and right click close them', async p => {
  await sample(p);
  eq(await screen(p), 'home');
  await tapApp(p, 'Photos'); await button(p, 'Back').click(); await onScreen(p, 'home');
  await tapApp(p, 'Mail'); await button(p, 'Home').click(); await onScreen(p, 'home');
  await tapApp(p, 'Maps'); await tap(p, .5, .5, { button: 'right' }); await onScreen(p, 'home');
  await button(p, 'Recents').click(); await onScreen(p, 'recents');
  await tap(p, .5, .25); await onScreen(p, 'Maps');
});

check('sample: turned, clicks still land', async p => {
  await sample(p);
  await button(p, 'Rotate').click(); await settled(p);
  const b = await p.locator('#stage').boundingBox(); ok(b.width > b.height * 2, 'the phone lies on its side');
  await tapApp(p, 'Settings');
});

check('sample: typing reaches Chat, accents and emoji too', async p => {
  await sample(p); await tapApp(p, 'Chat');
  await p.keyboard.type('Hi there!'); await p.keyboard.press('Backspace');
  await p.keyboard.insertText('é👍');
  eq(await p.evaluate(() => tryPage.phone.draft), 'Hi thereé👍');
  await p.keyboard.press('Enter');
  eq(await p.evaluate(() => [tryPage.phone.draft, tryPage.phone.chat.at(-1)]), ['', 'Hi thereé👍']);
});

check('sample: a drag let go outside the phone ends there', async p => {
  await sample(p);
  const b = await p.locator('#stage').boundingBox();
  await p.mouse.move(b.x + b.width / 2, b.y + b.height / 2); await p.mouse.down(); await p.mouse.move(b.x + b.width + 80, b.y + b.height / 2); await p.mouse.up();
  eq(await p.evaluate(() => tryPage.phone.touching), false);
});

check('sample: Tab goes to the phone, Ctrl+Shift+X comes back', async p => {
  await sample(p); await tap(p, .5, .95);
  await p.keyboard.press('Tab');
  eq(await p.evaluate(() => document.activeElement.id), 'keys');
  await p.keyboard.press('Control+Shift+X');
  eq(await p.evaluate(() => document.activeElement.getAttribute('aria-label')), 'Back');
  await p.keyboard.press('Shift+Tab');
  await p.getByText('Ctrl + Shift + X leaves the phone').waitFor();
});

check('sample: Disconnect goes back to the start', async p => {
  await sample(p); await button(p, 'Disconnect').click();
  await until(p, () => document.body.dataset.screen === 'start'); await settled(p);
  await sample(p); eq(await screen(p), 'home');
});

// ---- Tools, the card and the way to the app

const said = (p, title) => until(p, t => [...document.querySelectorAll('#said h2, #message:not([hidden]) h2')].some(h => h.textContent === t), title, `it says "${title}"`);
const apk = (name = 'game.apk') => ({ name, mimeType: 'application/octet-stream', buffer: Buffer.from('not really an app') });
const pick = async (p, file) => { const chooser = p.waitForEvent('filechooser'); await button(p, 'Install').click(); await (await chooser).setFiles(file); };
/** Drops a file on [selector]. Resolves to whether the page took it, so that the browser doesn't open it. */
const drop = (p, selector, name) => p.evaluate(([selector, name]) => {
  const data = new DataTransfer();
  data.items.add(new File(['x'], name));
  const on = document.querySelector(selector);
  const over = new DragEvent('dragover', { dataTransfer: data, bubbles: true, cancelable: true });
  const dropped = new DragEvent('drop', { dataTransfer: data, bubbles: true, cancelable: true });
  on.dispatchEvent(over); on.dispatchEvent(dropped);
  return over.defaultPrevented && dropped.defaultPrevented;
}, [selector, name]);

check('tools: Screenshot saves the picture', async p => {
  await sample(p);
  const saved = p.waitForEvent('download');
  await button(p, 'Screenshot').click();
  const file = await saved;
  ok(/^Sample phone \d{4}-\d\d-\d\d \d\d\.\d\d\.\d\d\.png$/.test(file.suggestedFilename()), 'its name: ' + file.suggestedFilename());
  const png = fs.readFileSync(await file.path());
  eq([png.readUInt32BE(16), png.readUInt32BE(20)], [1080, 2340]);
  await said(p, 'Screenshot saved');
  await p.locator('#said').getByText('Need a video? The free app records.').waitFor();
});

check('tools: Install shows progress and then the app', async p => {
  await sample(p);
  await pick(p, apk());
  await said(p, 'Installing game.apk');
  await until(p, () => { const bar = document.querySelector('progress'); return bar && bar.value > 0 && bar.value < 1; }, null, 'progress moves');
  await said(p, 'game.apk is installed');
  await p.locator('#said').getByText('The app can also clear its data and read its log.').waitFor();
  eq(await screen(p), 'game');
});

check('tools: a refused install says why, and Install works again', async p => {
  await sample(p);
  await p.evaluate(() => { const real = tryPage.phone.install; tryPage.phone.install = async () => { tryPage.phone.install = real; throw new Error('INSTALL_FAILED_INSUFFICIENT_STORAGE'); }; });
  await pick(p, apk());
  await said(p, "game.apk wasn't installed");
  await p.locator('#said').getByText('INSTALL_FAILED_INSUFFICIENT_STORAGE').waitFor();
  await pick(p, apk());
  await said(p, 'game.apk is installed');
});

check('tools: leaving during an install says nothing on the start screen', async p => {
  await sample(p);
  await pick(p, apk()); await said(p, 'Installing game.apk');
  await button(p, 'Disconnect').click(); await wait(1500);
  ok(await p.locator('#message').isHidden(), 'no message');
  await sample(p);
  ok(await button(p, 'Install').isEnabled(), 'Install can be used');
});

check('tools: only .apk files are installed', async p => {
  await sample(p);
  await p.evaluate(() => { tryPage.phone.install = () => { throw new Error('installed'); }; });
  await pick(p, apk('notes.txt')); await said(p, 'Only .apk files can be installed');
  await p.evaluate(() => tryPage.view.rest());
  ok(await drop(p, '#stage', 'notes.txt'), 'the page takes the file');
  await said(p, 'Only .apk files can be installed');
});

check('tools: a dropped file never opens in the tab', async p => {
  ok(await drop(p, 'h1', 'game.apk'), 'taken on the start screen');
  await said(p, 'Connect a phone first'); await settled(p);
  await sample(p);
  ok(await drop(p, 'header', 'game.apk'), 'taken beside the phone');
  await said(p, 'game.apk is installed');
});

check('card: it goes back to how to use the phone', async p => {
  await sample(p);
  await button(p, 'Screenshot').click(); await said(p, 'Screenshot saved');
  await p.waitForTimeout(6000); ok(!(await p.locator('#said').innerText()).includes('touchscreen'), 'stays long enough to read');
  await said(p, 'Use it like a touchscreen');
});

check('card: beside the bar it is a message, and it is announced', async p => {
  await sample(p);
  await button(p, 'Screenshot').click();
  await until(p, () => document.querySelector('#message h2')?.textContent === 'Screenshot saved' && !document.getElementById('message').hidden);
  eq(await p.getByRole('status').filter({ hasText: 'Screenshot saved' }).count(), 1);
  await settled(p);
  const box = await p.locator('#message').boundingBox(), bar = await p.locator('#tools').boundingBox();
  ok(box.x >= 0 && box.x + box.width <= 360 && box.y + box.height <= bar.y, 'above the bar, inside the page');
}, { width: 360 });

for (const [os, platform] of [['mac', 'Macintosh; Intel Mac OS X 10_15_7'], ['win', 'Windows NT 10.0; Win64; x64'], ['linux', 'X11; Linux x86_64']]) check(`app: the sheet has the ${os} installer`, async p => {
  await button(p, 'Get the app').click();
  const sheet = p.getByRole('dialog');
  await sheet.getByText('Full recording and GIFs').waitFor(); await sheet.getByText('AI agents, skins and widgets').waitFor();
  const links = await sheet.getByRole('link', { name: /^Download for/ }).all();
  eq(links.length, 1, 'download links');
  eq(await links[0].getAttribute('href'), `https://example.com/${os}`);
  await p.keyboard.press('Escape');
  await until(p, () => !document.querySelector('dialog[open]'));
  eq(await p.evaluate(() => document.activeElement.textContent), 'Get the app');
}, { userAgent: `Mozilla/5.0 (${platform}) AppleWebKit/537.36 Chrome/143.0.0.0 Safari/537.36` });

check('app: on a phone the sheet leads to every download', async p => {
  await button(p, 'Get the app').click();
  const links = await p.getByRole('dialog').getByRole('link').all();
  eq([links.length, await links[0].getAttribute('href')], [1, 'index.html#download']);
}, { width: 390, userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile Safari/604.1' });

check('app: the sheet fits a small window', async p => {
  await button(p, 'Get the app').click(); await settled(p);
  const b = await p.getByRole('dialog').boundingBox();
  ok(b.x >= 0 && b.x + b.width <= 360 && b.y >= 0 && b.y + b.height <= 560, 'inside: ' + JSON.stringify(b));
}, { width: 360, height: 560 });

// ---- runner

const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.png': 'image/png' };
const serve = () => new Promise(done => {
  const server = http.createServer((req, res) => {
    const file = path.join(out, new URL(req.url, 'http://x').pathname);
    if (!fs.existsSync(file) || !fs.statSync(file).isFile()) { res.writeHead(404); res.end(); return; }
    res.writeHead(200, { 'Content-Type': types[path.extname(file)] || 'application/octet-stream' });
    fs.createReadStream(file).pipe(res);
  }).listen(0, '127.0.0.1', () => done(server));
});

(async () => {
  const version = /^scrcpyServerVersion=(.*)$/m.exec(fs.readFileSync(path.join(site, '../gradle.properties'), 'utf8'))[1].trim();
  execFileSync('node', [path.join(site, 'try/build.mjs'), path.join(out, 'try'), '--test'], { env: { ...process.env, SERVER_VERSION: version }, stdio: 'inherit' });
  for (const page of ['try/try.html', 'index.html', 'demo.html']) {
    const html = fs.readFileSync(path.join(site, page), 'utf8')
      .replace(/__(MAC|WIN|LINUX)_URL__/g, (_, os) => `https://example.com/${os.toLowerCase()}`).replace(/__[A-Z_]+__/g, '1.0.0');
    fs.writeFileSync(path.join(out, path.basename(page)), html);
  }
  fs.copyFileSync(path.join(site, '../core/common/src/jvmMain/resources/icon.png'), path.join(out, 'icon.png'));
  const jar = path.resolve(site, '../_site/try/scrcpy-server');
  if (fs.existsSync(jar)) fs.copyFileSync(jar, path.join(out, 'try/scrcpy-server'));
  const server = await serve();
  const url = `http://localhost:${server.address().port}`;
  const browser = await chromium.launch({ channel: 'chrome' });
  let failed = 0;
  const run = async ({ name, fn, opts }) => {
    const { width = 1200, height = 800, init, query = '', ...ctx } = opts;
    const context = await browser.newContext({ viewport: { width, height }, colorScheme: 'light', acceptDownloads: true, ...ctx });
    const p = await context.newPage();
    p.setDefaultTimeout(6000);
    if (init) await p.addInitScript(init);
    const errors = [];
    p.on('pageerror', e => errors.push('page error: ' + e.message));
    p.on('console', m => { if (m.type() === 'error' && !/ERR_(INTERNET|NAME|FAILED|NETWORK)/.test(m.text())) errors.push('console: ' + m.text()); });
    const t0 = Date.now();
    try {
      await p.goto(`${url}/try.html${query}`);
      await p.waitForFunction(() => window.tryPage);
      await fn(p, context);
      if (errors.length) throw new Error(errors.slice(0, 3).join('\n    '));
      console.log(`ok    ${name} (${Date.now() - t0} ms)`);
    } catch (e) {
      failed++;
      const extra = errors.length ? '\n    ' + errors.slice(0, 3).join('\n    ') : '';
      console.log(`FAIL  ${name}\n    ${String(e.message).split('\n').slice(0, 8).join('\n    ')}${extra}`);
      if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/fail-${name.replace(/\W+/g, '-')}.png` }).catch(() => {});
    }
    await context.close();
  };
  const todo = checks.filter(c => c.name.includes(filter));
  await Promise.all([1, 2, 3, 4].map(async () => { while (todo.length) await run(todo.shift()); }));
  await browser.close();
  server.close();
  fs.rmSync(out, { recursive: true });
  console.log(failed ? `${failed} failed` : 'all passed');
  process.exit(failed ? 1 : 0);
})();
