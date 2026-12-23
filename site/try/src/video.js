import { LinkError } from './link.js';

const H264 = 0x68323634;
const SESSION = 0x80, CONFIG = 0x40, KEY = 0x20;

/** `avc1.PPCCLL` from the SPS of an Annex B config packet. */
export function avcCodec(config) {
  for (let i = 0; i + 6 < config.length; i++) {
    if (config[i] === 0 && config[i + 1] === 0 && config[i + 2] === 1 && (config[i + 3] & 0x1f) === 7) {
      return `avc1.${[...config.subarray(i + 4, i + 7)].map(b => b.toString(16).padStart(2, '0')).join('')}`;
    }
  }
  throw new LinkError('video', 'No SPS in the video config packet');
}

/**
 * Reads scrcpy's video socket until it ends: size(w, h) when the picture's size changes, config(codec) before a key
 * picture that starts with new settings, and chunk({type, timestamp, data}) for each picture.
 */
export async function readVideo(reader, { size, config, chunk }) {
  const codec = await reader.read(4);
  if (!codec) return;
  if (new DataView(codec.buffer).getUint32(0) !== H264) throw new LinkError('video', 'Not H.264');
  let settings = null;
  for (;;) {
    const head = await reader.read(12);
    if (!head) return;
    const view = new DataView(head.buffer), flags = head[0];
    if (flags & SESSION) { size(view.getUint32(4), view.getUint32(8)); continue; }
    let data = await reader.read(view.getUint32(8));
    if (!data) return;
    if (flags & CONFIG) { settings = data; continue; }
    if (settings) {
      config(avcCodec(settings));
      const whole = new Uint8Array(settings.length + data.length);
      whole.set(settings);
      whole.set(data, settings.length);
      data = whole;
      settings = null;
    }
    chunk({ type: flags & KEY ? 'key' : 'delta', timestamp: Number(view.getBigUint64(0) & 0x1fffffffffffffffn), data });
  }
}
