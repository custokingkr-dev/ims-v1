import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { signInAs } from './support/session';
import { indiaInput, scheduleInstant } from '../src/features/telegram/time';
import { makeRuntime, makeSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import type { TelegramDestination } from '../src/generated/telegramClient';

const group: TelegramDestination = { id: '00000000-0000-0000-0000-000000000001', kind: 'GROUP', bindingType: 'GROUP', subjectId: null, label: 'DPS · production group', chatTitle: 'DPS production team', schoolId: 7, vendorId: null, active: true, version: 0, grantedUserIds: [42] };
const person: TelegramDestination = { ...group, id: '00000000-0000-0000-0000-000000000002', kind: 'PERSON', bindingType: 'CONTACT', label: 'Ravi · dispatch', chatTitle: 'Ravi', schoolId: null };
const now = () => new Date().toISOString();
type Message = { id: string; sequence: number; actorId: number; destinationId: string; text: string; dueAt: string; state: string; mode: string; eventId: string | null; orderId: string | null; version: number; attempts: number; reason: string | null; telegramMessageId: number | null; createdAt: string };
async function fixture(page: Page, options: { unconfigured?: boolean; lostFirstResponse?: boolean; rejectFirstCreate?: boolean; schoolContact?: boolean; history?: Message[]; role?: string } = {}) {
  const role = options.role ?? 'OPERATOR_SUPERADMIN';
  await signInAs(page, { role, branchId: role === 'OPERATIONS' ? 7 : null, modules: ['ORDERS'], permissions: ['telegram:read', 'telegram:send', ...(role === 'OPERATOR_SUPERADMIN' ? ['telegram:manage', 'user:read', 'school:read'] : []), 'notebook-tracker:read', 'order:read'] });
  let settings = { mode: options.unconfigured ? 'DISABLED' : 'DRY_RUN', dailyLimit: 100, version: 0, username: options.unconfigured ? null : 'CustokingOpsBot', configured: !options.unconfigured, verified: !options.unconfigured, liveAdmission: false, setupAvailable: true, readiness: options.unconfigured ? ['Create the company bot in @BotFather and connect its token here', 'Verify the configured bot before registering destinations', 'Live sending is disabled in deployment settings'] : ['Live sending is disabled in deployment settings'], lastFailure: null };
  const destinations: TelegramDestination[] = options.unconfigured ? [] : [group, person];if (options.schoolContact) destinations.push({ ...person, id: '00000000-0000-0000-0000-000000000003', bindingType: 'SCHOOL', subjectId: 7, schoolId: 7, label: 'DPS school contact' });
  const messages = options.history ?? [];const requests: Record<string, unknown>[] = [];const byRequest = new Map<string, Message>();
  await page.route('**/api/v1/**', async route => {
    const request = route.request();const path = new URL(request.url()).pathname.replace('/api/v1', '');const method = request.method();
    const json = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });
    if (path === '/users') return json([{ id: 77, fullName: 'Ravi Operator', email: 'ravi@example.invalid' }]);
    if (path === '/sa/schools') return json([{ id: 7, name: 'Delhi Public School' }]);
    if (path === '/workflows/vendors') return json([]);
    if (!path.startsWith('/notifications/telegram/')) return route.fallback();
    if (method === 'GET' && path.endsWith('/settings')) return json(settings);
    if (method === 'GET' && path.endsWith('/destinations')) return json(destinations);
    if (method === 'GET' && path.endsWith('/messages')) return json(messages);
    if (method === 'PUT' && path.endsWith('/settings')) {const body = request.postDataJSON();settings = { ...settings, mode: body.mode, dailyLimit: body.dailyLimit, version: settings.version + 1 };return json(settings);}
    if (method === 'POST' && path.endsWith('/sync')) return json({ processed: 0 });
    if (method === 'POST' && path.endsWith('/invitations')) {const body = request.postDataJSON();return json({ url: `https://t.me/CustokingOpsBot?${body.kind === 'GROUP' ? 'startgroup' : 'start'}=${'a'.repeat(32)}`, expiresAt: new Date(Date.now() + 1800000).toISOString(), kind: body.kind, label: body.label });}
    if (method === 'POST' && path.endsWith('/messages')) {
      const body = request.postDataJSON();requests.push(body);if (options.rejectFirstCreate && requests.length === 1) return json({ message: 'The selected schedule is in the past. Review the intended time.' }, 400);let message = byRequest.get(body.requestId);
      if (!message) {message = { id: '00000000-0000-0000-0000-000000000010', sequence: messages.length + 1, actorId: 42, destinationId: body.destinationId, text: body.text, dueAt: body.dueAt ?? now(), state: body.draft ? 'DRAFT' : body.dueAt ? 'SCHEDULED' : 'QUEUED', mode: settings.mode, eventId: null, orderId: null, version: 0, attempts: 0, reason: null, telegramMessageId: null, createdAt: now() };byRequest.set(body.requestId, message);messages.unshift(message);}
      if (options.lostFirstResponse && requests.length === 1) return route.abort('connectionreset');return json(message);
    }
    return json({ message: 'Unexpected fixture command' }, 400);
  });
  return { requests, byRequest };
}
async function fit(page: Page) {await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);await page.evaluate(() => window.scrollTo(0, 0));}
async function accessible(page: Page) {expect((await new AxeBuilder({ page }).include('.ck-tg').analyze()).violations).toEqual([]);}

