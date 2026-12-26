'use strict'
// The app's folder was called Freedooom, then Lagoon, and is Lagoon Movies since 2.5.0. Someone updating from an older
// version keeps their watch history, list and settings: they are copied once, and the old folder is left as it was.
const fs = require('fs')
const path = require('path')

const OLD_NAMES = ['Lagoon', 'Freedooom']
const SKIP = /^(Singleton|Cache$|Code Cache$|GPUCache$|Dawn|Crashpad$|logs$|blob_storage$)/
const LAST = ['desktop.json', 'data'] // copied last: they mark a finished copy, so an interrupted one is tried again

function used(dir) {
  return LAST.some(name => fs.existsSync(path.join(dir, name)))
}

function carryOverProfile(appData, userData) {
  if (path.resolve(userData) !== path.resolve(appData, 'Lagoon Movies') || used(userData)) return ''
  const old = OLD_NAMES.map(name => path.join(appData, name)).find(used)
  if (!old) return ''
  const names = fs.readdirSync(old).filter(name => !SKIP.test(name) && !LAST.includes(name))
  for (const name of [...names, ...LAST]) {
    const from = path.join(old, name)
    if (fs.existsSync(from)) fs.cpSync(from, path.join(userData, name), { recursive: true, force: true })
  }
  return old
}

module.exports = { carryOverProfile }
