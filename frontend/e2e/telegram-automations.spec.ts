import { expect, test, type Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { signInAs } from './support/session';

async function setup(page: Page, role = 'OPERATOR_SUPERADMIN') {
  await signInAs(page, { role, branchId: null, modules: ['SUPPLY_OS'], permissions: ['workspace:access', 'telegram:read', 'telegram:send', 'telegram:manage', 'order:read'] });
  let rule: Record<string, unknown> | null = null; const writes: Record<string, unknown>[] = []; const previews: Record<string, unknown>[] = [];
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), path = new URL(request.url()).pathname.replace('/api/v1', '');
    if (path === '/supply/product-catalog/categories') return route.fulfill({ json: [{ code: 'FLEX', label: 'Flex', active: true }, { code: 'NOTEBOOKS', label: 'Notebooks', active: true }] });
    if (!path.startsWith('/notifications/telegram')) return route.fallback();
    if (path.endsWith('/settings')) return route.fulfill({ json: { mode: 'DRY_RUN', dailyLimit: 100, version: 1, username: 'DemoBot', configured: true, verified: true, liveAdmission: true, readiness: [], lastFailure: null, setupAvailable: true } });
    if (path.endsWith('/destinations') || path.endsWith('/messages')) return route.fulfill({ json: [] });
    if (path.endsWith('/automations/preview')) { const body = request.postDataJSON(); previews.push(body); return route.fulfill({ json: { text: 'Synthetic school: fourth image for FX-TEST. Review the order.', recipients: [{ key: 'OPERATOR:42', label: 'Assigned Operator', eligible: true, reason: null }], dueAt: '2026-12-16T06:00:00Z', trackingBoundary: 'Future trusted image uploads only. Preview never sends.' } }); }
    if (path.endsWith('/history')) return route.fulfill({ json: { versions: rule ? [rule] : [], occurrences: [] } });
    if (path.endsWith('/automations') && request.method() === 'GET') return route.fulfill({ json: rule ? [rule] : [] });
    if (path.endsWith('/automations') && request.method() === 'POST') {
      const body = request.postDataJSON(); writes.push(body); const { requestId: _requestId, expectedVersion: _expected, ...fields } = body;
      rule = { ...fields, id: '11111111-1111-4111-8111-111111111111', version: 1, createdAt: '2026-12-15T03:00:00Z', updatedAt: '2026-12-15T03:00:00Z' };
      return route.fulfill({ json: rule });
    }
    return route.fulfill({ status: 404, json: { message: 'Unmapped fixture request' } });
  });
  await page.goto('/dashboard?panel=telegram'); return { writes, previews };
}

for (const width of [1440, 390]) test(`OSA configures and previews a disabled fourth-upload rule at ${width}px`, async ({ page }) => {
  await page.setViewportSize({ width, height: 1000 }); const state = await setup(page);
  await page.getByRole('button', { name: 'Automations / Scheduler', exact: true }).click();
  await page.getByRole('button', { name: 'Create automation', exact: true }).click();
  await page.getByLabel('Automation name', { exact: true }).fill('Fourth image notification');
  await expect(page.getByLabel('Upload number', { exact: true })).toHaveValue('4');
  await expect(page.getByLabel('Count images', { exact: true })).toHaveValue('SUB_ITEM');
  await expect(page.getByLabel('Automation mode', { exact: true })).toHaveValue('DRY_RUN');
  await expect(page.getByLabel('Trigger', { exact: true }).getByRole('option')).toHaveCount(4);
  await page.getByLabel('Preview order ID', { exact: true }).fill('CK-1');
  await page.getByRole('button', { name: 'Preview recipients and message', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Automation preview', exact: true })).toContainText('fourth image');
  expect(state.writes).toHaveLength(0); expect(state.previews).toHaveLength(1);
  await page.getByRole('button', { name: 'Save disabled automation', exact: true }).click();
  await expect(page.getByText('Fourth image notification', { exact: true })).toBeVisible();
  expect(state.writes).toHaveLength(1); expect(state.writes[0]).toMatchObject({ nthUpload: 4, uploadScope: 'SUB_ITEM', enabled: false, mode: 'DRY_RUN', recipientRoles: ['OPERATOR'] });
  await page.getByRole('button', { name: 'History for Fourth image notification', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Automation history', exact: true })).toContainText('Version 1');
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
  expect((await new AxeBuilder({ page }).include('.ck-tg').analyze()).violations).toEqual([]);
  await page.screenshot({ path: test.info().outputPath(`automation-history-${width}.png`), fullPage: true });
});

test('Operations cannot manage automation rules with a forged manage grant', async ({ page }) => {
  const state = await setup(page, 'OPERATIONS'); await expect(page.getByRole('button', { name: 'Messages', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Automations / Scheduler', exact: true })).toHaveCount(0); expect(state.writes).toHaveLength(0);
});
