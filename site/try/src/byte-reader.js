/** Reads exact byte counts from a stream of chunks. */
export class ByteReader {
  #reader;
  #chunks = [];
  #size = 0;

  constructor(stream) { this.#reader = stream.getReader(); }

  /** Null when the stream ends first. */
  async read(length) {
    while (this.#size < length) {
      const { done, value } = await this.#reader.read();
      if (done) return null;
      if (value.length) { this.#chunks.push(value); this.#size += value.length; }
    }
    const out = new Uint8Array(length);
    let at = 0;
    while (at < length) {
      const head = this.#chunks[0];
      const take = Math.min(head.length, length - at);
      out.set(head.subarray(0, take), at);
      at += take;
      if (take === head.length) this.#chunks.shift(); else this.#chunks[0] = head.subarray(take);
    }
    this.#size -= length;
    return out;
  }
}
