import test from 'node:test';
import assert from 'node:assert/strict';
import { DeviceMessageParser } from '../src/device-messages.js';

const clipboard = text => { const t = Buffer.from(text), b = Buffer.alloc(5 + t.length); b.writeUInt32BE(t.length, 1); t.copy(b, 5); return b; };
const ack = Buffer.from([1, 0, 0, 0, 0, 0, 0, 0, 7]);
const uhid = Buffer.from([2, 0, 1, 0, 2, 9, 9]);

test('copied text arrives whole wherever the bytes are split', () => {
  const all = clipboard('code é 1234');
  for (let i = 0; i <= all.length; i++) {
    const p = new DeviceMessageParser();
    assert.deepEqual([...p.push(all.subarray(0, i)), ...p.push(all.subarray(i))], [{ type: 'clipboard', text: 'code é 1234' }], `split at ${i}`);
  }
});

test('other messages are skipped', () => {
  assert.deepEqual(new DeviceMessageParser().push(Buffer.concat([ack, uhid, clipboard('a'), ack, clipboard('b')])),
    [{ type: 'clipboard', text: 'a' }, { type: 'clipboard', text: 'b' }]);
});

test('an unknown message is an error, since what follows it can not be read', () => {
  assert.throws(() => new DeviceMessageParser().push(Buffer.from([9])), /Unknown device message 9/);
});
