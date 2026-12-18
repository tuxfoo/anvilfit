// SPDX-License-Identifier: AGPL-3.0-or-later
async function login({ evaluate, wait }) {
  await wait(" $('input[type=password]')")
  await evaluate(`for (const [type, value] of [['email','kit@example.test'],['password','imaginary-password']]) {
    const field = $('input[type='+type+']')
    field.value = value
    field.dispatchEvent(new Event('input', { bubbles: true }))
  }
  $('form .primary').click()`)
  await wait("$('main h1')")
}
export const scenarios = {
  async pages(t) {
    await login(t)
    await t.wait("$('main').innerText.includes('Water')")
    await t.evaluate("$('nav .who button').click()")
    await t.wait("$('input[type=password]')")
  },
}
