'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { command, newest, platform } = require('../lib/aive');

test('the highest version for this platform is taken', () => {
  const asset = (name) => ({ name, browser_download_url: name });
  const releases = [
    { assets: [asset('aive-cli-0.99.0.1-linux-x86_64.tar.gz'), asset('TheAive-1.0.deb')] },
    { assets: [asset('aive-cli-0.131.0.2-linux-x86_64.tar.gz'), asset('aive-cli-0.200.0.1-macos-aarch64.tar.gz')] },
  ];
  assert.strictEqual(newest(releases, 'linux-x86_64'), 'aive-cli-0.131.0.2-linux-x86_64.tar.gz');
  assert.strictEqual(newest(releases, 'windows-x86_64'), null);
});

test('platforms are named as the archives are', () => {
  assert.strictEqual(platform('darwin', 'arm64'), 'macos-aarch64');
  assert.throws(() => platform('sunos', 'x64'));
});

test('aive runs on the bundled java, aive-cli on its own', () => {
  assert.match(command('/r', 'aive', ['run'], 'linux')[0], /runtime.bin.java$/);
  assert.match(command('/r', 'aive-cli', [], 'win32')[0], /aive-cli\.exe$/);
});
