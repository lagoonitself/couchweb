#!/usr/bin/env node
'use strict'
const { execFileSync } = require('child_process')
const path = require('path')

function hasWine() {
  if (process.platform === 'win32') return true
  try {
    execFileSync('which', ['wine'], { stdio: 'ignore' })
    return true
  } catch {
    return false
  }
}

if (process.platform === 'linux' && !hasWine()) {
  const { WineVmManager } = require('app-builder-lib/out/vm/WineVm')
  const { UninstallerReader } = require('app-builder-lib/out/targets/nsis/nsisUtil')
  WineVmManager.prototype.exec = async function (installerPath) {
    const outDir = path.dirname(installerPath)
    const uninstallerPath = path.join(outDir, `${path.basename(installerPath, 'exe')}__uninstaller.exe`)
    await UninstallerReader.exec(installerPath, uninstallerPath)
    return ''
  }
}

process.env.ELECTRON_BUILDER_COMPRESSION_LEVEL = process.env.ELECTRON_BUILDER_COMPRESSION_LEVEL || '5'
process.argv = [process.argv[0], process.argv[1], '--win', 'nsis', 'portable', '--x64', '--publish', 'never']
require('electron-builder/out/cli/cli')
