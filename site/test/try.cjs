// Checks for the browser version (site/try). Run by hand, not part of CI:
//   npm i --prefix /tmp/pw playwright ws && npm ci --prefix site/try
//   NODE_PATH=/tmp/pw/node_modules node site/test/try.cjs [name filter]
// Builds the page with its test hooks, serves it on localhost and uses the installed Google Chrome.
// The emulator checks run only with ADBD_PORT set (5581 for an emulator started with -port 5580), after site/build.sh
// has put scrcpy-server in _site. APK names the app to install; the default is the bundled capture app.
const fs = require('fs');
const http = require('http');
const net = require('net');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const { chromium } = require('playwright');

const site = path.resolve(__dirname, '..');
const out = fs.mkdtempSync(path.join(os.tmpdir(), 'try-'));
const ADBD_PORT = Number(process.env.ADBD_PORT || 0);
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
  ok(files.includes('/try/try.js'), 'the page itself loads');
  eq(files.filter(f => /usb-phone|dev-socket|scrcpy-server/.test(f)), []);
  const sizes = files.filter(f => f.endsWith('.js')).map(f => fs.statSync(path.join(out, f)).size);
  ok(sizes.reduce((a, b) => a + b) < 40_000, 'the scripts are small: ' + sizes);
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

// ---- The website around it

check('site: the pages link to each other', async p => {
  const to = async (page, href) => { await p.goto(new URL(page, p.url()).href); return p.locator(`a[href="${href}"]:visible`).count(); };
  ok(await to('index.html', 'try.html') > 0, 'the website offers the browser version');
  ok(await to('index.html', 'demo.html') > 0, 'the website still offers the demo');
  ok(await to('demo.html', 'try.html') > 0, 'the demo offers the browser version');
  await p.goto(new URL('try.html', p.url()).href); await p.waitForFunction(() => window.tryPage);
  await sample(p);
  eq(await p.locator('#said').getByRole('link', { name: 'See the full demo' }).getAttribute('href'), 'demo.html');
});

for (const page of ['index.html', 'demo.html']) check(`site: ${page} still fits at 360`, async p => {
  await p.goto(new URL(page, p.url()).href);
  eq(await p.evaluate(() => document.documentElement.scrollWidth), 360);
  const b = await p.locator('a[href="try.html"]:visible').first().boundingBox();
  ok(b.x >= 0 && b.x + b.width <= 360, 'the link is inside: ' + JSON.stringify(b));
}, { width: 360 });

check('site: privacy and credits', async p => {
  const foot = p.locator('footer');
  await foot.getByText("Your phone's screen stays on this computer.").waitFor();
  eq(await foot.getByRole('link', { name: 'scrcpy' }).getAttribute('href'), 'https://github.com/Genymobile/scrcpy');
  const licenses = await p.request.get(new URL(await foot.getByRole('link', { name: 'Licenses' }).getAttribute('href'), p.url()).href);
  const words = await licenses.text();
  for (const part of ['@yume-chan/adb', 'Permission is hereby granted', 'scrcpy', 'Apache License']) ok(words.includes(part), 'licenses name ' + part);
});

// ---- Connecting, with a pretend phone

