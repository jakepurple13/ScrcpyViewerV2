// What the page shows. It knows nothing about phones: main.js tells it what to show and gets the button presses.

const $ = id => document.getElementById(id);
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const wide = matchMedia('(min-width: 760px)');
const SPRING = getComputedStyle(document.documentElement).getPropertyValue('--spring').trim();
const AGENT = navigator.userAgent;
/** Which installer to offer. Phones get the list of downloads. */
const OS = /iPhone|iPad|Android/.test(AGENT) ? 'other' : /Windows/.test(AGENT) ? 'win' : /Mac/.test(AGENT) ? 'mac' : /Linux|X11/.test(AGENT) ? 'linux' : 'other';
const EMPH = 'cubic-bezier(.2, 0, 0, 1)';
const CARD_MS = 7000;
/** Longer when there is something to press. */
const ACTION_MS = 15_000;
const REMEMBER = 'tryTools';

const TOOLS = [
  ['back', 'Back', 'M15 5l-7 7 7 7'],
  ['home', 'Home', 'M4 11l8-7 8 7v9H4z'],
  ['recents', 'Recents', 'M5 5h14v14H5z'],
  ['screenshot', 'Screenshot', 'M4 8h4l2-3h4l2 3h4v11H4zM12 16a3 3 0 100-6 3 3 0 000 6'],
  ['rotate', 'Rotate', 'M20 12a8 8 0 11-3-6l3 2M20 3v5h-5'],
  ['install', 'Install', 'M12 4v11M7 10l5 5 5-5M5 20h14'],
];
const HINT = ['Use it like a touchscreen', 'Click and drag on the phone, or type on your keyboard. Right click is Back.'];

const play = (el, frames, ms, easing = EMPH) => reduced.matches
  ? el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 150 })
  : el.animate(frames, { duration: ms, easing });

/** The middle and width of [el] as it is on screen now, also mid-animation and when tilted. */
function place(el) {
  if (!el.offsetWidth) return null;
  const box = el.getBoundingClientRect();
  const scale = new DOMMatrix(getComputedStyle(el).transform).a || 1;
  return { x: box.x + box.width / 2, y: box.y + box.height / 2, w: el.offsetWidth * scale, h: el.offsetHeight * scale };
}

/** Runs [change], then glides everything that moved from where it was. What appears or leaves fades. */
function glide(change) {
  const moving = [$('phone'), ...$('tools').children, $('card'), $('start'), $('connecting')];
  const was = moving.map(place);
  const ghosts = moving.map((el, i) => was[i] && el !== $('phone') && el.parentElement === document.querySelector('main') ? [el, el.cloneNode(true), el.getBoundingClientRect()] : null);
  for (const el of moving) for (const a of el.getAnimations()) if (!(a instanceof CSSTransition)) a.cancel();
  change();
  moving.forEach((el, i) => {
    const now = place(el);
    if (now && was[i]) {
      if (reduced.matches) return;
      const x = was[i].x - now.x, y = was[i].y - now.y, sx = was[i].w / now.w;
      const sy = el.className === 'toolsBack' ? was[i].h / now.h : sx;
      if (Math.abs(x) < 1 && Math.abs(y) < 1 && Math.abs(sx - 1) < .01) return;
      el.animate([{ transform: `translate(${x}px, ${y}px) scale(${sx}, ${sy})` }, { transform: 'none' }], { duration: 650, easing: SPRING });
    } else if (now) {
      play(el, [{ opacity: 0, transform: 'translateY(24px)' }, { opacity: 1, transform: 'none' }], 400);
    } else if (ghosts[i]) {
      const [, ghost, box] = ghosts[i];
      ghost.removeAttribute('id');
      for (const inner of ghost.querySelectorAll('[id]')) inner.removeAttribute('id');
      ghost.className = 'ghost';
      ghost.inert = true;
      Object.assign(ghost.style, { position: 'fixed', left: `${box.x}px`, top: `${box.y}px`, width: `${box.width}px`, height: `${box.height}px`, margin: 0, display: 'grid', gap: '18px', justifyItems: 'start', alignContent: 'center' });
      document.body.append(ghost);
      ghost.animate([{ opacity: 1, transform: 'none' }, { opacity: 0, transform: reduced.matches ? 'none' : 'translateX(-32px)' }], { duration: 220, easing: EMPH, fill: 'forwards' }).finished.finally(() => ghost.remove());
    }
  });
}

