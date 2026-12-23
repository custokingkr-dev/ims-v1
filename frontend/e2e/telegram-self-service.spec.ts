import { expect, test, type Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { signInAs } from './support/session';

const syntheticToken = '123456789:DEMONSTRATION_ONLY_NOT_A_REAL_TOKEN_1234';
async function fixture(page: Page, options: { role?: string; loseResponse?: boolean } = {}) {
  await signInAs(page, { role: options.role ?? 'OPERATOR_SUPERADMIN', branchId: null, permissions: ['telegram:read', 'telegram:send', 'telegram:manage'] });
  let settings = { mode: 'DISABLED', dailyLimit: 100, version: 0, username: null as string | null, configured: false, verified: false, liveAdmission: true, setupAvailable: true, readiness: [], lastFailure: null };
  const commands: { path: string; body: Record<string, unknown> }[] = [];
  let reads = 0;
  await page.route('**/api/v1/notifications/telegram/**', async route => {
    const request = route.request();const path = new URL(request.url()).pathname;const method = request.method();
    const json = (body: unknown) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) });
    if (method === 'GET' && path.endsWith('/settings')) {reads++;return json(settings);}
    if (method === 'GET') return json([]);
    const body = request.postDataJSON();commands.push({ path, body });
    if (method === 'PUT' && path.endsWith('/bot')) {
      expect(body).toEqual({ token: syntheticToken, expectedVersion: settings.version });
      settings = { ...settings, version: settings.version + 1, configured: true, verified: true, username: 'CustokingDemoBot', mode: 'DISABLED' };
      if (options.loseResponse && commands.length === 1) return route.abort('connectionreset');
      return json(settings);
    }
    if (path.endsWith('/bot/disconnect')) {settings = { ...settings, version: settings.version + 1, configured: false, verified: false, username: null, mode: 'DISABLED' };return json(settings);}
    if (path.endsWith('/settings')) {settings = { ...settings, mode: body.mode, dailyLimit: body.dailyLimit, version: settings.version + 1 };return json(settings);}
    return json(settings);
  });
  return { commands, reads: () => reads };
}
async function noTokenInBrowserStorage(page: Page) {
  expect(await page.evaluate(() => JSON.stringify({ local: { ...localStorage }, session: { ...sessionStorage } }))).not.toContain(syntheticToken);
  await expect(page.locator('body')).not.toContainText(syntheticToken);
}

for (const width of [1440, 390]) test(`Operator Superadmin connects, configures and disconnects the company bot at ${width}px`, async ({ page }) => {
  const state = await fixture(page);await page.setViewportSize({ width, height: 1000 });await page.goto('/dashboard?panel=telegram');
  const input = page.getByLabel('Bot token', { exact: true });await expect(input).toHaveAttribute('type', 'password');await expect(input).toHaveAttribute('autocomplete', 'new-password');
  await input.fill(syntheticToken);await page.getByRole('button', { name: 'Connect bot', exact: true }).click();
  await expect(input).toHaveValue('');await expect(page.locator('.ck-tg-setup').getByText('@CustokingDemoBot', { exact: true })).toBeVisible();await noTokenInBrowserStorage(page);
  await expect(page.getByLabel('Delivery mode')).toHaveValue('DISABLED');
  await page.getByLabel('Delivery mode').selectOption('DRY_RUN');await page.getByLabel('Daily attempt limit').fill('75');await page.getByRole('button', { name: 'Save delivery settings', exact: true }).click();
  await expect(page.getByText('Delivery settings saved.', { exact: true })).toBeVisible();expect(state.commands[1].body).toEqual({ mode: 'DRY_RUN', dailyLimit: 75, expectedVersion: 1 });
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
  expect((await new AxeBuilder({ page }).include('.ck-tg').analyze()).violations).toEqual([]);
  await page.screenshot({ path: test.info().outputPath(`telegram-self-service-${width}.png`), fullPage: true });
  await page.getByRole('button', { name: 'Disconnect bot', exact: true }).click();await expect(page.getByLabel('Delivery mode')).toHaveValue('DISABLED');await expect(page.getByRole('button', { name: 'Connect bot', exact: true })).toBeDisabled();await noTokenInBrowserStorage(page);
  expect(state.commands).toHaveLength(3);expect(state.commands[2].body).toEqual({ expectedVersion: 2 });
});

test('lost bot connection response requires a fresh review and never retains the token for retry', async ({ page }) => {
  const state = await fixture(page, { loseResponse: true });await page.goto('/dashboard?panel=telegram');const input = page.getByLabel('Bot token', { exact: true });
  await input.fill(syntheticToken);await page.getByRole('button', { name: 'Connect bot', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('The change may have saved');await expect(input).toHaveValue('');await expect(input).toBeDisabled();await expect(page.getByRole('button', { name: 'Save delivery settings', exact: true })).toBeDisabled();await noTokenInBrowserStorage(page);
  await page.getByRole('button', { name: 'Refresh bot setup', exact: true }).click();await expect(page.locator('.ck-tg-setup').getByText('@CustokingDemoBot', { exact: true })).toBeVisible();await expect(input).toBeEnabled();await expect(page.getByRole('button', { name: 'Replace bot', exact: true })).toBeDisabled();expect(state.reads()).toBe(2);expect(state.commands).toHaveLength(1);
});

for (const role of ['OPERATIONS', 'SUPERADMIN']) test(`${role} cannot configure Telegram despite a forged manage permission`, async ({ page }) => {
  const state = await fixture(page, { role });await page.goto('/dashboard?panel=telegram');
  if (role === 'OPERATIONS') await expect(page.getByRole('button', { name: 'Messages', exact: true })).toBeVisible();
  else await expect(page.getByRole('heading', { name: 'Set up the company bot' })).toHaveCount(0);
  await expect(page.getByLabel('Bot token', { exact: true })).toHaveCount(0);await expect(page.getByRole('button', { name: 'Bot setup', exact: true })).toHaveCount(0);expect(state.commands).toHaveLength(0);
});