/** A phone on USB that never answers. [open] can make opening it fail. */
const fakeUsb = open => `(() => {
  window.usb = { asked: 0, opened: 0, closed: 0, unplug() { const e = new Event('disconnect'); e.device = fakePhone; navigator.usb.dispatchEvent(e); }, fail: name => failRead(new DOMException(name, name)) };
  let failRead;
  const alternate = { alternateSetting: 0, interfaceClass: 255, interfaceSubclass: 66, interfaceProtocol: 1,
    endpoints: [{ direction: 'in', endpointNumber: 1, packetSize: 512 }, { direction: 'out', endpointNumber: 1, packetSize: 512 }] };
  const configuration = { configurationValue: 1, interfaces: [{ interfaceNumber: 0, alternate, alternates: [alternate], claimed: true }] };
  let hangUp;
  window.fakePhone = { serialNumber: 'fake', opened: false, configuration, configurations: [configuration],
    async open() { usb.opened++; ${open ?? ''}; this.opened = true; }, async close() { usb.closed++; hangUp?.(new DOMException('closed', 'AbortError')); },
    transferIn: () => new Promise((_, no) => { hangUp = failRead = no; usb.waiting = true; }), transferOut: async () => ({ status: 'ok' }) };
  navigator.usb.requestDevice = () => { usb.asked++; return new Promise((ok, no) => { usb.pick = () => ok(fakePhone); usb.cancel = () => no(new DOMException('No device selected.', 'NotFoundError')); }); };
})()`;
const connect = p => button(p, 'Connect phone').click();
const step = (p, words) => until(p, w => document.body.dataset.screen === 'connecting' && document.getElementById('step').textContent === w, words, `the step "${words}"`);
const started = p => until(p, () => document.body.dataset.screen === 'start');
const noError = async p => ok(await p.locator('#error').isHidden(), 'no error is shown');

check('connect: closing the browser list goes back without an error', async p => {
  await connect(p); await step(p, "Pick your phone in the browser's list");
  await p.evaluate(() => usb.cancel());
  await started(p); await noError(p);
}, { init: fakeUsb() });

check('connect: two quick presses ask once', async p => {
  await p.evaluate(() => { document.getElementById('connect').click(); document.getElementById('connect').click(); });
  eq(await p.evaluate(() => usb.asked), 1);
}, { init: fakeUsb() });

check('connect: cancelling before a phone is picked, then picking one, stays on the start screen', async p => {
  await connect(p); await step(p, "Pick your phone in the browser's list");
  await button(p, 'Cancel').click(); await started(p);
  await p.evaluate(() => usb.pick()); await wait(400);
  await started(p); await noError(p);
}, { init: fakeUsb() });

check('connect: cancelling while the phone asks frees it', async p => {
  await connect(p); await p.evaluate(() => usb.pick()); await step(p, 'Tap Allow on the phone');
  await until(p, () => usb.waiting, null, 'the page waits for the phone');
  await button(p, 'Cancel').click(); await started(p); await noError(p);
  await until(p, () => usb.closed > 0, null, 'the phone is let go');
  await settled(p); await connect(p); eq(await p.evaluate(() => usb.asked), 2);
}, { init: fakeUsb() });

check('connect: no answer on the phone for a minute', async p => {
  await p.clock.install();
  await connect(p); await p.evaluate(() => usb.pick()); await step(p, 'Tap Allow on the phone');
  await until(p, () => usb.waiting, null, 'the page waits for the phone');
  await p.clock.fastForward(61_000);
  await p.getByRole('alert').getByText('tap Allow').waitFor();
  await until(p, () => usb.closed > 0, null, 'the phone is let go');
}, { init: fakeUsb() });

check('connect: a phone another program holds', async p => {
  await connect(p); await p.evaluate(() => usb.pick());
  await p.getByRole('alert').getByText('adb kill-server').waitFor();
  await settled(p); await connect(p); eq(await p.evaluate(() => usb.asked), 2);
}, { init: fakeUsb("throw new DOMException('Unable to claim interface.', 'NetworkError')") });

const cutOff = p => p.getByRole('alert').getByText('The phone was disconnected').waitFor();
for (const [how, pull] of [['the browser says so', () => usb.unplug()], ['reading fails first', () => usb.fail('NetworkError')]]) check(`connect: the cable comes out while the phone asks, ${how}`, async p => {
  await connect(p); await p.evaluate(() => usb.pick()); await until(p, () => usb.waiting, null, 'the page waits for the phone');
  await p.evaluate(pull); await cutOff(p);
}, { init: fakeUsb() });

check('connect: the cable comes out before the phone opens', async p => {
  await connect(p); await p.evaluate(() => usb.pick()); await cutOff(p);
}, { init: fakeUsb("throw new DOMException('The device was disconnected.', 'NotFoundError')") });

