// Shared accounts keep their history across independent test runs.
module.exports = async function login(page, username) {
  await page.goto('http://localhost:3000/login');
  const button = page.getByRole('button', { name: new RegExp(username) });
  await button.waitFor();
  if (await button.isDisabled()) await page.locator('.accountNav .profile').click();
  else await button.click();
  await page
    .locator('.memberHead')
    .getByText('@' + username)
    .waitFor();
};
