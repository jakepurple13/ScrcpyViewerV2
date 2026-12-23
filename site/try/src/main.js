import { DOWN, KEY, UP, backOrScreenOn, keycode, rotate } from './control.js';
import { attachInput } from './input.js';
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
  onConnect() {},
  onSample() {
    use(idle);
    view.say('This is a sample phone', "Click around. Connect your own when you're ready.");
  },
  onTool(id) { tools[id]?.(); },
  onDisconnect() { leave(); },
  onFile: install,
});

function use(next) {
  phone = next;
  if (next !== idle) { idle?.close(); view.setPhone(next); }
  idle = null;
  next.on = { size: () => view.resized(next), ended: message => { if (phone === next) leave(message); } };
  detach = attachInput(view.stage, view.keys, next, { onLeave: view.leavePhone });
  view.mirroring(next);
  if (TEST_BUILD) window.tryPage.phone = next;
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

if (TEST_BUILD) window.tryPage = { view, phone: null, connectWith: use };
wait();
if (!navigator.usb || typeof VideoDecoder === 'undefined') view.noUsb();
