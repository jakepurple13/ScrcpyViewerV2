// Only in test builds: adb over a WebSocket to an emulator (site/test/try.cjs), shaped like Tango's USB connection.
import { AdbPacketHeader, AdbPacketSerializeStream } from '@yume-chan/adb';
import { MaybeConsumable, ReadableStream, pipeFrom } from '@yume-chan/stream-extra';
import { ByteReader } from './byte-reader.js';

export async function openDevSocket(url) {
  const ws = new WebSocket(url);
  ws.binaryType = 'arraybuffer';
  await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = () => no(new Error(`Can't reach ${url}`)); });
  const bytes = new ByteReader(new ReadableStream({
    start(c) {
      ws.onmessage = event => c.enqueue(new Uint8Array(event.data));
      ws.onclose = () => { try { c.close(); } catch { /* already closed */ } };
    },
  }));
  const readable = new ReadableStream({
    async pull(c) {
      const head = await bytes.read(24);
      if (!head) { c.close(); return; }
      let at = 0;
      const packet = AdbPacketHeader.deserialize({
        get position() { return at; },
        readExactly(n) { const part = head.slice(at, at + n); at += n; return part; },
      });
      packet.payload = await bytes.read(packet.payloadLength);
      if (packet.payload) c.enqueue(packet); else c.close();
    },
    cancel() { ws.close(); },
  }, { highWaterMark: 0 });
  const writable = pipeFrom(new MaybeConsumable.WritableStream({
    // Tango's USB connection drops what is written after it closed, too.
    write(chunk) { if (ws.readyState === WebSocket.OPEN) ws.send(chunk.slice()); },
    close() { ws.close(); },
  }), new AdbPacketSerializeStream());
  return { serial: 'dev-socket', connection: { readable, writable }, close: () => ws.close() };
}
