import test from 'node:test';
import assert from 'node:assert/strict';
import * as c from '../src/control.js';
import { PointerInput, keyMessages, typedMessages } from '../src/input.js';

const portrait = { w: 1080, h: 2400 }, landscape = { w: 2400, h: 1080 };
const view = { viewW: 270, viewH: 600 };
const input = (frame = portrait) => new PointerInput(() => frame);
const at = (x, y, frame = portrait) => ({ x, y, ...frame });

test('a click in the middle of the picture is the middle of the phone', () => {
  const i = input();
  assert.deepEqual(i.handle({ type: 'down', x: 135, y: 300, button: 0, ...view }), [c.touch(c.DOWN, at(540, 1200))]);
  assert.deepEqual(i.handle({ type: 'up', x: 135, y: 300, button: 0, ...view }), [c.touch(c.UP, at(540, 1200))]);
});

test('a drag past the edge stays on the phone', () => {
  const i = input();
  i.handle({ type: 'down', x: 135, y: 300, button: 0, ...view });
  assert.deepEqual(i.handle({ type: 'move', x: 400, y: 900, ...view }), [c.touch(c.MOVE, at(1079, 2399))]);
  assert.deepEqual(i.handle({ type: 'move', x: -5, y: -5, ...view }), [c.touch(c.MOVE, at(0, 0))]);
});

test('moving without a button sends nothing', () => {
  assert.deepEqual(input().handle({ type: 'move', x: 1, y: 1, ...view }), []);
});

test('the right button is Back', () => {
  const i = input();
  assert.deepEqual(i.handle({ type: 'down', x: 1, y: 1, button: 2, ...view }), [c.backOrScreenOn(c.DOWN), c.backOrScreenOn(c.UP)]);
  assert.deepEqual(i.handle({ type: 'up', x: 1, y: 1, button: 2, ...view }), []);
});

test('a drag that is cut off lifts the finger once, where it was', () => {
  const i = input();
  assert.deepEqual(i.release(), []);
  i.handle({ type: 'down', x: 135, y: 300, button: 0, ...view });
  i.handle({ type: 'move', x: 27, y: 60, ...view });
  assert.deepEqual(i.release(), [c.touch(c.UP, at(108, 240))]);
  assert.deepEqual(i.release(), []);
});

test('a drag goes on in the new shape when the phone turns', () => {
  let frame = portrait;
  const i = new PointerInput(() => frame);
  i.handle({ type: 'down', x: 135, y: 300, button: 0, ...view });
  frame = landscape;
  assert.deepEqual(i.handle({ type: 'move', x: 300, y: 135, viewW: 600, viewH: 270 }), [c.touch(c.MOVE, at(1200, 540, landscape))]);
  frame = portrait;
  assert.deepEqual(i.release(), [c.touch(c.UP, at(540, 1200))]);
});

test('nothing is sent before the first picture', () => {
  assert.deepEqual(input({ w: 0, h: 0 }).handle({ type: 'down', x: 1, y: 1, button: 0, ...view }), []);
});

test('one wheel notch down scrolls one notch down', () => {
  assert.deepEqual(input().handle({ type: 'wheel', x: 135, y: 300, deltaX: 0, deltaY: 100, ...view }), [c.scroll(at(540, 1200), 0, -1)]);
});

const key = (key, more = {}) => ({ type: 'keydown', key, repeat: false, shiftKey: false, ctrlKey: false, metaKey: false, altKey: false, ...more });
const sends = (event, ...bytes) => assert.deepEqual(keyMessages(event), { bytes, handled: true });
const leaves = event => assert.deepEqual(keyMessages(event), { bytes: [], handled: false });

test('keys that type nothing go as keys, down and up', () => {
  const codes = { Enter: 66, Backspace: 67, Tab: 61, Escape: 111, ArrowUp: 19, ArrowDown: 20, ArrowLeft: 21, ArrowRight: 22,
    Delete: 112, Home: 122, End: 123, PageUp: 92, PageDown: 93 };
  for (const [name, code] of Object.entries(codes)) {
    sends(key(name), c.keycode(c.DOWN, code));
    sends(key(name, { type: 'keyup' }), c.keycode(c.UP, code));
  }
  sends(key('ArrowLeft', { shiftKey: true }), c.keycode(c.DOWN, 21, 0, 0x41));
});

test('Cmd and Ctrl shortcuts reach the phone as Ctrl', () => {
  sends(key('c', { metaKey: true }), c.keycode(c.DOWN, 31, 0, 0x3000));
  sends(key('c', { ctrlKey: true }), c.keycode(c.DOWN, 31, 0, 0x3000));
  sends(key('Z', { ctrlKey: true, shiftKey: true }), c.keycode(c.DOWN, 54, 0, 0x3041));
});

test("the browser keeps its own shortcuts, and paste", () => {
  for (const letter of ['r', 't', 'w', 'n', 'l', 'q', 'v', 'R']) {
    leaves(key(letter, { metaKey: true }));
    leaves(key(letter, { ctrlKey: true }));
  }
});

test('letters are left to the text field, also with AltGr', () => {
  leaves(key('a'));
  leaves(key('é'));
  leaves(key('@', { ctrlKey: true, altKey: true }));
});

test('plain text is typed, anything else is pasted', () => {
  assert.deepEqual(typedMessages('Hi'), [c.text('Hi')]);
  assert.deepEqual(typedMessages('é'), [c.setClipboard('é', true)]);
  assert.deepEqual(typedMessages('👍'), [c.setClipboard('👍', true)]);
  assert.deepEqual(typedMessages(''), []);
});
