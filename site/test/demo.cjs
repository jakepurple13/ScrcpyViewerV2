// Checks for the website demo (site/demo.html). Run by hand, not part of CI:
//   npm i --prefix /tmp/pw playwright
//   bash site/build.sh && NODE_PATH=/tmp/pw/node_modules node site/test/demo.cjs [name filter]
// Uses the installed Google Chrome. Set DEMO_URL to check another copy of the page.
const path = require('path');
const { chromium } = require('playwright');

const URL_ = process.env.DEMO_URL || 'file://' + path.resolve(__dirname, '../../_site/demo.html');
const filter = process.argv[2] || '';
const checks = [];
const check = (name, fn, opts = {}) => checks.push({ name, fn, opts });
const eq = (got, want, what = 'value') => {
  const g = JSON.stringify(got), w = JSON.stringify(want);
  if (g !== w) throw new Error(`${what}: got ${g}, want ${w}`);
};
const ok = (cond, what) => { if (!cond) throw new Error(what); };
const cssVar = (p, name) => p.evaluate(n => getComputedStyle(document.documentElement).getPropertyValue(n).trim(), name);
const has = (text, part) => ok(String(text).includes(part), `expected "${part}" in: ${String(text).slice(0, 300)}`);
const wait = ms => new Promise(r => setTimeout(r, ms));
/** Polls until fn (run in the page) is truthy. */
const until = (p, fn, arg, what) => p.waitForFunction(fn, arg, { timeout: 6000 }).catch(() => { throw new Error('never happened: ' + (what || fn)); });

// ---- Shell and theme

check('teal light and dark use the app colors', async p => {
  await p.evaluate(() => demo.setTheme({ mode: 'light' }));
  eq(await cssVar(p, '--primary'), '#006A6A');
  await p.evaluate(() => demo.setTheme({ mode: 'dark' }));
  eq(await cssVar(p, '--primary'), '#4CDADA');
});

check('every palette and style gives readable text', async p => {
  const bad = await p.evaluate(() => {
    const parse = v => { // resolve through the browser, over the window backdrop
      const c = document.createElement('canvas'); c.width = c.height = 1;
      const x = c.getContext('2d');
      x.fillStyle = getComputedStyle(document.documentElement).getPropertyValue('--backdrop').trim(); x.fillRect(0, 0, 1, 1);
      x.fillStyle = v; x.fillRect(0, 0, 1, 1);
      return x.getImageData(0, 0, 1, 1).data;
    };
    const lum = d => [0, 1, 2].map(i => d[i] / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4)
      .reduce((a, v, i) => a + v * [.2126, .7152, .0722][i], 0);
    const ratio = (a, b) => { const [x, y] = [lum(parse(a)), lum(parse(b))].sort((m, n) => n - m); return (x + .05) / (y + .05); };
    const out = [], get = n => getComputedStyle(document.documentElement).getPropertyValue(n).trim();
    for (const style of demo.STYLES) for (const palette of demo.PALETTES) for (const mode of ['light', 'dark']) for (const neon of [false, true]) {
      demo.setTheme({ style: style.id, palette: palette.id, mode, neon });
      for (const [a, b, min] of [['--on-surface', '--surface', 4.5], ['--on-surface-variant', '--surface', 4], ['--on-primary', '--primary', 3],
        ['--on-secondary-container', '--secondary-container', 3]]) {
        const r = ratio(get(a), get(b));
        if (r < min) out.push(`${style.id}/${palette.id}/${mode}/${neon ? 'neon' : ''} ${a} on ${b}: ${r.toFixed(2)}`);
      }
    }
    return out;
  });
  eq(bad, []);
});

check('notice offers the download', async p => {
  await p.evaluate(() => demo.notice());
  await p.getByText('Not in the demo. Download the app to try it.').waitFor();
  eq(await p.locator('.snack a').getAttribute('href'), 'index.html#download');
});

check('the main page links to the demo', async p => {
  await p.goto(URL_.replace('demo.html', 'index.html'));
  await p.getByRole('link', { name: 'View demo' }).click();
  await p.waitForURL(/demo\.html$/);
  await p.getByText('Demo with made-up data').waitFor();
});

// ---- Main window and Devices

const openAdvanced = async p => {
  await p.getByRole('button', { name: /Advanced options/ }).click();
  await p.getByPlaceholder(/Search \d+ options/).waitFor();
};

check('rail switches screens under fast clicks', async p => {
  const items = p.locator('.rail button');
  const n = await items.count();
  ok(n >= 1, 'the rail has items');
  for (let round = 0; round < 3; round++) for (let i = 0; i < n; i++) await items.nth(i).click({ noWaitAfter: true });
  await wait(1000);
  eq(await p.locator('.screen').count(), 1, 'screens in the page');
  eq(await p.locator('.screen').getAttribute('data-screen'), await items.nth(n - 1).getAttribute('data-go'));
  eq(await p.locator('.rail [aria-current="page"]').count(), 1);
});

check('options update the command', async p => {
  await openAdvanced(p);
  const cmd = p.locator('.command');
  const box = p.getByRole('checkbox', { name: 'Turn screen off' });
  ok(!(await cmd.textContent()).includes('--turn-screen-off'), 'starts without the option');
  await box.click();
  await until(p, () => document.querySelector('.command').textContent.includes('--turn-screen-off'));
  await box.click();
  await until(p, () => !document.querySelector('.command').textContent.includes('--turn-screen-off'));
  await p.getByPlaceholder(/Search \d+ options/).fill('codec');
  await until(p, () => [...document.querySelectorAll('.opt')].filter(o => o.offsetParent).every(o => /codec/i.test(o.textContent)));
});

check('a preset fills the options', async p => {
  await p.getByRole('button', { name: 'Choose preset' }).click();
  await p.getByRole('menuitem', { name: 'Screen recording' }).click();
  await until(p, () => /--max-fps=60/.test(document.querySelector('.ld-detail').textContent));
});

check('emulator boots through its stages', async p => {
  const row = p.locator('.emu').first();
  await row.getByRole('button', { name: 'Start' }).click();
  for (const stage of ['Starting emulator…', 'Waiting for adb…', 'Booting Android…']) await row.getByText(stage).waitFor();
  await row.getByText('Running').waitFor();
  await p.locator('.dev', { hasText: 'emulator-5554' }).waitFor();
  await row.getByRole('button', { name: 'Stop' }).click();
  await until(p, () => !document.querySelector('.dev-list').textContent.includes('emulator-5554'));
});

check('windows stay reachable after resizes', async p => {
  await p.getByRole('button', { name: 'Mirror', exact: true }).click();
  await p.locator('.win').nth(1).waitFor();
  for (const w of [600, 1000, 400, 1440]) {
    await p.setViewportSize({ width: w, height: 800 });
    await wait(700);
    const single = w < 900;
    eq(await p.locator('.switcher').isVisible(), single, `switcher at ${w}`);
    if (single) {
      eq(await p.locator('.switcher button').count(), 2);
      for (const i of [0, 1]) { await p.locator('.switcher button').nth(i).click(); await wait(500); eq(await p.locator('.win:visible').count(), 1, `one window at ${w}`); }
    } else {
      const bars = await p.locator('.win .titlebar').evaluateAll(ns => ns.map(n => n.getBoundingClientRect().toJSON()));
      eq(bars.length, 2);
      bars.forEach(b => ok(b.left < w - 60 && b.right > 60 && b.top >= 56 && b.top < 760, `title bar reachable at ${w}: ${JSON.stringify(b)}`));
    }
  }
});

check('a window can be dragged but not lost', async p => {
  const bar = p.locator('.win .titlebar').first();
  const b = await bar.boundingBox();
  await p.mouse.move(b.x + 300, b.y + 10); await p.mouse.down(); await p.mouse.move(4000, 4000, { steps: 4 }); await p.mouse.up();
  const c = await bar.boundingBox();
  ok(c.x > b.x, 'moved'); ok(c.x < 1440 - 60 && c.y < 880, 'still reachable');
});

check('narrow list then detail', async p => {
  await p.getByRole('button', { name: /Galaxy A15 5G/ }).waitFor();
  eq(await p.getByRole('button', { name: 'Mirror', exact: true }).isVisible(), false, 'detail hidden at first');
  await p.getByRole('button', { name: /Galaxy A15 5G/ }).click();
  await p.getByRole('button', { name: 'Mirror', exact: true }).waitFor();
  await p.getByRole('button', { name: 'Back to list' }).waitFor();
  await p.keyboard.press('Escape');
  await until(p, () => !document.querySelector('.ld').classList.contains('pushed'));
}, { width: 400, height: 800 });

