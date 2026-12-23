const CLIPBOARD = 0, ACK_CLIPBOARD = 1, UHID_OUTPUT = 2;

/** What the phone sends back on the control socket. Only copied text matters here; the rest is skipped. */
export class DeviceMessageParser {
  #rest = new Uint8Array(0);

  /** The messages that [chunk] completes. */
  push(chunk) {
    const bytes = new Uint8Array(this.#rest.length + chunk.length);
    bytes.set(this.#rest);
    bytes.set(chunk, this.#rest.length);
    const view = new DataView(bytes.buffer);
    const found = [];
    let at = 0;
    while (at < bytes.length) {
      const left = bytes.length - at;
      let size;
      if (bytes[at] === CLIPBOARD) size = left < 5 ? Infinity : 5 + view.getUint32(at + 1);
      else if (bytes[at] === ACK_CLIPBOARD) size = 9;
      else if (bytes[at] === UHID_OUTPUT) size = left < 5 ? Infinity : 5 + view.getUint16(at + 3);
      else throw new Error(`Unknown device message ${bytes[at]}`);
      if (left < size) break;
      if (bytes[at] === CLIPBOARD) found.push({ type: 'clipboard', text: new TextDecoder().decode(bytes.subarray(at + 5, at + size)) });
      at += size;
    }
    this.#rest = bytes.slice(at);
    return found;
  }
}
