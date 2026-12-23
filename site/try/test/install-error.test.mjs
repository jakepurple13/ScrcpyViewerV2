import test from 'node:test';
import assert from 'node:assert/strict';
import { installError } from '../src/install-error.js';

test('no error when the phone says Success', () => {
  assert.equal(installError('Success\n'), null);
  assert.equal(installError('Performing Streamed Install\nSuccess\n'), null);
});

test("the phone's own reason", () => {
  assert.equal(installError('Failure [INSTALL_FAILED_VERSION_DOWNGRADE]\n'), 'INSTALL_FAILED_VERSION_DOWNGRADE');
  assert.equal(installError('\tpkg: /data/local/tmp/a.apk\nFailure [INSTALL_FAILED_OLDER_SDK: Requires newer sdk version #35 (current version is #34)]'),
    'INSTALL_FAILED_OLDER_SDK: Requires newer sdk version #35 (current version is #34)');
});

test('a file that is no app, without the stack trace', () => {
  const said = `
Exception occurred while executing 'install':
java.lang.IllegalArgumentException: Error: Failed to parse APK file: /data/local/tmp/x.apk: Failed to parse /data/local/tmp/x.apk
\tat com.android.server.pm.PackageManagerShellCommand.setParamsSize(PackageManagerShellCommand.java:697)
Caused by: java.io.IOException: Failed to load asset path /data/local/tmp/x.apk from fd 554`;
  assert.equal(installError(said), "This file is damaged or isn't an Android app.");
});

test('anything else: its first telling line', () => {
  assert.equal(installError("\nException occurred while executing 'install':\njava.lang.SecurityException: Not allowed for this user\n\tat a.b(C.java:1)\n"), 'Not allowed for this user');
  assert.equal(installError('Error: no space left\n'), 'Error: no space left');
  assert.equal(installError('  \n'), "The phone didn't say why.");
});
