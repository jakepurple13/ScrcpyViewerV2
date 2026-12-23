import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import * as c from '../src/control.js';

// The same file is checked against the app's own ControlMessage.kt by WebMirrorBytesTest.
const expected = JSON.parse(readFileSync(new URL('control-bytes.json', import.meta.url)));
const middle = { x: 540, y: 1200, w: 1080, h: 2400 };
const messages = {
  keyDownShift: () => c.keycode(c.DOWN, 66, 0, 0x41),
  text: () => c.text('Hi é'),
  touchDown: () => c.touch(c.DOWN, middle),
  touchMove: () => c.touch(c.MOVE, middle),
  touchUp: () => c.touch(c.UP, middle),
  scroll: () => c.scroll(middle, 0, -1),
  backDown: () => c.backOrScreenOn(c.DOWN),
  paste: () => c.setClipboard('Hi é', true),
  rotate: () => c.rotate(),
};

test('every message the app is checked for is checked here', () => {
  assert.deepEqual(Object.keys(messages).sort(), Object.keys(expected).sort());
});

for (const [name, bytes] of Object.entries(expected)) {
  test(`${name} is what the app sends`, () => {
    assert.equal(Buffer.from(messages[name]()).toString('hex'), bytes);
  });
}

test('scrolling further than 16 notches at once is held at 16', () => {
  assert.deepEqual(c.scroll(middle, 0, 40), c.scroll(middle, 0, 16));
  assert.deepEqual(c.scroll(middle, 0, -40), c.scroll(middle, 0, -16));
});

test('clipboard text too long for one message is cut between letters', () => {
  const bytes = c.setClipboard('é'.repeat(200_000), true);
  assert.ok(bytes.length <= 1 << 18);
  assert.doesNotThrow(() => new TextDecoder('utf-8', { fatal: true }).decode(bytes.subarray(14)));
});
