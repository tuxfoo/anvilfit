// SPDX-License-Identifier: AGPL-3.0-or-later
async function login({ evaluate, wait, shot }) {
  await wait("$('input[type=password]')")
  await evaluate("audit()")
  await shot("login")
  await evaluate(`for (const [type, value] of [['email','kit@example.test'],['password','imaginary-password']]) {
    const field = $('input[type='+type+']')
    field.value = value
    field.dispatchEvent(new Event('input', { bubbles: true }))
  }
  $('form .primary').click()`)
  await wait("$('#content h1')")
}

const headings = {
  today: 'Today', records: 'Personal records', heart: 'Heart rate', sleep: 'Sleep', mood: 'Mood',
  vitals: 'Vitals', energy: 'Calories & weight', log: 'Log', 'meal-plans': 'Meal plans',
  exercises: 'Exercises', workouts: 'Workouts', checkins: 'Check-ins', messages: 'Messages',
  groups: 'Groups', schedule: 'Schedule', settings: 'Settings', account: 'Account',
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

export const scenarios = {
  async pages(t) {
    await login(t)
    for (const page in headings) {
      try { await open(t, page) }
      catch (e) { throw Error(page + ': ' + e.message) }
    }
    await t.evaluate("$('nav .who button').click()")
    await t.wait("$('input[type=password]')")
  },
}
