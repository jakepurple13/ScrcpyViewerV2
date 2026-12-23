// A real phone: adb (Tango) over WebUSB, the scrcpy server, and its video through WebCodecs.
import { Adb, AdbDaemonTransport } from '@yume-chan/adb';
import { AdbDaemonWebUsbDeviceManager } from '@yume-chan/adb-daemon-webusb';
import { ByteReader } from './byte-reader.js';
import { DeviceMessageParser } from './device-messages.js';
import { installError } from './install-error.js';
import { LinkError, linkMessage } from './link.js';
import { readVideo } from './video.js';

const SERVER_PATH = '/data/local/tmp/scrcpy-server-web.jar';
const ALLOW_MS = 60_000;
const PICTURE_MS = 15_000;

const wait = ms => new Promise(ok => setTimeout(ok, ms));
const random = () => (crypto.getRandomValues(new Uint32Array(1))[0] & 0x7fffffff).toString(16).padStart(8, '0');
const quietly = async work => { try { await work(); } catch { /* it is going away anyway */ } };

/** [promise], or the LinkError [code] after [ms]. */
function within(promise, ms, code) {
  let timer;
  const late = new Promise((_, no) => { timer = setTimeout(() => no(new LinkError(code)), ms); });
  return Promise.race([promise, late]).finally(() => clearTimeout(timer));
}

/** The browser's adb key lives only as long as the page, so a borrowed computer keeps no access to the phone. */
const keys = [];
const credentialStore = {
  async generateKey() {
    const pair = await crypto.subtle.generateKey(
      { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: Uint8Array.of(1, 0, 1), hash: 'SHA-1' }, true, ['sign', 'verify']);
    const key = { buffer: new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey)), name: 'Scrcpy Vwr in the browser' };
    keys.push(key);
    return key;
  },
  iterateKeys: () => keys.values(),
};

async function openUsb(raw) {
  // Tango finds the adb interface itself, but only on phones it gets from a list.
  const manager = new AdbDaemonWebUsbDeviceManager({
    getDevices: async () => [raw],
    addEventListener: (...args) => navigator.usb.addEventListener(...args),
    removeEventListener: (...args) => navigator.usb.removeEventListener(...args),
  });
  const close = () => raw.close();
  try {
    const [device] = await manager.getDevices();
    return { serial: device.serial, connection: await device.connect(), close };
  } catch (error) {
    await quietly(close);
    throw error;
  }
}

async function openLink(raw, socket) {
  if (TEST_BUILD && socket) return (await import('./dev-socket.js')).openDevSocket(socket);
  return openUsb(raw);
}

/**
 * Connects [raw], the phone the person picked, and resolves once its picture shows. onStep("allow") while the phone
 * may be asking, then onStep("start"). Aborting [signal] lets the phone go and rejects. Rejects with a LinkError or
 * the browser's own error; see linkCode().
 */
export async function connectUsbPhone({ raw, socket, onStep, signal }) {
  const phone = new UsbPhone();
  const aborted = new Promise((_, no) => {
    const stop = () => no(new LinkError('cancelled'));
    if (signal.aborted) stop(); else signal.addEventListener('abort', stop, { once: true });
  });
  try {
    await Promise.race([phone.open({ raw, socket, onStep }), aborted, phone.broken]);
    return phone;
  } catch (error) {
    const reason = await phone.reason(error);
    phone.close();
    throw reason;
  }
}

class UsbPhone {
  name = 'Phone';
  element = document.createElement('canvas');
  on = {};