check('connect: a cancelled attempt never touches the next one', async p => {
  let load; const loading = new Promise(ok => { load = ok; });
  await p.route('**/usb-phone*', async route => { await loading; await route.continue(); });
  await connect(p); await p.evaluate(() => usb.pick()); await step(p, 'Tap Allow on the phone');
  await button(p, 'Cancel').click(); await started(p); await settled(p);
  await connect(p); await p.evaluate(() => usb.pick()); load();
  await until(p, () => usb.waiting, null, 'the page waits for the phone'); await wait(1200);
  eq(await p.evaluate(() => [usb.opened, usb.closed]), [1, 0]); await step(p, 'Tap Allow on the phone');
}, { init: fakeUsb() });

check('typing: works at once, and after a tool was clicked', async p => {
  await sample(p);
  eq(await p.evaluate(() => document.activeElement.id), 'keys');
  await tapApp(p, 'Chat');
  let saved = 0; p.on('download', () => saved++);
  await button(p, 'Screenshot').click(); await p.keyboard.type('hi a b');
  eq(await p.evaluate(() => tryPage.phone.draft), 'hi a b');
  await button(p, 'Just the phone').click(); await p.keyboard.type(' c');
  eq(await p.evaluate(() => tryPage.phone.draft), 'hi a b c');
  await wait(300); eq(saved, 1, 'screenshots');
});

check('typing: a tool pressed with the keyboard keeps the focus', async p => {
  await sample(p);
  await p.keyboard.press('Control+Shift+X'); await p.keyboard.press('Tab'); await p.keyboard.press('Enter');
  eq(await p.evaluate(() => document.activeElement.getAttribute('aria-label')), 'Home');
});

check('typing: what is typed as the phone goes away never reaches the next one', async p => {
  await sample(p); await tapApp(p, 'Chat');
  await p.evaluate(() => tryPage.phone.on.ended('The phone was disconnected.')); await started(p);
  await p.keyboard.type('secret'); await settled(p);
  eq(await p.evaluate(() => document.getElementById('keys').value), '');
  await sample(p); await tapApp(p, 'Chat'); await p.keyboard.type('x');
  eq(await p.evaluate(() => tryPage.phone.draft), 'x');
});

check('typing: a click lands where the picture shows it, also at the edge', async p => {
  await sample(p);
  await p.evaluate(() => { window.sent = []; const { phone } = tryPage, send = phone.send.bind(phone); phone.send = bytes => { if (bytes[0] === 2) sent.push([new DataView(bytes.buffer).getInt32(10), new DataView(bytes.buffer).getInt32(14)]); send(bytes); }; });
  const b = await p.locator('#stage canvas').boundingBox();
  await p.mouse.click(b.x + b.width * .1, b.y + b.height * .03);
  const [x, y] = await p.evaluate(() => sent[0]);
  ok(Math.abs(x - 108) <= 3 && Math.abs(y - 70) <= 3, `aimed at 108, 70 and hit ${x}, ${y}`);
});

for (const how of ['closed', 'left alone']) check(`copied: beside the bar the message can be ${how}`, async p => {
  await sample(p);
  if (how !== 'closed') await p.clock.install();
  await p.evaluate(() => tryPage.phone.on.copied('code 1234'));
  await button(p, 'Copy here').waitFor();
  if (how === 'closed') await button(p, 'Close').click();
  else { await p.clock.fastForward(10_000); ok(await button(p, 'Copy here').isVisible(), 'time enough to press it'); await p.clock.fastForward(6_000); }
  await p.locator('#message').waitFor({ state: 'hidden' });
}, { width: 360 });

check('ended: says why, and Connect works again', async p => {
  await sample(p);
  await p.evaluate(() => tryPage.phone.on.ended('The phone was disconnected.'));
  await started(p); await p.getByRole('alert').getByText('The phone was disconnected.').waitFor(); await settled(p);
  await connect(p); eq(await p.evaluate(() => usb.asked), 1);
}, { init: fakeUsb() });

