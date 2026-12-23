import { DOWN, KEY, MOVE, UP } from './control.js';

const SHORT = 1080, LONG = 2340;
const FONT = '"Roboto Flex", Roboto, system-ui, sans-serif';
const INK = '#16201F', SOFT = '#5B6766', PAPER = '#F7FAF9', TEAL = '#006A6A', LINE = '#DFE9E8';
const ICONS = { Photos: '#F2C14E', Maps: '#5BBA6F', Chat: '#4D8FD6', Music: '#D9576C', Mail: '#FFFFFF', Clock: '#263B52', Files: '#7AD0CF', Settings: '#8B9796' };
const GLYPHS = {
  Photos: 'M4 18l5-7 4 5 3-3 4 5zM16 8h.01', Maps: 'M12 21s6-6 6-11a6 6 0 10-12 0c0 5 6 11 6 11zM12 11h.01', Chat: 'M4 5h16v11H10l-4 4v-4H4z',
  Music: 'M9 18V6l10-2v12M6.500 18h.01M16.500 16h.01', Mail: 'M4 6h16v12H4zM4 7l8 6 8-6', Clock: 'M12 7v5l3 2M12 3a9 9 0 100 18 9 9 0 000-18',
  Files: 'M4 6h6l2 2h8v11H4z', Settings: 'M5 8h9M18 8h1M5 16h2M11 16h8M16 6v4M9 14v4',
};
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const keyboard = new Set(['Chat']);

/**
 * A drawn phone for people without one at hand. It reads the same messages as a real phone, so everything on the page
 * works on it. Coordinates are phone pixels.
 */
export class SamplePhone {
  name = 'Sample phone';
  element = document.createElement('canvas');
  on = {};
  /** "home", "recents", or the open app's name. */
  screen = 'home';
  draft = '';
  chat = ['Are you coming tonight?', 'Yes! Around eight.', 'Great, see you there.'];
  touching = false;

  #landscape = false;
  #recent = [];
  #installed = [];
  #from = null;       // what the opening screen covers, or the closing one uncovers
  #motion = 1;        // 0 to 1 while a screen opens or closes
  #closing = false;
  #scroll = 0;
  #drag = null;
  #switches = [true, false, true, true, false, true, false, true];
  #playing = false;
  #frame = 0;
  #clock = setInterval(() => this.#draw(), 10_000);
  #closed = false;

