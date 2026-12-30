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
  // Clear only on the first visit in this tab. Reloads should retain app state.
  if (!sessionStorage.e2e && location.search !== '?shared') localStorage.clear()
  sessionStorage.e2e = 'started'
  const now = Date.parse('2026-12-16T12:00:00Z')
  window.Date = new Proxy(Date, {
    apply: Native => new Native(now).toString(),
    construct: (Native, args) => new Native(...(args.length ? args : [now])),
    get: (Native, key) => key === 'now' ? () => now : Native[key],
  })
  window.$ = selector => document.querySelector(selector)
  window.audit = () => {
    if (document.querySelectorAll('main').length !== 1 || document.querySelectorAll('main h1').length !== 1) {
      throw Error('Expected one main landmark and page heading')
    }
    if ($('img:not([alt])')) throw Error('Missing image alternative')
    const headings = [...document.querySelectorAll('main :is(h1,h2,h3,h4,h5,h6)')].filter(el => el.checkVisibility())
    let level = 0
    for (const h of headings) {
      if (+h.tagName[1] > level + 1) throw Error('Skipped heading level at ' + h.outerHTML.slice(0, 120))
      level = +h.tagName[1]
    }
    const controls = 'input, button, select, textarea, a[href], summary, [role=button], [role=tab], [role=switch], [role=link], [role=checkbox], [role=radio], [role=textbox]'
    function text(node) {
      const copy = node.cloneNode(true)
      copy.querySelectorAll('input,select,textarea,[aria-hidden=true],script,style').forEach(el => el.remove())
      return copy.textContent.trim() || copy.querySelector('img[alt]')?.alt.trim()
    }
    function named(el) {
      const refs = el.getAttribute('aria-labelledby')?.split(/\s+/) ?? []
      return refs.map(id => document.getElementById(id)).some(label => label && text(label))
        || el.getAttribute('aria-label')?.trim()
        || [...(el.labels ?? [])].some(text)
        || (el.matches('button,a,summary,[role]') && /[\p{L}\p{N}]/u.test(text(el) || ''))
        || (el.matches('input[type=submit],input[type=reset],input[type=button]') && el.value.trim())
    }
    const unnamed = [...document.querySelectorAll(controls)]
      .filter(el => el.checkVisibility({ visibilityProperty: true }) && !named(el))
    if (unnamed.length) throw Error("Unnamed controls: " + unnamed.map(el => el.outerHTML.slice(0, 120)).join(", "))
    if (innerWidth <= 760) {
      const targets = new Set([...document.querySelectorAll(controls)]
        .filter(el => el.checkVisibility({ visibilityProperty: true }))
        .map(el => el.matches('input[type=checkbox],input[type=radio],input[type=file]') ? el.closest('label') ?? el : el))
      for (const el of targets) {
        // Inline links in running text share the surrounding line height.
        if (el.matches('a[href]') && !el.matches('nav a, .button, .standalone, .video-link')) {
          const inText = el.closest('p, label, .md, .markdown') || [...el.parentNode.childNodes]
            .some(node => node !== el && node.textContent.trim())
          if (inText) {
            if (getComputedStyle(el).display !== 'inline') throw Error('Text link breaks flow ' + el.outerHTML.slice(0, 160))
            continue
          }
        }
        const { width, height } = el.getBoundingClientRect()
        if (width < 44 || height < 44) throw Error('Small target ' + width + 'x' + height + ' ' + el.outerHTML.slice(0, 160))
      }
    }
    if (document.documentElement.scrollWidth > innerWidth) throw Error("Horizontal overflow " + document.documentElement.scrollWidth)
  }
}

async function run(call, fail, check, inflight) {
  await mkdir('e2e/artifacts', { recursive: true })
  let api
  const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.wasm': 'application/wasm' }
  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url, 'http://127.0.0.1')
      res.setHeader('Cache-Control', 'no-store')
      if (url.pathname.startsWith('/api/')) {
        res.setHeader('Content-Type', 'application/json')
        const result = await api(req, res, url)
        res.end(Buffer.isBuffer(result) ? result : JSON.stringify(result))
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
        let { context } = await call('browsingContext.create', { type: 'tab' })
        async function evaluate(expression) {
          check()
          const out = await call('script.evaluate', { target: { context }, expression, awaitPromise: true })
          if (out.type === 'exception') throw Error(out.exceptionDetails.text + ' in ' + expression)
          return out.result.value
        }
        async function wait(condition) {
          const ready = typeof condition === 'function' ? condition : () => evaluate('!!(' + condition + ')')
          const deadline = performance.now() + 5000
          while (!await ready()) {
            check()
            if (performance.now() > deadline) throw Error('Timed out waiting for ' + condition)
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
          // The rich editor is a contenteditable box: replace its text as typing would.
          await evaluate(`{ const el = ${target}; el.focus()
            if (el.isContentEditable) { document.execCommand('selectAll'); document.execCommand('insertText', false, ${JSON.stringify(value)}) }
            else el.value = ${JSON.stringify(value)}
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
          const tab = {
            evaluate, wait, click, fill, key, settle, api,
            async withSecondTab(run, signedIn = true) {
              const first = context
              context = (await call('browsingContext.create', { type: 'tab' })).context
              try {
                await call('browsingContext.setViewport', { context, viewport: { width, height } })
                await call('browsingContext.navigate', { context, url: url + '?shared', wait: 'complete' })
                await wait(signedIn ? "$('#content h1')" : "$('input[type=password]')")
                await run(tab)
                await settle()
              } finally {
                await call('browsingContext.close', { context })
                context = first
              }
            },
            reload: () => call('browsingContext.reload', { context, wait: 'complete' }),
            async viewport(w, h) {
              await call('browsingContext.setViewport', { context, viewport: { width: w, height: h } })
              await wait(`innerWidth===${w} && innerHeight===${h}`)
            },
            snap: (page) => screenshot(call, context, label + '-' + page),
            async shot(page) {
              if (name === 'pages' && process.argv.includes('--screenshots')) {
                await screenshot(call, context, label + '-' + page)
              }
            },
          }
          await scenario(tab)
          await settle()
          check()
        } catch (e) {
          controller.signal.throwIfAborted()
          const file = await screenshot(call, context, label + '-failure')
            .catch(err => 'Screenshot failed: ' + err.message)
          throw Error(label + ': ' + e.message + '\n' + file)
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
  if (!selected.length || args.length > 1) throw Error('Choose one of ' + Object.keys(scenarios).join(', '))
  await withFirefox(controller.signal, run)
} catch (e) {
  console.error(e.message)
  process.exitCode = 1
}
