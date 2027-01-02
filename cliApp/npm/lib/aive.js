'use strict';
// Fetches the standalone archive (the one scripts/install-cli.sh installs) the first time a program is run, then runs it.
// Not an install script: npm may not run those.
const { spawn, spawnSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { Readable } = require('node:stream');
const { pipeline } = require('node:stream/promises');

const RELEASES = 'https://api.github.com/repos/HereLiesAz/aive/releases?per_page=100';

function platform(system = process.platform, machine = process.arch) {
  // Node in Termux calls itself android. The package for it is ARM only.
  const name = { linux: 'linux', darwin: 'macos', win32: 'windows', android: 'termux' }[system];
  const arch = { x64: 'x86_64', arm64: 'aarch64' }[machine];
  if (!name || !arch || (name === 'termux' && arch !== 'aarch64')) throw new Error(`There is no aive package for ${system} ${machine}.`);
  return `${name}-${arch}`;
}

function home() {
  if (process.env.AIVE_CLI_NPM_HOME) return process.env.AIVE_CLI_NPM_HOME;
  const base = process.platform === 'win32' ? process.env.LOCALAPPDATA : process.env.XDG_DATA_HOME;
  return path.join(base || path.join(os.homedir(), '.local', 'share'), 'aive-cli-npm');
}

/** Whether [root] holds an install: its own Java runtime, or the Android libraries the Termux package has in its place. */
function installed(root) {
  return fs.existsSync(path.join(root, 'runtime')) || fs.existsSync(path.join(root, 'native'));
}

/** The address of the highest version's archive for [target] among [releases], or null. */
function newest(releases, target) {
  const name = new RegExp(`^aive-cli-([0-9.]+)-${target}\\.tar\\.gz$`);
  const found = releases
    .flatMap((release) => release.assets || [])
    .map((asset) => ({ asset, match: name.exec(asset.name) }))
    .filter((entry) => entry.match)
    .sort((a, b) => a.match[1].localeCompare(b.match[1], 'en', { numeric: true }));
  return found.length ? found[found.length - 1].asset.browser_download_url : null;
}

async function get(url) {
  const response = await fetch(url, { headers: { 'user-agent': 'aive-cli-installer' } });
  if (!response.ok) throw new Error(`${url} answered HTTP ${response.status}.`);
  return response;
}

async function install(root) {
  const target = platform();
  // Only an earlier install is ever replaced.
  if (fs.existsSync(root) && !installed(root) && fs.readdirSync(root).length) {
    throw new Error(`${root} is not empty and is not an aive install.`);
  }
  fs.mkdirSync(path.dirname(root), { recursive: true });
  const work = fs.mkdtempSync(`${root}-`);
  try {
    let archive = process.env.AIVE_CLI_ARCHIVE;
    if (!archive) {
      const url = newest(await (await get(RELEASES)).json(), target);
      if (!url) throw new Error(`No release has a ${target} package yet.`);
      // To stderr: `aive-cli mcp` owns stdout.
      process.stderr.write('Downloading aive...\n');
      archive = path.join(work, 'aive-cli.tar.gz');
      await pipeline(Readable.fromWeb((await get(url)).body), fs.createWriteStream(archive));
    }
    // Windows' own tar: another on PATH may read "C:" as a host name.
    const tar = process.platform === 'win32' ? path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'tar.exe') : 'tar';
    const unpacked = spawnSync(tar, ['-xzf', path.resolve(archive), '-C', work], { stdio: ['ignore', 'ignore', 'inherit'] });
    if (unpacked.status !== 0) throw new Error('The archive could not be unpacked.');
    fs.rmSync(root, { recursive: true, force: true });
    fs.renameSync(path.join(work, 'aive-cli'), root);
  } finally {
    fs.rmSync(work, { recursive: true, force: true });
  }
}

/** The file and arguments that start [program]. Java directly: Node will not start a .bat without a shell. */
function command(root, program, args, system = process.platform) {
  const windows = system === 'win32';
  if (program === 'aive-cli') return [path.join(root, 'bin', windows ? 'aive-cli.exe' : 'aive-cli'), args];
  // In Termux the package's own script runs Termux's Java.
  if (system === 'android') return [path.join(root, 'bin', 'aive'), args];
  return [
    path.join(root, 'runtime', 'bin', windows ? 'java.exe' : 'java'),
    ['-cp', path.join(root, 'lib', '*'), 'com.hereliesaz.geministrator.cli.MainKt', ...args],
  ];
}

function fail(error) {
  process.stderr.write(`${error.message}\n`);
  process.exit(1);
}

async function main(program) {
  try {
    const root = home();
    if (!installed(root)) await install(root);
    const [file, args] = command(root, program, process.argv.slice(2));
    const child = spawn(file, args, { stdio: 'inherit' });
    // Ctrl-C reaches the child by itself; wait for it to finish rather than leave first.
    process.on('SIGINT', () => {});
    process.on('SIGTERM', () => child.kill('SIGTERM'));
    child.on('error', fail);
    child.on('exit', (code, signal) => process.exit(code ?? (signal ? 1 : 0)));
  } catch (error) {
    fail(error);
  }
}

async function update() {
  try {
    await install(home());
  } catch (error) {
    fail(error);
  }
}

module.exports = { command, installed, main, newest, platform, update };
