// SPDX-License-Identifier: AGPL-3.0-or-later
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

export async function withFirefox(signal, run) {
  const profile = await mkdtemp(join(tmpdir(), 'anvilfit-'))
  try {
    await launch(profile, signal, run)
  } finally {
    await rm(profile, { recursive: true, force: true, maxRetries: 3 })
  }
}

async function launch(profile, signal, run) {
  // Keep Firefox background services offline as well as intercepting page traffic.
  await writeFile(join(profile, 'user.js'), `
    user_pref("network.proxy.type", 1);
    user_pref("network.proxy.http", "127.0.0.1");
    user_pref("network.proxy.http_port", 1);
    user_pref("network.proxy.ssl", "127.0.0.1");
    user_pref("network.proxy.ssl_port", 1);
    user_pref("network.proxy.no_proxies_on", "127.0.0.1");
    user_pref("network.dns.disablePrefetch", true);
    user_pref("network.captive-portal-service.enabled", false);
    user_pref("network.connectivity-service.enabled", false);
  `)
  signal.throwIfAborted()
  const binary = process.env.FIREFOX_BIN || 'firefox'
  const child = spawn(binary, ['-headless', '-no-remote', '-profile', profile, '--remote-debugging-port', '0'], {
    env: { ...process.env, TZ: process.env.FIREFOX_TZ || 'UTC', LANG: 'en_US.UTF-8' }, // tests: UTC; screenshots: the account's zone
    stdio: ['ignore', 'ignore', 'pipe'],
  })
  const closed = new Promise(resolve => child.once('close', resolve))
  let socket
  const stop = () => {
    socket?.close()
    child.kill()
  }
  signal.addEventListener('abort', stop)
  try {
    const url = await new Promise((resolve, reject) => {
      let log = ''
      const timer = setTimeout(() => reject(Error('Firefox startup timed out: ' + log)), 15000)
      child.once('error', e => reject(Error(`${e.message}. Install Firefox or set FIREFOX_BIN to its executable.`)))
      child.once('close', () => {
        clearTimeout(timer)
        reject(Error('Firefox exited during startup: ' + log))
      })
      child.stderr.on('data', chunk => {
        log = (log + chunk).slice(-2000)
        const address = log.match(/WebDriver BiDi listening on (ws:\/\/[^\s]+:\d+)/)
        if (address) {
          clearTimeout(timer)
          resolve(address[1] + '/session')
        }
      })
    })
    signal.throwIfAborted()
    socket = new WebSocket(url)
    await once(socket, 'open', { signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]) })
    let id = 0
    const pending = new Map()
    function call(method, params = {}) {
      return new Promise((resolve, reject) => {
        signal.throwIfAborted()
        if (socket.readyState !== WebSocket.OPEN) throw Error('Firefox disconnected')
        const key = ++id
        socket.send(JSON.stringify({ id: key, method, params }))
        const timer = setTimeout(() => {
          pending.delete(key)
          reject(Error('BiDi timeout: ' + method))
        }, 10000)
        pending.set(key, msg => {
          clearTimeout(timer)
          if (msg.error) reject(Error(method + ': ' + msg.message))
          else resolve(msg.result)
        })
      })
    }
    const inflight = new Set()
    let failure
    const fail = message => { failure ??= Error(message) }
    socket.onclose = () => {
      for (const finish of pending.values()) finish({ error: true, message: 'Firefox disconnected' })
      pending.clear()
    }
    socket.onmessage = ({ data }) => {
      const { id, method, params, ...reply } = JSON.parse(data)
      if (id !== undefined) {
        pending.get(id)?.(reply)
        pending.delete(id)
        return
      }
      if (method === 'network.responseCompleted' || method === 'network.fetchError') inflight.delete(params.request.request)
      if (method === 'log.entryAdded' && params.level === 'error') fail(params.type + ': ' + params.text)
      if (method === 'network.beforeRequestSent') {
        const { url, request } = params.request
        inflight.add(request)
        const allowed = /^(data|blob|about):/.test(url) || new URL(url).hostname === '127.0.0.1'
        if (!allowed) fail('Off-host request: ' + url)
        if (params.isBlocked) call(allowed ? 'network.continueRequest' : 'network.failRequest', { request })
          .catch(e => fail(e.message))
      }
    }
    await call('session.new', { capabilities: { alwaysMatch: { unhandledPromptBehavior: { confirm: 'accept' } } } })
    await call('session.subscribe', { events: ['network.beforeRequestSent', 'network.responseCompleted', 'network.fetchError', 'log.entryAdded'] })
    await call('network.addIntercept', { phases: ['beforeRequestSent'] })
    await run(call, fail, () => { if (failure) throw failure }, inflight)
  } finally {
    signal.removeEventListener('abort', stop)
    stop()
    const timer = setTimeout(() => child.kill('SIGKILL'), 3000)
    await closed
    clearTimeout(timer)
  }
}

export async function screenshot(call, context, name) {
  const { data } = await call('browsingContext.captureScreenshot', { context, origin: 'document' })
  const file = 'e2e/artifacts/' + name + '.png'
  await writeFile(file, Buffer.from(data, 'base64'))
  return file
}
