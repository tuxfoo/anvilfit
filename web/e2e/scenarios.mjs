// SPDX-License-Identifier: AGPL-3.0-or-later
import assert from 'node:assert/strict'

async function login({ evaluate, wait, shot, fill, click }) {
  await wait("$('input[type=password]')")
  await evaluate('audit()')
  await shot('login')
  await fill('input[type=email]', 'kit@example.test')
  await fill('input[type=password]', 'imaginary-password')
  await click('form .primary')
  await wait("$('#content h1')")
}

const headings = {
  today: 'Today', records: 'Personal records', heart: 'Heart rate', sleep: 'Sleep', mood: 'Mood',
  vitals: 'Vitals', energy: 'Calories & weight', log: 'Log', 'meal-plans': 'Meal plans',
  exercises: 'Exercise library', workouts: 'Workout plans', checkins: 'Weight & body', messages: 'Messages',
  groups: 'Social', schedule: 'Schedule', settings: 'Settings', account: 'Account',
  members: 'Members', coaching: 'Coaching', admin: 'Server admin', goals: 'Set up your goal',
}

async function open(t, page) {
  if (page === 'goals') await t.evaluate("location.hash = '#/goals'")
  else await t.evaluate(`$('nav a[href="#/${page}"]').click()`)
  await t.wait(`$('main h1')?.innerText.trim() === '${headings[page]}'`)
  if (page === 'exercises') await t.wait("document.querySelector('main').innerText.includes('No exercises')")
  await t.settle()
  await t.evaluate('audit()')
  await t.shot(page)
}

const foodName = 'dialog[open] input[maxlength="200"]'
const calories = 'dialog[open] input[max="20000"]'
const saveFood = 'dialog[open] button.primary'

async function attachPhoto(t, form, avatar, picker = '.file-add input', type = 'image/png') {
  await t.evaluate(`(async () => {
    const input = $('${form} ${picker}')
    const transfer = new DataTransfer()
    transfer.items.add(new File([await (await fetch($('${avatar}').src)).blob()], 'walk.png', { type: '${type}' }))
    input.files = transfer.files
    input.dispatchEvent(new Event('change', { bubbles: true }))
  })()`)
}

async function attachNotes(t, selector, count = 1) {
  await t.evaluate(`(() => {
      const input = $('${selector} .file-add input')
      const transfer = new DataTransfer()
      for (let i = 0; i < ${count}; i++) transfer.items.add(new File(['Walk together'], 'session notes.txt', { type: 'text/plain' }))
      input.files = transfer.files
      input.dispatchEvent(new Event('change', { bubbles: true }))
    })()`)
}

async function addFood(t) {
  await t.click('main button.primary.writes')
  await t.fill(foodName, 'Pear toast')
  await t.evaluate(`[...$('dialog[open]').querySelectorAll('button')].find(b => b.innerText === 'Enter calories myself').click()`)
  await t.fill(calories, '321')
  await t.evaluate('audit()')
  await t.click(saveFood)
}

// The browser toggles immediately. Account re-enables sharing controls only after
// the save response has been applied (or the previous value restored).
async function toggleSharing(t, category, checked) {
  const selector = 'fieldset.share input[value=' + category + ']'
  await t.click(selector)
  await t.wait(`$('${selector}:enabled')?.checked === ${checked}`)
}

async function checkDialog(t, opener, selector = 'dialog[open]') {
  await t.wait(`$('${opener}')`)
  await t.evaluate(`$('${opener}').focus()`)
  await t.key('\uE007') // Enter
  await t.wait(`$('${selector}')?.contains(document.activeElement)`)
  await t.settle()
  await t.evaluate('audit()')
  await t.evaluate(`window.stops = [...$('${selector}').querySelectorAll('button,input,select,textarea,a[href],summary')]
    .filter(el => el.tabIndex >= 0 && !el.disabled && el.getClientRects().length)
    stops.at(-1).focus()`)
  await t.key('\uE004') // Tab
  await t.wait('document.activeElement === stops[0]')
  await t.key('\uE004', true)
  await t.wait('document.activeElement === stops.at(-1)')
  await t.key('\uE00C') // Escape
  await t.wait(`!$('${selector}') && document.activeElement === $('${opener}')`)
}

