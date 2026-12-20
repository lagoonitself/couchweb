'use strict'
// Starts the v9 Java engine (bundled JRE on Windows, system Java when run from source) and talks to it:
// JSON-line events on its stdout, commands over loopback HTTP with a per-launch token.
const { spawn } = require('child_process')
const fs = require('fs')
const http = require('http')
const path = require('path')
const readline = require('readline')
const { EventEmitter } = require('events')

class Engine extends EventEmitter {
  constructor({ resources, devRoot, dataDir, uiDir, log }) {
    super()
    this.resources = resources
    this.devRoot = devRoot
    this.dataDir = dataDir
    this.uiDir = uiDir
    this.log = log
    this.port = 0
    this.token = ''
    this.ready = new Promise(resolve => { this._resolveReady = resolve })
    this.agent = new http.Agent({ keepAlive: true, maxSockets: 16 })
  }

  javaCommand() {
    const exe = process.platform === 'win32' ? 'javaw.exe' : 'java'
    const bundled = this.resources && path.join(this.resources, 'jre', 'bin', exe)
    const jar = this.resources && path.join(this.resources, 'engine', 'freedooom-engine.jar')
    if (bundled && fs.existsSync(bundled) && fs.existsSync(jar)) return { java: bundled, cp: jar }
    const devJar = path.join(this.devRoot, 'build', 'freedooom-engine.jar')
    const devClasses = path.join(this.devRoot, 'build', 'classes')
    const home = process.env.JAVA_HOME
    const java = home ? path.join(home, 'bin', exe) : exe
    return { java, cp: fs.existsSync(devJar) ? devJar : devClasses }
  }

  start() {
    const { java, cp } = this.javaCommand()
    const args = ['-Xss1m', '-XX:+UseG1GC', '-XX:MaxGCPauseMillis=20', '-Xmx384m', '-Dfile.encoding=UTF-8', '-Djava.net.preferIPv4Stack=true',
      '-cp', cp, 'com.freedooom.tv.DesktopMain', '--data', this.dataDir, '--assets', this.uiDir]
    this.log(`engine: ${java} ${args.join(' ')}`)
    const child = this.child = spawn(java, args, { stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true })
    child.on('error', err => {
      this.log(`engine failed to start: ${err.message}`)
      this.emit('fatal', err)
    })
    child.on('exit', (code, signal) => {
      this.log(`engine exited code=${code} signal=${signal}`)
      if (!this.stopping) this.emit('fatal', new Error(`engine exited (${code})`))
    })
    readline.createInterface({ input: child.stdout }).on('line', line => {
      let ev
      try { ev = JSON.parse(line) } catch { this.log(`engine stdout: ${line}`); return }
      if (ev.event === 'ready') {
        this.port = ev.port
        this.token = ev.token
        this._resolveReady()
        return
      }
      this.emit('event', ev)
    })
    readline.createInterface({ input: child.stderr }).on('line', line => this.log(line))
  }

  stop() {
    this.stopping = true
    try { this.child?.stdin.end() } catch {}
    setTimeout(() => { try { this.child?.kill() } catch {} }, 1500)
  }

  /** Sends one command; resolves with the parsed reply (never rejects). */
  async cmd(body) {
    await this.ready
    return new Promise(resolve => {
      const data = Buffer.from(JSON.stringify(body))
      const req = http.request({
        host: '127.0.0.1', port: this.port, path: '/cmd', method: 'POST', agent: this.agent,
        headers: { 'X-Fd-Token': this.token, 'Content-Type': 'application/json', 'Content-Length': data.length },
        timeout: 15000
      }, res => {
        const chunks = []
        res.on('data', c => chunks.push(c))
        res.on('end', () => {
          try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8'))) } catch { resolve({}) }
        })
      })
      req.on('error', err => { this.log(`cmd ${body.cmd} failed: ${err.message}`); resolve({}) })
      req.on('timeout', () => req.destroy(new Error('timeout')))
      req.end(data)
    })
  }

  /** Library endpoint (shouldInterceptRequest equivalent): returns { status, type, body }. */
  async lib(pathAndQuery) {
    await this.ready
    return new Promise(resolve => {
      const req = http.request({
        host: '127.0.0.1', port: this.port, path: '/lib/' + pathAndQuery, method: 'GET', agent: this.agent,
        headers: { 'X-Fd-Token': this.token }, timeout: 60000
      }, res => {
        const chunks = []
        res.on('data', c => chunks.push(c))
        res.on('end', () => resolve({
          status: res.statusCode, type: res.headers['content-type'] || 'text/plain', body: Buffer.concat(chunks)
        }))
      })
      req.on('error', () => resolve({ status: 502, type: 'text/plain', body: Buffer.alloc(0) }))
      req.on('timeout', () => req.destroy(new Error('timeout')))
      req.end()
    })
  }
}

module.exports = { Engine }