export function createView({ onConnect, onSample, onTool, onDisconnect, onFile }) {
  const body = document.body;
  let onCancel = null;
  let timer;

  /** After a click with the mouse, typing goes to the phone again. Pressed with the keyboard, a button keeps the focus. */
  const typeOnPhone = event => { if (event.detail > 0) $('keys').focus({ preventScroll: true }); };

  const back = document.createElement('span');
  back.className = 'toolsBack';
  $('tools').append(back, ...TOOLS.map(([id, name, path]) => {
    const tool = document.createElement('button');
    tool.type = 'button';
    tool.className = 'tool';
    tool.dataset.tool = id;
    tool.setAttribute('aria-label', name);
    tool.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${path}"/></svg><span>${name}</span>`;
    tool.addEventListener('click', event => { typeOnPhone(event); onTool(id); });
    return tool;
  }));

  // ---- Tools beside the phone, or as a bar under it

  let chosen = 'panel';
  try { chosen = localStorage.getItem(REMEMBER) === 'bar' ? 'bar' : 'panel'; } catch { /* storage is off: not remembered */ }
  const applyTools = () => {
    body.dataset.tools = wide.matches ? chosen : 'bar';
    $('toggle').hidden = body.dataset.screen !== 'mirroring' || !wide.matches;
    $('toggle').lastElementChild.textContent = chosen === 'panel' ? 'Just the phone' : 'Show tools';
  };
  $('toggle').addEventListener('click', event => {
    typeOnPhone(event);
    chosen = chosen === 'panel' ? 'bar' : 'panel';
    try { localStorage.setItem(REMEMBER, chosen); } catch { /* not remembered */ }
    hideMessage();
    glide(applyTools);
  });
  wide.addEventListener('change', () => glide(applyTools));

  const show = (screen, more = () => {}) => glide(() => {
    body.dataset.screen = screen;
    $('start').hidden = screen !== 'start';
    $('connecting').hidden = screen !== 'connecting';
    for (const id of ['tools', 'card', 'connected']) $(id).hidden = screen !== 'mirroring';
    $('keys').tabIndex = screen === 'mirroring' ? 0 : -1;
    applyTools();
    more();
  });

  // ---- What it says: in the card, or in a message above the bar

  const words = ([title, detail, action, progress]) => {
    const h = document.createElement('h2'), p = document.createElement('p');
    h.textContent = title;
    p.textContent = detail;
    if (progress) return [h, bar];
    if (!action) return [h, p];
    const b = document.createElement(action.href ? 'a' : 'button');
    if (action.href) b.href = action.href;
    else { b.type = 'button'; b.addEventListener('click', action.run); }
    b.className = 'act';
    b.textContent = action.label;
    return [h, p, b];
  };
  const bar = document.createElement('progress');
  const setCard = what => {
    $('said').replaceChildren(...words(what));
    play($('said'), [{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], 300);
  };
  const hideMessage = () => {
    const message = $('message');
    if (message.hidden) return;
    message.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 180 }).finished.then(() => { message.hidden = true; }, () => {});
  };
  const rest = () => { clearTimeout(timer); hideMessage(); setCard(HINT); };

  const closeMessage = document.createElement('button');
  closeMessage.type = 'button';
  closeMessage.className = 'close';
  closeMessage.setAttribute('aria-label', 'Close');
  closeMessage.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg>';
  closeMessage.addEventListener('click', event => { typeOnPhone(event); rest(); });

  // ---- Buttons

  $('connect').addEventListener('click', () => onConnect());
  $('sample').addEventListener('click', () => onSample());
  $('disconnect').addEventListener('click', () => onDisconnect());
  $('cancel').addEventListener('click', () => onCancel?.());
  $('help').addEventListener('click', () => sheet($('helpSheet')));
  for (const opener of document.querySelectorAll('[data-app]')) opener.addEventListener('click', () => sheet($('appSheet')));
  for (const link of $('appSheet').querySelectorAll('[data-os]')) link.hidden = link.dataset.os !== OS;
  $('file').addEventListener('change', () => { const [file] = $('file').files; $('file').value = ''; if (file) onFile(file); });
  // Anywhere on the page: the browser would open a dropped file in place of the page.
  addEventListener('dragover', event => event.preventDefault());
  addEventListener('drop', event => { event.preventDefault(); const [file] = event.dataTransfer.files; if (file) onFile(file); });
  addEventListener('keydown', event => { if (event.key === 'Tab') body.classList.add('byKeyboard'); }, true);
  addEventListener('pointerdown', () => body.classList.remove('byKeyboard'), true);

  function sheet(dialog) {
    dialog.onclick = event => { if (event.target === dialog) dialog.close(); };
    dialog.showModal();
  }

  $('said').replaceChildren(...words(HINT));
  applyTools();

  return {
    stage: $('stage'),
    keys: $('keys'),
    sheet,
    closeSheet() { for (const dialog of document.querySelectorAll('dialog[open]')) dialog.close(); },

    /** [error] is why the last connection ended, if it needs saying. */
    start(error = '') {
      show('start', () => { $('error').textContent = error; $('error').hidden = !error; });
      if (document.activeElement === document.body) ($('connect').hidden ? $('sample') : $('connect')).focus({ preventScroll: true });
      rest();
    },
    connecting(text, cancel) {
      onCancel = cancel;
      const step = () => { $('step').textContent = text; };
      if ($('step').textContent === text && body.dataset.screen === 'connecting') return;
      if (body.dataset.screen === 'connecting') { step(); play($('step'), [{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], 300); } else show('connecting', step);
    },
    mirroring(phone) {
      show('mirroring', () => { $('name').textContent = phone.name; });
      $('keys').focus({ preventScroll: true });
    },
    /** Puts the phone's picture on the stage. */
    setPhone(phone) {
      $('stage').replaceChildren(phone.element);
      this.resized(phone);
    },
    /** The picture changed shape, usually because the phone turned. */
    resized(phone) {
      const { w, h } = phone.size();
      if (!w || !h) return;
      glide(() => $('phone').style.setProperty('--ar', w / h));
    },
    /** [action] is {label, run} or {label, href}. In the card, words with something to run stay until something else is said. */
    say(title, detail, action, progress = false) {
      clearTimeout(timer);
      const what = [title, detail, action, progress];
      $('live').textContent = detail ? `${title}. ${detail}` : title;
      const card = body.dataset.tools === 'panel' && body.dataset.screen === 'mirroring';
      if (card) setCard(what);
      else {
        const message = $('message');
        for (const a of message.getAnimations()) a.cancel();
        message.replaceChildren(...words(what));
        // It covers the bottom of the phone.
        if (action?.run) message.append(closeMessage);
        message.hidden = false;
        play(message, [{ opacity: 0, transform: 'translateY(24px)' }, { opacity: 1, transform: 'none' }], 450, SPRING);
      }
      if (!progress && !(card && action?.run)) timer = setTimeout(rest, action?.run ? ACTION_MS : CARD_MS);
    },
    rest,
    /** Shows a bar under [title], until something else is said. Returns a function that moves it, from 0 to 1. */
    progress(title) {
      bar.value = 0;
      bar.setAttribute('aria-label', title);
      this.say(title, '', undefined, true);
      return share => { bar.value = share; };
    },
    pickFile() { $('file').click(); },
    toolEnabled(id, enabled) { $('tools').querySelector(`[data-tool=${id}]`).disabled = !enabled; },
    leavePhone() { $('tools').querySelector('button').focus(); },
    /** The sample phone comes first in browsers that can't reach a real one. */
    noUsb() {
      $('connect').hidden = true;
      $('sample').className = 'btn filled';
      $('support').textContent = "This browser can't connect to a phone. Open this page in Chrome or Edge on a computer, or get the app.";
    },
  };
}