check('copied: nothing reaches the clipboard until Copy here', async (p, context) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await p.evaluate(() => navigator.clipboard.writeText('mine'));
  await sample(p);
  await p.evaluate(() => tryPage.phone.on.copied('code 1234'));
  await said(p, 'Copied on the phone');
  eq(await p.evaluate(() => navigator.clipboard.readText()), 'mine');
  await button(p, 'Copy here').click();
  await said(p, 'Copied to this computer');
  eq(await p.evaluate(() => navigator.clipboard.readText()), 'code 1234');
});

// ---- A real Android, in the emulator

const adb = (...args) => execFileSync(path.join(os.homedir(), 'Library/Android/sdk/platform-tools/adb'), ['-s', `emulator-${ADBD_PORT - 1}`, ...args], { encoding: 'utf8' });
const shell = command => adb('shell', command);
const eventually = async (fn, what, ms = 8000) => { for (const end = Date.now() + ms; Date.now() < end; await wait(250)) if (await fn()) return; throw new Error('never happened: ' + what); };
/** The screen in front; empty while Android switches between two. */
const top = () => shell('dumpsys activity activities | grep topResumedActivity || true').trim();
const onTop = async () => { await eventually(top, 'a screen in front'); return top(); };
const serverRuns = () => /com\.genymobile\.scrcpy/.test(shell('ps -A -o ARGS'));
const ui = () => { shell('uiautomator dump /data/local/tmp/ui.xml >/dev/null'); return shell('cat /data/local/tmp/ui.xml'); };
/** Clicks the middle of what [text] labels on the phone. */
const tapText = async (p, text) => {
  let at;
  await eventually(() => (at = new RegExp(`text="${text}"[^>]*bounds="\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]"`).exec(ui())), `"${text}" on the phone`);
  const [l, t, r, b] = at.slice(1).map(Number), size = await p.evaluate(() => tryPage.phone.size());
  await tap(p, (l + r) / 2 / size.w, (t + b) / 2 / size.h);
};
const real = async p => {
  shell('input keyevent WAKEUP; wm dismiss-keyguard; settings put system accelerometer_rotation 0; settings put system user_rotation 0; input keyevent HOME');
  await connect(p);
  await p.waitForFunction(() => document.body.dataset.screen === 'mirroring' || !document.getElementById('error').hidden, null, { timeout: 30_000 });
  await noError(p); await settled(p);
};
const emulator = (name, fn) => check(`emulator: ${name}`, fn, { emulator: true, query: `?ws=ws://localhost:${8099}` });

emulator('the video shows, a click and the tools work, and Disconnect leaves nothing running', async p => {
  await real(p);
  const [w, h] = /(\d+)x(\d+)/.exec(shell('wm size').split('\n').filter(Boolean).at(-1)).slice(1).map(Number);
  eq(await p.evaluate(() => [tryPage.phone.element.width, tryPage.phone.element.height]), [w, h]);
  ok(await p.evaluate(() => { const c = tryPage.phone.element, d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; const seen = new Set(); for (let i = 0; i < d.length; i += 4004) seen.add(d[i] << 16 | d[i + 1] << 8 | d[i + 2]); return seen.size > 5; }), 'the picture is not blank');
  shell('am start -S -W -a android.settings.SETTINGS'); await wait(500);
  const before = await onTop();
  await tapText(p, 'Battery');
  await eventually(() => top() && top() !== before, 'the row opens');
  await button(p, 'Home').click();
  await eventually(() => /launcher/i.test(top()), 'Home');
  ok(serverRuns(), 'the server runs');
  await button(p, 'Disconnect').click(); await started(p); await noError(p);
  await eventually(() => !serverRuns(), 'the server ends');
});

