# Translating AnvilFit

AnvilFit is written in English. You can add your language without changing any code: the website's text
lives in one file per language, and anything you haven't translated yet simply shows in English.

## The website

The English text is in [`web/src/i18n/en.json`](../web/src/i18n/en.json). To add a language:

1. Copy `en.json` to a file named after the language's code, e.g. `de.json` (German), `pt-BR.json`
   (Brazilian Portuguese), `fr.json`. Use a [BCP 47](https://www.rfc-editor.org/info/bcp47) tag: a
   two-letter language, optionally followed by a region (`pt-BR`) or script (`zh-Hant`).
2. Translate the values (the text on the right), not the keys (on the left). You can delete entries you
   don't want to translate yet; English is shown for those.
3. Build or run the website (`npm run dev` in `web/`). Your language appears under Settings → Language
   and on the sign-in page. People whose browser is set to your language get it automatically.

The build checks every translation file (`npm run i18n` runs the same check) and tells you how much is
translated. It stops the build if a translation would break something, as below.

### Placeholders, tags and plurals

- **`{name}`** is filled in by the website (a person's name, a number, a date). Keep every placeholder,
  spelled exactly the same; you can move it anywhere in your sentence.
- **`<link>…</link>`, `<strong>…</strong>`, `<code>…</code>`** mark words that become a link or bold
  text. Keep the tags and translate the words between them.
- **Plurals** look like this:

  ```json
  "members": { "one": "{count} member", "other": "{count} members" }
  ```

  Use the forms your language needs: `zero`, `one`, `two`, `few`, `many` and `other` (always required).
  The [Unicode plural rules](https://www.unicode.org/cldr/charts/latest/supplemental/language_plural_rules.html)
  list which forms each language uses. A form may leave out `{count}` (e.g. "a member").

Dates, times and numbers are formatted by the browser for the chosen language, so you don't translate
those.

### Checking your translation in place

In a development build (`npm run dev`), Settings → Language also offers **Pseudo (for translators)**:
English with accents and brackets, like `[Ţöðáý···]`. Any text still in plain English on a page isn't in
the message files yet (the website is moving its text there page by page), and anything cut off shows
where a longer translation would need more room.

## The Android app

The app is being moved to Android's standard `res/values/strings.xml`. Once a screen's text is there,
translations go in `res/values-xx/strings.xml` (e.g. `values-de/`), which Android picks by the phone's
language.

## Messages from the server

Most errors are caught in the website before anything is sent, so they are in the message files like the
rest. Errors that only the server can know about (a wrong password, an expired invite, a full photo
store, too many attempts) come with a stable `code`, and the website shows them from the `server`
section of the message files, e.g. `server.invite_invalid`. Values such as `{minutes}` come from the
server. Other server messages are shown in English as the server wrote them.

Some text is written by the people running a server, not by AnvilFit: the community rules, the sign-in
page tagline and the gym's name. Those stay as they wrote them.
