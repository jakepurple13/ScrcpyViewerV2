// Asking the browser for a phone, and what can go wrong on the way. No adb code here: it loads after the click.

/** The adb interface that a phone with USB debugging shows. */
const ADB = { classCode: 0xff, subclassCode: 0x42, protocolCode: 1 };

export class LinkError extends Error {
  /** [code] is a key of WORDS, or "cancelled". */
  constructor(code, detail = code) { super(detail); this.name = 'LinkError'; this.code = code; }
}

const WORDS = {
  busy: 'Another program is using this phone. Quit Scrcpy Vwr and Android Studio, run adb kill-server in a terminal, then connect again.',
  driver: "Windows needs a USB driver for this phone. Install the one from the phone's maker, then connect again. The app can also connect over Wi-Fi.",
  blocked: "This computer doesn't let the browser use the phone. On Linux, install the udev rules for Android phones, then connect again.",
  refused: "The phone didn't answer. Unlock it, connect again and tap Allow.",
  gone: 'The phone was disconnected. Check the cable, then connect again.',
  server: "The mirror didn't start. Check your internet connection, unplug the phone, plug it back in and connect again.",
  video: "This browser can't show the phone's video. Update it, or get the app.",
};

/** What the page shows for [code]; empty when there is nothing to say. */
export const linkMessage = code => WORDS[code] ?? '';

export function linkCode(error, agent = navigator.userAgent) {
  if (error instanceof LinkError) return error.code;
  const name = error?.cause?.name ?? error?.name;
  if (name === 'NotFoundError') return 'cancelled';
  if (name === 'NetworkError') return 'busy';
  if (name === 'SecurityError') return /Windows/.test(agent) ? 'driver' : 'blocked';
  return 'server';
}

/** Shows the browser's list of phones. Call it straight from a click, or the browser refuses. */
export const pickPhone = () => navigator.usb.requestDevice({ filters: [ADB] });
