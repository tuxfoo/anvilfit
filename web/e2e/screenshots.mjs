// SPDX-License-Identifier: AGPL-3.0-or-later
// The website screenshots in docs/images, taken from a demo server (made-up data only):
//   node e2e/screenshots.mjs http://127.0.0.1:8097 /tmp/shots
// Then shrink them into the docs (see docs/demo-server.md, "Screenshots for the documentation").
// Never point this at a server with real people's data.
import { withFirefox } from './firefox.mjs'
import { mkdir, writeFile } from 'node:fs/promises'

const [base = 'http://127.0.0.1:8080', out = 'screenshots'] = process.argv.slice(2)
const origin = new URL(base).origin

async function signIn(who) {
  const res = await fetch(`${origin}/api/v1/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: `${who}@demo.example`, password: 'anvilfit demo', deviceName: 'screenshots' }),
  })
  if (!res.ok) throw new Error(`${who}: sign-in failed (${res.status}); is this a seeded demo server?`)
  const { token } = await res.json()
  // Agree to the community rules, so their prompt doesn't cover the pages.
  await fetch(`${origin}/api/v1/account/rules`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  return token
}

const riley = await signIn('riley')
const coach = await signIn('coach')
const admin = await signIn('admin')
// The browser in the accounts' own time zone, so there's no "your device is elsewhere" banner.
const settings = await (await fetch(`${origin}/api/v1/settings`, { headers: { Authorization: `Bearer ${riley}` } })).json()
process.env.FIREFOX_TZ = settings.timeZone || 'UTC'
const conversations = await (await fetch(`${origin}/api/v1/messages`, { headers: { Authorization: `Bearer ${riley}` } })).json()
const coachChat = conversations[0]?.id ?? ''

const shots = [
  // [file, token, route, width, height]
  ['web-today', riley, 'today', 1366, 860],
  ['web-heart', riley, 'heart', 1366, 860],
  ['web-sleep', riley, 'sleep', 1366, 860],
  ['web-energy', riley, 'energy', 1366, 860],
  ['web-messages', riley, `messages?c=${encodeURIComponent(coachChat)}`, 1366, 860],
  ['web-phone-today', riley, 'today', 390, 844],
  ['web-members', coach, 'members', 1366, 860],
  ['web-coaching-tasks', coach, 'coaching?tab=tasks', 1366, 860],
  ['web-admin', admin, 'admin', 1366, 860],
]

await mkdir(out, { recursive: true })
await withFirefox(new AbortController().signal, async (call) => {
  const { context } = await call('browsingContext.create', { type: 'tab' })
  for (const [file, token, route, width, height] of shots) {
    await call('browsingContext.setViewport', { context, viewport: { width, height } })
    await call('browsingContext.navigate', { context, url: `${origin}/`, wait: 'complete' })
    await call('script.evaluate', { expression: `localStorage.setItem('anvilfit.token', ${JSON.stringify(token)})`, target: { context }, awaitPromise: false })
    await call('browsingContext.navigate', { context, url: `${origin}/#/${route}`, wait: 'complete' })
    await call('browsingContext.reload', { context, wait: 'complete' })
    await new Promise((r) => setTimeout(r, 3500)) // charts and avatars load after the page
    const { data } = await call('browsingContext.captureScreenshot', { context })
    await writeFile(`${out}/${file}.png`, Buffer.from(data, 'base64'))
    console.log(file)
  }
})
