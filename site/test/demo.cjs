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

// ---- runner

(async () => {
  const browser = await chromium.launch({ channel: 'chrome' });
  let failed = 0;
  for (const { name, fn, opts } of checks.filter(c => c.name.includes(filter))) {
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
  }
  await browser.close();
  console.log(failed ? `${failed} failed` : 'all passed');
  process.exit(failed ? 1 : 0);
})();
