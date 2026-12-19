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
    await p.goto(site + '/login');
    await p.getByText('注册私人账号').click();
    const name = 'tester' + Date.now();
    const password = require('node:crypto').randomUUID();
    await p.locator('#account').fill(name);
    await p.locator('#password').fill(password);
    await p.locator('.primary').click();
    await p.locator('.memberHead').getByText(name, { exact: true }).waitFor();
    await p.goto(site + '/templates/demo-diary');
    for (const [i, photo] of ['postcard.jpg', 'flower.png', 'pet.jpg'].entries())
      await p
        .locator('input[type=file]')
        .nth(i)
        .setInputFiles('/uploads/' + photo);
    const start = Date.now();
    for (let i = 0; i < 2; i++) {
      await p.locator('.primary').click();
      await p.locator('article').nth(i).waitFor();
    }
    await p.getByText('前方还有 1 个任务').waitFor();
    await p.locator('article').last().locator('summary').click();
    await p.getByText('版式编排', { exact: true }).first().waitFor();
    await p.screenshot({ path: (process.env.SHOTS || '/tmp') + '/seven.png', fullPage: true });
    await p.locator('article').last().locator('em').waitFor();
    const elapsed = Date.now() - start;
    assert.ok(elapsed >= 21000);
    await p.locator('.timeline li').nth(8).waitFor();
    console.log(
      'PASS private account, queue position, actual steps and first result after',
      elapsed,
      'ms',
    );
    await p.goto(site + '/profile');
    await p.locator('.memberActions button').click();
    await p.getByText('访客 A', { exact: true }).first().waitFor();
    await p.goto(site + '/login');
    await p.locator('#account').fill(name);
    await p.locator('#password').fill('wrong-password');
    await p.locator('.primary').click();
    await p.getByText('账号或密码错误').waitFor();
    await p.locator('#password').fill(password);
    await p.locator('.primary').click();
    await p.locator('.memberHead').getByText(name, { exact: true }).waitFor();
    await p.locator('article em').nth(1).waitFor();
    console.log('PASS logout, wrong password, login, personal history and second completed task');
  } finally {
    await b.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
