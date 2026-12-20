'use strict'
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { cleanVersion, compareVersions, detectAssetKey, resolveMacAppBundle } = require('../electron/updater')
const { normalizeMacArch } = require('../scripts/build-mac')
const { Player } = require('../electron/player')

// 1. Updater platform & arch asset detection
assert.equal(detectAssetKey('darwin', 'arm64', {}), 'macos-arm64')
assert.equal(detectAssetKey('darwin', 'x64', {}), 'macos-x64')
assert.equal(detectAssetKey('linux', 'x64', {}), 'linux')
assert.equal(detectAssetKey('win32', 'x64', {}), 'windows-setup')
assert.equal(detectAssetKey('win32', 'x64', { PORTABLE_EXECUTABLE_FILE: 'C:\\Lagoon-Portable.exe' }), 'windows-portable')
assert.equal(detectAssetKey('freebsd', 'x64', {}), '')

// 2. macOS .app bundle resolution (must reject read-only DMG volumes & Gatekeeper translocation)
assert.equal(
  resolveMacAppBundle('/Applications/Lagoon Movies.app/Contents/MacOS/Lagoon Movies'),
  '/Applications/Lagoon Movies.app'
)
assert.equal(
  resolveMacAppBundle('/Users/anil/Applications/Lagoon Movies.app/Contents/MacOS/Lagoon Movies'),
  '/Users/anil/Applications/Lagoon Movies.app'
)
assert.equal(
  resolveMacAppBundle('/Volumes/Lagoon Movies/Lagoon Movies.app/Contents/MacOS/Lagoon Movies'),
  ''
)
assert.equal(
  resolveMacAppBundle('/private/var/folders/ab/cdef/T/AppTranslocation/1234/d/Lagoon Movies.app/Contents/MacOS/Lagoon Movies'),
  ''
)
assert.equal(resolveMacAppBundle('/usr/bin/electron'), '')

// 3. Version cleaning and semver comparison
assert.equal(cleanVersion('v2.5.0-macos'), '2.5.0')
assert.equal(compareVersions('2.6.0', '2.5.0'), 1)
assert.equal(compareVersions('2.5.0', '2.5.0'), 0)
assert.equal(compareVersions('2.4.9', '2.5.0'), -1)

// 4. macOS arch normalization in build-mac.js
assert.equal(normalizeMacArch('arm64'), 'arm64')
assert.equal(normalizeMacArch('aarch64'), 'arm64')
assert.equal(normalizeMacArch('x64'), 'x64')
assert.equal(normalizeMacArch('x86_64'), 'x64')
assert.equal(normalizeMacArch('amd64'), 'x64')
assert.throws(() => normalizeMacArch('riscv64'), /Unsupported macOS arch/)

// 5. mpv Unix IPC socket path stays safely below macOS 104-byte sun_path limit
const prevTmp = process.env.TMPDIR
try {
  process.env.TMPDIR = '/var/folders/xx/' + 'a'.repeat(85) + '/T'
  const p = new Player({ mpvPath: 'mpv', scriptPath: 'freedooom.lua', fontsDir: '.', prefs: { get: () => true, set: () => {} }, log: () => {} })
  assert.ok(Buffer.byteLength(p.ipcPath) < 96, `ipcPath too long: ${p.ipcPath}`)
} finally {
  if (prevTmp === undefined) delete process.env.TMPDIR
  else process.env.TMPDIR = prevTmp
}

// 6. Packaging config & macOS .icns integrity
const desktopRoot = path.join(__dirname, '..')
const pkg = JSON.parse(fs.readFileSync(path.join(desktopRoot, 'package.json'), 'utf8'))
assert.equal(pkg.build.mac.icon, 'build-res/icon.icns')
assert.ok(pkg.build.mac.extraResources.some(r => r.from === 'vendor/mpv-mac/mpv.app' && r.to === 'mpv/mpv.app'))
assert.ok(pkg.build.mac.extraResources.some(r => r.from === 'build/jre-mac' && r.to === 'jre'))
assert.ok(pkg.build.win.extraResources.some(r => r.from === 'build/jre' && r.to === 'jre'))
const icns = fs.readFileSync(path.join(desktopRoot, 'build-res', 'icon.icns'))
assert.equal(icns.subarray(0, 4).toString('ascii'), 'icns')
assert.equal(icns.readUInt32BE(4), icns.length)

console.log('Desktop macOS & updater unit checks passed')
