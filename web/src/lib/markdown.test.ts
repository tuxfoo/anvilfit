// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { inlinePhotoIds, photoMarkdown, plainText, renderMarkdown, videoFor } from './markdown';

test('headings, list switches, paragraphs and inline formatting', () => {
  assert.equal(renderMarkdown('## Plan\r\n- **Warm up**\n- *Walk*\n1. Rest\n\n`*literal*`\n\\*plain\\*'),
    '<h3>Plan</h3><ul><li><strong>Warm up</strong></li><li><em>Walk</em></li></ul><ol><li>Rest</li></ol><p><code>*literal*</code><br>*plain*</p>');
  assert.equal(plainText('## Plan\n**See** [notes](https://example.test)'), 'Plan See notes');
});

test('HTML stays text and non-web schemes never become links', () => {
  assert.equal(renderMarkdown('<b title="x">A & B</b>'), '<p>&lt;b title=&quot;x&quot;&gt;A &amp; B&lt;/b&gt;</p>');
  for (const url of ['javascript:alert(1)', 'JaVaScRiPt:void(0)', 'data:text/html,hello', '//example.test']) {
    assert.doesNotMatch(renderMarkdown(`[click](${url})`), /<a\b|href=/);
    assert.equal(videoFor(url), null);
  }
});

test('links escape query strings and keep trailing punctuation outside', () => {
  assert.equal(renderMarkdown('[go](https://example.test/?a=1&b=2)'),
    '<p><a href="https://example.test/?a=1&amp;b=2" target="_blank" rel="noopener noreferrer nofollow">go</a></p>');
  assert.equal(renderMarkdown('See https://example.test.', { editor: true }),
    '<p>See <a href="https://example.test">https://example.test</a>.</p>');
});

test('standalone video links defer loading and preserve the start time', () => {
  const url = 'https://youtu.be/abcdefghijk?t=1h2m3s';
  assert.equal(videoFor(url)?.embed, 'https://www.youtube-nocookie.com/embed/abcdefghijk?autoplay=1&rel=0&start=3723');
  assert.equal(videoFor('https://youtu.be.example.test/abcdefghijk'), null);
  assert.match(renderMarkdown(url), /data-embed=/);
  assert.doesNotMatch(renderMarkdown(url), /<iframe| src=/);
  assert.doesNotMatch(renderMarkdown('See ' + url), /data-embed=/);
});

test('pictures in the text: their own line, a real id, escaped alt text', () => {
  const id = '0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f';
  const md = `Form check:\n${photoMarkdown(id, 'Squat <depth>]')}\nKeep the chest up.`;
  assert.equal(md.split('\n')[1], `![Squat <depth>](photo:${id})`);
  const html = renderMarkdown(md);
  assert.match(html, new RegExp(`<figure class="inline-photo" data-photo="${id}"><img alt="Squat &lt;depth&gt;"></figure>`));
  assert.match(html, /^<p>Form check:<\/p><figure/);
  assert.match(renderMarkdown(md, { editor: true }), /<div class="photo-chip" contenteditable="false" data-photo=/);
  assert.deepEqual(inlinePhotoIds(`${md}\n${photoMarkdown(id)}`), [id]);
  assert.equal(plainText(md), 'Form check: Keep the chest up.');
  // Not on its own line, not a UUID, or a web address: plain text, never an image.
  for (const bad of [`See ![x](photo:${id}) here`, '![x](photo:../../etc)', '![x](https://example.test/a.png)']) {
    assert.doesNotMatch(renderMarkdown(bad), /<img|<figure/, bad);
  }
  // Quotes in the alt text stay inside the attribute.
  assert.doesNotMatch(renderMarkdown(`![x" onerror="y](photo:${id})`), /onerror="/);
});

test('link labels and destinations stay separate in both modes', () => {
  for (const editor of [true, false]) {
    const html = renderMarkdown('[A \\[1\\] & B](https://example.test/"x"?a=1&b=2)', { editor });
    assert.match(html, /^<p><a href="https:\/\/example.test\/&quot;x&quot;\?a=1&amp;b=2"/);
    assert.match(html, />A \[1\] &amp; B<\/a><\/p>$/);
    assert.equal(html.includes('target='), !editor);
    assert.equal(renderMarkdown('A\0B &lt;C&gt;', { editor }), '<p>A�B &amp;lt;C&amp;gt;</p>');
  }
});

test('picture length is measured before HTML escaping', () => {
  const md = photoMarkdown('0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f', '&'.repeat(200));
  for (const editor of [true, false]) {
    assert.ok(renderMarkdown(md, { editor }).includes(`<img alt="${'&amp;'.repeat(200)}">`));
  }
});

test('links and players require absolute web URLs without credentials', () => {
  for (const url of ['https://', 'https://person@youtu.be/abcdefghijk', 'https://example.test:99999']) {
    assert.equal(videoFor(url), null);
    assert.doesNotMatch(renderMarkdown(url), /href=/);
  }
  assert.equal(videoFor('https://vimeo.com/123456')?.provider, 'Vimeo');
  assert.equal(videoFor('https://video.example/w/abcdefghijklmnopqrstuv')?.provider, 'PeerTube');
});
