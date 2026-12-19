const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium',
    args: ['--no-sandbox'],
  });
  const context = await browser.newContext({ viewport: { width: 1440, height: 890 } });
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const url = 'http://localhost:3000';
  page.on('pageerror', (e) => console.log('pageerror', e.message));
  page.on('response', async (r) => {
    if (r.url().includes('api/v1') && r.status() >= 400)
      console.log('response', r.status(), r.url(), (await r.text().catch(() => '')).slice(0, 160));
  });
  const shot = (name) => page.screenshot({ path: '/tmp/' + name + '.png', fullPage: true });
  try {
    await page.goto(url);
    await page.locator('.card').first().waitFor();
    await page.waitForLoadState('networkidle');
    assert.equal(await page.locator('.card').count(), 6);
    await shot('gallery');
    await page.getByText('宠物写真', { exact: true }).click();
    await page.locator('.card').nth(2).waitFor({ state: 'detached' });
    assert.equal(await page.locator('.card').count(), 2);
    await page.goto(url + '/templates/demo-postcard?stepMs=550');
    await page.getByRole('button', { name: /demo01/ }).click();
    const input = page.locator('input[type=file]');
    await input.nth(1).setInputFiles('/uploads/flower.png');
    await input.nth(0).setInputFiles('/uploads/postcard.jpg');
    const submit = page.locator('.primary');
    await page.waitForSelector('.primary:enabled');
    await shot('ready');
    async function create() {
      const [response] = await Promise.all([
        page.waitForResponse((r) => r.url().endsWith('/tasks') && r.request().method() === 'POST'),
        submit.click(),
      ]);
      assert.equal(response.status(), 202);
      const id = (await response.json()).id;
      const row = page.locator('article').filter({ has: page.locator('[title="' + id + '"]') });
      await row.waitFor();
      return row;
    }
    const first = await create();
    const second = await create();
    await page.reload();
    await page.locator('article').nth(1).waitFor();
    await page.locator('.job .spin').first().waitFor();
    await shot('running');
    await first.locator('em').waitFor();
    await second.locator('em').waitFor();
    await page.locator('.art img').first().waitFor();
    await page.locator('.art').first().click();
    await page.locator('dialog.preview[open]').waitFor();
    await page.keyboard.press('Escape');
    await require('./login.cjs')(page, 'demo02');
    assert.equal(await first.count(), 0);
    await page.goto(url + '/templates/demo-pet?stepMs=300&failAt=GENERATE');
    await input.first().setInputFiles('/uploads/pet.jpg');
    const failed = await create();
    await page.goto(url + '/history');
    await failed.getByText('制作失败 · 画面合成').waitFor();
    await page.setViewportSize({ width: 375, height: 820 });
    await require('./login.cjs')(page, 'demo01');
    await first.locator('em').waitFor();
    await second.locator('em').waitFor();
    await page.goto(url + '/templates/demo-diary');
    await input.nth(2).waitFor({ state: 'attached' });
    await page.waitForLoadState('networkidle');
    await shot('mobile');
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 375);
    console.log(
      'PASS 6 templates, filtering, dual upload, 2 submissions, reload, preview, A/B isolation, failure, mobile',
    );
  } catch (e) {
    await shot('error');
    console.error(e, await page.locator('body').innerText());
    process.exitCode = 1;
  } finally {
    await browser.close();
  }
})();
