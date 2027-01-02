'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { command, installed, newest, platform } = require('../lib/aive');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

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

test('Termux takes its own package and runs aive by the script in it', () => {
  assert.strictEqual(platform('android', 'arm64'), 'termux-aarch64');
  assert.throws(() => platform('android', 'x64'));
  assert.match(command('/r', 'aive', [], 'android')[0], /bin.aive$/);
  assert.match(command('/r', 'aive-cli', [], 'android')[0], /bin.aive-cli$/);
});

test('a package with no runtime of its own still counts as installed', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'aive-'));
  try {
    assert.strictEqual(installed(root), false);
    fs.mkdirSync(path.join(root, 'native'));
    assert.strictEqual(installed(root), true);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});
