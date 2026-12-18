// SPDX-License-Identifier: AGPL-3.0-or-later
import { createServer } from 'node:http'
import { once } from 'node:events'
import { mkdir, readFile } from 'node:fs/promises'
import { extname } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { withFirefox, screenshot } from './firefox.mjs'
import { stub } from './api.mjs'
import { scenarios } from './scenarios.mjs'

const args = process.argv.slice(2).filter(a => a !== '--screenshots')
const selected = Object.entries(scenarios).filter(([name]) => !args.length || args[0] === name)
const controller = new AbortController()
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => controller.abort(Error(sig)))

function preload() {
  if (location.hostname !== '127.0.0.1') return
  localStorage.clear()
  const RealDate = Date
  window.Date = class extends RealDate {
    static now() { return RealDate.parse('2026-12-16T12:00:00Z') }
    constructor(...args) { super(...(args.length ? args : [Date.now()])) }
  }
  window.$ = selector => document.querySelector(selector)
  window.audit = () => {
    const unnamed = [...document.querySelectorAll('input, button, select, textarea, a[href], summary, [role=button], [role=tab], [role=switch]')]
      .filter(el => el.getClientRects().length && getComputedStyle(el).visibility === "visible")
      .filter(el => !(el.getAttribute("aria-label")?.trim() || el.getAttribute("aria-labelledby")?.split(/\s+/).some(id => document.getElementById(id)?.textContent.trim()) ||
        el.title.trim() || [...(el.labels || [])].some(l => l.innerText.trim()) ||
        (el.matches("button,a,summary,[role]") && (el.innerText.trim() || el.querySelector("img[alt]")?.alt))))
    if (unnamed.length) throw Error("Unnamed controls: " + unnamed.map(el => el.outerHTML.slice(0, 120)).join(", "))
    if (document.documentElement.scrollWidth > innerWidth) throw Error("Horizontal overflow " + document.documentElement.scrollWidth)
  }
}

async function run(call, fail, check, inflight) {
  if (!selected.length || args.length > 1) throw Error('Choose one of ' + Object.keys(scenarios).join(', '))
  await mkdir('e2e/artifacts', { recursive: true })
  let api
  const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.wasm': 'application/wasm' }
  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url, 'http://127.0.0.1')
      res.setHeader('Cache-Control', 'no-store')
      if (url.pathname.startsWith('/api/')) {
        res.setHeader('Content-Type', 'application/json')
        res.end(JSON.stringify(await api(req, res, url)))
      } else {
        const file = url.pathname === '/' ? '/index.html' : url.pathname
        res.setHeader('Content-Type', types[extname(file)] || 'application/octet-stream')
        res.end(await readFile('dist' + file))
      }
    } catch (e) {
      fail(e.message)
      res.writeHead(500).end()
    }
  })
  server.listen(0, '127.0.0.1')
  try {
    await once(server, 'listening')
    const url = 'http://127.0.0.1:' + server.address().port
    await call('script.addPreloadScript', { functionDeclaration: preload.toString() })
    for (const [size, width, height] of [['desktop', 1366, 900], ['phone', 390, 844]]) {
      for (const [name, scenario] of selected) {
        const start = performance.now()
        const label = name + '-' + size
        api = stub()
        const { context } = await call('browsingContext.create', { type: 'tab' })
        async function evaluate(expression) {
          check()
          const out = await call('script.evaluate', { target: { context }, expression, awaitPromise: true })
          if (out.type === 'exception') throw Error(out.exceptionDetails.text + ' in ' + expression)
          return out.result.value
        }
        async function wait(expression) {
          const deadline = performance.now() + 5000
          while (!await evaluate('!!(' + expression + ')')) {
            if (performance.now() > deadline) throw Error('Timed out waiting for ' + expression)
            await sleep(30)
          }
        }
        async function click(selector, twice = false) {
          const target = '$(' + JSON.stringify(selector) + ')'
          await wait(target + '?.getClientRects().length && !' + target + '.disabled')
          await evaluate(`{ const el = ${target}; el.focus(); el.click(); ${twice ? 'el.click()' : ''} }`)
        }
        async function fill(selector, value) {
          const target = '$(' + JSON.stringify(selector) + ')'
          await wait(target + '?.getClientRects().length && !' + target + '.readOnly && !' + target + '.disabled')
          await evaluate(`{ const el = ${target}; el.focus(); el.value = ${JSON.stringify(value)}
            el.dispatchEvent(new Event('input', { bubbles: true }))
            el.dispatchEvent(new Event('change', { bubbles: true })) }`)
        }
        function key(value, shift = false) {
          const actions = [{ type: 'keyDown', value }, { type: 'keyUp', value }]
          if (shift) {
            actions.unshift({ type: 'keyDown', value: '\uE008' })
            actions.push({ type: 'keyUp', value: '\uE008' })
          }
          return call('input.performActions', { context, actions: [{ type: 'key', id: 'keyboard', actions }] })
        }
        async function settle() {
          const deadline = performance.now() + 5000
          do {
            await evaluate('new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve(true))))')
            if (performance.now() > deadline) throw Error('Network did not settle')
          } while (inflight.size)
        }
        try {
          await call('browsingContext.setViewport', { context, viewport: { width, height } })
          await call('browsingContext.navigate', { context, url, wait: 'complete' })
          await wait(`innerWidth===${width} && innerHeight===${height}`)
          await scenario({ evaluate, wait, click, fill, key, settle, api, shot: async page => {
            if (process.argv.includes('--screenshots')) await screenshot(call, context, label + '-' + page)
          } })
          await settle()
          check()
        } catch (e) {
          console.error(label, e.message)
          console.error(await screenshot(call, context, label + '-failure').catch(err => err.message))
          throw e
        }
        await call('browsingContext.close', { context })
        check()
        console.log(label, Math.round(performance.now() - start) + 'ms')
      }
    }
  } finally {
    server.close()
    server.closeAllConnections()
  }
}

try {
  await withFirefox(controller.signal, run)
} catch (e) {
  console.error(e.message)
  process.exitCode = 1
}
