import test from 'node:test';
import assert from 'node:assert/strict';
import { ByteReader } from '../src/byte-reader.js';
import { avcCodec, readVideo } from '../src/video.js';

const u32 = n => [n >>> 24, n >> 16 & 255, n >> 8 & 255, n & 255];
const H264 = u32(0x68323634);
const session = (w, h) => [0x80, 0, 0, 0, ...u32(w), ...u32(h)];
const packet = (flags, pts, data) => [flags, ...u32(0).slice(1), ...u32(pts), ...u32(data.length), ...data];
const CONFIG = [0, 0, 0, 1, 0x67, 0x64, 0x00, 0x28, 9, 0, 0, 0, 1, 0x68, 1];
const read = async bytes => {
  const seen = [];
  await readVideo(new ByteReader(new ReadableStream({ start(c) { c.enqueue(Uint8Array.from(bytes)); c.close(); } })), {
    size: (w, h) => seen.push(['size', w, h]),
    config: codec => seen.push(['config', codec]),
    chunk: ({ type, timestamp, data }) => seen.push([type, timestamp, [...data]]),
  });
  return seen;
};

test('the codec comes from the phone', () => assert.equal(avcCodec(Uint8Array.from(CONFIG)), 'avc1.640028'));

test('sizes, then pictures, with the setup put before the key picture', async () => {
  assert.deepEqual(await read([...H264, ...session(1080, 2400), ...packet(0x40, 0, CONFIG), ...packet(0x20, 5, [7, 7]), ...packet(0, 9, [8])]),
    [['size', 1080, 2400], ['config', 'avc1.640028'], ['key', 5, [...CONFIG, 7, 7]], ['delta', 9, [8]]]);
});

test('a video that is cut off ends quietly', async () => {
  assert.deepEqual(await read([...H264, ...session(10, 20), 0, 0]), [['size', 10, 20]]);
  assert.deepEqual(await read([]), []);
});

test('another codec is refused', async () => {
  await assert.rejects(read(u32(0x68323635)), error => error.code === 'video');
});
