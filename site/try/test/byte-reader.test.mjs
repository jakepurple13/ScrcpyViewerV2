import test from 'node:test';
import assert from 'node:assert/strict';
import { ByteReader } from '../src/byte-reader.js';

const reader = (...chunks) => new ByteReader(new ReadableStream({
  start(c) { for (const chunk of chunks) c.enqueue(Uint8Array.from(chunk)); c.close(); },
}));

test('a read can take several chunks', async () => {
  assert.deepEqual([...await reader([1], [2, 3], [4, 5]).read(4)], [1, 2, 3, 4]);
});

test('a chunk can serve several reads', async () => {
  const r = reader([1, 2, 3, 4]);
  assert.deepEqual([...await r.read(1)], [1]);
  assert.deepEqual([...await r.read(3)], [2, 3, 4]);
});

test('null when the stream ends too early', async () => {
  const r = reader([1, 2]);
  assert.equal(await r.read(3), null);
});
