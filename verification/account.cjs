const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');

(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium',
    args: ['--no-sandbox'],
  });
  const ctx = await browser.newContext({ viewport: { width: 1360, height: 920 } });
  const page = await ctx.newPage();
  const base = 'http://localhost:3000';
  page.setDefaultTimeout(12000);
  const shot = (name) =>
    page.screenshot({ path: (process.env.SHOTS || '/tmp') + '/' + name + '.png', fullPage: true });
  const login = async (account) => {
    await page.goto(base + '/login');
    const button = page.locator('.demos button').filter({ hasText: account });
    await button.click();
    assert.equal(await page.locator('#account').inputValue(), account);
    if (account === 'demo01')
      await shot(page.viewportSize().width < 600 ? 'sign-in-mobile' : 'sign-in');
    await page.locator('.primary').click();
    await page
      .locator('.memberHead')
      .getByText('@' + account, { exact: false })
      .waitFor();
  };
  async function getFile(button, suffix) {
    const [dl] = await Promise.all([page.waitForEvent('download'), button.click()]);
    assert.ok(dl.suggestedFilename().endsWith(suffix));
    return fs.readFile(await dl.path());
  }
  try {
    await login('demo01');
    await page.goto(base + '/templates/demo-postcard?stepMs=350');
    await page.locator('input[type=file]').nth(0).setInputFiles('/uploads/postcard.jpg');
    await page.locator('input[type=file]').nth(1).setInputFiles('/uploads/flower.png');
    const ids = [];
    for (let i = 0; i < 2; i++) {
      const [response] = await Promise.all([
        page.waitForResponse((r) => r.url().endsWith('/tasks') && r.request().method() === 'POST'),
        page.locator('.primary').click(),
      ]);
      assert.equal(response.status(), 202);
      ids.push((await response.json()).id);
    }
    await page.goto(base + '/profile');
    const rows = ids.map((id) =>
      page.locator('article').filter({ has: page.locator('[title="' + id + '"]') }),
    );
    await rows[0].locator('summary').click();
    await rows[0].locator('.timeline li').nth(1).waitFor();
    await shot('progress');
    for (const row of rows) await row.locator('em').waitFor();
    await rows[0].locator('.timeline li').nth(8).waitFor();
    await page.reload();
    await rows[0].locator('.art img').waitFor();
    const jpeg = await getFile(rows[0].getByRole('button', { name: '下载' }), '.jpg');
    assert.equal(jpeg.readUInt16BE(0), 0xffd8);
    for (const row of rows) await row.getByRole('checkbox').check();
    await shot('member');
    const zip = await getFile(page.locator('.zip'), '.zip');
    assert.equal(zip.readUInt32LE(0), 0x04034b50);
    for (const id of ids) assert.ok(zip.includes(Buffer.from(id + '.jpg')));
    await login('demo02');
    assert.equal(await rows[0].count(), 0);
    await page.setViewportSize({ width: 375, height: 820 });
    await login('demo01');
    await rows[0].locator('.art img').waitFor();
    await rows[0].locator('summary').click();
    await rows[0].locator('.timeline li').nth(8).waitFor();
    await shot('member-mobile');
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 375);
    const second = await ctx.newPage();
    await second.goto(base + '/history');
    await second.locator('article').first().waitFor();
    await page.locator('.memberActions button').click();
    await page.locator('.memberHead').getByText('访客 A').waitFor();
    await second.getByText('还没有制作记录').waitFor();
    console.log(
      'PASS login, two jobs, event history, JPEG, ZIP, account switching, mobile, tab logout',
    );
  } catch (e) {
    await shot('account-error');
    console.error(e, await page.locator('body').innerText());
    process.exitCode = 1;
  } finally {
    await browser.close();
  }
})();