// ---- The phone

const mirror = async (p, name) => {
  if (name) await p.getByRole('button', { name }).first().click();
  await p.getByRole('button', { name: 'Mirror', exact: true }).click();
  await p.locator('.ph').first().waitFor();
  await wait(800);
};

check('shop use makes logs and requests', async p => {
  await mirror(p);
  const before = await p.evaluate(() => demo.phone('pixel').logs.length);
  await p.locator('.ph [data-ui="Shop"]').click();
  await p.locator('.ph [data-ui="Trail backpack"]').click();
  await p.locator('.ph [data-ui="Add to cart"]').waitFor();
  const urls = await p.evaluate(() => demo.phone('pixel').requests.map(r => r.method + ' ' + r.url));
  ok(urls.includes('GET https://api.shop.example.com/v1/products'), 'the list was asked for: ' + urls);
  ok(urls.some(u => /GET https:\/\/api\.shop\.example\.com\/v1\/products\/\w+/.test(u)), 'the detail was asked for: ' + urls);
  ok(await p.evaluate(() => demo.phone('pixel').logs.length) > before + 5, 'logs grew');
});

check('html in a note stays text', async p => {
  await mirror(p);
  await p.locator('.ph [data-ui="Notes"]').click();
  await p.locator('.ph [data-ui="New note"]').click();
  const evil = '<img src=x onerror=demo.bad=1>' + 'a'.repeat(500);
  await p.locator('.ph [data-ui="Title"]').fill(evil);
  await p.locator('.ph [data-ui="Back"]').click();
  await p.locator('.ph .n-card', { hasText: '<img src=x' }).waitFor();
  eq(await p.evaluate(() => demo.bad ?? null), null);
  ok(await p.evaluate(() => { const s = document.querySelector('.ph .ph-app'); return s.scrollWidth <= s.clientWidth; }), 'no sideways overflow');
});

check('history is capped', async p => {
  eq(await p.evaluate(() => { const ph = demo.phone('pixel'); for (let i = 0; i < 5000; i++) ph.log('D', 'Test', 'com.example.notes', 'line ' + i); return ph.logs.length; }), 2000);
  eq(await p.evaluate(async () => { const ph = demo.phone('pixel'); for (let i = 0; i < 400; i++) ph.request({ url: 'https://api.shop.example.com/v1/x' + i, ms: 1 }); return ph.requests.length; }), 300);
});

check('a hidden tab rests', async p => {
  const n = () => p.evaluate(() => demo.phone('pixel').logs.length);
  await n(); await wait(2500);
  const a = await n();
  ok(a > 0, 'logs arrive while shown');
  await p.evaluate(() => { Object.defineProperty(document, 'hidden', { value: true, configurable: true }); document.dispatchEvent(new Event('visibilitychange')); });
  const b = await n(); await wait(2500);
  eq(await n(), b);
});

check('nav buttons', async p => {
  await mirror(p);
  const st = k => p.evaluate(k => demo.phone('pixel').state[k], k);
  const press = k => p.evaluate(k => demo.phone('pixel').press(k), k);
  await p.locator('.ph [data-ui="Shop"]').click();
  await press('home'); eq(await st('app'), null);
  await press('recents'); await p.locator('.ph .recent', { hasText: 'Shop' }).click(); eq(await st('app'), 'shop');
  const a = await p.locator('.ph').boundingBox(); await press('rotate'); await wait(800);
  const b = await p.locator('.ph').boundingBox();
  ok(a.height > a.width && b.width > b.height, 'rotated');
  await press('power'); eq(await st('on'), false); await p.locator('.ph .ph-off').waitFor();
  await press('power'); eq(await st('on'), true);
});

check('no network, no shop', async p => {
  await mirror(p);
  await p.evaluate(() => demo.phone('pixel').set({ airplane: true }));
  await p.locator('.ph [data-ui="Shop"]').click();
  await p.locator('.ph').getByText("You're offline").waitFor();
  await p.evaluate(() => demo.phone('pixel').set({ airplane: false }));
  await p.locator('.ph [data-ui="Try again"]').click();
  await p.locator('.ph [data-ui="Trail backpack"]').waitFor();
});

// ---- Mirror window and its sheet

/** Opens a sheet tab in the first mirror window. */
const sheet = async (p, name) => {
  const m = p.locator('[data-win^="mirror-"]').first();
  if (!await m.locator('.sheet.open').count()) await m.getByRole('button', { name: 'Quick actions', exact: true }).click();
  await m.getByRole('tab', { name }).click();
  await wait(700);
  return m.locator('.sheet');
};

check('one window per phone', async p => {
  await p.getByRole('button', { name: 'Mirror', exact: true }).evaluate(b => { for (let i = 0; i < 5; i++) b.click(); });
  await wait(800);
  eq(await p.locator('[data-win^="mirror-"]').count(), 1);
});

check('sheet grows the window, phone keeps its size', async p => {
  await mirror(p);
  const ph = p.locator('.stage .ph'), a = await ph.boundingBox(), w = (await p.locator('[data-win^="mirror-"]').boundingBox()).width;
  await sheet(p, 'Actions');
  const b = await ph.boundingBox(), w2 = (await p.locator('[data-win^="mirror-"]').boundingBox()).width;
  ok(Math.abs(a.width - b.width) <= 1 && Math.abs(a.height - b.height) <= 1, `phone ${a.width}x${a.height} to ${b.width}x${b.height}`);
  ok(w2 > w + 200, 'the window grew');
  await p.getByRole('button', { name: 'Close quick actions' }).click(); await wait(800);
  ok(Math.abs((await p.locator('[data-win^="mirror-"]').boundingBox()).width - w) <= 1, 'and went back');
});

check('dark mode tile changes the phone', async p => {
  await mirror(p);
  await p.locator('.ph [data-ui="Notes"]').click();
  const bg = () => p.evaluate(() => getComputedStyle(document.querySelector('.stage .ph-screen')).backgroundColor);
  await wait(600);
  const before = await bg(), s = await sheet(p, 'Actions');
  await s.getByRole('button', { name: /Dark mode/ }).click(); await wait(400);
  eq(await p.evaluate(() => demo.phone('pixel').state.dark), true);
  ok(await bg() !== before, 'the screen went dark');
});

/** Picks an Android version in the New emulator dialog. */
const version = async (p, name) => {
  await p.locator('.dlg').getByRole('button', { name: 'Android version' }).click();
  await p.getByRole('menuitem', { name }).click();
};

check('emulators can be created and deleted', async p => {
  const add = p.getByRole('button', { name: 'New emulator' }), dlg = p.locator('.dlg');
  await add.click();
  eq(await dlg.getByLabel('Name', { exact: true }).inputValue(), 'Pixel 9 Android 17');
  await version(p, 'Android 16');
  eq(await dlg.getByLabel('Name', { exact: true }).inputValue(), 'Pixel 9 Android 16');
  await dlg.getByRole('radio', { name: 'Tablet' }).click();
  eq(await dlg.getByLabel('Name', { exact: true }).inputValue(), 'Pixel Tablet Android 16');
  await dlg.getByLabel('Name', { exact: true }).fill('medium phone');
  ok(await dlg.getByRole('button', { name: 'Create' }).isDisabled(), 'a taken name turns Create off');
  await dlg.getByLabel('Name', { exact: true }).fill('Mine');
  await dlg.getByRole('button', { name: 'Create' }).click();
  await p.locator('.emu', { hasText: 'Mine' }).waitFor();
  await p.getByRole('button', { name: 'More for Mine' }).click();
  await p.getByRole('menuitem', { name: 'Delete emulator…' }).click();
  // Medium Phone uses the same Android version.
  eq(await dlg.getByRole('checkbox').count(), 0);
  await dlg.getByRole('button', { name: 'Delete' }).click();
  await until(p, () => !document.body.textContent.includes('More for Mine') && ![...document.querySelectorAll('.emu')].some(n => n.textContent.includes('Mine')));
  await p.getByRole('button', { name: 'More for Pixel Tablet' }).click();
  await p.getByRole('menuitem', { name: 'Delete emulator…' }).click();
  await dlg.getByRole('checkbox').click();
  await dlg.getByText('Frees 11.0 GB').waitFor();
  await dlg.getByRole('button', { name: 'Delete' }).click();
  await p.getByText('Deleted Pixel Tablet. Freed 11.0 GB.').waitFor();
});

