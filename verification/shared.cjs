const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');

(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium',
    args: ['--no-sandbox'],
  });
  try {
    for (const host of ['127.0.0.1', 'localhost']) {
      const ctx = await browser.newContext({
        viewport: { width: host === 'localhost' ? 375 : 1280, height: 800 },
      });
      const page = await ctx.newPage();
      const url = 'http://' + host + ':3000';
      const failures = [];
      page.setDefaultTimeout(8000);
      page.on('pageerror', (err) => failures.push(err.message));
      page.on('response', (r) => {
        if (r.status() >= 400) failures.push(r.url() + ' ' + r.status());
      });
      await page.addInitScript(() => {
        Object.defineProperty(window, 'localStorage', {
          get() {
            throw new Error('storage blocked');
          },
        });
      });
      const shot = (name) =>
        page.screenshot({ path: (process.env.SHOTS || '/tmp') + '/' + host + '-' + name + '.png' });
      await page.goto(url);
      const header = page.locator('.accountNav');
      await header.getByText('登录', { exact: true }).waitFor();
      assert.equal(await header.locator('.profile').count(), 0);
      await header.getByText('登录', { exact: true }).click();
      await page.locator('.demos button').first().waitFor();
      assert.equal(await page.locator('.demos button').count(), 2);
      assert.equal(await page.getByText(/注册|访客/).count(), 0);
      await shot('login');
      await page.getByRole('button', { name: /demo01/ }).click();
      await page.waitForURL(url + '/profile');
      await page.locator('.memberHead').getByText('@demo01').waitFor();
      assert.equal(await header.locator('.loginLink').count(), 0);
      await page.reload();
      await header.getByText('林溪', { exact: true }).waitFor();
      await page.locator('.memberHead').waitFor();
      await shot('profile');
      await page.getByText('切换账号').click();
      await page.getByRole('button', { name: /demo02/ }).click();
      await page.locator('.memberHead').getByText('@demo02').waitFor();
      const other = await ctx.newPage();
      await other.goto(url);
      await other.locator('.accountNav .profile').waitFor();
      await page.getByText('退出登录').click();
      await other.locator('.accountNav .loginLink').waitFor();
      await page.locator('.demos button').first().waitFor();
      assert.equal(await page.locator('.profile').count(), 0);
      assert.equal(
        await page.evaluate(() => document.documentElement.scrollWidth),
        page.viewportSize().width,
      );
      assert.deepEqual(failures, []);
      console.log('PASS', host, 'no storage, two accounts, header, switch, refresh, logout');
      await ctx.close();
    }
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