emulator('typing, accents and copying', async p => {
  await real(p);
  shell('am force-stop com.google.android.contacts; am force-stop com.android.contacts; am start -W -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact');
  await tapText(p, 'First name');
  await p.keyboard.type('Hi '); await p.keyboard.insertText('é');
  await eventually(() => ui().includes('text="Hi é"'), 'the text arrives');
  await p.keyboard.press('Control+a'); await p.keyboard.press('Control+c');
  await said(p, 'Copied on the phone'); await button(p, 'Copy here').waitFor();
  shell('input keyevent HOME');
});

emulator('turning the phone', async p => {
  await real(p);
  shell('am start -S -W -a android.settings.SETTINGS');
  await button(p, 'Rotate').click();
  await until(p, () => tryPage.phone.element.width > tryPage.phone.element.height, null, 'a wide picture'); await settled(p);
  const b = await p.locator('#stage').boundingBox(); ok(b.width > b.height, 'a wide phone');
  const before = await onTop();
  await tapText(p, 'Network &amp; internet');
  await eventually(() => top() && top() !== before, 'the row opens');
  shell('settings put system user_rotation 0; input keyevent HOME');
});

emulator('installing an app, and a broken one', async p => {
  await real(p);
  const file = path.resolve(site, '../composeApp/bundled/common/scrcpy-vwr-capture.apk');
  const app = process.env.APK || file;
  await pick(p, app); await until(p, () => /is installed$/.test(document.querySelector('#said h2').textContent), null, 'it installs').catch(async e => { throw new Error(`${e.message}: ${await p.locator('#said').innerText()}`); });
  await pick(p, apk('broken.apk')); await said(p, "broken.apk wasn't installed");
  await p.locator('#said').getByText("This file is damaged or isn't an Android app.").waitFor();
  eq(shell('ls /data/local/tmp').match(/scrcpy-vwr-web-\w+\.apk/g), null, 'no copy is left');
});

for (const service of ['sync:', 'exec:', 'localabstract:']) emulator(`the cable comes out at ${service}`, async p => {
  await p.goto(p.url().replace(':8099', `:8099/?cut=${service}`)); await p.waitForFunction(() => window.tryPage);
  await connect(p); await cutOff(p);
  await eventually(() => !serverRuns(), 'the server ends');
});

emulator('closing the tab ends the server', async p => {
  await real(p); ok(serverRuns(), 'the server runs');
  await p.close();
  await eventually(() => !serverRuns(), 'the server ends');
});

// ---- runner

/** Carries raw adb bytes between the page (?ws=) and the emulator, so all but USB itself is tested for real. */
function openBridge() {
  const { WebSocketServer } = require('ws');
  const server = new WebSocketServer({ host: '127.0.0.1', port: 8099 });
  // ?cut=<service> pulls the pretend cable when the page opens that adb service.
  server.on('connection', (ws, request) => {
    const cut = new URL(request.url, 'http://x').searchParams.get('cut');
    const tcp = net.connect(ADBD_PORT, '127.0.0.1');
    tcp.setNoDelay(true);
    tcp.on('data', d => ws.send(d));
    tcp.on('close', () => ws.close());
    tcp.on('error', e => { console.error('adbd:', e.message); ws.close(); });
    ws.on('message', d => { if (cut && d.includes(cut)) { ws.terminate(); tcp.destroy(); } else tcp.write(d); });
    ws.on('close', () => tcp.destroy());
  });
  return server;
}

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
    const { width = 1200, height = 800, init, query = '', emulator, ...ctx } = opts;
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
  const wanted = checks.filter(c => c.name.includes(filter));
  // The emulator is one phone, so its checks run one after another, beside the others.
  const lane = async todo => { while (todo.length) await run(todo.shift()); };
  const pretend = wanted.filter(c => !c.opts.emulator);
  const bridge = ADBD_PORT ? openBridge() : null;
  await Promise.all([lane(ADBD_PORT ? wanted.filter(c => c.opts.emulator) : []), ...[1, 2, 3, 4].map(() => lane(pretend))]);
  bridge?.close();
  await browser.close();
  server.close();
  fs.rmSync(out, { recursive: true });
  console.log(failed ? `${failed} failed` : 'all passed');
  process.exit(failed ? 1 : 0);
})();