check('a new emulator downloads its Android version first', async p => {
  const add = p.getByRole('button', { name: 'New emulator' }), dlg = p.locator('.dlg').first(), create = dlg.getByRole('button', { name: 'Create' });
  await add.click();
  await dlg.getByText('Downloads 2.2 GB from Google first.').waitFor();
  ok(await create.isDisabled(), 'Create waits for the license');
  await dlg.getByRole('button', { name: 'Android SDK License' }).click();
  await p.getByRole('dialog', { name: 'Android SDK License' }).getByRole('button', { name: 'Close' }).click();
  await until(p, () => document.querySelectorAll('.dlg').length === 1);
  await dlg.getByRole('checkbox').click();
  await version(p, 'Android 16');
  await dlg.getByText('Nothing to download.').waitFor();
  eq(await dlg.getByRole('checkbox').count(), 0, 'no license for one that is here');
  await version(p, 'Android 17');
  ok(await create.isDisabled(), 'the tick is gone');
  await dlg.getByRole('checkbox').click();
  await create.click();
  const row = p.locator('.emu', { hasText: 'Pixel 9 Android 17' });
  await row.getByText(/Downloading .* of 2\.2 GB/).waitFor();
  await row.getByRole('button', { name: 'Cancel download' }).click();
  await p.getByText('Download canceled').waitFor();
  await until(p, () => ![...document.querySelectorAll('.emu')].some(n => n.textContent.includes('Android 17')));
  await add.click();
  eq(await dlg.getByRole('checkbox').count(), 0, 'accepted once');
  await create.click();
  await row.getByRole('button', { name: 'Start' }).waitFor({ timeout: 15000 });
});

check('phones and tablets share a downloaded version, and a deleted one downloads again', async p => {
  const add = p.getByRole('button', { name: 'New emulator' }), dlg = p.locator('.dlg').first(), create = dlg.getByRole('button', { name: 'Create' });
  await add.click();
  await dlg.getByRole('checkbox').click();
  await create.click();
  const row = p.locator('.emu', { hasText: 'Pixel 9 Android 17' });
  await row.getByText(/Downloading/).waitFor();
  await add.click();
  await dlg.getByRole('radio', { name: 'Tablet' }).click();
  await dlg.getByText('Already downloading. Yours is created after it.').waitFor();
  await dlg.getByRole('button', { name: 'Cancel' }).click();
  await row.getByRole('button', { name: 'Start' }).waitFor({ timeout: 15000 });
  await add.click();
  await dlg.getByRole('radio', { name: 'Tablet' }).click();
  await dlg.getByText('Nothing to download.').waitFor();
  await dlg.getByRole('button', { name: 'Cancel' }).click();
  await p.getByRole('button', { name: 'More for Pixel 9 Android 17' }).click();
  await p.getByRole('menuitem', { name: 'Delete emulator…' }).click();
  await dlg.getByRole('checkbox').click();
  await dlg.getByRole('button', { name: 'Delete' }).click();
  await until(p, () => !document.querySelector('.dlg'));
  await add.click();
  await dlg.getByText('Downloads 2.2 GB from Google first.').waitFor();
});

check('unused Android versions can be reviewed and deleted', async p => {
  const line = p.locator('.unused'), dlg = p.getByRole('dialog', { name: 'Android versions' });
  has(await line.innerText(), "2 Android versions aren't used by any emulator. They take 5.7 GB.");
  await line.getByRole('button', { name: 'Review' }).click();
  has(await dlg.innerText(), 'Used by Medium Phone');
  has(await dlg.innerText(), '14.1 GB in all');
  await dlg.getByRole('button', { name: 'Delete Wear OS 5' }).click();
  eq(await p.evaluate(() => document.activeElement.textContent), 'Keep');
  await dlg.getByRole('button', { name: 'Keep' }).click();
  await dlg.getByRole('button', { name: 'Delete Wear OS 5' }).click();
  await dlg.getByRole('button', { name: 'Delete', exact: true }).click();
  await dlg.getByText('Deleting…').waitFor();
  await p.getByText('Deleted Wear OS 5. Freed 3.1 GB.').waitFor();
  await dlg.getByRole('button', { name: 'Delete unused, 2.6 GB' }).click();
  await p.getByText('Deleted Android TV 14. Freed 2.6 GB.').waitFor();
  ok(await dlg.getByRole('button', { name: 'Delete unused' }).isDisabled(), 'nothing left to delete');
  await dlg.getByRole('button', { name: 'Close' }).click();
  await until(p, () => !document.querySelector('.unused') && !document.querySelector('.dlg'));
  // Deleting an emulator leaves its version unused.
  await p.getByRole('button', { name: 'More for Pixel Tablet' }).click();
  await p.getByRole('menuitem', { name: 'Delete emulator…' }).click();
  await p.locator('.dlg').getByRole('button', { name: 'Delete' }).click();
  await line.getByText("Android 15 isn't used by any emulator. It takes 4.1 GB.").waitFor();
});

check('Settings has the agents emulator switches', async p => {
  const s = await rail(p, 'settings');
  await s.locator('.set-nav').getByRole('button', { name: 'AI', exact: true }).click(); await wait(350);
  const page = s.locator('.set-page:not(.leaving)');
  eq(await page.locator('h3').innerText(), 'EMULATORS');
  eq(await page.getByRole('switch', { name: 'See emulators' }).getAttribute('aria-checked'), 'true');
  for (const [name, level] of [['Start and stop emulators', 'Allow'], ['Create emulators', 'Ask'], ['Delete emulators', 'Off']])
    eq(await page.getByRole('radiogroup', { name }).locator('[aria-checked="true"]').innerText(), level, name);
});

check('launch from Apps opens on the phone', async p => {
  await mirror(p);
  const s = await sheet(p, 'Apps');
  await s.locator('.app-card', { hasText: 'Shop' }).click();
  await s.getByRole('button', { name: 'Launch' }).click();
  eq(await p.evaluate(() => demo.phone('pixel').state.app), 'shop');
});

check('shell answers known and unknown commands', async p => {
  await mirror(p);
  const s = await sheet(p, 'Shell'), run = async c => { await s.getByPlaceholder('Type an adb shell command').fill(c); await s.getByPlaceholder('Type an adb shell command').press('Enter'); await wait(400); };
  await run('dumpsys battery'); has(await s.locator('.sh-out').innerText(), 'level: ');
  await run('foo'); has(await s.locator('.sh-out').innerText(), "The demo doesn't know this command.");
  await run('<b>hi</b>'); has(await s.locator('.sh-out').innerText(), '<b>hi</b>');
});

check('closing mid-recording is clean', async p => {
  await mirror(p);
  await p.getByRole('button', { name: 'Record', exact: true }).click();
  await p.getByRole('button', { name: 'Stop recording' }).waitFor();
  await p.getByRole('button', { name: 'Close Pixel 9 Pro' }).click(); await wait(500);
  await p.getByRole('button', { name: 'Mirror', exact: true }).click(); await wait(900);
  eq(await p.getByRole('button', { name: 'Stop recording' }).count(), 0);
  await p.getByRole('button', { name: 'Record', exact: true }).waitFor();
});

check('the sheet covers the phone in a narrow window', async p => {
  await mirror(p, /Pixel 9 Pro/);
  const s = await sheet(p, 'Apps'), b = await s.boundingBox();
  ok(b.x >= -1 && b.x + b.width <= 391, 'inside the window');
  await p.keyboard.press('Escape'); await wait(700);
  eq(await p.locator('.sheet.open').count(), 0);
}, { width: 390, height: 800 });

// ---- Network, Logcat, Files and Data

check('watching shows new requests', async p => {
  await mirror(p);
  const s = await sheet(p, 'Network');
  await s.getByRole('button', { name: 'Start watching' }).click();
  await p.evaluate(() => demo.phone('pixel').openApp('shop'));
  const row = s.locator('.net-row', { hasText: '/v1/products' }).first();
  await row.waitFor(); await row.getByText('200').waitFor(); await row.click();
  const d = s.locator('.net-detail');
  await d.getByText('https://api.shop.example.com/v1/products').first().waitFor();
  await d.getByRole('tab', { name: 'Response' }).click(); await wait(400); has(await d.innerText(), 'Trail backpack');
  await d.getByRole('tab', { name: 'Timing' }).click(); await wait(400); has(await d.innerText(), 'Waiting (TTFB)');
});

