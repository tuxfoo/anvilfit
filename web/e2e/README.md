# Firefox browser checks

From `web/`, use Node 24+ with built-in WebSocket, the web build dependencies
and a recent Firefox with WebDriver BiDi. Set `FIREFOX_BIN` if Firefox isn't on
PATH. No driver, running server or account is needed.

```sh
npm run e2e
npm run e2e -- diary
npm run e2e -- pages --screenshots
```

Each command builds production assets, then runs at 1366×900 and 390×844.
Choose `pages`, `diary`, `recovery`, `messages`, `groups`, `members`, `settings` or `keyboard`.
Failures exit 1 and save the failed page in `e2e/artifacts/`. Screenshot mode
also saves login and each dashboard page there. Copy the PNGs elsewhere
before comparing another build, as filenames repeat. To run an existing
`dist/` directly, use `node e2e/run.mjs pages --screenshots`. Set `TRACE=1`
to print API requests.

## Adding a scenario

Add an async method to `scenarios` in `scenarios.mjs`. Start with
`await login(t)` and `await open(t, 'log')`, then use `t.click`, `t.fill`
or `t.key`. Wait for visible results with `t.wait` (a browser expression,
where `$(selector)` returns the first match). For stub state, pass a function
such as `await t.wait(() => t.api.loggedOut)`. A quiet network (`t.settle()`)
doesn't guarantee the app has applied a response. Call `await t.evaluate('audit()')`
after opening new UI to check visible control names and horizontal overflow.
Add explicit method and path handlers to `api.mjs` for new requests.
Unexpected routes, browser errors and off-host requests fail the run.

## Scope

Each scenario gets a new tab and in-memory stub. The app sees a fixed
Wednesday at noon UTC, with real timers. The stub serves fictional admin
data and models selected writes, a 401 and a failed post. It cannot verify
server validation, permissions, storage or actual session expiry. Clicks and
form input use DOM events, keyboard actions use BiDi, and Firefox accepts
confirmation prompts. A narrow viewport doesn't simulate touch or a phone
keyboard. The DOM name check is a smoke test. Check screen-reader output
and real devices separately.