  constructor() {
    this.element.setAttribute('role', 'img');
    this.element.setAttribute('aria-label', 'Sample phone');
    this.#resize();
    document.fonts?.ready.then(() => this.#draw());
  }

  size() { return this.#landscape ? { w: LONG, h: SHORT } : { w: SHORT, h: LONG }; }

  send(bytes) {
    if (this.#closed) return;
    const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
    const type = bytes[0];
    if (type === 0 && bytes[1] === DOWN) this.#key(view.getInt32(2));
    else if (type === 1) this.#type(new TextDecoder().decode(bytes.subarray(5)));
    else if (type === 2) this.#touch(bytes[1], view.getInt32(10), view.getInt32(14));
    else if (type === 3) this.#scrollBy(-view.getInt16(15) / 2048 * 160);
    else if (type === 4 && bytes[1] === DOWN) this.#back();
    else if (type === 9) this.#type(new TextDecoder().decode(bytes.subarray(14)));
    else if (type === 11) { this.#landscape = !this.#landscape; this.#scroll = 0; this.#resize(); this.on.size?.(); }
  }

  screenshot() { return new Promise((ok, no) => this.element.toBlob(blob => blob ? ok(blob) : no(new Error('No picture')), 'image/png')); }

  /** Only pretends: a made-up app appears on the home screen and opens. */
  async install(file, onProgress) {
    for (let i = 1; i <= 12 && !this.#closed; i++) { await new Promise(r => setTimeout(r, 80)); onProgress(i / 12); }
    const name = file.name.replace(/\.apk$/i, '').slice(0, 14) || 'App';
    if (!this.#apps().includes(name)) this.#installed = [name];
    this.#open(name);
  }

  close() { this.#closed = true; clearInterval(this.#clock); cancelAnimationFrame(this.#frame); }

  /** The middle of an app's icon on the home screen, as a share of the picture (for site/test/try.cjs). */
  iconAt(name) {
    const { w, h } = this.size(), icon = this.#icons().find(i => i.name === name);
    return { x: (icon.x + icon.size / 2) / w, y: (icon.y + icon.size / 2) / h };
  }

  // ---- What the messages do

  #key(code) {
    if (code === KEY.HOME) this.#home();
    else if (code === KEY.BACK || code === KEY.ESCAPE) this.#back();
    else if (code === KEY.APP_SWITCH) this.#go('recents');
    else if (code === KEY.BACKSPACE && this.screen === 'Chat') { this.draft = [...this.draft].slice(0, -1).join(''); this.#draw(); }
    else if (code === KEY.ENTER && this.screen === 'Chat' && this.draft.trim()) { this.chat = [...this.chat, this.draft].slice(-7); this.draft = ''; this.#draw(); }
    else if (code === KEY.DOWN) this.#scrollBy(200);
    else if (code === KEY.UP) this.#scrollBy(-200);
  }

  #type(text) { if (keyboard.has(this.screen)) { this.draft = (this.draft + text).slice(0, 200); this.#draw(); } }

  #touch(action, x, y) {
    if (action === DOWN) { this.touching = true; this.#drag = { x, y, lastY: y, moved: false }; return; }
    if (!this.#drag) return;
    if (action === MOVE) {
      if (Math.hypot(x - this.#drag.x, y - this.#drag.y) > 24) this.#drag.moved = true;
      if (this.#drag.moved) this.#scrollBy(this.#drag.lastY - y);
      this.#drag.lastY = y;
    } else if (action === UP) {
      const { moved } = this.#drag;
      this.touching = false;
      this.#drag = null;
      if (!moved) this.#tap(x, y);
    }
  }

  #tap(x, y) {
    if (this.screen === 'home') {
      const icon = this.#icons().find(i => x > i.x - 40 && x < i.x + i.size + 40 && y > i.y - 30 && y < i.y + i.size + 70);
      if (icon) this.#open(icon.name);
    } else if (this.screen === 'recents') {
      const card = this.#cards().find(c => x > c.x && x < c.x + c.w && y > c.y && y < c.y + c.h);
      if (card) this.#open(card.name); else this.#home();
    } else if (this.screen === 'Settings') {
      const row = Math.floor((y + this.#scroll - 400) / 190);
      if (row >= 0 && row < this.#switches.length) { this.#switches[row] = !this.#switches[row]; this.#draw(); }
    } else if (this.screen === 'Music') { this.#playing = !this.#playing; this.#draw(); }
  }

  #scrollBy(amount) {
    const rows = { Photos: 8, Mail: 10, Files: 10, Settings: 8 }[this.screen];
    if (!rows) return;
    const tall = this.screen === 'Photos' ? 400 + rows * this.size().w / 3 : 460 + rows * 190;
    this.#scroll = Math.max(0, Math.min(Math.max(0, tall - this.size().h), this.#scroll + amount));
    this.#draw();
  }

  #apps() { return [...Object.keys(ICONS), ...this.#installed]; }
  #open(name) { this.#recent = [name, ...this.#recent.filter(n => n !== name)].slice(0, 3); this.#go(name); }
  #home() { if (this.screen !== 'home') this.#go('home'); }
  #back() { this.#home(); }

  #go(screen) {
    if (screen === this.screen) return;
    this.#from = this.screen;
    this.#closing = screen === 'home';
    this.screen = screen;
    this.#scroll = 0;
    this.#animate();
  }

  #animate() {
    cancelAnimationFrame(this.#frame);
    if (reduced.matches) { this.#motion = 1; this.#draw(); return; }
    const began = performance.now();
    const step = now => {
      const t = Math.min(1, Math.max(0, now - began) / 260);
      this.#motion = 1 - (1 - t) ** 3;
      this.#draw();
      if (t < 1) this.#frame = requestAnimationFrame(step);
    };
    this.#motion = 0;
    this.#frame = requestAnimationFrame(step);
  }

  // ---- Drawing

  #resize() { const { w, h } = this.size(); this.element.width = w; this.element.height = h; this.#draw(); }

  #icons() {
    const { w, h } = this.size(), columns = this.#landscape ? 8 : 4, size = 170;
    const gap = (w - 120 - columns * size) / (columns - 1), top = this.#landscape ? h * .5 : h * .42;
    return this.#apps().map((name, i) => ({ name, size, x: 60 + (i % columns) * (size + gap), y: top + Math.floor(i / columns) * 290 }));
  }

  #cards() {
    const { w, h } = this.size();
    return this.#recent.map((name, i) => this.#landscape
      ? { name, x: 120 + i * (w - 240) / 3, y: 200, w: (w - 240) / 3 - 40, h: h - 340 }
      : { name, x: 140, y: 300 + i * (h - 460) / 3, w: w - 280, h: (h - 460) / 3 - 50 });
  }

  #draw() {
    const c = this.element.getContext('2d'), { w, h } = this.size();
    const upper = this.#closing ? this.#from : this.screen, lower = this.#closing ? this.screen : this.#from;
    const shown = this.#closing ? 1 - this.#motion : this.#motion;
    c.save();
    if (shown < 1 || upper === 'home') this.#paint(c, w, h, shown < 1 ? lower ?? 'home' : 'home');
    if (upper !== 'home' && shown > 0) {
      c.globalAlpha = Math.min(1, shown * 1.6);
      const scale = .7 + .3 * shown;
      c.translate(w * (1 - scale) / 2, h * (1 - scale) / 2);
      c.scale(scale, scale);
      if (shown < 1) { c.beginPath(); c.roundRect(0, 0, w, h, 90 * (1 - shown)); c.clip(); }
      this.#paint(c, w, h, upper);
    }
    c.restore();
  }

  #paint(c, w, h, screen) {
    if (screen === 'home' || screen === 'recents') {
      const sky = c.createLinearGradient(0, 0, w * .4, h);
      sky.addColorStop(0, '#17686B'); sky.addColorStop(1, '#E39A6C');
      c.fillStyle = sky; c.fillRect(0, 0, w, h);
      if (screen === 'recents') this.#paintRecents(c, w); else this.#paintHome(c, w, h);
    } else {
      c.fillStyle = PAPER; c.fillRect(0, 0, w, h);
      c.save(); c.translate(0, -this.#scroll); this.#paintApp(c, w, h, screen); c.restore();
      c.fillStyle = PAPER; c.fillRect(0, 0, w, 330);
      write(c, screen, 70, 270, 84, INK, 650);
    }
    const light = screen === 'home' || screen === 'recents';
    write(c, time(), 70, 92, 44, light ? '#FFFFFF' : INK, 600);
    c.fillStyle = light ? '#FFFFFF' : INK;
    box(c, w - 150, 58, 72, 36, 10); box(c, w - 74, 68, 8, 16, 3);
  }

  #paintHome(c, w, h) {
    write(c, time(), w / 2, this.#landscape ? h * .32 : h * .25, 210, '#FFFFFF', 400, 'center');
    write(c, new Date().toLocaleDateString('en', { weekday: 'long', month: 'long', day: 'numeric' }), w / 2, this.#landscape ? h * .41 : h * .29, 52, '#FFFFFF', 500, 'center');
    for (const icon of this.#icons()) {
      this.#paintIcon(c, icon.name, icon.x, icon.y, icon.size);
      write(c, icon.name, icon.x + icon.size / 2, icon.y + icon.size + 58, 40, '#FFFFFF', 500, 'center');
    }
  }

  #paintIcon(c, name, x, y, size) {
    c.fillStyle = ICONS[name] ?? TEAL; box(c, x, y, size, size, size * .32);
    c.save(); c.translate(x + size * .2, y + size * .2); c.scale(size * .025, size * .025);
    c.lineWidth = 2; c.lineCap = c.lineJoin = 'round'; c.strokeStyle = name === 'Mail' ? '#D9576C' : '#FFFFFF';
    c.stroke(new Path2D(GLYPHS[name] ?? 'M12 4l8 4.500v7L12 20l-8-4.500v-7zM12 12l8-3.500M12 12v8M12 12L4 8.500')); c.restore();
  }

  #paintRecents(c, w) {
    if (!this.#recent.length) write(c, 'No recent apps', w / 2, 500, 56, '#FFFFFF', 500, 'center');
    for (const card of this.#cards()) {
      c.fillStyle = PAPER; box(c, card.x, card.y, card.w, card.h, 48);
      this.#paintIcon(c, card.name, card.x + 44, card.y + 44, 110);
      write(c, card.name, card.x + 190, card.y + 118, 56, INK, 600);
      c.fillStyle = LINE;
      for (let y = card.y + 210; y < card.y + card.h - 70; y += 90) box(c, card.x + 44, y, card.w - 88, 50, 20);
    }
  }

  #paintApp(c, w, h, name) {
    if (name === 'Photos') {
      const side = w / 3;
      for (let i = 0; i < 24; i++) {
        const x = (i % 3) * side + 6, y = 350 + Math.floor(i / 3) * side, hue = i * 47 % 360;
        c.save(); c.beginPath(); c.roundRect(x, y, side - 12, side - 12, 26); c.clip();
        c.fillStyle = `hsl(${hue} 60% 78%)`; c.fillRect(x, y, side, side);
        c.fillStyle = '#FFFFFFCC'; c.beginPath(); c.arc(x + side * .7, y + side * .28, side * .09, 0, 7); c.fill();
        c.fillStyle = `hsl(${hue + 30} 45% 48%)`; c.beginPath(); c.moveTo(x, y + side); c.lineTo(x + side * .35, y + side * .42); c.lineTo(x + side * .62, y + side * .78); c.lineTo(x + side * .8, y + side * .58); c.lineTo(x + side, y + side); c.fill(); c.restore();
      }
    } else if (name === 'Maps') {
      c.fillStyle = '#E4EFE2'; c.fillRect(0, 330, w, h);
      c.fillStyle = '#A9D4E8'; c.beginPath(); c.moveTo(0, h * .7); c.bezierCurveTo(w * .4, h * .6, w * .6, h * .95, w, h * .8); c.lineTo(w, h); c.lineTo(0, h); c.fill();
      c.strokeStyle = '#FFFFFF'; c.lineWidth = 44; c.beginPath();
      c.moveTo(w * .2, 330); c.lineTo(w * .3, h); c.moveTo(0, h * .4); c.lineTo(w, h * .3); c.moveTo(w * .75, 330); c.lineTo(w * .6, h); c.moveTo(0, h * .58); c.lineTo(w, h * .52); c.stroke();
      c.fillStyle = '#D9576C'; c.beginPath(); c.arc(w * .5, h * .45, 60, Math.PI * .85, Math.PI * .15); c.lineTo(w * .5, h * .45 + 130); c.fill();
      c.fillStyle = '#FFFFFF'; c.beginPath(); c.arc(w * .5, h * .45, 22, 0, 7); c.fill();
    } else if (name === 'Chat') {
      const field = h - 200, step = 150, first = Math.max(0, this.chat.length - Math.floor((field - 380) / step));
      this.chat.slice(first).forEach((said, i) => {
        const mine = (i + first) % 2 === 1 || i + first > 2;
        c.font = `400 46px ${FONT}`;
        const text = fit(c, said, w * .7), wide = c.measureText(text).width + 88, x = mine ? w - 60 - wide : 60;
        c.fillStyle = mine ? TEAL : LINE; box(c, x, 380 + i * step, wide, 116, 54);
        write(c, text, x + 44, 380 + i * step + 74, 46, mine ? '#FFFFFF' : INK);
      });
      c.fillStyle = LINE; box(c, 60, field, w - 120, 130, 65);
      write(c, this.draft ? `${tail(c, this.draft, w - 260)}|` : 'Type a message', 110, field + 82, 46, this.draft ? INK : SOFT);
    } else if (name === 'Music') {
      const side = Math.min(w - 280, h * .4), x = this.#landscape ? 140 : (w - side) / 2;
      const art = c.createLinearGradient(x, 400, x + side, 400 + side); art.addColorStop(0, '#D9576C'); art.addColorStop(1, '#F2C14E');
      c.fillStyle = art; box(c, x, 400, side, side, 60);
      const left = this.#landscape ? x + side + 100 : x, top = this.#landscape ? 520 : 400 + side + 130;
      write(c, 'Evening walk', left, top, 72, INK, 600); write(c, 'Sample artist', left, top + 76, 48, SOFT);
      c.fillStyle = LINE; box(c, left, top + 140, side, 14, 7); c.fillStyle = TEAL; box(c, left, top + 140, side * .4, 14, 7);
      c.beginPath(); c.arc(left + side / 2, top + 310, 96, 0, 7); c.fill(); c.fillStyle = '#FFFFFF';
      if (this.#playing) { box(c, left + side / 2 - 36, top + 266, 26, 88, 8); box(c, left + side / 2 + 10, top + 266, 26, 88, 8); }
      else { c.beginPath(); c.moveTo(left + side / 2 - 26, top + 262); c.lineTo(left + side / 2 + 48, top + 310); c.lineTo(left + side / 2 - 26, top + 358); c.fill(); }
    } else if (name === 'Clock') {
      const now = new Date(), x = w / 2, r = Math.min(w, h - 400) * .36, y = this.#landscape ? 360 + r : h * .45;
      c.fillStyle = '#263B52'; c.beginPath(); c.arc(x, y, r, 0, 7); c.fill();
      c.lineCap = 'round'; c.strokeStyle = '#FFFFFF';
      for (const [turn, long, thick] of [[(now.getHours() % 12 + now.getMinutes() / 60) / 12, .5, 26], [now.getMinutes() / 60, .78, 16]]) {
        c.lineWidth = thick; c.beginPath(); c.moveTo(x, y); c.lineTo(x + Math.sin(turn * 2 * Math.PI) * r * long, y - Math.cos(turn * 2 * Math.PI) * r * long); c.stroke();
      }
    } else if (ICONS[name]) {
      const rows = {
        Mail: ['Weekend plans', 'Your order is on its way', 'Photos from Sunday', 'Meeting notes', 'Tickets for Friday', 'Recipe you asked for', 'Library reminder', 'Garden club', 'New timetable', 'Thank you!'],
        Files: ['Camera', 'Documents', 'Downloads', 'Music', 'Recordings', 'Screenshots', 'budget.xlsx', 'map.pdf', 'notes.txt', 'trip.mp4'],
        Settings: ['Wi-Fi', 'Bluetooth', 'Dark theme', 'Rotate the screen', 'Do not disturb', 'Location', 'Battery saver', 'USB debugging'],
      }[name];
      rows.forEach((row, i) => {
        const y = 400 + i * 190;
        c.fillStyle = `hsl(${i * 53 % 360} 40% 72%)`; c.beginPath(); c.arc(120, y + 80, 50, 0, 7); c.fill();
        write(c, row, 210, y + 96, 50, INK, 500);
        c.fillStyle = LINE; c.fillRect(210, y + 186, w - 280, 3);
        if (name !== 'Settings') return;
        const on = this.#switches[i];
        c.fillStyle = on ? TEAL : '#B8C4C3'; box(c, w - 210, y + 46, 140, 72, 36);
        c.fillStyle = '#FFFFFF'; c.beginPath(); c.arc(on ? w - 106 : w - 174, y + 82, 28, 0, 7); c.fill();
      });
    } else {
      this.#paintIcon(c, name, w / 2 - 150, h * .38, 300);
      write(c, 'Installed from your computer', w / 2, h * .38 + 420, 50, SOFT, 400, 'center');
    }
  }
}

const time = () => new Date().toLocaleTimeString('en', { hour: 'numeric', minute: '2-digit' }).replace(/ [AP]M$/, '');
function box(c, x, y, w, h, r) { c.beginPath(); c.roundRect(x, y, w, h, r); c.fill(); }
function write(c, text, x, y, size, color, weight = 400, align = 'left') {
  c.font = `${weight} ${size}px ${FONT}`; c.fillStyle = color; c.textAlign = align; c.fillText(text, x, y); c.textAlign = 'left';
}
function fit(c, text, width) {
  if (c.measureText(text).width <= width) return text;
  let letters = [...text];
  while (letters.length && c.measureText(`${letters.join('')}…`).width > width) letters.pop();
  return `${letters.join('')}…`;
}
/** The end of [text], so the letters being typed stay in view. */
function tail(c, text, width) {
  c.font = `400 46px ${FONT}`;
  let letters = [...text];
  while (c.measureText(letters.join('')).width > width) letters.shift();
  return letters.join('');
}