check('conditions slow new requests', async p => {
  await mirror(p);
  const s = await sheet(p, 'Network');
  await s.getByRole('button', { name: 'Start watching' }).click();
  await s.getByRole('button', { name: 'Conditions' }).click();
  await s.getByRole('button', { name: /Slow 3G/ }).click();
  await s.getByRole('button', { name: 'Done' }).click();
  await p.evaluate(() => { demo.phone('pixel').request({ url: 'https://api.shop.example.com/v1/slow', ms: 50 }); });
  const row = s.locator('.net-row', { hasText: '/v1/slow' }); await row.getByText('200').waitFor();
  ok(/\+\d+ ms/.test(await row.innerText()), 'added time: ' + await row.innerText());
  await s.getByRole('button', { name: 'Change' }).click();
  await s.getByRole('button', { name: /Offline/ }).click();
  await s.getByRole('button', { name: 'Done' }).click();
  await p.evaluate(() => { demo.phone('pixel').request({ url: 'https://api.shop.example.com/v1/off', ms: 50 }); });
  await s.locator('.net-row', { hasText: '/v1/off' }).getByText('Failed').waitFor();
});

check('log filter', async p => {
  const r = await p.evaluate(() => {
    const logs = ['V', 'D', 'I', 'W', 'E'].flatMap(level => ['OkHttp', 'Other'].map(tag => ({ level, tag, pkg: 'com.example.shop', text: 'hello world', pid: 1 })));
    const run = (t, mine) => logs.filter(demo.parseLogFilter(t, mine)).map(l => l.level + l.tag).join();
    return [run('level:warn tag:OkHttp'), run('tag:'), run('level:nope'), run('-tag:Other level:e'), run('hello package:mine', 'com.example.notes'), run('"hello wor" level:e')];
  });
  eq(r[0], 'WOkHttp,EOkHttp'); eq(r[1].split(',').length, 10); eq(r[2].split(',').length, 10); eq(r[3], 'EOkHttp'); eq(r[4], ''); eq(r[5], 'EOkHttp,EOther');
});

check('pause holds the list', async p => {
  await mirror(p);
  const s = await sheet(p, 'Logcat');
  await s.getByPlaceholder(/^Filter/).fill('tag:Held');
  await p.evaluate(() => demo.phone('pixel').log('I', 'Held', 'com.example.notes', 'first'));
  await s.locator('.log', { hasText: 'first' }).waitFor();
  await s.getByRole('button', { name: 'Pause' }).click();
  await p.evaluate(() => { for (let i = 0; i < 10; i++) demo.phone('pixel').log('I', 'Held', 'com.example.notes', 'more ' + i); });
  await wait(400); eq(await s.locator('.log').count(), 1);
  await s.getByRole('button', { name: 'Resume' }).click(); await wait(400);
  eq(await s.locator('.log').count(), 11);
});

check('rename keeps text plain and refuses clashes', async p => {
  await mirror(p);
  const s = await sheet(p, 'Files');
  await s.locator('.file', { hasText: 'Download' }).dblclick(); await wait(500);
  const rename = async to => { await p.getByRole('button', { name: 'Rename' }).click(); await p.getByRole('dialog').getByRole('textbox').fill(to); await p.getByRole('dialog').getByRole('button', { name: 'Rename' }).click(); await wait(400); };
  await s.locator('.file', { hasText: 'notes.txt' }).click();
  await rename('trip.mp4');
  await p.getByRole('dialog').getByText(/already/).waitFor();
  await p.getByRole('dialog').getByRole('button', { name: 'Cancel' }).click(); await wait(300);
  eq(await s.locator('.file', { hasText: 'notes.txt' }).count(), 1);
  await rename('<img src=x>');
  await s.locator('.file', { hasText: '<img src=x>' }).waitFor();
});

check('pulling a file fills the tray', async p => {
  await mirror(p);
  const s = await sheet(p, 'Files');
  await s.locator('.file', { hasText: 'Documents' }).dblclick(); await wait(500);
  await s.locator('.file', { hasText: 'invoice' }).click();
  await s.getByRole('button', { name: 'Pull' }).click();
  await s.locator('.tray').getByText('Saved to Downloads').waitFor();
});

check('typed notes reach the table after Pull again', async p => {
  await mirror(p);
  const s = await sheet(p, 'Data');
  await s.locator('.grid').getByText('Packing list').waitFor();
  await p.evaluate(() => { const ph = demo.phone('pixel'); ph.set({ notes: [...ph.state.notes, { id: 9, title: 'Fresh <i>one</i>', body: '', updated: Date.now() }] }); });
  await wait(300); eq(await s.locator('.grid').getByText('Fresh').count(), 0);
  await s.getByRole('button', { name: 'Pull again' }).click();
  await s.locator('.grid').getByText('Fresh <i>one</i>').waitFor();
});

// ---- Send, Macros and Inspect

check('a sent notification shows on the phone', async p => {
  await mirror(p);
  const s = await sheet(p, 'Send');
  await s.getByRole('radio', { name: 'Notification' }).click(); await wait(400);
  await s.getByRole('textbox', { name: 'Title', exact: true }).fill('Hi <b>you</b>');
  await s.getByRole('button', { name: 'Send', exact: true }).click();
  await p.locator('.ph .ph-heads', { hasText: 'Hi <b>you</b>' }).first().waitFor();
  await p.locator('.ph [data-ui="Status bar"]').click();
  await p.locator('.ph .ph-shade').getByText('Hi <b>you</b>').waitFor();
});

check('a link opens in its app', async p => {
  await mirror(p);
  const s = await sheet(p, 'Send'), box = s.getByRole('textbox', { name: 'Link or intent' });
  await box.fill('https://shop.example.com/products/p103');
  await s.getByRole('button', { name: 'Open on device' }).click();
  await p.locator('.ph [data-ui="Steel bottle"]').first().waitFor();
  await box.fill('mystery://x'); await s.getByRole('button', { name: 'Open on device' }).click();
  await s.getByText('No app can open this').waitFor();
});

check('record and play a macro', async p => {
  await mirror(p);
  const s = await sheet(p, 'Macros');
  await s.getByRole('button', { name: 'Record', exact: true }).click(); await wait(500);
  await p.locator('.ph [data-ui="Shop"]').click();
  await p.locator('.ph [data-ui="Camp lantern"]').click(); await wait(500);
  await p.locator('.ph [data-ui="Back"]').click(); await wait(500);
  await p.locator('.ph [data-ui="Trail shoes"]').click(); await wait(300);
  await s.getByRole('button', { name: 'Stop and review' }).click(); await wait(500);
  await s.getByRole('textbox', { name: 'Name' }).fill('Mine');
  await s.getByRole('button', { name: 'Save macro' }).click(); await wait(500);
  await p.evaluate(() => { const h = demo.phone('pixel'); h.stopApp('shop'); h.press('home'); });
  await s.locator('.macro', { hasText: 'Mine' }).getByRole('button', { name: 'Play' }).click();
  await p.waitForFunction(() => demo.phone('pixel').nav.shop === 'p105', null, { timeout: 9000 });
  eq(await p.evaluate(() => demo.phone('pixel').state.app), 'shop');
});

check('typed text plays back', async p => {
  await mirror(p);
  await p.evaluate(() => demo.playMacro(demo.phone('pixel'), { name: 'x', steps: [{ type: 'tap', x: 10, y: 80, target: 'Notes' }, { type: 'tap', x: 90, y: 90, target: 'New note' }, { type: 'text', target: 'Title', text: 'From a macro' }] }).done);
  ok(await p.evaluate(() => demo.phone('pixel').state.notes.some(n => n.title === 'From a macro')), 'the note is there');
});

check('leaving mid-play stops the macro', async p => {
  await mirror(p);
  const s = await sheet(p, 'Macros');
  await p.evaluate(() => { demo.taps = 0; demo.phone('pixel').on('tap', () => demo.taps++); });
  await s.locator('.macro').first().getByRole('button', { name: 'Play' }).click(); await wait(900);
  await p.getByRole('button', { name: 'Close Pixel 9 Pro' }).click(); await wait(300);
  const n = await p.evaluate(() => demo.taps); await wait(2500);
  eq(await p.evaluate(() => demo.taps), n);
});

