import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { makeRuntime, makeSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import { signInAs } from './support/session';

const template = normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/NOTEBOOK_ORDER_TRACKER.json', import.meta.url), 'utf8')));
const grants = ['workspace:access', 'order:read', 'notebook-tracker:read', 'notebook-tracker:act', 'vendor-category:manage'];

for (const role of ['SUPERADMIN', 'OPERATOR_SUPERADMIN'] as const) {
  test(`${role} creates and edits categories through the focused screen`, async ({ page }, info) => {
    await page.setViewportSize(role === 'SUPERADMIN' ? { width: 1440, height: 1000 } : { width: 390, height: 844 });
    await signInAs(page, { role, branchId: null, permissions: grants });
    const categories = [{ code: 'BINDERS', name: 'NOTEBOOK BINDER', sortOrder: 1, active: true, vendorCount: 2, updatedAt: null, updatedBy: null }];
    const writes: Array<{ method: string; path: string; body: unknown }> = [];
    await page.route('**/api/v1/workflows/vendor-categories**', async route => {
      const request = route.request();
      const path = new URL(request.url()).pathname;
      if (request.method() === 'GET') return route.fulfill({ json: categories });
      const body = request.postDataJSON();
      writes.push({ method: request.method(), path, body });
      const saved = { code: 'SCREEN_PRINTING', vendorCount: 0, updatedAt: null, updatedBy: null, ...body };
      if (request.method() === 'POST') categories.push(saved);
      else categories.splice(categories.findIndex(c => c.code === saved.code), 1, saved);
      return route.fulfill({ status: request.method() === 'POST' ? 201 : 200, json: saved });
    });
    await page.goto('/dashboard?panel=vendor-categories');
    await expect(page.getByRole('row', { name: /NOTEBOOK BINDER/ })).toBeVisible();
    await page.getByRole('button', { name: 'Add category', exact: true }).click();
    const create = page.getByRole('dialog', { name: 'Add category', exact: true });
    await create.getByLabel('Category name', { exact: true }).fill('SCREEN PRINTING');
    await create.getByLabel('Position', { exact: true }).fill('2');
    const checkboxLayout = await create.getByLabel('Active', { exact: true }).evaluate(input => {
      const box = input.getBoundingClientRect();
      const text = input.closest('label')!.querySelector('span')!.getBoundingClientRect();
      return { width: box.width, gap: text.left - box.right };
    });
    expect(checkboxLayout.width).toBeLessThanOrEqual(24);
    expect(checkboxLayout.gap).toBeGreaterThanOrEqual(0);
    expect(checkboxLayout.gap).toBeLessThanOrEqual(12);
    await page.screenshot({ path: info.outputPath('category-editor.png'), fullPage: true });
    await create.getByRole('button', { name: 'Save category', exact: true }).click();
    await expect(page.getByRole('row', { name: /SCREEN PRINTING/ })).toBeVisible();
    await page.getByRole('button', { name: 'Edit category SCREEN PRINTING', exact: true }).click();
    const edit = page.getByRole('dialog', { name: 'Edit SCREEN PRINTING', exact: true });
    await edit.getByLabel('Category name', { exact: true }).fill('Screen print suppliers');
    await edit.getByLabel('Position', { exact: true }).fill('3');
    await edit.getByLabel('Active', { exact: true }).uncheck();
    await edit.getByRole('button', { name: 'Save category', exact: true }).click();
    await expect(page.getByRole('row', { name: /Screen print suppliers/ })).toContainText('Inactive');
    expect(writes).toEqual([
      { method: 'POST', path: '/api/v1/workflows/vendor-categories', body: { name: 'SCREEN PRINTING', sortOrder: 2, active: true } },
      { method: 'PUT', path: '/api/v1/workflows/vendor-categories/SCREEN_PRINTING', body: { name: 'Screen print suppliers', sortOrder: 3, active: false } },
    ]);
  });
}

async function workflowSession(page: Page, role: string, step: number, headApproved = false) {
  await signInAs(page, { role, branchId: role === 'OPERATIONS' ? 7 : null, permissions: grants, modules: ['SUPPLY_OS'] });
  let view = makeView(template, { active: step, superadmin: role !== 'OPERATIONS', steps: { 3: { data: { cdrLink: 'https://drive.google.com/file/d/sample/view' } } } });
  const active = view.steps.find(s => s.step === step)!;
  active.can.canSignOff = role === 'OPERATOR_SUPERADMIN' && step === 7;
  active.can.canRequestReview = role === 'OPERATIONS';
  view.can.canApproveDesign = role === 'OPERATOR_SUPERADMIN' && step === 4;
  if (headApproved) {
    active.can.canComplete = true;
    active.can.canEdit = false;
    view.design = { state: 'APPROVED', comment: 'Ready to print', decidedAt: view.now, decidedBy: 2, decidedByName: 'Operator Superadmin',
      approvedCdrLink: 'https://drive.google.com/file/d/sample/view' };
  }
  const requests: unknown[] = [];
  const completions: unknown[] = [];
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname.replace('/api/v1', '');
    if (path === `/workflows/item-orders/CK-1015/steps/${step}/request-review`) {
      requests.push(route.request().postDataJSON());
      view = structuredClone(view);
      const current = view.steps.find(s => s.step === step)!;
      current.reviewRequest = { by: 42, byName: 'Asha Operator', at: view.now };
      current.version++;
      current.can.canRequestReview = false;
      return route.fulfill({ json: view });
    }
    if (headApproved && path === '/workflows/item-orders/CK-1015/steps/4/complete') {
      completions.push(route.request().postDataJSON());
      view = makeView(template, { active: 5 });
      return route.fulfill({ json: view });
    }
    const replies: Record<string, unknown> = {
      '/catalog/orders/CK-1015/tracker-summary': makeSummary(), '/catalog/orders/CK-1015/assets': [],
      '/workflows/item-orders/templates': [template], '/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER': template,
      '/workflows/item-orders/CK-1015/runtime': makeRuntime(template,view), '/workflows/item-orders/CK-1015/calls': [],
      '/workflows/item-orders/CK-1015/activity': { entries: [], nextBefore: null },
      '/workflows/vendors': [], '/workflows/vendor-categories': [], '/workflows/designers': [],
      '/sa/schools': [{ id: 7, name: 'Delhi Public School', city: 'Gurugram' }], '/rbac/operators': [],
    };
    if (!(path in replies)) return route.fallback();
    return route.fulfill({ json: replies[path] });
  });
  await page.goto('/dashboard?panel=nb-work&order=CK-1015');
  return { requests, completions, version: active.version };
}

