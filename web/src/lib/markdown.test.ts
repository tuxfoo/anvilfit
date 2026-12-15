// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
import { plainText, renderMarkdown, videoFor } from './markdown';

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