check('tree and phone outline agree', async p => {
  await mirror(p);
  await p.evaluate(() => demo.phone('pixel').openApp('shop'));
  await p.locator('.ph [data-ui="Travel mug"]').waitFor();
  const s = await sheet(p, 'Inspect');
  await s.getByRole('button', { name: 'Turn on' }).click(); await wait(500);
  await s.locator('.node', { hasText: 'Travel mug' }).first().click(); await wait(500);
  const a = await p.locator('.ph [data-ui="Travel mug"]').boundingBox(), b = await p.locator('.ph .pick').boundingBox();
  for (const k of ['x', 'y', 'width', 'height']) ok(Math.abs(a[k] - b[k]) <= 1, `${k}: ${a[k]} and ${b[k]}`);
});

// ---- The other main screens

const rail = async (p, k) => { await p.locator(`.rail [data-go=${k}]`).click(); await wait(600); return p.locator(`.screen[data-screen=${k}]`); };

check('rail matches the app', async p => {
  eq((await p.locator('.rail .lb').allInnerTexts()).join(), 'Devices,Presets,Actions,Many,Agents,Reports,Traces,Repros,Settings');
});

check('delete a preset and undo', async p => {
  const s = await rail(p, 'presets'), names = async () => (await s.locator('.ld-list .row').allInnerTexts()).map(t => t.split('\n')[0]).join();
  const before = await names();
  await s.locator('.ld-list .row').nth(1).click(); await wait(400);
  await s.getByRole('button', { name: 'Delete' }).click(); await wait(500);
  eq((await names()).split(',').length, 2);
  await p.getByRole('button', { name: 'Undo' }).click(); await wait(500);
  eq(await names(), before);
});

check('run on many groups equal answers', async p => {
  const s = await rail(p, 'many');
  await s.getByRole('textbox', { name: 'Command' }).fill('getprop ro.build.version.sdk');
  await s.getByRole('button', { name: /Run on 2/ }).click(); await wait(1800);
  const t = await s.locator('.console').innerText(); has(t, '36'); has(t, '35');
  eq(await s.locator('.console .ans').count(), 2);
  await s.getByRole('textbox', { name: 'Command' }).fill('getprop ro.product.cpu.abi');
  await s.getByRole('button', { name: /Run on 2/ }).click(); await wait(1800);
  await s.getByRole('button', { name: 'Group' }).click(); await wait(400);
  eq(await s.locator('.console .ans').count(), 1);
});

check('a saved action reaches the mirror window', async p => {
  const s = await rail(p, 'actions');
  await s.getByRole('button', { name: 'New action' }).click(); await wait(400);
  await s.getByRole('textbox', { name: 'Name' }).fill('Go <i>home</i>');
  await s.getByRole('textbox', { name: 'Command' }).fill('input keyevent home');
  await s.getByRole('button', { name: 'Save' }).click(); await wait(300);
  await rail(p, 'devices'); await mirror(p);
  await (await sheet(p, 'Actions')).getByText('Go <i>home</i>').waitFor();
});

check('style and palette change the whole demo', async p => {
  await mirror(p);
  await p.evaluate(() => demo.wm.front('main'));
  const s = await rail(p, 'settings');
  const vars = () => p.evaluate(() => [...document.querySelectorAll('.win')].map(w => getComputedStyle(w).borderRadius + getComputedStyle(w).getPropertyValue('--primary')));
  const a = await vars();
  await s.getByRole('button', { name: 'Ocean' }).click(); await wait(800);
  const b = await vars(); eq(b.length, 2); ok(a[0] !== b[0] && a[1] !== b[1], 'both windows took the palette');
  await s.getByRole('button', { name: 'Retro 95' }).click(); await wait(800);
  ok((await vars()).every(v => v.startsWith('0px')), 'square corners: ' + await vars());
});

check('every settings section opens and search finds rows', async p => {
  const s = await rail(p, 'settings');
  for (const n of ['Mirroring', 'adb', 'Network capture', 'AI', 'Tools', 'Repro', 'Updates', 'Privacy', 'Help', 'Appearance']) { await s.locator('.set-nav').getByRole('button', { name: n, exact: true }).click(); await wait(350); has(await s.locator('.set-page:not(.leaving) h2').innerText(), n); }
  await s.getByPlaceholder('Search').fill('quic'); await wait(400);
  await s.getByText('Block QUIC').waitFor();
});

check('every screen opens from the rail at 400 px', async p => {
  for (const k of ['presets', 'actions', 'many', 'agents', 'reports', 'traces', 'repros', 'settings', 'devices']) {
    const s = await rail(p, k), b = await s.boundingBox(); ok(b.width > 300 && b.x + b.width <= 401, k + ' fits');
    ok(await s.evaluate(n => n.scrollWidth <= n.clientWidth + 1), k + ' does not scroll sideways');
  }
}, { width: 400, height: 800 });

check('settings rows show their controls in full at every width', async p => {
  for (const [w, h] of [[360, 740], [700, 800], [1440, 900]]) {
    await p.setViewportSize({ width: w, height: h }); const s = await rail(p, 'settings');
    for (const n of ['Appearance', 'Mirroring', 'AI', 'Repro']) {
      await s.locator('.set-nav').getByRole('button', { name: n, exact: true }).click(); await wait(500);
      const bad = await s.evaluate(n => [...n.querySelectorAll('.set-page:not(.leaving) .srow')].flatMap(r => { const b = r.getBoundingClientRect(); return [...r.querySelectorAll('button')].filter(x => { const q = x.getBoundingClientRect(); return q.right > b.right + 1 || q.bottom > b.bottom + 1 || x.scrollWidth > x.clientWidth + 1; }).map(x => x.getAttribute('aria-label') || x.textContent); }));
      eq(bad.join(), '', `${n} at ${w}`);
    }
  }
});

check('the demo label is readable on a phone', async p => {
  ok(await p.locator('.demo-tag').evaluate(n => n.scrollWidth <= n.clientWidth), 'not cut off');
}, { width: 360, height: 740 });

// ---- Sweeps: every screen of the main window and every tab of a mirror window

const SCREENS = ['devices', 'presets', 'actions', 'many', 'agents', 'reports', 'traces', 'repros', 'settings'];
const TABS = ['actions', 'apps', 'files', 'data', 'network', 'logcat', 'send', 'macros', 'shell', 'inspect'];
/** Calls visit(name, root) on each place. Tabs open in the Pixel's mirror window. */
const everywhere = async (p, visit) => {
  for (const k of SCREENS) { await p.evaluate(k => demo.go(k), k); await wait(450); await visit(k, `.screen[data-screen=${k}]`); }
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1500);
  for (const k of TABS) { await p.evaluate(k => demo.mirrors.pixel.showTab(k), k); await wait(650); await visit('tab ' + k, '.win[data-win^=mirror] .sheet-in'); }
};

for (const mode of ['light', 'dark']) check(`sweep: everything fits at every width, ${mode}`, async p => {
  await p.evaluate(m => demo.setTheme({ mode: m }), mode);
  const bad = [];
  await everywhere(p, async (name, root) => {
    for (const w of [360, 520, 700, 1000, 1440]) {
      await p.setViewportSize({ width: w, height: 860 }); await wait(260);
      bad.push(...(await p.evaluate(root => {
        const out = [], n = document.querySelector(root); if (!n) return ['no ' + root];
        if (document.documentElement.scrollWidth > innerWidth) out.push('page scrolls sideways');
        const t = document.createTreeWalker(n, NodeFilter.SHOW_TEXT);
        while (t.nextNode()) {
          const s = t.currentNode.textContent.trim(), e = t.currentNode.parentElement; if (s.length < 5 || !e.checkVisibility({ opacityProperty: true }) || e.closest('.leaving,.phone,[aria-hidden=true]')) continue;
          const r = document.createRange(); r.selectNodeContents(t.currentNode); const b = r.getBoundingClientRect(), lh = parseFloat(getComputedStyle(e).lineHeight) || 20;
          if (b.width && b.width < 40 && b.height > lh * 1.6) out.push('squeezed: ' + s.slice(0, 30));
        }
        return out;
      }, root)).map(x => `${name} at ${w}: ${x}`));
    }
    await p.setViewportSize({ width: 1440, height: 860 });
  });
  eq(bad, []);
});

