import { DOWN, KEY, UP, backOrScreenOn, keycode, rotate } from './control.js';
import { attachInput } from './input.js';
import { linkCode, linkMessage, pickPhone } from './link.js';
import { SamplePhone } from './sample-phone.js';
import { createView } from './view.js';

let phone = null;
let detach = null;
/** The drawn phone on the start screen; "Try a sample phone" uses this same one, so it glides into place. */
let idle = null;

const press = code => { for (const action of [DOWN, UP]) phone.send(keycode(action, code)); };
const tools = {
  back() { for (const action of [DOWN, UP]) phone.send(backOrScreenOn(action)); },
  home() { press(KEY.HOME); },
  recents() { press(KEY.APP_SWITCH); },
  rotate() { phone.send(rotate()); },
  async screenshot() {
    const from = phone;
    try {
      save(await from.screenshot(), `${from.name} ${stamp()}.png`);
      if (phone === from) view.say('Screenshot saved', 'Need a video? The free app records.');
    } catch (error) {
      if (phone === from) view.say("The screenshot didn't work", error.message);
    }
  },
  install() { view.pickFile(); },
};

const two = n => String(n).padStart(2, '0');
function stamp(now = new Date()) {
  return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())} ${two(now.getHours())}.${two(now.getMinutes())}.${two(now.getSeconds())}`;
}

function save(blob, name) {
  const link = document.createElement('a');
  link.href = URL.createObjectURL(blob);
  link.download = name.replace(/[\\/:*?"<>|]/g, '-');
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
}

let installing = false;
async function install(file) {
  if (!phone) { view.say('Connect a phone first', 'Then drop the .apk file here to install it.'); return; }
  if (!/\.apk$/i.test(file.name)) { view.say('Only .apk files can be installed', `${file.name} is not an Android app.`); return; }
  if (installing) return;
  const on = phone;
  installing = true;
  view.toolEnabled('install', false);
  const move = view.progress(`Installing ${file.name}`);
  try {
    await on.install(file, move);
    if (phone === on) view.say(`${file.name} is installed`, 'The app can also clear its data and read its log.');
  } catch (error) {
    if (phone === on) view.say(`${file.name} wasn't installed`, error.message);
  } finally {
    // Another phone may be connected by now, with an install of its own.
    if (phone === on) ready();
  }
}
function ready() { installing = false; view.toolEnabled('install', true); }

const view = createView({
  onConnect: connect,
  onSample() {
    if (phone || attempt) return;
    use(idle);
    view.say('This is a sample phone', "Click around. Connect your own when you're ready.", { label: 'See the full demo', href: 'demo.html' });
  },
  onTool(id) { tools[id]?.(); },
  onDisconnect() { leave(); },
  onFile: install,
});

/** The connection being made; aborting it is Cancel. */
let attempt = null;
const STEPS = { allow: 'Tap Allow on the phone', start: 'Starting the mirror' };

async function connect() {
  if (phone || attempt) return;
  const mine = attempt = new AbortController();
  const { signal } = mine;
  const cancel = () => { mine.abort(); attempt = null; view.start(); };
  const socket = TEST_BUILD ? new URLSearchParams(location.search).get('ws') : null;
  try {
    const picked = socket ? null : pickPhone();
    view.connecting("Pick your phone in the browser's list", cancel);
    const raw = await picked;
    if (signal.aborted) return;
    view.connecting(STEPS.allow, cancel);
    const { connectUsbPhone } = await import('./usb-phone.js');
    if (signal.aborted) return;
    const real = await connectUsbPhone({ raw, socket, signal, onStep: step => { if (!signal.aborted) view.connecting(STEPS[step], cancel); } });
    if (signal.aborted) { real.close(); return; }
    attempt = null;
    use(real);
  } catch (error) {
    if (signal.aborted) return;
    attempt = null;
    const code = linkCode(error);
    if (code !== 'cancelled') console.warn(error);
    view.start(linkMessage(code));
  }
}

function use(next) {
  phone = next;
  if (next !== idle) { idle?.close(); view.setPhone(next); }
  idle = null;
  next.on = {
    size: () => view.resized(next),
    ended: message => { if (phone === next) leave(message); },
    copied: text => view.say('Copied on the phone', 'Use it on this computer too?', { label: 'Copy here', run: () => copyHere(text) }),
  };
  detach = attachInput(view.stage, view.keys, next, { onLeave: view.leavePhone });
  view.mirroring(next);
  if (TEST_BUILD) window.tryPage.phone = next;
}

async function copyHere(text) {
  try {
    await navigator.clipboard.writeText(text);
    view.say('Copied to this computer', 'Paste it anywhere.');
  } catch {
    view.say("The browser didn't allow copying", 'Allow the clipboard for this page, then copy on the phone again.');
  }
}

function leave(message = '') {
  detach?.();
  detach = null;
  phone?.close();
  phone = null;
  ready();
  wait();
  view.start(message);
}

/** Puts a fresh sample phone on the start screen. */
function wait() {
  idle = new SamplePhone();
  idle.on = {};
  view.setPhone(idle);
}

// Frees the phone for other programs. The sample phone can stay: the page may come back with the Back button.
addEventListener('pagehide', () => { attempt?.abort(); if (phone && !(phone instanceof SamplePhone)) leave(); });

if (TEST_BUILD) window.tryPage = { view, phone: null };
wait();
if (!navigator.usb || typeof VideoDecoder === 'undefined') view.noUsb();
