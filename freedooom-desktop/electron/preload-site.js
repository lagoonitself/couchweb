'use strict'
// Runs in every frame of a website / probe window at document start (Android: onPageStarted + evaluateJavascript).
// Injects the v9 site.js (plus the silent-probe script for probe windows) into the page's own world.
const { ipcRenderer, webFrame } = require('electron')

try {
  const code = ipcRenderer.sendSync('fd-site-script')
  if (code) webFrame.executeJavaScript(code).catch(() => {})
} catch {}
