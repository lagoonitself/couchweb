'use strict'
// Bridge for the v9 library page. index.html stays untouched: the desktop layer (desktop.css/desktop.js) is added here.
const { contextBridge, ipcRenderer } = require('electron')

const listeners = new Set()
const backlog = []
ipcRenderer.on('fd-event', (_e, ev) => {
  if (!listeners.size) { backlog.push(ev); return }
  for (const fn of listeners) { try { fn(ev) } catch (err) { console.error(err) } }
})

contextBridge.exposeInMainWorld('freedooomDesktop', {
  platform: process.platform,
  cmd: body => ipcRenderer.send('fd-cmd', body),
  window: action => ipcRenderer.send('fd-window', String(action)),
  on: fn => {
    listeners.add(fn)
    while (backlog.length) { try { fn(backlog.shift()) } catch (err) { console.error(err) } }
  }
})

window.addEventListener('DOMContentLoaded', () => {
  document.documentElement.classList.add('fd-desktop', 'fd-' + process.platform)
  const css = document.createElement('link')
  css.rel = 'stylesheet'
  css.href = 'desktop.css'
  document.head.appendChild(css)
  const js = document.createElement('script')
  js.src = 'desktop.js'
  document.body.appendChild(js)
})
