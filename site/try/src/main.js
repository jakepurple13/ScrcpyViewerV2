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
};

const view = createView({
  onConnect() {},
  onSample() {
    use(idle);
    view.say('This is a sample phone', "Click around. Connect your own when you're ready.");
  },
  onTool(id) { tools[id]?.(); },
  onDisconnect() { leave(); },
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