check('sweep: every button does something and has a name', async p => {
  await p.addInitScript(() => { window.setInterval = () => 0; }); // nothing ticks, so a change comes from the click
  await p.reload(); await p.waitForFunction(() => window.demo);
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1500);
  const bad = []; let clicks = 0;
  for (const [k, tab] of [...SCREENS.map(k => [k, false]), ...TABS.map(k => [k, true])]) {
    const r = await p.evaluate(async ([k, tab]) => {
      const out = [], seen = new Set(), sleep = ms => new Promise(r => setTimeout(r, ms)); let clicks = 0;
      const root = () => tab ? document.querySelector('.win[data-win^=mirror] .sheet-in .tab:not(.leaving)') : document.querySelector(`.screen[data-screen=${k}]:not(.leaving)`);
      const open = async () => { if (tab) { demo.openMirror('pixel'); demo.mirrors.pixel.showTab(k); } else { demo.wm.front('main'); demo.go(k); } await sleep(700); };
      const name = b => (b.getAttribute('aria-label') || b.innerText || b.title || '').trim().split('\n')[0];
      let changed = false; const o = new MutationObserver(l => { if (l.some(m => m.target.id !== 'snacks' || m.addedNodes.length)) changed = true; });
      o.observe(document.body, { subtree: true, childList: true, attributes: true, characterData: true });
      await open(); const first = root();
      while (clicks < 60) {
        if (!root() || root() !== first && !root().checkVisibility()) await open();
        const b = [...root().querySelectorAll('button,[role=button]')].find(b => !seen.has(name(b)) && !b.disabled && b.checkVisibility() && !b.closest('.leaving,.phone,[inert]'));
        if (!b) break;
        const n = name(b); seen.add(n); if (!n) { out.push('no name: ' + b.outerHTML.slice(0, 90)); continue; }
        if (['aria-selected', 'aria-checked', 'aria-current', 'aria-pressed'].some(a => b.hasAttribute(a) && b.getAttribute(a) !== 'false' && !/switch|checkbox/.test(b.getAttribute('role')))) continue;
        changed = true; for (let i = 0; i < 20 && changed; i++) { changed = false; await sleep(80); } // settle first
        changed = false; clicks++; b.click(); for (let i = 0; i < 30 && !changed; i++) await sleep(20);
        if (!changed) out.push('does nothing: ' + n);
        await sleep(60); (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await sleep(60);
      }
      o.disconnect(); return { out, clicks };
    }, [k, tab]);
    clicks += r.clicks; bad.push(...r.out.map(x => `${tab ? 'tab ' : ''}${k}: ${x}`)); if (process.env.VERBOSE) console.log(k, r.clicks);
  }
  eq(bad, []); ok(clicks > 150, 'clicked only ' + clicks);
});

check('sweep: Tab moves through every screen with a visible focus ring', async p => {
  const bad = [];
  await everywhere(p, async (name, root) => {
    await p.evaluate(root => { const f = document.querySelector(root).querySelector('button,input'); f?.focus(); }, root);
    for (let i = 0; i < 14; i++) {
      await p.keyboard.press('Tab');
      const r = await p.evaluate(() => { const e = document.activeElement; if (!e || e === document.body) return null; const w = e.closest('.field') || e, on = [e, w].some(x => { const s = getComputedStyle(x); return (s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0) || s.boxShadow !== 'none'; }); return on && !e.closest('[inert],.leaving') ? null : e.outerHTML.slice(0, 100); });
      if (r) bad.push(`${name}: ${r}`);
    }
  });
  eq([...new Set(bad)], []);
});

check('sweep: reduced motion moves nothing', async p => {
  const bad = [];
  const look = async name => { for (const t of await p.evaluate(() => document.getAnimations().filter(a => a.playState === 'running').flatMap(a => { const f = a.effect.getKeyframes(), t = a.effect.getTiming(), prop = a.transitionProperty; return (t.duration > 1 && (prop === 'transform' || f.some(k => k.transform && k.transform !== 'none'))) ? [(a.effect.target?.className?.baseVal ?? a.effect.target?.className ?? '?') + ' ' + (prop || a.animationName || 'script')] : []; }))) bad.push(name + ': ' + t); };
  for (const k of SCREENS) { await p.evaluate(k => { demo.go(k); }, k); await look(k); await wait(120); await look(k); }
  await p.evaluate(() => { demo.openMirror('pixel'); }); await look('mirror'); await wait(1500);
  for (const k of TABS) { await p.evaluate(k => { demo.mirrors.pixel.showTab(k); }, k); await look('tab ' + k); await wait(150); await look('tab ' + k); }
  eq([...new Set(bad)], []);
}, { reducedMotion: 'reduce' });

check('send history brings back what was sent', async p => {
  await mirror(p); const s = await sheet(p, 'Send');
  await s.getByRole('radio', { name: 'Notification' }).click(); await wait(400);
  await s.getByRole('textbox', { name: 'Title' }).fill('Kept title'); await s.getByRole('button', { name: 'Send', exact: true }).click(); await wait(900);
  await s.getByRole('radio', { name: 'Link' }).click(); await wait(400);
  await s.locator('.hist', { hasText: 'Kept title' }).locator('button').first().click(); await wait(400);
  eq(await s.getByRole('textbox', { name: 'Title' }).inputValue(), 'Kept title');
});

check('every screen and tab still shows on every later visit', async p => {
  const bad = [];
  const faded = (sel, name) => p.evaluate(([sel, name]) => {
    const n = document.querySelector(sel); if (!n) return [name + ' missing'];
    const out = []; for (const e of [n, ...n.querySelectorAll('.host > *, .tab, .pane')]) { if (e.closest('.leaving') || !e.offsetParent) continue; const s = getComputedStyle(e); if (+s.opacity < .99 || s.visibility !== 'visible') out.push(`${name}: ${e.className} opacity ${s.opacity}`); }
    return out;
  }, [sel, name]);
  for (let round = 1; round <= 4; round++) for (const k of SCREENS) {
    await p.evaluate(k => demo.go(k), k); await wait(round === 3 ? 90 : 520); // round 3 leaves before it has settled
    if (round !== 3) bad.push(...await faded(`.screen[data-screen=${k}]`, `${k} visit ${round}`));
  }
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1500);
  for (let round = 1; round <= 4; round++) for (const k of TABS) {
    await p.evaluate(k => demo.mirrors.pixel.showTab(k), k); await wait(round === 3 ? 90 : 520);
    if (round !== 3) bad.push(...await faded('.win[data-win^=mirror] .sheet-in', `tab ${k} visit ${round}`));
  }
  eq(bad, []);
});

// ---- Found in review

check('review: a tab reopened from a message is not blank', async p => {
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1500);
  const tab = k => p.evaluate(k => demo.mirrors.pixel.showTab(k), k);
  await tab('actions'); await wait(600); await tab('send'); await wait(600);
  const w = p.locator('.win[data-win^=mirror]');
  await w.getByRole('button', { name: 'Save as quick action' }).click();
  await w.getByRole('button', { name: 'Close quick actions' }).click(); await wait(600);
  await p.locator('.snack').getByRole('button', { name: 'Show' }).click(); await wait(800);
  eq(await w.locator('.sheet-in .tab').evaluate(n => getComputedStyle(n).opacity), '1');
});

check('review: Show after the mirror window closed opens it again', async p => {
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1300);
  await p.evaluate(() => demo.mirrors.pixel.showTab('send')); await wait(500);
  await p.getByRole('button', { name: 'Save as quick action' }).click();
  await p.evaluate(() => demo.wm.close(demo.wm.ids().find(i => i.startsWith('mirror')))); await wait(500);
  await p.locator('.snack').getByRole('button', { name: 'Show' }).click(); await wait(1300);
  ok(await p.locator('.sheet-in').getByText('Open link').isVisible(), 'saved action shown');
});

