import { DOWN, KEY, MOVE, UP, backOrScreenOn, keycode, scroll, setClipboard, text, touch } from './control.js';

/** Browsers report the wheel in pixels, about 100 a notch. */
const NOTCH = 100;
const PIXELS_PER_LINE = NOTCH / 3;

/** Turns the pointer over the phone's picture into touches. [frame] gives the phone's current size, {w, h}. */
export class PointerInput {
  #frame;
  /** The last position while the button is down, as a share of the picture: the phone may turn mid-drag. */
  #held = null;

  constructor(frame) { this.#frame = frame; }

  handle({ type, x, y, viewW, viewH, button, deltaX = 0, deltaY = 0 }) {
    const share = { x: x / viewW, y: y / viewH };
    const at = this.#position(share);
    if (!at) return [];
    if (type === 'wheel') return [scroll(at, deltaX / NOTCH, -deltaY / NOTCH)];
    if (type === 'down' && button === 2) return [backOrScreenOn(DOWN), backOrScreenOn(UP)];
    if (type === 'down' && button === 0) { this.#held = share; return [touch(DOWN, at)]; }
    if (!this.#held) return [];
    if (type === 'move') { this.#held = share; return [touch(MOVE, at)]; }
    if (type === 'up' && button === 0) { this.#held = null; return [touch(UP, at)]; }
    return [];
  }

  /** Lifts the finger when the real release will never come. */
  release() {
    const at = this.#held && this.#position(this.#held);
    this.#held = null;
    return at ? [touch(UP, at)] : [];
  }

  #position({ x, y }) {
    const { w, h } = this.#frame();
    if (!w || !h || !Number.isFinite(x) || !Number.isFinite(y)) return null;
    const on = (share, size) => Math.max(0, Math.min(size - 1, Math.floor(share * size)));
    return { x: on(x, w), y: on(y, h), w, h };
  }
}

const SPECIAL = {
  Enter: KEY.ENTER, Backspace: KEY.BACKSPACE, Tab: KEY.TAB, Escape: KEY.ESCAPE, Delete: KEY.DELETE,
  ArrowUp: KEY.UP, ArrowDown: KEY.DOWN, ArrowLeft: KEY.LEFT, ArrowRight: KEY.RIGHT,
  Home: KEY.MOVE_HOME, End: KEY.MOVE_END, PageUp: KEY.PAGE_UP, PageDown: KEY.PAGE_DOWN,
};
/** Reload, tabs, windows, the address bar and quit; V stays too, since the browser's paste event brings the text. */
const BROWSER_KEEPS = 'rtwnlqv';

/** Special keys and shortcuts. Letters aren't handled here: the text field turns them into text. */
export function keyMessages(event) {
  const ctrl = (event.ctrlKey || event.metaKey) && !event.altKey;
  const letter = /^[a-z]$/i.test(event.key) ? event.key.toLowerCase() : null;
  let code = SPECIAL[event.key];
  if (!code && ctrl && letter && !BROWSER_KEEPS.includes(letter)) code = KEY.A + letter.charCodeAt(0) - 97;
  if (!code) return { bytes: [], handled: false };
  const meta = (event.shiftKey ? 0x41 : 0) | (event.altKey ? 0x12 : 0) | (ctrl ? 0x3000 : 0);
  return { bytes: [keycode(event.type === 'keyup' ? UP : DOWN, code, 0, meta)], handled: true };
}

/** scrcpy can only type what is on the phone's US key map; other text is pasted. */
export function typedMessages(string) {
  if (!string) return [];
  return [/^[\x20-\x7e]*$/.test(string) ? text(string) : setClipboard(string, true)];
}

/**
 * Connects the mouse on [stage] and the keyboard in [textarea] (an invisible field over the stage) to [phone].
 * [onLeave] is called for Ctrl+Shift+X, the way out for people who use only the keyboard. Returns detach().
 */
export function attachInput(stage, textarea, phone, { onLeave }) {
  const pointer = new PointerInput(() => phone.size());
  const send = messages => { for (const bytes of messages) phone.send(bytes); };
  textarea.value = '';
  const off = new AbortController();
  const on = (target, type, listener, options) => target.addEventListener(type, listener, { signal: off.signal, ...options });

  const place = event => {
    // The picture, not the stage: the stage has a frame around it.
    const box = phone.element.getBoundingClientRect();
    return { x: event.clientX - box.left, y: event.clientY - box.top, viewW: box.width, viewH: box.height };
  };
  on(stage, 'pointerdown', event => {
    if (!event.isPrimary) return;
    event.preventDefault();
    textarea.focus({ preventScroll: true });
    stage.setPointerCapture(event.pointerId);
    send(pointer.handle({ type: 'down', button: event.button, ...place(event) }));
  });
  on(stage, 'pointermove', event => { if (event.isPrimary) send(pointer.handle({ type: 'move', ...place(event) })); });
  on(stage, 'pointerup', event => { if (event.isPrimary) send(pointer.handle({ type: 'up', button: event.button, ...place(event) })); });
  for (const type of ['pointercancel', 'lostpointercapture']) on(stage, type, () => send(pointer.release()));
  on(window, 'blur', () => send(pointer.release()));
  // The pointer capture above would let the browser take the focus back on mousedown.
  on(stage, 'mousedown', event => event.preventDefault());
  on(stage, 'contextmenu', event => event.preventDefault());
  on(stage, 'wheel', event => {
    event.preventDefault();
    const unit = event.deltaMode === WheelEvent.DOM_DELTA_LINE ? PIXELS_PER_LINE : 1;
    send(pointer.handle({ type: 'wheel', deltaX: event.deltaX * unit, deltaY: event.deltaY * unit, ...place(event) }));
  }, { passive: false });

  const takeText = () => { const typed = textarea.value; textarea.value = ''; send(typedMessages(typed)); };
  const onKey = event => {
    if (event.isComposing) return;
    if (event.type === 'keydown' && event.ctrlKey && event.shiftKey && event.key.toLowerCase() === 'x') {
      event.preventDefault();
      onLeave();
      return;
    }
    const { bytes, handled } = keyMessages(event);
    if (handled) event.preventDefault();
    send(bytes);
  };
  on(textarea, 'keydown', onKey);
  on(textarea, 'keyup', onKey);
  on(textarea, 'input', event => { if (!event.isComposing) takeText(); });
  on(textarea, 'compositionend', takeText);
  on(textarea, 'paste', event => {
    event.preventDefault();
    const pasted = event.clipboardData.getData('text/plain');
    if (pasted) send([setClipboard(pasted, true)]);
  });
  return () => {
    send(pointer.release());
    off.abort();
    // Nothing typed from here on may wait in the field for the next phone.
    textarea.value = '';
    textarea.blur();
  };
}
