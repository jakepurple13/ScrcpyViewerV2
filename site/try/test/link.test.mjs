import test from 'node:test';
import assert from 'node:assert/strict';
import { LinkError, linkCode, linkMessage } from '../src/link.js';

const named = (name, more = {}) => Object.assign(new Error(name), { name }, more);

test('each browser error has its reason', () => {
  assert.equal(linkCode(new LinkError('refused')), 'refused');
  assert.equal(linkCode(named('NotFoundError')), 'cancelled');
  assert.equal(linkCode(named('NetworkError')), 'busy');
  // Tango's DeviceBusyError is a plain Error around the browser's.
  assert.equal(linkCode(new Error('in use', { cause: named('NetworkError') })), 'busy');
  assert.equal(linkCode(named('SecurityError'), 'Windows NT 10.0'), 'driver');
  assert.equal(linkCode(named('SecurityError'), 'X11; Linux x86_64'), 'blocked');
  assert.equal(linkCode(named('TypeError')), 'server');
});

test('every reason but cancelling has words', () => {
  assert.equal(linkMessage('cancelled'), '');
  const codes = ['busy', 'driver', 'blocked', 'refused', 'gone', 'server', 'video'];
  assert.equal(new Set(codes.map(linkMessage)).size, codes.length);
  for (const code of codes) assert.ok(linkMessage(code).length > 20, code);
  const busy = linkMessage('busy');
  for (const word of ['Scrcpy Vwr', 'Android Studio', 'adb kill-server']) assert.ok(busy.includes(word), word);
});
