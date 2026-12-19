const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
(async () => {
  const b = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium',
    args: ['--no-sandbox'],
  });
  try {
    const p = await b.newPage({ viewport: { width: 1280, height: 890 } });
    const site = 'http://localhost:3000';
    p.setDefaultTimeout(35000);
    await require('./login.cjs')(p, 'demo02');
    await p.goto(site + '/templates/demo-diary');
    for (const [i, photo] of ['postcard.jpg', 'flower.png', 'pet.jpg'].entries())
      await p
        .locator('input[type=file]')
        .nth(i)
        .setInputFiles('/uploads/' + photo);
    const start = Date.now();
    const rows = [];
    for (let i = 0; i < 2; i++) {
      const [response] = await Promise.all([
        p.waitForResponse((r) => r.url().endsWith('/tasks') && r.request().method() === 'POST'),
        p.locator('.primary').click(),
      ]);
      const id = (await response.json()).id;
      rows.push(p.locator('article').filter({ has: p.locator('[title="' + id + '"]') }));
    }
    await p.getByText('前方还有 1 个任务').waitFor();
    await rows[0].locator('summary').click();
    await p.getByText('版式编排', { exact: true }).first().waitFor();
    await p.screenshot({ path: (process.env.SHOTS || '/tmp') + '/seven.png', fullPage: true });
    await rows[0].locator('em').waitFor();
    const elapsed = Date.now() - start;
    assert.ok(elapsed >= 21000);
    await p.locator('.timeline li').nth(8).waitFor();
    console.log(
      'PASS shared account, queue position, actual steps and first result after',
      elapsed,
      'ms',
    );
    await p.goto(site + '/profile');
    await p.locator('.memberActions button').click();
    await p.locator('.demos button').first().waitFor();
    await require('./login.cjs')(p, 'demo02');
    await rows[1].locator('em').waitFor();
    console.log('PASS logout, login, shared history and second completed task');
  } finally {
    await b.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