check('review: saved sends really run, unknown commands say so', async p => {
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1300);
  const run = c => p.evaluate(async c => { const ph = demo.phone('pixel'); ph.set({ app: null, dark: ph.state.dark }); const out = await runAction(ph, { id: 'x', name: 'x', kind: 'once', command: c, output: 'Done' }); return [out, ph.state.app]; }, c);
  for (const [kind, app] of [['Link', 'shop'], ['Activity', 'shop'], ['Notification', null], ['Broadcast', null]]) {
    await p.evaluate(() => demo.mirrors.pixel.showTab('send')); await p.getByRole('radio', { name: kind }).click(); await wait(350);
    await p.getByRole('button', { name: 'Save as quick action' }).click(); await wait(150);
    const cmd = await p.evaluate(() => CUSTOM_ACTIONS.at(-1).command); ok(!/^"/.test(cmd), 'no outer quotes: ' + cmd);
    const [out, on] = await run(cmd); ok(!/doesn't know/.test(out), `${kind}: ${out}`); eq(on, app, kind);
  }
  eq(await p.evaluate(() => demo.phone('pixel').state && document.querySelectorAll('.win[data-win^=mirror]').length), 1);
  await p.evaluate(() => CUSTOM_ACTIONS.push({ id: 'coffee', name: 'Coffee', kind: 'once', command: 'make coffee', output: 'Done' }));
  has((await run('make coffee'))[0], "doesn't know");
});

check('review: applying a preset updates the advanced view', async p => {
  await openAdvanced(p);
  const s = await rail(p, 'presets'); await s.locator('.ld-list .row', { hasText: 'Low latency' }).click(); await wait(400);
  await s.getByRole('button', { name: 'Apply' }).click(); await p.locator('.snack').getByRole('button', { name: 'Show' }).click(); await wait(600);
  has(await p.locator('.screen[data-screen=devices] .command').innerText(), '--max-size=1024');
});

check('review: watching Notes shows its requests, and switching app updates the hint', async p => {
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1300);
  await p.evaluate(() => demo.mirrors.pixel.showTab('network')); await wait(500);
  const s = p.locator('.sheet-in');
  await s.getByRole('button', { name: 'Start watching' }).click(); await wait(500);
  await s.getByRole('button', { name: 'App: Shop' }).click(); await p.getByRole('menuitem', { name: 'Notes' }).click(); await wait(400);
  await s.getByText('Use Notes on the phone').waitFor();
  await s.getByRole('button', { name: 'Open Notes' }).click(); await wait(900);
  ok(await s.locator('.net-row').count() > 0, 'a Notes request');
});

check('review: focus stays put after a menu or theme choice', async p => {
  const at = () => p.evaluate(() => document.activeElement.getAttribute('aria-label') || document.activeElement.tagName);
  await p.getByRole('button', { name: 'Choose preset' }).focus(); await p.keyboard.press('Enter'); await wait(300);
  await p.keyboard.press('ArrowDown'); await p.keyboard.press('Enter'); await wait(400);
  eq(await at(), 'Choose preset');
  await rail(p, 'settings'); await p.getByRole('radio', { name: 'System' }).focus();
  await p.keyboard.press('ArrowRight'); await wait(500); await p.keyboard.press('ArrowRight'); await wait(500);
  eq(await at(), 'Dark'); eq(await p.evaluate(() => demo.theme.mode), 'dark');
  await p.getByRole('button', { name: 'Ocean' }).focus(); await p.keyboard.press('Enter'); await wait(500);
  eq(await at(), 'Ocean');
});

check('review: Settings shows a theme changed elsewhere', async p => {
  await rail(p, 'settings'); await rail(p, 'devices'); await p.locator('#pageTheme').click(); await wait(700); const s = await rail(p, 'settings');
  eq(await s.getByRole('radio', { name: 'Dark' }).getAttribute('aria-checked'), 'true');
});

check('review: deleting one macro in two windows removes only that one', async p => {
  for (const id of ['pixel', 'galaxy']) { await p.evaluate(id => demo.openMirror(id), id); await wait(1300); await p.evaluate(id => demo.mirrors[id].showTab('macros'), id); await wait(600); }
  for (const w of await p.locator('.win[data-win^=mirror]').all()) { const m = w.getByRole('button', { name: 'More for Write a test note' }); if (await m.count()) { await m.evaluate(n => n.click()); await p.getByRole('menuitem', { name: 'Delete' }).click(); await wait(500); } }
  eq(await p.evaluate(() => demo.MACROS.map(m => m.name)), ['Add a backpack to the cart']);
  await p.locator('.snack').getByRole('button', { name: 'Undo' }).first().click(); await wait(300);
  eq(await p.evaluate(() => demo.MACROS.length), 2);
});

check('review: messages stay clear of the window switcher on phones', async p => {
  await p.evaluate(() => demo.openMirror('pixel')); await wait(1200); await p.evaluate(() => demo.notice()); await wait(700);
  const a = await p.locator('.snack').boundingBox(), b = await p.locator('.switcher').boundingBox(); ok(a.y + a.height <= b.y, `${a.y + a.height} over ${b.y}`);
}, { width: 360, height: 740 });

// ---- Small findings from the review

const openTab = async (p, k, id = 'pixel') => { await p.evaluate(id => demo.openMirror(id), id); await wait(1300); if (k) { await p.evaluate(([id, k]) => demo.mirrors[id].showTab(k), [id, k]); await wait(600); } return p.locator(`.win[data-win=mirror-${id}]`); };
const PHONE = { width: 360, height: 740, hasTouch: true, isMobile: true };

check('small: the layout inspector works on a phone', async p => {
  const w = await openTab(p, 'inspect');
  await w.getByRole('button', { name: 'Turn on' }).tap(); await wait(600);
  await w.getByRole('button', { name: 'Pick on the phone' }).tap(); await wait(500);
  const b = await w.locator('[data-ui=Shop]').first().boundingBox(); await p.touchscreen.tap(b.x + b.width / 2, b.y + b.height / 2); await wait(300);
  ok(await w.locator('.pick').isVisible(), 'outline shows'); has(await w.locator('.over-chip').innerText(), 'Shop');
  eq(await p.evaluate(() => demo.phone('pixel').state.app), null, 'a pick does not open the app');
  await w.getByRole('button', { name: 'Details' }).tap(); await wait(600);
  has(await w.locator('.sheet-in').innerText(), 'Shop'); eq(await w.locator('.over-chip').count(), 0);
  await w.getByRole('button', { name: 'Close quick actions' }).tap(); await wait(400); await w.getByRole('button', { name: 'Turn off' }).tap(); await wait(300);
  await w.locator('[data-ui=Shop]').first().tap(); await wait(700); eq(await p.evaluate(() => demo.phone('pixel').state.app), 'shop');
}, PHONE);

check('small: the close dot is big enough to touch', async p => {
  const w = await openTab(p), c = await w.getByRole('button', { name: 'Close Pixel 9 Pro' }).evaluate(n => { const s = getComputedStyle(n, '::before'); return [parseFloat(s.width), parseFloat(s.height)]; });
  ok(c[0] >= 40 && c[1] >= 40, 'hit area ' + c);
}, PHONE);

check('small: focus moves into the mirror window on a phone', async p => {
  await p.locator('.ld-list .row').first().tap().catch(() => {}); await wait(500);
  await p.getByRole('button', { name: 'Mirror', exact: true }).focus(); await p.keyboard.press('Enter'); await wait(1400);
  ok(await p.evaluate(() => !!document.activeElement.closest('.win[data-win^=mirror]')), 'focus in the mirror window');
}, PHONE);

check('small: the default preset mark follows Settings, both ways', async p => {
  await rail(p, 'presets'); let s = await rail(p, 'settings'); await s.locator('.set-nav').getByRole('button', { name: 'Mirroring' }).click(); await wait(400);
  await s.getByRole('button', { name: 'Default preset' }).click(); await p.getByRole('menuitem', { name: 'Low latency' }).click(); await wait(300);
  s = await rail(p, 'presets'); has(await s.locator('.ld-list .row', { hasText: 'Low latency' }).innerText(), 'default for new devices');
  await s.locator('.ld-list .row', { hasText: 'Screen recording' }).click(); await wait(400); await s.getByRole('button', { name: 'Make default' }).click(); await wait(200);
  s = await rail(p, 'settings'); has(await s.getByRole('button', { name: 'Default preset' }).innerText(), 'Screen recording');
});

check('small: Agents says where the agent runs after its window closes', async p => {
  const s = await rail(p, 'agents'); await s.getByRole('button', { name: 'Show window' }).click(); await wait(1500);
  has(await s.innerText(), 'In a mirror window'); await p.evaluate(() => demo.wm.close('mirror-galaxy')); await wait(1600);
  const t = await s.innerText(); has(t, 'In the background'); has(t, 'Background\n');
});

check('small: the home screen clock keeps time', async p => {
  await p.clock.install({ time: new Date('2026-12-23T10:00:00') }); await p.reload(); await p.waitForFunction(() => window.demo);
  await p.evaluate(() => demo.openMirror('pixel')); await p.clock.runFor(3000); const c = p.locator('.win[data-win^=mirror] .ph-clock'); eq(await c.innerText(), '10:00');
  await p.clock.runFor(125000); eq(await c.innerText(), '10:02');
});

