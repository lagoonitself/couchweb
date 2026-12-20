#!/usr/bin/env node
'use strict'

function normalizeMacArch(raw) {
  const val = String(raw || '').toLowerCase()
  if (val === 'arm64' || val === 'aarch64') return 'arm64'
  if (val === 'x64' || val === 'x86_64' || val === 'amd64') return 'x64'
  throw new Error('Unsupported macOS arch: ' + raw)
}

if (require.main === module) {
  const arch = normalizeMacArch(process.env.MAC_ARCH || process.arch)
  if (!process.env.CSC_LINK && !process.env.CSC_NAME) {
    process.env.CSC_IDENTITY_AUTO_DISCOVERY = 'false'
  }
  process.argv = [process.argv[0], process.argv[1], '--mac', 'dmg', `--${arch}`, '--publish', 'never']
  require('electron-builder/out/cli/cli')
}

module.exports = { normalizeMacArch }
