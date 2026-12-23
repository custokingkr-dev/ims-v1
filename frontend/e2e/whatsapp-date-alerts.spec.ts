import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { makeRuntime, makeSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import { signInAs } from './support/session';

const template = normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/NOTEBOOK_ORDER_TRACKER.json', import.meta.url), 'utf8')));
const settings = { mode: 'DISABLED', dailyAttemptLimit: 100, monthlyBudgetInr: 100, version: 0, liveSince: null, estimatedUnitFeeInr: .115,
  readiness: ['TEMPLATE_NOT_APPROVED', 'ACCESS_TOKEN_MISSING'], attemptsToday: 0, estimatedReservedThisMonthInr: 0, liveAdmission: false, lastProviderFailure: null };
const own = { userId: 42, fullName: 'Asha Operator', role: 'OPERATOR_SUPERADMIN', phone: '+919876543210', enabled: false, version: 0, consentedAt: null };
async function fixture(page: Page) {
  await signInAs(page, { role: 'OPERATOR_SUPERADMIN', branchId: null, permissions: ['notebook-tracker:read', 'order:read', 'notification:read', 'notification:send', 'user:read', 'user:update'] });
  const values: Record<string, unknown> = {
    '/notifications/order-date-alerts/settings': settings, '/users/me/whatsapp-contact': own, '/users/whatsapp-contacts': [own],
    '/users/whatsapp-contacts/summary': { activeOptedInOperatorSuperadminCount: 0 },
    '/workflows/item-orders/templates': [template], '/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER': template,
    '/workflows/item-orders/CK-1015/runtime': makeRuntime(template,makeView(template, { active: 5, superadmin: true })),
    '/catalog/orders/CK-1015/tracker-summary': makeSummary(), '/catalog/orders/CK-1015/assets': [],
    '/workflows/item-orders/CK-1015/whatsapp-consent': { enabled: false, phone: '+919876543210', version: 0, consentedAt: null, canEdit: true },
    '/workflows/item-orders/CK-1015/whatsapp-alerts': [{ eventId: 'synthetic-event', orderId: 'CK-1015', stepOrder: 5, stepTitle: 'Production planning', stepVersion: 1,
      oldDate: '2026-12-15', newDate: '2026-12-18', occurredAt: '2026-12-12T12:00:00Z', handoffStatus: 'RELAYED', handoffReason: null,
      delivery: { eventId: 'synthetic-event', orderId: 'CK-1015', recordedMode: 'DRY_RUN', status: 'DRY_RUN', recipients: [
        { key: 'SCHOOL', role: 'SCHOOL', state: 'DRY_RUN', maskedPhone: '••••3210', reason: null, attempts: 0, updatedAt: '2026-12-12T12:00:00Z' }] } }],
    '/workflows/item-orders/CK-1015/calls': [], '/workflows/item-orders/CK-1015/activity': { entries: [], nextBefore: null }, '/workflows/designers': [],
  };
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname.replace('/api/v1', '');
    if (!(path in values)) return route.fallback();
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(values[path]) });
  });
}
async function noOverflow(page: Page) {
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
}
test('Operator Superadmin settings and own consent work at desktop and mobile widths', async ({ page }) => {
  await fixture(page);await page.goto('/dashboard?panel=whatsapp-alerts');
  await page.addStyleTag({ content: '*,*::before,*::after{transition:none !important;animation:none !important}' });
  await expect(page.getByLabel('Daily attempt limit')).toHaveValue('100');
  await expect(page.getByText('Template not approved', { exact: true })).toBeVisible();
  await expect(page.getByText('Active opted-in Operator Superadmins: 0', { exact: true })).toBeVisible();
  await expect(page.getByRole('option', { name: 'Live', exact: true })).toBeDisabled();
  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 900 });await noOverflow(page);
    await page.screenshot({ path: test.info().outputPath(`settings-${width}.png`), fullPage: true });
    await page.getByRole('button', { name: 'My WhatsApp', exact: true }).click();
    const dialog = page.getByRole('dialog', { name: 'My WhatsApp contact' });
    await expect(dialog.getByLabel('WhatsApp number')).toHaveValue('+919876543210');
    await expect(dialog.getByRole('button', { name: 'Save contact' })).toBeInViewport();await noOverflow(page);
    await page.screenshot({ path: test.info().outputPath(`own-contact-${width}.png`) });await page.keyboard.press('Escape');
    await expect(dialog).toHaveCount(0);
  }
});
test('order contacts show consent and dry-run history without a retry or delivered claim', async ({ page }) => {
  await fixture(page);await page.goto('/dashboard?panel=nb-work&order=CK-1015');
  await page.addStyleTag({ content: '*,*::before,*::after{transition:none !important;animation:none !important}' });
  await page.getByRole('tab', { name: 'School & vendor' }).click();
  await expect(page.getByText('Recorded in dry run', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Retry eligible recipients' })).toHaveCount(0);
  await expect(page.getByText('Delivered', { exact: true })).toHaveCount(0);
  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 900 });await noOverflow(page);
    await page.getByText('Recorded in dry run', { exact: true }).scrollIntoViewIfNeeded();
    await page.screenshot({ path: test.info().outputPath(`order-alerts-${width}.png`) });
  }
});
