const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium',
    args: ['--no-sandbox'],
  });
  const ctx = await browser.newContext();
  let p = await ctx.newPage();
  const base = 'http://localhost:3000';
  const captured = [];
  p.setDefaultTimeout(10000);
  try {
    await p.goto(base + '/templates/demo-pet?stepMs=900');
    await p.getByRole('button', { name: /demo01/ }).click();
    await p.locator('input[type=file]').setInputFiles('/uploads/pet.jpg');
    await p.route('**/api/v1/tasks', async (route) => {
      if (route.request().method() !== 'POST') return route.continue();
      const response = await route.fetch();
      captured.push([response.status(), (await response.json()).id]);
      if (captured.length === 1) return route.abort();
      return route.fulfill({ response });
    });
    await p.locator('.primary').click();
    await p.getByText('确认原提交', { exact: true }).click();
    await p.locator('.success').waitFor();
    assert.deepEqual(
      captured.map((i) => i[0]),
      [202, 200],
    );
    assert.equal(captured[0][1], captured[1][1]);
    const id = captured[0][1];
    await p.route(
      '**/api/v1/tasks/' + id,
      (route) => route.fulfill({ status: 503, body: 'offline' }),
      { times: 1 },
    );
    await p.getByText('状态暂时无法更新', { exact: false }).waitFor();
    const row = p.locator('article').filter({ has: p.locator('[title="' + id + '"]') });
    assert.equal(await row.locator('.failed').count(), 0);
    await p.getByText('重新查询').click();
    await p.locator('.job .spin').waitFor();
    await p.close();
    await new Promise((resolve) => setTimeout(resolve, 6500));
    p = await ctx.newPage();
    await p.goto(base + '/history');
    await p
      .locator('article')
      .filter({ has: p.locator('[title="' + id + '"]') })
      .getByText('制作成功')
      .waitFor({ timeout: 8000 });
    const first = await p.evaluate(
      async () =>
        (await (await fetch('/api/v1/me', { headers: { 'X-Profile': 'USER' } })).json()).id,
    );
    await require('./login.cjs')(p, 'demo02');
    const statuses = await p.evaluate(
      async ({ id, first }) => {
        const person = await (
          await fetch('/api/v1/me', { headers: { 'X-Profile': 'USER' } })
        ).json();
        const read = (path, expected) =>
          fetch('/api/v1/tasks/' + id + path, {
            headers: { 'X-Profile': 'USER', 'X-Expected-User': expected },
          }).then((r) => r.status);
        return Promise.all([read('', person.id), read('/result', person.id), read('', first)]);
      },
      { id, first },
    );
    assert.deepEqual(statuses, [404, 404, 409]);
    console.log(
      'PASS lost response/replay, temporary 503/manual recovery, close page/reopen, ownership',
      captured,
      statuses,
    );
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