check('small: Timing names the condition the request had', async p => {
  const w = await openTab(p, 'network'); await w.getByRole('button', { name: 'Start watching' }).click(); await wait(400);
  await p.evaluate(() => { const ph = demo.phone('pixel'); ph.cond = CONDITIONS.find(c => c.latency && !c.offline); window.first = ph.cond.name; ph.request({ url: 'https://api.shop.example.com/v1/x', ms: 20 }); });
  await wait(3500); await p.evaluate(() => { demo.phone('pixel').cond = CONDITIONS.filter(c => c.latency && !c.offline)[1]; });
  await w.locator('.net-row').first().click(); await wait(400); await w.getByRole('tab', { name: 'Timing' }).click(); await wait(400);
  has(await w.locator('.sheet-in').innerText(), await p.evaluate(() => first));
});

check('small: a macro deleted in one window leaves the other', async p => {
  await openTab(p, 'macros'); const g = await openTab(p, 'macros', 'galaxy');
  await g.getByRole('button', { name: 'More for Write a test note' }).click(); await p.getByRole('menuitem', { name: 'Delete' }).click(); await wait(600);
  eq(await p.locator('.win[data-win=mirror-pixel] .macro:not(.leaving)').count(), 1);
  await p.locator('.snack').getByRole('button', { name: 'Undo' }).click(); await wait(500); eq(await p.locator('.macro:not(.leaving)').count(), 4);
});

check('small: recording hears the keyboard and ignores drags', async p => {
  const w = await openTab(p, 'macros'); await w.getByRole('button', { name: 'Record', exact: true }).last().click(); await wait(500);
  const steps = async () => (await w.locator('.stp').allInnerTexts()).length, shop = w.locator('.ph-in [data-ui=Shop]').first(), b = await shop.boundingBox();
  await p.mouse.move(b.x + 10, b.y + 10); await p.mouse.down(); await p.mouse.move(b.x + 30, b.y - 90, { steps: 4 }); await p.mouse.up(); await wait(300);
  eq(await steps(), 0, 'after a drag');
  await shop.focus(); await p.keyboard.press('Enter'); await wait(500); eq(await steps(), 1, 'after Enter'); has(await w.locator('.stp').first().innerText(), 'Shop');
  await w.locator('.ph-in [data-ui]', { hasText: 'Trail backpack' }).first().click({ timeout: 4000 }); await wait(400); eq(await steps(), 2, 'after a click');
});

check('small: Open with is honored', async p => {
  const w = await openTab(p, 'send'); await w.getByRole('button', { name: 'Open with' }).click(); await p.getByRole('menuitem', { name: 'Notes' }).click();
  await w.getByRole('button', { name: 'Open on device' }).click(); await wait(900); has(await w.locator('.result').innerText(), "Notes can't open this"); eq(await p.evaluate(() => demo.phone('pixel').state.app), null);
});

check('small: note fields show focus, small labels are readable', async p => {
  const w = await openTab(p, 'actions');
  const ratio = l => l.evaluate(n => { const rgb = v => { const c = document.createElement('canvas').getContext('2d', { willReadFrequently: true }); c.fillStyle = v; c.fillRect(0, 0, 1, 1); return [...c.getImageData(0, 0, 1, 1).data]; };
    let bg = n, op = 1; for (let e = n; e; e = e.parentElement) op *= +getComputedStyle(e).opacity; while (rgb(getComputedStyle(bg).backgroundColor)[3] < 255) bg = bg.parentElement;
    const b = rgb(getComputedStyle(bg).backgroundColor), f = rgb(getComputedStyle(n).color).map((v, i) => v * op + b[i] * (1 - op)), lum = d => [0, 1, 2].map(i => d[i] / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4).reduce((a, v, i) => a + v * [.2126, .7152, .0722][i], 0), [x, y] = [lum(f), lum(b)].sort((m, k) => k - m); return (x + .05) / (y + .05); });
  for (const mode of ['light', 'dark']) {
    await p.evaluate(m => demo.setTheme({ mode: m }), mode); await p.evaluate(() => demo.mirrors.pixel.showTab('actions')); await wait(700);
    let r = await ratio(w.locator('.tile.red small')); ok(r >= 4.5, `${mode} Asks first ${r.toFixed(2)}`);
    await p.evaluate(() => demo.mirrors.pixel.showTab('data')); await wait(700);
    for (const t of await w.locator('.sheet-in [role=tab], .sheet-in .chip').all()) if (!(await w.locator('.grid .null').count()) && /folders|notes/.test(await t.innerText())) { await t.click(); await wait(400); }
    r = await ratio(w.locator('.grid .null').first()); ok(r >= 4.5, `${mode} NULL ${r.toFixed(2)}`);
  }
  await p.evaluate(() => { const ph = demo.phone('pixel'); ph.openApp('notes'); ph.go('notes', ph.state.notes[0].id); }); await wait(600);
  await w.locator('.ph-in input').focus(); ok(await w.locator('.ph-in input').evaluate(n => getComputedStyle(n).boxShadow !== 'none'), 'focus mark');
});

check('small: a long action name keeps its tile small', async p => {
  await p.evaluate(() => { CUSTOM_ACTIONS.push({ id: 'long', name: 'Very long name '.repeat(19), icon: 'bolt', kind: 'once', command: 'date', output: '' }); actionsChanged.forEach(f => f()); });
  const w = await openTab(p, 'actions'); ok((await w.locator('.tile', { hasText: 'Very long' }).boundingBox()).height < 150, 'tile height');
});

check('small: a mirror opened during a restart says so', async p => {
  await openTab(p); await p.evaluate(() => { demo.phone('pixel').reboot(); demo.wm.close('mirror-pixel'); }); await wait(400);
  await p.evaluate(() => { demo.openMirror('pixel'); }); await wait(300); await p.getByText('Restarting…').waitFor(); await wait(4000); eq(await p.getByText('Restarting…').count(), 0);
});

check('small: windows return to their places after the browser narrows and widens', async p => {
  await openTab(p); await openTab(p, null, 'galaxy');
  const at = () => p.evaluate(() => demo.wm.ids().map(i => { const w = demo.wm.get(i); return [i, w.x, w.y, w.w, w.h]; }));
  const a = await at(); await p.setViewportSize({ width: 500, height: 500 }); await wait(300); await p.setViewportSize({ width: 1440, height: 900 }); await wait(300); eq(await at(), a);
});

check('small: a window dragged far left can be dragged back', async p => {
  const w = await openTab(p), t = await w.locator('.titlebar .name').boundingBox();
  await p.mouse.move(t.x + 5, t.y + 5); await p.mouse.down(); await p.mouse.move(-900, t.y + 5, { steps: 5 }); await p.mouse.up(); await wait(200);
  const free = await p.evaluate(() => { const b = document.querySelector('.win[data-win^=mirror] .titlebar'), y = b.getBoundingClientRect().top + 12; let n = 0; for (let x = 0; x < 700; x += 4) { const e = document.elementFromPoint(x, y); if (b.contains(e) && !e.closest('button')) n += 4; } return n; });
  ok(free >= 60, free + ' px to grab');
});

// ---- runner

(async () => {
  const browser = await chromium.launch({ channel: 'chrome' });
  let failed = 0;
  const run = async ({ name, fn, opts }) => {
    const { width = 1440, height = 900, ...ctx } = opts;
    const context = await browser.newContext({ viewport: { width, height }, colorScheme: 'light', ...ctx });
    const p = await context.newPage();
    p.setDefaultTimeout(6000);
    const errors = [];
    p.on('pageerror', e => errors.push('page error: ' + e.message));
    p.on('console', m => { if (m.type() === 'error' && !/ERR_(INTERNET|NAME|FAILED|NETWORK)/.test(m.text())) errors.push('console: ' + m.text()); });
    const t0 = Date.now();
    try {
      await p.goto(URL_);
      await p.waitForFunction(() => window.demo);
      await fn(p);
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
  // The long sweeps start first, so none is left running alone at the end.
  const long = c => c.name.startsWith('sweep') || c.name.includes('later visit');
  const todo = checks.filter(c => c.name.includes(filter)).sort((a, b) => long(b) - long(a));
  await Promise.all([1, 2, 3, 4, 5, 6].map(async () => { while (todo.length) await run(todo.shift()); }));
  await browser.close();
  console.log(failed ? `${failed} failed` : 'all passed');
  process.exit(failed ? 1 : 0);
})();