test('an assigned Operator continues after Head Approval using the server completion grant', async ({ page }) => {
  const { completions, version } = await workflowSession(page, 'OPERATIONS', 4, true);
  await expect(page.getByText(/Approved by Operator Superadmin/)).toBeVisible();
  await expect(page.getByRole('button', { name: /^(Approve design|Request changes)$/ })).toHaveCount(0);
  await page.getByRole('button', { name: 'Complete stage & continue', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Step 5: Production Planning', exact: true })).toBeVisible();
  expect(completions).toEqual([{ expectedVersion: version }]);
});

for (const [step, label, reviewer] of [[4, 'Request design approval', 'Operator Superadmin'], [7, 'Request QC sign-off', 'Operator Superadmin']] as const) {
  test(`Operator requests ${reviewer} review at notebook stage ${step}`, async ({ page }) => {
    const { requests, version } = await workflowSession(page, 'OPERATIONS', step);
    await page.getByRole('button', { name: label, exact: true }).click();
    await expect(page.getByText(`Awaiting ${reviewer} review.`, { exact: true })).toBeVisible();
    await expect(page.getByText(/Requested by Asha Operator/)).toBeVisible();
    await expect(page.getByRole('button', { name: /^(Approve design|Request changes|Record reviewer sign-off)$/ })).toHaveCount(0);
    expect(requests).toEqual([{ expectedVersion: version }]);
  });
}

for (const role of ['SUPERADMIN', 'OPERATOR_SUPERADMIN', 'OPERATIONS'] as const) {
  test(`${role} sees its distinct final QC authority`, async ({ page }) => {
    await workflowSession(page, role, 7);
    const button = page.getByRole('button', { name: 'Record reviewer sign-off', exact: true });
    if (role === 'OPERATOR_SUPERADMIN') await expect(button).toBeVisible();
    else {
      await expect(button).toHaveCount(0);
      await expect(page.getByText('Only an Operator Superadmin records this notebook QC sign-off.', { exact: true })).toBeVisible();
    }
  });
}