  #size = { w: 0, h: 0 };
  #link = null;
  #adb = null;
  #process = null;
  #control = null;
  #sockets = [];
  #decoder = null;
  #log = '';
  #closed = false;
  #gone = false;
  #shown;
  #break;
  #unwatch = () => {};
  #firstPicture = new Promise(ok => { this.#shown = ok; });
  /** Rejects when the connection ends by itself. Tango leaves what it was waiting for hanging when the cable comes out. */
  broken = new Promise((_, no) => { this.#break = no; });

  constructor() {
    this.element.setAttribute('role', 'img');
    this.broken.catch(() => {});
  }

  size() { return this.#size; }

  async open({ raw, socket, onStep }) {
    const server = fetch('try/scrcpy-server').then(async response => {
      if (!response.ok) throw new LinkError('server', `scrcpy-server: HTTP ${response.status}`);
      return new Uint8Array(await response.arrayBuffer());
    });
    server.catch(() => {});
    if (raw) {
      const unplugged = event => { if (event.device === raw) { this.#gone = true; this.#end('gone'); } };
      navigator.usb.addEventListener('disconnect', unplugged);
      this.#unwatch = () => navigator.usb.removeEventListener('disconnect', unplugged);
    }
    onStep('allow');
    const link = await openLink(raw, socket);
    // Cancel may have come while the phone was being opened.
    if (this.#closed) { await quietly(link.close); throw new LinkError('cancelled'); }
    this.#link = link;
    const transport = await within(AdbDaemonTransport.authenticate({ serial: link.serial, connection: link.connection, credentialStore }), ALLOW_MS, 'refused');
    this.#adb = new Adb(transport);
    const gone = () => { this.#gone = true; this.#end('gone'); };
    this.#adb.disconnected.then(gone, gone);
    this.#check();
    onStep('start');
    const jar = await server;
    await this.#push(SERVER_PATH, new Blob([jar]));
    this.#check();
    await this.#start();
    await within(this.#firstPicture, PICTURE_MS, 'server');
  }

  /** Why open() failed: an unplugged phone shows up as many different errors, often before it is reported gone. */
  async reason(error) {
    if (error instanceof LinkError && error.code !== 'server') return error;
    // The browser says NotFoundError for a phone that was picked and is no longer there.
    if (!this.#link) return error?.name === 'NotFoundError' ? new LinkError('gone') : error;
    // Until the phone lets us in, nothing but a lost connection fails.
    if (!this.#adb) return new LinkError('gone');
    await Promise.race([this.broken.catch(() => {}), wait(300)]);
    if (this.#gone) return new LinkError('gone');
    return error instanceof LinkError ? error : new LinkError('server', String(error));
  }

  /** Stops open() between its steps once the phone was closed. */
  #check() { if (this.#closed) throw new LinkError(this.#gone ? 'gone' : 'cancelled'); }

  async #push(filename, blob, onProgress = () => {}) {
    const sync = await this.#adb.sync();
    let sent = 0;
    try {
      const count = new TransformStream({
        transform(chunk, c) { sent += chunk.length; onProgress(sent / blob.size); c.enqueue(chunk); },
      });
      await sync.write({ filename, file: blob.stream().pipeThrough(count) });
    } finally { await sync.dispose(); }
  }

  async #start() {
    const scid = random();
    this.#process = await this.#adb.subprocess.noneProtocol.spawn([
      `CLASSPATH=${SERVER_PATH}`, 'app_process', '/', 'com.genymobile.scrcpy.Server', SERVER_VERSION,
      `scid=${scid}`, 'log_level=info', 'tunnel_forward=true', 'audio=false',
      'send_frame_meta=true', 'send_device_meta=true', 'send_stream_meta=true',
    ]);
    this.#check();
    this.#readLog();
    // No `adb forward` is needed: this connection opens the server's socket by name.
    const name = `localabstract:scrcpy_${scid}`;
    const video = await this.#firstSocket(name);
    const control = await this.#adb.createSocket(name);
    this.#sockets.push(control);
    this.#control = control.writable.getWriter();
    this.#readMessages(control.readable);
    const model = await video.read(64);
    if (!model) throw new LinkError('server', this.#log);
    this.name = new TextDecoder().decode(model.subarray(0, model.indexOf(0))) || 'Phone';
    this.element.setAttribute('aria-label', `${this.name}'s screen`);
    this.#watch(video);
  }

  /** The server needs a moment to listen; its first socket starts with one dummy byte. */
  async #firstSocket(name) {
    for (let i = 0; i < 100; i++) {
      this.#check();
      try {
        const socket = await this.#adb.createSocket(name);
        const reader = new ByteReader(socket.readable);
        if (await reader.read(1)) { this.#sockets.push(socket); return reader; }
      } catch { /* not listening yet */ }
      await wait(100);
    }
    throw new LinkError('server', this.#log);
  }

  async #readLog() {
    const text = new TextDecoder();
    await quietly(async () => { for await (const chunk of this.#process.output) this.#log = (this.#log + text.decode(chunk, { stream: true })).slice(-4000); });
  }

  /** Read to the end even though little of it matters: an unread adb socket stalls all the others. */
  async #readMessages(stream) {
    const parser = new DeviceMessageParser();
    let readable = true;
    await quietly(async () => {
      for await (const chunk of stream) {
        if (!readable) continue;
        try { for (const { text } of parser.push(chunk)) this.on.copied?.(text); } catch (error) { readable = false; console.warn(error); }
      }
    });
  }

  async #watch(video) {
    const picture = this.element.getContext('2d');
    const show = frame => {
      const { displayWidth: w, displayHeight: h } = frame;
      const turned = this.element.width !== w || this.element.height !== h;
      if (turned) { this.element.width = w; this.element.height = h; }
      picture.drawImage(frame, 0, 0);
      frame.close();
      this.#shown();
      if (turned) this.on.size?.();
    };
    try {
      await readVideo(video, {
        size: (w, h) => { this.#size = { w, h }; },
        config: codec => {
          this.#decoder ??= new VideoDecoder({ output: show, error: error => { console.warn(error); this.#end('video'); } });
          this.#decoder.configure({ codec, optimizeForLatency: true });
        },
        chunk: data => { if (this.#decoder?.state === 'configured') this.#decoder.decode(new EncodedVideoChunk(data)); },
      });
    } catch (error) {
      if (error.code === 'video' || error.name === 'NotSupportedError') { this.#end('video'); return; }
    }
    // When the cable comes out, the video often ends just before the phone is reported gone.
    await wait(300);
    if (!this.#closed) console.warn('The mirror ended.', this.#log);
    this.#end('server');
  }

  #end(code) {
    if (this.#closed) return;
    this.close();
    this.#break(new LinkError(code, this.#log || code));
    this.on.ended?.(code === 'server' ? 'The mirror stopped. Connect again to go on.' : linkMessage(code));
  }

  send(bytes) { if (!this.#closed) this.#control?.write(bytes).catch(() => {}); }

  screenshot() { return new Promise((ok, no) => this.element.toBlob(blob => blob ? ok(blob) : no(new Error('There is no picture yet.')), 'image/png')); }

  async install(file, onProgress) {
    const path = `/data/local/tmp/scrcpy-vwr-web-${random()}.apk`;
    const run = command => this.#adb.subprocess.noneProtocol.spawnWaitText(command);
    try {
      await this.#push(path, file, onProgress);
      const error = installError(await run(['pm', 'install', '-r', path]));
      if (error) throw new Error(error);
    } finally { await quietly(() => run(['rm', '-f', path])); }
  }

  close() {
    if (this.#closed) return;
    this.#closed = true;
    this.#unwatch();
    if (this.#decoder && this.#decoder.state !== 'closed') this.#decoder.close();
    const all = async () => {
      for (const socket of this.#sockets) quietly(() => socket.close());
      if (this.#process) await quietly(() => this.#process.kill());
      if (this.#adb) await quietly(() => this.#adb.close());
    };
    // The phone may be gone, or never have answered: then only letting the USB device go works.
    Promise.race([all(), wait(1000)]).finally(() => { if (this.#link) quietly(this.#link.close); });
  }
}