/** One Attach button in a composer, and its picker shows pictures (the most common attachment) with the files. */
async function oneAttach(b, form) {
  const accepts = JSON.parse(await b.evaluate(`JSON.stringify([...document.querySelector('${form}').querySelectorAll('input[type=file]:not([hidden])')].map(i => i.accept))`))
  assert.equal(accepts.length, 1, `${form} must have one Attach button`)
  assert.match(accepts[0], /^image\/\*,.*\.pdf/, `${form} Attach must offer pictures and files, got ${accepts[0]}`)
}

export const scenarios = {
  /** Ultra-wide screens: the page keeps its readable width, centred beside the menu (not hugging the left). */
  async wide(t) {
    await login(t)
    await t.viewport(3440, 1440)
    await t.settle()
    const [navRight, left, right] = JSON.parse(await t.evaluate("(() => { const n = $('nav').getBoundingClientRect(), m = $('main').getBoundingClientRect(); return JSON.stringify([n.right, m.left, m.right]) })()"))
    assert.ok(right - left <= 1400, 'main stays at most 1400 px wide, was ' + (right - left))
    const gapLeft = left - navRight, gapRight = 3440 - right
    assert.ok(Math.abs(gapLeft - gapRight) <= 2, `main is centred beside the menu (gaps ${gapLeft} and ${gapRight})`)
    if (process.argv.includes('--screenshots')) await t.snap('ultrawide')
  },
  /** Phones: a Menu button names the page and opens every page, grouped; picking one or Escape closes it. */
  async menu(t) {
    await login(t)
    const shown = (sel) => `(() => { const e = $('${sel}'); return !!e && getComputedStyle(e).display !== 'none' })()`
    if (Number(await t.evaluate('innerWidth')) > 760) {
      assert.equal(await t.evaluate(shown('nav .menu')), false, 'no Menu button beside the sidebar')
      assert.equal(await t.evaluate(shown('nav .links')), true)
      assert.ok(Number(await t.evaluate("document.querySelectorAll('nav .section h2').length")) >= 4, 'the sidebar has section headings')
      return
    }
    assert.equal(await t.evaluate(shown('nav .links')), false, 'the list starts closed')
    assert.equal(await t.evaluate("$('nav .menu .current').innerText.trim()"), 'Today')
    await t.click('nav .menu')
    await t.wait(shown('nav .links') + " && $('nav .menu').getAttribute('aria-expanded') === 'true'")
    await t.wait(shown('nav .who'))
    await t.click('nav a[href="#/sleep"]')
    await t.wait("$('main h1')?.innerText.trim() === 'Sleep' && $('nav .menu .current').innerText.trim() === 'Sleep'")
    await t.wait('!' + shown('nav .links'))
    await t.click('nav .menu')
    await t.wait(shown('nav .links'))
    await t.evaluate("audit(); $('nav ul a').focus()")
    await t.key('\uE00C')
    await t.wait("document.activeElement === $('nav .menu')")
    await t.wait('!' + shown('nav .links'))
  },
  async records(t) {
    await login(t)
    await open(t, 'records')
    // A left-out workout opens, so it can be checked before counting it again.
    await t.click('.excluded button.link')
    await t.wait("$('dialog[open]')?.innerText.includes('Fake drive')")
  },

  async settings(b) {
    await login(b)
    await open(b, 'settings')
    // About: the server's version and commit (the stub's), and this build's version.
    await b.wait(`$('.about dd:nth-of-type(2)')?.textContent === '9.9.9 (fedcba9)'`)
    assert.match(await b.evaluate("$('.about dd').textContent"), /^\d+\.\d+\.\d+/)
    await b.withSecondTab(async a => {
      await open(a, 'account')
      await toggleSharing(a, 'food', false)
      assert.deepEqual(a.api.savedSettings.hiddenFromCoaches, ['food'])
    })

    await b.fill('main input[max="240"]', '180')
    await b.reload()
    await b.wait(`$('main input[max="240"]')?.value === '180'`)
    await b.evaluate("window.saveStatus = $('form [role=status]')")
    await b.click('form .writes .primary')
    await b.wait("saveStatus?.isConnected && saveStatus.textContent.trim() === 'Settings saved.'")
    assert.equal(b.api.savedSettings.maxHrOverride, 180)
    assert.deepEqual(b.api.savedSettings.hiddenFromCoaches, ['food'], 'Settings must preserve Food hidden in another tab')

    assert.deepEqual(b.api.lastSettingsChange, { set: { maxHrOverride: 180 }, merge: {} })
    await open(b, 'account')
    const security = 'section[aria-labelledby=twofactor-h]'
    await b.click(security + ' button.primary')
    await b.wait(`document.activeElement === $('${security} input[type=password]')`)
    await b.evaluate('audit()')
    await b.click(security + ' form button[type=button]')
    await b.wait("document.activeElement === $('#twofactor-h')")
    await b.wait(`$('input[accept="image/png,image/jpeg"]') && $('.avatar img')?.naturalWidth === 1`)
    await b.evaluate(`(async () => {
      const input = $('input[accept="image/png,image/jpeg"]')
      const file = await (await fetch($('.avatar img').src)).blob()
      const transfer = new DataTransfer()
      transfer.items.add(new File([file], 'test.png', { type: 'image/png' }))
      input.files = transfer.files
      input.dispatchEvent(new Event('change', { bubbles: true }))
    })()`)
    await b.click('.row:has(.avatar) button.primary')
    await b.wait("$('.row:has(.avatar) button.danger') && $('.avatar img')?.naturalWidth === 1")
    assert.equal(b.api.lastPicture, 'kit-2')
    await b.evaluate('window.confirm = () => true')
    await b.click('.row:has(.avatar) button.danger')
    await b.wait("$('.avatar')?.innerText === 'K' && !$('.row:has(.avatar) button.danger')")
    assert.equal(await b.evaluate("$('fieldset.share input[value=food]').checked"), false)
    await toggleSharing(b, 'sleep', false)
    assert.deepEqual(b.api.lastSettingsChange, { add: { hiddenFromCoaches: ['sleep'] } })
    assert.deepEqual(b.api.savedSettings.hiddenFromCoaches, ['food', 'sleep'])
    await toggleSharing(b, 'sleep', true)
    assert.deepEqual(b.api.lastSettingsChange, { remove: { hiddenFromCoaches: ['sleep'] } })
    assert.deepEqual(b.api.savedSettings.hiddenFromCoaches, ['food'])
    assert.equal(b.api.savedSettings.maxHrOverride, 180)
  },
  async groups(t) {
    await login(t)
    await open(t, 'groups')
    await t.click('.list button')
    await t.wait("document.activeElement === $('main .layout h2') && !!$('main .layout h2')")
    await oneAttach(t, '.compose')
    await t.fill('.compose [role=textbox]', 'Sunrise walk')
    t.api.rejectPost = true
    await t.click('.compose .primary')
    await t.wait("$('main [role=alert]')?.innerText.includes('Please retry this post')")
    await t.wait("document.getElementById($('.compose [role=textbox]').getAttribute('aria-describedby'))?.textContent.includes('Please retry this post')")
    assert.equal(await t.evaluate("$('.compose [role=textbox]').innerText.trim()"), 'Sunrise walk')
    assert.equal(t.api.postAttempts, 1)
    await t.click('.compose .primary', true)
    await t.wait("$('.post .avatar img')?.naturalWidth === 1")
    await oneAttach(t, '.reply')
    await t.wait("$('.post')?.innerText.includes('Sunrise walk') && !$('.compose [role=textbox]').innerText.trim()")
    await t.settle()
    assert.equal(t.api.postAttempts, 2, 'Double click should add only one retry')
    assert.equal(await t.evaluate("document.querySelectorAll('.post').length"), 1)
    t.api.groupPhoto = true
    // A file picker can supply a PNG with an empty File.type.
    await attachPhoto(t, '.reply', '.post .avatar img', '.file-add input', '')
    await t.wait("$('.reply .pending img')?.naturalWidth === 1")
    await t.reload()
    await t.wait("$('.reply .pending img')?.naturalWidth === 1")
    // The restored picture leaves three slots. Warn about the fourth file.
    await attachNotes(t, '.reply', 4)
    await t.wait("$('.reply [role=alert]')?.innerText.includes('up to 4') && !$('.reply .file-add')")
    assert.equal(await t.evaluate("document.querySelectorAll('.reply .file-chip').length"), 3)
    await t.click('.reply .file-chip button')
    await t.click('.reply .file-chip button')
    await oneAttach(t, '.reply')
    await t.fill('.reply input', 'Count me in')
    await t.reload()
    await t.wait("$('.reply input')?.value === 'Count me in' && $('.reply .pending') && $('.reply .file-chip')?.innerText.includes('session notes.txt')")
    await t.click('.reply > button')
    await t.wait("$('.post .comments')?.innerText.includes('Count me in') && !$('.reply input').value")
    await t.wait("$('.post .comments .file-chip')?.innerText.includes('session notes.txt') && !$('.reply .file-chip') && !$('.reply .pending')")
    assert.deepEqual(t.api.replyPhotos, ['0c0ffee0-0000-4000-8000-00000000beef'])
    // A change to a post behind "Show older posts" shows straight away.
    t.api.addOlderPosts()
    await t.fill('.reply input', 'Me too')
    await t.click('.reply > button')
    await t.wait("$('.older')")
    await t.click('.older')
    await t.wait("document.querySelectorAll('.post').length === 3 && !$('.older')")
    await t.click('.post:last-child .tools .link')
    await t.fill('.post:last-child .edit [role=textbox]', 'Older walk, changed')
    // Returning to a visible tab runs the same poll as the timer. Trigger it while the
    // edit refresh is fetching its second page, before that page can be applied.
    await t.evaluate(`{
      const original = window.fetch
      window.fetch = (...args) => {
        if (String(args[0]).includes('/chats/oak?before=')) {
          window.fetch = original
          window.polledDuringEdit = true
          document.dispatchEvent(new Event('visibilitychange'))
        }
        return original(...args)
      }
    }`)
    await t.click('.post:last-child .edit .primary')
    await t.wait('window.polledDuringEdit')
    await t.wait("$('.post:last-child').innerText.includes('Older walk, changed') && !$('.post .edit')")
    assert.equal(await t.evaluate("document.querySelectorAll('.post').length"), 3)
    await t.evaluate('audit()')
  },
  async members(t) {
    await login(t)
    await open(t, 'members')
    const count = "document.querySelectorAll('main .who strong').length"
    await t.wait(count + ' === 10')
    await t.fill('.search input', 'PIKE')
    await t.wait(count + " === 1 && $('main .who strong').innerText === 'River Pike'")
    await t.fill('.search input', 'walk3@')
    await t.wait(count + " === 1 && $('main .who strong').innerText === 'Walker 3'")
    await t.fill('.search input', '')
    await t.wait(count + ' === 10')
    await t.fill('.search input', 'PIKE')
    await t.wait(count + ' === 1')
    await t.click('main li button.primary')
    await t.wait("$('.viewing')?.innerText.includes('sleep') && $('main h1')?.innerText === 'Today'")
    await t.settle()
    assert.equal(t.api.dayMember, 'river')
    assert.equal(await t.evaluate(`!!$('nav a[href="#/settings"]')`), false)
    await open(t, 'meal-plans')
    assert.equal(t.api.planMember, 'river')
    await t.click('main .head button.primary')
    await t.fill('.editor input[maxlength="100"]', 'River breakfast')
    await t.reload()
    await t.wait("$('.editor input')?.value === 'River breakfast'")
    await open(t, 'checkins')
    await t.fill('main input[max="700"]', '81.2')
    await t.click('.viewing button')
    await open(t, 'checkins')
    assert.equal(await t.evaluate(`$('main input[max="700"]').value`), '')
    await open(t, 'meal-plans')
    assert.equal(await t.evaluate("!!$('.editor')"), false)
    await open(t, 'settings')
  },
  async attachmentRace(t) {
    await login(t)
    await open(t, 'messages')
    await t.click('.list button')
    await t.wait("$('.thread .new .file-add input') && $('.list .avatar img')?.naturalWidth === 1")
    await attachNotes(t, '.thread', 3)
    await t.wait("document.querySelectorAll('.thread .new .file-chip').length === 3")
    // Let the editor finish a picture while the picker is uploading the fourth file.
    await t.evaluate(`{
      const send = XMLHttpRequest.prototype.send
      XMLHttpRequest.prototype.send = function (body) {
        XMLHttpRequest.prototype.send = send
        window.resumeFile = () => send.call(this, body)
      }
    }`)
    await attachNotes(t, '.thread')
    await t.wait("window.resumeFile && $('.thread .new .primary:disabled')")
    await attachPhoto(t, '.thread .new', '.list .avatar img', 'input[type=file][hidden]')
    await t.wait("$('.thread .new .photo-chip img')?.naturalWidth === 1")
    await t.evaluate('resumeFile()')
    await t.wait("$('.thread .new .primary:enabled') && $('.thread .new [role=alert]')?.innerText.includes('up to 4')")
    assert.equal(await t.evaluate("document.querySelectorAll('.thread .new .file-chip').length"), 3)
  },
  async messages(t) {
    await login(t)
    await open(t, 'messages')
    await t.wait("$('.list .avatar img')?.naturalWidth === 1")
    await t.wait("$('.list .unread')?.innerText === '1'")
    await t.click('.list button')
    await t.wait("document.activeElement === $('main .layout h2') && !!$('main .layout h2')")
    await t.wait("$('.thread')?.innerText.includes('Walk number 50') && !$('.list .unread')")
    await t.wait("$('.thread figure.inline-photo img[alt^=Old]') && !$('.thread figure.inline-photo img[src]')")
    // External formatting survives both import routes. Media and editor-only
    // metadata stay out of the live document (off-host requests fail this suite).
    for (const type of ['paste', 'drop']) {
      await t.evaluate(`{
        const box = $('.thread .new [role=textbox]')
        box.focus()
        getSelection().selectAllChildren(box)
        const data = new DataTransfer()
        data.setData('text/html', '<strong>Walk</strong><img src="https://example.test/walk.png"><div class="photo-chip" data-photo="00000000-0000-4000-8000-000000000001"></div>')
        const event = new Event('${type}', { bubbles: true, cancelable: true })
        Object.defineProperty(event, '${type === 'paste' ? 'clipboardData' : 'dataTransfer'}', { value: data })
        if (box.dispatchEvent(event)) throw Error('Native import was not cancelled')
        if (!box.querySelector('strong, b') || box.querySelector('img, [data-photo]')) throw Error('Unexpected import result')
      }`)
    }

    t.api.rejectFile = true
    await attachNotes(t, '.thread')
    await t.wait("$('.thread .new [role=alert]')?.innerText.includes('up to 5 MB')")
    await attachNotes(t, '.thread')
    await t.wait("$('.thread .new .file-chip')?.innerText.includes('session notes.txt')")
    // The same Attach button takes a picture, which goes up as a photo (shrunk, location removed), not as a file.
    await oneAttach(t, '.thread .new')
    await attachPhoto(t, '.thread .new', '.list .avatar img')
    await t.wait("$('.thread .new .photos .pending') && document.querySelectorAll('.thread .new .file-chip').length === 1")
    await t.fill('.thread .new [role=textbox]', 'Meet at noon')
    // Switch threads with another photo still uploading.
    await t.evaluate(`{
      const original = window.fetch
      window.fetch = (url, init) => {
        if (init?.method !== 'POST' || !url.startsWith('/api/v1/media')) return original(url, init)
        window.fetch = original
        window.pictureSignal = init.signal
        return new Promise((_, reject) => init.signal?.addEventListener('abort', () => reject(init.signal.reason)))
      }
    }`)
    await attachPhoto(t, '.thread .new', '.list .avatar img')
    await t.wait("$('.thread .new .primary:disabled') && $('.thread .new .file-add input:disabled')")
    if (Number(await t.evaluate('innerWidth')) <= 760) await t.click('main .chat .back')
    await t.click('.list li:nth-child(2) button')
    await t.wait("location.hash.includes('second') && $('.thread .new [role=textbox]') && !$('.thread .new [role=textbox]').innerText.trim() && !$('.thread .new .photos .pending') && !$('.thread .new .file-chip')")
    assert.equal(await t.evaluate('window.pictureSignal?.aborted'), true)
    await t.wait("$('.thread .new .file-add input:enabled') && !$('.thread .new [role=alert]')")
    await t.fill('.thread .new [role=textbox]', 'Other conversation')
    await open(t, 'log')
    await open(t, 'messages')
    await t.click('.list button')
    await t.wait("$('.thread .new [role=textbox]')?.innerText === 'Meet at noon'")
    await t.reload()
    await t.wait("$('.thread .new [role=textbox]')?.innerText === 'Meet at noon' && $('.thread .new .photos .pending') && $('.thread .new .file-chip')?.innerText.includes('session notes.txt')")
    // Formatting without Markdown: select the text, press Bold, and it arrives bold.
    await t.evaluate(`{ const box = $('.thread .new [role=textbox]'); box.focus(); const r = document.createRange(); r.selectNodeContents(box)
      const sel = getSelection(); sel.removeAllRanges(); sel.addRange(r); box.dispatchEvent(new MouseEvent('mouseup', { bubbles: true })) }`)
    await t.click('.thread .new .bar button[aria-pressed]')
    await t.click('.thread .new .primary')
    await t.wait("$('.comment.mine')?.innerText.includes('Meet at noon') && $('.comment.mine .md strong')?.innerText === 'Meet at noon'")
    assert.deepEqual([t.api.messages.at(-1).photos, t.api.messages.at(-1).files.map(f => f.name)], [['0c0ffee0-0000-4000-8000-00000000beef'], ['session notes.txt']])
    await t.reload()
    await t.wait("$('.comment.mine') && !$('.thread .new [role=textbox]').innerText.trim() && !$('.thread .new .photos .pending') && !$('.thread .new .file-chip')")
    // Capture the actual blob offered to Firefox without saving into the user's Downloads folder.
    await t.evaluate(`HTMLAnchorElement.prototype.click = function () {
      const name = this.download
      fetch(this.href).then(r => r.text()).then(text => window.downloaded = [name, text].join('|'))
    }`)
    await t.click('.comment.mine .download')
    await t.wait("window.downloaded === 'session notes.txt|Walk together'")
    await t.click('.comment.mine .acts button.link')
    await t.wait("document.activeElement === $('.comment.mine [role=textbox]')")
    await t.fill('.comment.mine [role=textbox]', 'Meet at one')
    await t.reload()
    await t.wait("$('.comment.mine [role=textbox]')?.innerText === 'Meet at one'")
    await t.click('.comment.mine .primary')
    await t.wait("$('.comment.mine')?.innerText.includes('Meet at one') && !$('.comment.mine [role=textbox]')")
    await t.click('.comment.mine .add')
    await t.evaluate('audit()')
    await t.key('\uE004')
    await t.wait("document.activeElement === $('.comment.mine .menu button')")
    await t.key('\uE00C')
    await t.wait("!$('.comment.mine .menu') && document.activeElement === $('.comment.mine .add')")
    await t.click('.comment.mine .add')
    await t.click('.comment.mine .menu button')
    const reacted = "$('.comment.mine [aria-pressed=true]')?.innerText.includes('👍 1')"
    await t.wait(reacted)
    assert.equal(await t.evaluate("$('.thread').innerText.includes('First walk')"), false)
    await t.click('.thread > button')
    await t.wait("$('.thread').innerText.includes('First walk')")
    await t.wait(reacted)
    await t.evaluate('audit()')
    // A pasted picture goes into the text where the cursor is, and arrives shown in the message.
    await t.fill('.thread .new [role=textbox]', 'Our route')
    await t.evaluate(`{ const box = $('.thread .new [role=textbox]'); box.focus(); const sel = getSelection(); sel.selectAllChildren(box); sel.collapseToEnd()
      const png = Uint8Array.from(atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='), c => c.charCodeAt(0))
      const data = new DataTransfer(); data.items.add(new File([png], 'image.png', { type: 'image/png' }))
      // Firefox empties the files of a scripted ClipboardEvent, so carry them on a plain paste event.
      const paste = new Event('paste', { bubbles: true, cancelable: true }); Object.defineProperty(paste, 'clipboardData', { value: data })
      box.dispatchEvent(paste) }`)
    await t.wait("$('.thread .new .photo-chip img')?.naturalWidth === 1")
    await t.reload()
    await t.wait("$('.thread .new .photo-chip img')?.naturalWidth === 1")
    await t.click('.thread .new .primary')
    await t.wait("[...document.querySelectorAll('.comment.mine')].at(-1)?.querySelector('figure.inline-photo img')?.naturalWidth === 1")
    const sent = t.api.messages.at(-1)
    assert.deepEqual(sent.photos, ['0c0ffee0-0000-4000-8000-00000000beef'])
    assert.match(sent.body, /^Our route\n+!\[[^\]]*]\(photo:0c0ffee0-0000-4000-8000-00000000beef\)/)
    // Shown in the text, so not again under it.
    assert.equal(await t.evaluate("[...document.querySelectorAll('.comment.mine')].at(-1).querySelectorAll('.photos img').length"), 0)
    await t.evaluate('audit()')
  },
  async keyboard(t) {
    await login(t)
    await open(t, 'log')
    await checkDialog(t, 'main button.primary.writes')
    await t.click('.sleep-form .primary')
    await checkDialog(t, 'main button.entry')
    await open(t, 'coaching')
    await checkDialog(t, '.picker .add', '[role=dialog]')
    await open(t, 'goals')
    await t.click('.wizard button.primary')
    await t.wait("document.activeElement === $('.wizard h2') && !!$('.wizard input[type=date]')")
    await t.evaluate('audit()')
  },
  async drafts(t) {
    await login(t)
    await open(t, 'coaching')
    await t.fill('main .card [role=textbox]', 'First announcement')
    await t.click('main .tabs button:nth-child(2)')
    await t.fill('main form input[maxlength="120"]', 'Long walk')
    await t.click('main .tabs button:first-child')
    await t.wait("$('main .card [role=textbox]')?.innerText === 'First announcement'")
    await t.click('main .tabs button:nth-child(2)')
    await t.wait(`$('main form input[maxlength="120"]')?.value === 'Long walk'`)
    await t.evaluate("$('nav .who button').click()")
    await t.wait("$('input[type=password]')")
    await t.wait(() => t.api.loggedOut)
    await login(t)
    await open(t, 'coaching')
    await t.wait("$('main .card [role=textbox]') && !$('main .card [role=textbox]').innerText.trim()")
  },
  async tabRecovery(t) {
    await login(t)
    await open(t, 'log')
    t.api.expire = true
    await addFood(t)
    await t.wait("document.body.innerText.includes('Your session expired')")
    await t.withSecondTab(login, false)
    await t.wait(`$('${foodName}')?.value === 'Pear toast' && $('${calories}').value === '321'`)
    await t.fill(foodName, 'Live draft')
    await t.withSecondTab(a => a.evaluate("localStorage.setItem('anvilfit.token', 'renewed-token')"))
    await t.wait(`$('${foodName}')?.value === 'Live draft'`)
    await t.withSecondTab(a => a.evaluate("localStorage.setItem('anvilfit.token', 'other-token')"))
    await t.wait("$('nav .who')?.textContent.includes('other@example.test') && $('main h1')")
    assert.equal(await t.evaluate("!!$('dialog[open]')"), false)
    await t.withSecondTab(a => a.evaluate("localStorage.setItem('anvilfit.token', 'test-token')"))
    await t.wait("$('nav .who')?.textContent.includes('kit@example.test') && $('main h1')")
    assert.equal(await t.evaluate("!!$('dialog[open]')"), false)
  },
  async recovery(t) {
    await login(t)
    await open(t, 'log')
    t.api.expire = true
    await addFood(t)
    await t.wait("document.body.innerText.includes('Your session expired')")
    assert.equal(t.api.writes.length, 0)
    await login(t)
    await t.wait(`location.hash === '#/log' && $('${foodName}')?.value === 'Pear toast' && $('${calories}').value === '321'`)
    await t.click(saveFood)
    await t.wait("$('.meal .entry')?.innerText === 'Pear toast'")
    assert.equal(t.api.writes.length, 1)
  },
  async diary(t) {
    await login(t)
    await open(t, 'log')
    await addFood(t)
    await t.wait("$('.meal .entry')?.innerText === 'Pear toast'")
    const [food] = t.api.writes
    assert.equal(food.payload.kcal, 321)
    await t.click('.meal .entry')
    await t.fill(foodName, 'Plum toast')
    await t.click(saveFood)
    await t.wait("$('.meal .entry')?.innerText === 'Plum toast'")
    await t.click('.meal .entry')
    await t.click('dialog[open] button.danger')
    await t.wait("!$('dialog[open]') && !$('.meal .entry')")
    assert.deepEqual(t.api.writes.map(r => [r.id, r.payload.name, r.deleted]), [
      [food.id, 'Pear toast', false], [food.id, 'Plum toast', false], [food.id, 'Plum toast', true],
    ])

    await t.fill('form input[max="5000"]', '375')
    await t.click('form:has(input[max="5000"]) .primary')
    await t.wait("$('main').innerText.includes('375')")
    assert.equal(t.api.writes.at(-1).payload.volumeMl, 375)
    await t.fill('.sleep-form input', '2026-12-15T22:30')
    await t.fill('.sleep-form label:nth-of-type(2) input', '2026-12-16T06:45')
    await t.reload()
    await t.wait("$('.sleep-form input')?.value === '2026-12-15T22:30'")
    await t.click('.sleep-form .primary')
    await t.wait("$('main button.entry')")
    const sleep = t.api.writes.at(-1)
    assert.equal(sleep.kind, 'sleep_session')
    assert.equal(Date.parse(sleep.endTime) - Date.parse(sleep.startTime), 495 * 60000)
    await open(t, 'sleep')
    await t.wait("$('.trends svg[role=img]')")
    await t.click('.trends button.small')
    await t.wait("$('.trends table tbody button.entry')")
    await checkDialog(t, '.trends table button.entry')
    await open(t, 'checkins')
    await t.fill('form input[max="700"]', '71.5')
    await t.click('form.form .primary')
    await t.wait("$('main').innerText.includes('71.5')")
    assert.deepEqual(t.api.writes.at(-1).payload, { type: 'WEIGHT', value: 71.5 })
    await t.evaluate('audit()')
  },
  async pages(t) {
    await login(t)
    const routes = await t.evaluate(`[...document.querySelectorAll('nav ul a')].map(a => a.hash.slice(2)).sort().join(',')`)
    assert.equal(routes, Object.keys(headings).filter(p => p !== 'goals').sort().join(','))
    for (const page in headings) {
      try { await open(t, page) }
      catch (e) { throw Error(page + ': ' + e.message) }
    }
    await open(t, 'coaching')
    await t.click('main .tabs button:nth-child(2)')
    await t.wait("$('main').innerText.includes('Not shared · River Pike')")
    assert.equal(await t.evaluate("!!$('main li > .bar')"), false)
    // No coach assigned yet. Opt out before the first assignment and check a fresh session.
    await open(t, 'account')
    await t.wait("$('main').innerText.includes('You can restore your files as private downloads and photos linked to imported records, up to your storage limit.')")
    t.api.rejectSettings = true
    await t.click('fieldset.share input[value=sleep]')
    await t.wait("$('main [role=alert]')?.innerText.includes('Settings unavailable')")
    assert.equal(await t.evaluate("$('fieldset.share input[value=sleep]').checked"), true, 'Failed opt-out must still show sharing on')
    await t.wait("document.getElementById($('fieldset.share input[value=sleep]').getAttribute('aria-describedby'))?.textContent.includes('Settings unavailable')")
    await t.fill('.privacy select', '500')
    await t.wait("$('.privacy select:enabled') && $('.privacy ~ [role=alert]')?.innerText.includes('Settings unavailable')")
    await t.wait("document.getElementById($('.privacy select').getAttribute('aria-describedby'))?.textContent.includes('Settings unavailable')")
    assert.equal(await t.evaluate("$('.privacy select').value"), '200', 'Failed change must show the saved radius')
    t.api.rejectSettings = false
    await toggleSharing(t, 'sleep', false)
    assert.deepEqual(t.api.savedSettings.hiddenFromCoaches, ['sleep'])
    await t.reload()
    await t.wait("$('fieldset.share input[value=sleep]')?.checked === false")
    // The checkbox renders from session settings before Account finishes its
    // authenticated requests. Let them finish before invalidating the token.
    await t.settle()
    await t.evaluate("$('nav .who button').click()")
    await t.wait("$('input[type=password]')")
    // The login form can appear before the fire-and-forget logout reaches the API.
    await t.wait(() => t.api.loggedOut)
    await t.settle()
    await t.reload()
    await t.wait("$('input[type=password]') && !$('nav')")
  },
}
