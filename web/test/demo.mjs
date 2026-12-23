// Extra checks run by scripts/test-demo.mjs: use the demo the way a visitor would.
import assert from 'node:assert/strict';

export default async ({ page, name, shot }) => {
  const click = async (key) => {
    await page.click(`[data-key="${key}"]`);
    await new Promise((r) => setTimeout(r, 700));
  };
  const text = (selector) => page.$eval(selector, (e) => e.textContent);

  // Opens on a proven index.
  assert.match(await text('.headline'), /ms/);
  assert.ok(await page.$('.proof.selected'), 'no proof selected');

  await click('step:0');
  assert.equal(await page.$('.proof.selected'), null);
  await click('step:1');
  assert.ok(await page.$('.finding.open'), 'finding not opened');
  await click('play');
  await click('play');
  assert.ok(await page.$('.candidates[open]'), 'play did not reach the candidates');
  await shot('planner');

  // A query no index can help, chosen the way each screen offers it.
  if (name === 'phone') await page.select('[data-key="query-select"]', 'one-day-cast');
  else await click('query:one-day-cast');
  assert.match(await text('.candidates'), /IMMUTABLE/);
  await shot('cast');

  if (name !== 'phone') {
    await click('query:correlated-columns');
    await click('mode:estimate');
    assert.match(await text('.graph svg'), /~/);
    await click('option:0');
    await shot('join');
  }

  // Keyboard: tab to a plan node and open it.
  await page.focus(name === 'phone' ? '.outline button' : '.node:not(.leaving)');
  await page.keyboard.press('Enter');
  assert.ok(await page.$('[aria-pressed="true"][data-key^="node:"]'), 'keyboard selection');

  // Switching the language keeps the page in place and translates it.
  const lang = await page.$eval('html', (h) => h.lang);
  const other = lang === 'en' ? 'tr' : 'en';
  await click(`lang:${other}`);
  assert.equal(await page.$eval('html', (h) => h.lang), other);
  await click(`lang:${lang}`);
};
