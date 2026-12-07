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

All of the app's text is in Android's standard
`mobile/androidApp/src/main/res/values/strings.xml` (about 320 strings). To add a language:

1. Copy that file to `res/values-xx/strings.xml`, e.g. `values-de/` or `values-pt-rBR/`, and translate
   the text between the tags. Leave the `name="…"` alone, and leave out strings marked
   `translatable="false"`.
2. Keep placeholders such as `%1$s` and `%2$d`: each is a value the app fills in (a name, a number). You
   can move them around the sentence; the number says which value goes where.
3. Words that change with a number are `<plurals>`: give the forms your language needs (`one`, `few`,
   `many`, `other`, …); Android picks the right one.
4. Apostrophes and quotes need a backslash: `l\'app`, `\"word\"`.

Android chooses the language from the phone's settings, and from Android 13 also from **Settings → Apps →
AnvilFit → Language**, which lists every language that has a `values-xx` folder. Dates, times, weekday
names and number separators come from Android, so they are already right in every language. The
`strings.xml` keeps the website's wording where the two show the same thing (server errors are the
`server_*` strings, workout types the `exercise_*` ones), so a translation of one is a good start for
the other.

**Checking it:** debug builds include Android's pseudo languages. Turn on Developer options, add
"English (XA)" under Settings → System → Languages (or run
`adb shell cmd locale set-app-locales app.anvilfit.android --locales en-XA`), and every translated
string shows as `[Ŝţŕéţçĥéð ţéxţ one two]`: plain English left on the screen is text that still needs a
string, and anything cut off needs more room.

## Messages from the server

Most errors are caught in the website before anything is sent, so they are in the message files like the
rest. Errors that only the server can know about (a wrong password, an expired invite, a full photo
store, too many attempts) come with a stable `code`, and the website shows them from the `server`
section of the message files, e.g. `server.invite_invalid`. Values such as `{minutes}` come from the
server. The Android app does the same with its `server_*` strings (`errorText` in `Strings.kt`). Other
server messages are shown in English as the server wrote them.

Push notifications work the same way: the server sends the facts (who did what to whose workout)
next to its English sentence, and the website and the app word them from their own messages. On the
website that's the `notify` section, which the page hands to its service worker whenever the language
is set; in the app it's the `notify_*` strings. A browser or app that doesn't know a notification type
yet shows the server's English.

The default community rules are in the message files too (`rules.defaultText` on the website,
`rules_default` in the app), shown while a server hasn't written its own. Text written by the people
running a server (their own rules, the sign-in page tagline, the gym's name) stays as they wrote it.
When translating the default rules, keep their meaning exact: people agree to them.
