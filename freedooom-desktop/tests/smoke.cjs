'use strict'
// Run with Electron, in a fresh profile. No controls or diagnostic interfaces are added to release builds.
const { app, BrowserWindow } = require('electron')
const { mkdtempSync } = require('node:fs')
const { join } = require('node:path')
const { tmpdir } = require('node:os')
const assert = require('node:assert/strict')
const { setTimeout: wait } = require('node:timers/promises')
const { Player } = require('../electron/player')
const live = process.argv.includes('--live')
app.setPath('userData', mkdtempSync(join(tmpdir(), 'freedooom-smoke-')))
let player
const play = Player.prototype.play
Player.prototype.play = function (...args) {
  player = this
  return play.apply(this, args)
}
process.env.LAGOON_NO_ACTIVITY = '1' // test runs must not reach the real activity log
require('../electron/main')

async function until(check, ms = 12000) {
  const deadline = Date.now() + ms
  do {
    const result = await check()
    if (result) return result
    await wait(150)
  } while (Date.now() < deadline)
  throw Error('Timed out waiting for ' + check)
}

async function check() {
  const win = await until(() => BrowserWindow.getAllWindows()[0])
  const js = code => win.webContents.executeJavaScript(code, true)
  const click = selector => js('document.querySelector(' + JSON.stringify(selector) + ').click()')
  const tab = name => click('[data-tab="' + name + '"]')
  await until(() => js("document.querySelectorAll('[data-tab]').length === 7 && !!document.querySelector('.fd-detail-back')"))
  // Simulate the primary catalog timing out without relying on a remote service.
  const fallback = await js(`(async () => {
    const original = get
    try {
      get = async url => {
        if (url.startsWith('/tmdb.')) throw Error('offline')
        return { metas: [{ id:'tt1234567', name:url }] }
      }
      return (await feed('/tmdb.latest/skip=20.json'))[0].name
    } finally { get = original }
  })()`)
  assert.equal(fallback, 'https://v3-cinemeta.strem.io/catalog/movie/last-videos/skip=20.json')
  await tab('Discover')
  assert.equal(await js("document.querySelectorAll('.category').length"), 6)
  await tab('Providers')
  assert.equal(await js('providers.length'), 226)
  await tab('Search')
  await js("document.querySelector('main input').value='RRR'; document.querySelector('main input').dispatchEvent(new Event('input'))")
  await click('main .grid .poster')
  assert.equal(await js("detail.querySelector('h1').textContent"), 'RRR')
  assert(await js("document.querySelector('.fd-detail-back').offsetWidth > 0"))
  await click('aside .save')
  await click('.fd-detail-back')
  await tab('My list')
  assert.equal(await js("main.querySelector('.poster').movie.name"), 'RRR')
  await click('main .poster')
  await click('aside .play')
  await until(() => js("!document.querySelector('.fd-resolver').hidden"))
  await click('.fd-resolver .cancel')
  await until(() => js("document.querySelector('.fd-resolver').hidden"))
  console.log('Library, search, details, My list, providers and cancellation passed')
  if (!live) return

  const key = async k => {
    assert.equal((await player.command(['keypress', k])).error, 'success')
    await wait(250)
  }
  const audio = () => player.props['track-list'].find(t => t.type === 'audio' && t.selected)?.lang
  await wait(400)
  await click('aside .play')
  await until(() => player?.rendered && player.props['time-pos'] > 0, 45000)
  console.log('Video', player.props['video-params']?.w, player.props['video-codec'], audio())
  await key('SPACE')
  await until(() => player.props.pause)
  const first = audio()
  await key('a')
  await key('DOWN')
  await key('ENTER')
  await until(() => audio() && audio() !== first)
  const chosen = audio()
  await key('SPACE')
  await until(() => !player.props.pause)
  await key('RIGHT')
  await until(() => player.props['time-pos'] > 9 && !player.props.seeking)
  await wait(700)
  await key('ESC')
  await until(() => win.isVisible() && js("detail.querySelector('.play').textContent.includes('Resume')"))
  const seconds = await js('progress[activeDetailContext.currentProgressKey()].seconds')
  assert(seconds >= 5)
  await click('aside .play')
  await until(() => player.rendered && player.props['time-pos'] >= seconds - 1 && audio() === chosen, 45000)
  await key('ESC')
  await until(() => win.isVisible() && !player.active)
  await click('.fd-detail-back')
  assert(await js('detail.hidden'))
  console.log('Pause, audio switch, seek, resume and back passed', chosen, seconds)
}
app.whenReady().then(check).then(() => app.quit(), err => {
  console.error(err)
  app.exit(1)
})
