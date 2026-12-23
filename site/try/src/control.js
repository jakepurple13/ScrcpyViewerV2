// scrcpy's control messages, big-endian, as the app's ControlMessage.kt writes them (see test/control-bytes.json).

export const DOWN = 0, UP = 1, MOVE = 2;
export const KEY = {
  HOME: 3, BACK: 4, UP: 19, DOWN: 20, LEFT: 21, RIGHT: 22, A: 29, TAB: 61, ENTER: 66, BACKSPACE: 67, PAGE_UP: 92,
  PAGE_DOWN: 93, ESCAPE: 111, DELETE: 112, MOVE_HOME: 122, MOVE_END: 123, APP_SWITCH: 187,
};

const MOUSE = -1n;
const PRIMARY = 1;
const MAX_TEXT = 300;
/** A message is at most 256 KiB; a clipboard message has 14 bytes before its text. */
const MAX_CLIPBOARD = (1 << 18) - 14;

function message(size, fill) {
  const view = new DataView(new ArrayBuffer(size));
  fill(view);
  return new Uint8Array(view.buffer);
}

/** UTF-8, cut between letters when longer than [max] bytes. */
function utf8(string, max) {
  const bytes = new TextEncoder().encode(string);
  if (bytes.length <= max) return bytes;
  let end = max;
  while (end > 0 && (bytes[end] & 0xc0) === 0x80) end--;
  return bytes.subarray(0, end);
}

function position(view, at, { x, y, w, h }) {
  view.setInt32(at, x);
  view.setInt32(at + 4, y);
  view.setUint16(at + 8, w);
  view.setUint16(at + 10, h);
}

export const keycode = (action, code, repeat = 0, meta = 0) => message(14, v => {
  v.setUint8(1, action);
  v.setInt32(2, code);
  v.setInt32(6, repeat);
  v.setInt32(10, meta);
});

export function text(string) {
  const bytes = utf8(string, MAX_TEXT);
  const out = message(5 + bytes.length, v => { v.setUint8(0, 1); v.setInt32(1, bytes.length); });
  out.set(bytes, 5);
  return out;
}

export const touch = (action, at) => message(32, v => {
  v.setUint8(0, 2);
  v.setUint8(1, action);
  v.setBigInt64(2, MOUSE);
  position(v, 10, at);
  v.setUint16(22, action === UP ? 0 : 0xffff);
  v.setInt32(24, action === MOVE ? 0 : PRIMARY);
  v.setInt32(28, action === UP ? 0 : PRIMARY);
});

const notches = n => Math.min(0x7fff, Math.trunc(Math.max(-1, Math.min(1, n / 16)) * 0x8000));

export const scroll = (at, horizontal, vertical) => message(21, v => {
  v.setUint8(0, 3);
  position(v, 1, at);
  v.setInt16(13, notches(horizontal));
  v.setInt16(15, notches(vertical));
});

export const backOrScreenOn = action => Uint8Array.of(4, action);

export function setClipboard(string, paste) {
  const bytes = utf8(string, MAX_CLIPBOARD);
  const out = message(14 + bytes.length, v => { v.setUint8(0, 9); v.setUint8(9, paste ? 1 : 0); v.setInt32(10, bytes.length); });
  out.set(bytes, 14);
  return out;
}

export const rotate = () => Uint8Array.of(11);