test('company bot setup stays safe and readable on desktop and mobile', async ({ page }) => {
  await fixture(page, { unconfigured: true });await page.goto('/dashboard?panel=telegram');
  await expect(page.getByRole('heading', { name: 'Set up the company bot' })).toBeVisible();await expect(page.getByRole('button', { name: 'Verify bot', exact: true })).toBeDisabled();await expect(page.getByRole('option', { name: 'Live', exact: true })).toBeDisabled();
  await expect(page.locator('input[type=password]')).toHaveCount(1);await expect(page.getByLabel('Bot token', { exact: true })).toHaveAttribute('autocomplete', 'new-password');
  for (const width of [1280, 390]) {await page.setViewportSize({ width, height: 960 });await fit(page);const refresh=page.getByRole('button',{name:'Refresh Telegram',exact:true});await expect(refresh).toBeEnabled();await expect.poll(()=>refresh.evaluate(button=>getComputedStyle(button).opacity)).toBe('1');await refresh.hover();await expect.poll(()=>refresh.evaluate(button=>getComputedStyle(button).filter)).toBe('brightness(1.08)');await accessible(page);await page.screenshot({ path: test.info().outputPath(`telegram-setup-${width}.png`), fullPage: true });}
});
test('Operator queues a personal schedule using India time in a different browser timezone', async ({ page }) => {
  const state = await fixture(page, { role: 'OPERATIONS' });await page.goto('/dashboard?panel=telegram');await page.getByLabel('Recipient', { exact: true }).selectOption(person.id);await page.getByLabel('Message', { exact: true }).fill('Please confirm the morning dispatch.');
  await page.getByLabel('Schedule for later').check();const local = indiaInput(new Date(Date.now() + 3600000).toISOString());await page.getByLabel('Send at (India time)').fill(local);
  await page.getByRole('button', { name: 'Queue dry run', exact: true }).click();await expect(page.getByText('Scheduled', { exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Bot setup' })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 960 });await fit(page);await accessible(page);await page.screenshot({ path: test.info().outputPath('telegram-scheduled-mobile.png'), fullPage: true });
  const pending = await page.evaluate(() => sessionStorage.getItem('ims:telegram:pending:42'));expect(pending).toBeNull();expect(state.requests[0].dueAt).toBe(scheduleInstant(local));
});
test('a lost response survives reload and reuses one request identity', async ({ page }) => {
  const state = await fixture(page, { role: 'OPERATIONS', lostFirstResponse: true });await page.goto('/dashboard?panel=telegram');await page.getByLabel('Recipient', { exact: true }).selectOption(group.id);await page.getByLabel('Message', { exact: true }).fill('Please check the updated production plan.');await page.getByRole('button', { name: 'Queue dry run', exact: true }).click();
  await expect.poll(() => state.requests.length).toBe(1);await expect(page.getByRole('button', { name: 'Retry pending request' })).toBeEnabled();await page.reload();await page.getByRole('button', { name: 'Retry pending request' }).click();await expect(page.getByRole('button', { name: 'Retry pending request' })).toHaveCount(0);
  expect(state.requests).toHaveLength(2);expect(state.requests[1]).toEqual(state.requests[0]);expect(state.byRequest.size).toBe(1);
});
test('a confirmed first rejection leaves a correctable draft rather than a locked request', async ({ page }) => {
  const state = await fixture(page, { role: 'OPERATIONS', rejectFirstCreate: true });await page.goto('/dashboard?panel=telegram');await page.getByLabel('Recipient', { exact: true }).selectOption(person.id);await page.getByLabel('Message', { exact: true }).fill('Original update');await page.getByRole('button', { name: 'Queue dry run', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('schedule is in the past');await expect(page.getByLabel('Message', { exact: true })).toBeEnabled();await expect(page.getByRole('button', { name: 'Retry pending request' })).toHaveCount(0);
  await page.getByLabel('Message', { exact: true }).fill('Corrected update');await page.getByRole('button', { name: 'Queue dry run', exact: true }).click();await expect(page.getByText('Queued', { exact: true })).toBeVisible();expect(state.requests).toHaveLength(2);expect(state.requests[1].requestId).not.toBe(state.requests[0].requestId);expect(state.byRequest.size).toBe(1);
});
test('a school enrollment is visibly fixed in the destination editor', async ({ page }) => {
  await fixture(page, { schoolContact: true });await page.goto('/dashboard?panel=telegram');await page.getByRole('button', { name: 'Destinations', exact: true }).click();await page.getByRole('button', { name: 'Edit destination DPS school contact' }).click();const dialog = page.getByRole('dialog');
  await expect(dialog.getByLabel('Enrolled school')).toHaveValue('Delhi Public School');await expect(dialog.getByLabel('Enrolled school')).toHaveAttribute('readonly', '');await expect(dialog.getByLabel('School (optional)')).toHaveCount(0);await expect(dialog.getByText('Use a new invitation to change the enrolled school.')).toBeVisible();
  await page.setViewportSize({ width: 390, height: 960 });await fit(page);await page.screenshot({ path: test.info().outputPath('telegram-fixed-school-mobile.png'), fullPage: true });
});
test('Operator Superadmin creates a group invitation without a browser bot token', async ({ page }) => {
  await fixture(page);await page.goto('/dashboard?panel=telegram');await page.getByRole('button', { name: 'Destinations', exact: true }).click();await page.getByRole('button', { name: 'Connect a destination' }).click();
  const dialog = page.getByRole('dialog', { name: 'Connect a destination' });await dialog.getByLabel('Destination name').fill('DPS · dispatch group');await dialog.getByLabel('School (optional)').selectOption('7');await dialog.getByRole('button', { name: 'Create invitation' }).click();
  await expect(dialog.getByRole('link', { name: 'Open Telegram and choose a group' })).toHaveAttribute('href', /https:\/\/t\.me\/CustokingOpsBot\?startgroup=/);await page.setViewportSize({ width: 390, height: 960 });await fit(page);await page.screenshot({ path: test.info().outputPath('telegram-group-invitation-mobile.png'), fullPage: true });await page.keyboard.press('Escape');await expect(dialog).toHaveCount(0);
});
test('the order panel shows Telegram acceptance separately from delivered evidence', async ({ page }) => {
  await fixture(page);const template = normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/NOTEBOOK_ORDER_TRACKER.json', import.meta.url), 'utf8')));
  const values: Record<string, unknown> = { '/workflows/item-orders/templates': [template], '/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER': template,
    '/workflows/item-orders/CK-1015/runtime': makeRuntime(template,makeView(template, { active: 5, superadmin: true })), '/catalog/orders/CK-1015/tracker-summary': makeSummary(), '/catalog/orders/CK-1015/assets': [],
    '/workflows/item-orders/CK-1015/whatsapp-consent': { enabled: false, phone: null, version: 0, consentedAt: null, canEdit: false }, '/workflows/item-orders/CK-1015/whatsapp-alerts': [],
    '/workflows/item-orders/CK-1015/telegram-alerts': [{ eventId: 'event-one', orderId: 'CK-1015', stepOrder: 5, stepTitle: 'Production planning', stepVersion: 1, oldDate: '2026-12-15', newDate: '2026-12-18', occurredAt: now(), handoffStatus: 'RELAYED', handoffReason: null,
      delivery: { eventId: 'event-one', orderId: 'CK-1015', recordedMode: 'LIVE', status: 'PREPARED', reason: null, messages: [{ id: 'message-one', recipientKeys: ['SCHOOL'], state: 'SENT', reason: null, attempts: 1, updatedAt: now() }] } }],
    '/workflows/item-orders/CK-1015/calls': [], '/workflows/item-orders/CK-1015/activity': { entries: [], nextBefore: null }, '/workflows/designers': [] };
  await page.route('**/api/v1/**', route => {const path = new URL(route.request().url()).pathname.replace('/api/v1', '');return path in values ? route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(values[path]) }) : route.fallback();});
  await page.goto('/dashboard?panel=nb-work&order=CK-1015');await page.getByRole('tab', { name: 'School & vendor' }).click();await expect(page.getByText('Sent to Telegram', { exact: true })).toBeVisible();await expect(page.getByText('Delivered', { exact: true })).toHaveCount(0);await page.setViewportSize({ width: 390, height: 960 });await fit(page);await page.screenshot({ path: test.info().outputPath('telegram-order-alert-mobile.png'), fullPage: true });
});

test.use({ timezoneId: 'America/Los_Angeles' });
