import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { makeRuntime, makeSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import { signInAs } from './support/session';

const NB = normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/NOTEBOOK_ORDER_TRACKER.json', import.meta.url), 'utf8')));
const grants = ['platform:admin', 'order:read', 'order:create', 'order:update', 'order:approve', 'catalog:manage', 'catalog:quote',
  'school:read', 'school:update', 'notebook-tracker:read', 'notebook-tracker:act', 'workflow:setup', 'invoice:read', 'invoice:create',
  'report:read', 'student:photo-import', 'student:export', 'firefighting:read', 'firefighting:approve'];
const legacy = { id: 'CK-7', orderNumber: 'NB-DPS_GUR-26-11-13-0042', category: 'NOTEBOOKS', formVersion: 1,
  schoolId: 7, schoolName: 'Delhi Public School', status: 'APPROVED', totalAmount: 50000 };

async function session(page: Page, role: 'SUPERADMIN' | 'OPERATOR_SUPERADMIN', permissions = role === 'SUPERADMIN' ? grants : grants.filter(code => code !== 'platform:admin')) {
  await signInAs(page, { role, branchId: null, fullName: 'Platform operator', permissions });
  const requests: string[] = [];
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname.replace('/api/v1', '');
    requests.push(path);
    const responses: Record<string, unknown> = {
      '/catalog/orders/pending-approval': [],
      '/catalog/orders/page': { content: [legacy], page: 0, totalPages: 1, totalElements: 1 },
      '/catalog/orders/summary': { totalOrders: 1, approved: 1, gmv: 50000 },
      '/catalog/orders/CK-7': legacy,
      '/catalog/orders/CK-1015/tracker-summary': makeSummary(),
      '/catalog/orders/CK-1015/assets': [],
      '/workflows/item-orders': { items: [], total: 0, counts: { open: 0, overdue: 0, dueToday: 0, unassigned: 0, mine: 0 }, now: '2026-11-13T06:30:00Z' },
      '/workflows/item-orders/templates': [NB],
      '/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER': NB,
      '/workflows/item-orders/CK-1015/runtime': makeRuntime(NB,makeView(NB, { active: 5, superadmin: true })),
      '/workflows/item-orders/CK-1015/calls': [],
      '/workflows/item-orders/CK-1015/activity': { entries: [], nextBefore: null },
      '/workflows/vendors': [], '/workflows/vendor-categories': [], '/workflows/designers': [],
      '/rbac/operators': [], '/users': [],
      '/sa/schools': [{ id: 7, name: 'Delhi Public School', city: 'Gurugram' }],
      '/supply/product-catalog/categories': [],
      '/zones': [{ id: 4, name: 'North zone', code: 'NORTH', city: 'Delhi', active: true, schoolCount: 2, adminEmail: '' }],
      '/student-photo-imports/context': {
        driveConfigured: true, managedDriveConfigured: true,
        schools: [{ id: 7, schoolUid: '11111111-1111-4111-8111-111111111111', name: 'Delhi Public School', shortCode: 'DPS',
          academicYearId: 'ay-2026', academicYearLabel: '2026-27', driveFolderStatus: 'READY', driveFolderId: 'folder-7',
          driveFolderName: 'Student Photo Intake', driveFolderUrl: 'https://drive.google.com/drive/folders/folder-7' }],
        mappingColumns: ['AdmissionNo', 'Name', 'Class', 'Section', 'ImageNo'], mappingFileFormats: ['XLSX'], fileNameRule: 'DSC5236.jpg',
      },
      '/student-photo-imports': [],
      '/students/export/context': { schools: [{ id: 7, name: 'Delhi Public School', shortCode: 'DPS', studentCount: 100, photoCount: 90 }],
        workbookFileName: 'Student-Details.xlsx', fileNameRule: 'Each photo uses the admission number.' },
    };
    if (path.startsWith('/billing/sa/invoices/by-order/')) return route.fulfill({ status: 404, contentType: 'application/json', body: '{}' });
    if (!(path in responses)) return route.fallback();
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(responses[path]) });
  });
  return requests;
}

test('Superadmin has three panels, cannot escape All orders, and never mounts removed deep links', async ({ page }) => {
  const requests = await session(page, 'SUPERADMIN');
  await page.goto('/dashboard?panel=sa-all-orders');
  await expect(page.locator('.ck-nav-item')).toHaveText(['Order approvals', 'All orders', 'Order workflows']);
  const row = page.getByRole('row', { name: /NB-DPS_GUR-2611130042/ });
  await expect(row.getByRole('button', { name: 'Mark delivered' })).toBeVisible();
  await expect(page.getByRole('button', { name: /New order request|^Invoice$/ })).toHaveCount(0);
  await row.getByRole('button', { name: 'View', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Order detail' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Update status' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Generate invoice' })).toHaveCount(0);
  for (const panel of ['photoimport', 'studentexport', 'sa-nb-admin', 'sa-new-order', 'sa-invoices', 'sa-schools', 'sa-erp', 'sa-revenue', 'sa-catalog', 'ff-dashboard', 'ff-orders', 'students', 'bulkimport']) {
    await page.goto(`/dashboard?panel=${panel}`);
    await expect(page).toHaveURL(/panel=orders$/);
  }
  for (const path of ['/schools', '/zones']) {
    await page.goto(path);
    await expect(page).toHaveURL(/dashboard\?panel=orders$/);
  }
  expect(requests.filter(path => /^\/(billing|reporting|firefighting|procurement|students|schools|zones|photo-import)/.test(path))).toEqual([]);
  expect(requests.filter(path => /\/admin\/|\/workflows\/(vendors|settings|designers|time-slots)/.test(path))).toEqual([]);
});

test('Superadmin creates a separate Operator Superadmin and stays signed in as itself', async ({ page }) => {
  await session(page, 'SUPERADMIN', [...grants, 'operator-superadmin:create']);
  const bodies: unknown[] = [];
  await page.route('**/api/v1/users/provisioning/platform/operator-superadmin', async route => {
    bodies.push(route.request().postDataJSON());
    return route.fulfill({ status: 201, contentType: 'application/json', body: JSON.stringify({
      userId: 99, fullName: 'Operations Lead', email: 'operator@example.com', role: 'OPERATOR_SUPERADMIN',
    }) });
  });
  await page.goto('/dashboard?panel=orders');
  await page.getByRole('button', { name: 'Create Operator Superadmin' }).click();
  const dialog = page.getByRole('dialog', { name: 'Create Operator Superadmin' });
  await page.screenshot({ path: test.info().outputPath('create-account-desktop.png') });
  await dialog.getByLabel('Full name', { exact: true }).fill('Operations Lead');
  await dialog.getByLabel('Email', { exact: true }).fill('operator@example.com');
  await dialog.getByLabel('Password', { exact: true }).fill('Independent!2026');
  await dialog.getByLabel('Confirm password', { exact: true }).fill('Independent!2026');
  await dialog.getByLabel('Reason', { exact: true }).fill('Manage operator work');
  await dialog.getByRole('button', { name: 'Create account', exact: true }).click();
  const confirmation = page.getByRole('dialog', { name: 'Operator Superadmin created' });
  await expect(confirmation.getByRole('status')).toContainText('operator@example.com');
  await expect(page.locator('.ck-user-meta')).toHaveText('Superadmin');
  await expect(page.locator('.ck-nav-item')).toHaveText(['Order approvals', 'All orders', 'Order workflows']);
  expect(bodies).toEqual([{ fullName: 'Operations Lead', email: 'operator@example.com', temporaryPassword: 'Independent!2026', reason: 'Manage operator work' }]);
  await confirmation.getByRole('button', { name: 'Close', exact: true }).click();
  await page.getByRole('button', { name: 'Create Operator Superadmin' }).click();
  await expect(page.getByLabel('Password', { exact: true })).toHaveValue('');
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole('button', { name: 'Create account', exact: true })).toBeInViewport();
  await page.screenshot({ path: test.info().outputPath('create-account-mobile.png') });
});

test('Operator Superadmin cannot open account creation even with a forged creation grant', async ({ page }) => {
  const requests = await session(page, 'OPERATOR_SUPERADMIN', [...grants, 'operator-superadmin:create']);
  await page.goto('/dashboard');
  await expect(page.getByRole('heading', { name: 'Order workflows', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Create Operator Superadmin' })).toHaveCount(0);
  expect(requests.some(path => path.includes('/users/provisioning/platform'))).toBe(false);
});

test('Operator Superadmin boots without a school, opens transferred setup, and retains creation and invoice actions', async ({ page }) => {
  const requests = await session(page, 'OPERATOR_SUPERADMIN');
  await page.goto('/dashboard');
  await expect(page).toHaveURL(/panel=nb-work$/);
  await expect(page.getByRole('heading', { name: 'Order workflows', exact: true })).toBeVisible();
  await expect(page.locator('.ck-nav-item')).toHaveText(['Student photo import', 'Student data export', 'Order approvals', 'All orders', 'Order workflows', 'Workflow set-up', 'New order request', 'Invoices', 'Request pipeline', 'Approve & fulfill', 'School accounts', 'ERP activity', 'Invoice analytics', 'Catalog mgmt']);
  expect(requests).not.toContain('/reporting/workspace');
  expect(requests.some(path => path.endsWith('/modules/active'))).toBe(false);
  await page.goto('/dashboard?panel=sa-nb-admin');
  await expect(page.getByRole('tab', { name: 'Vendors', exact: true })).toBeVisible({ timeout: 15000 });
  await expect(page.getByRole('tab', { name: 'Operators', exact: true })).toBeVisible();
  await page.goto('/dashboard?panel=sa-all-orders');
  await expect(page.getByRole('main').getByRole('button', { name: 'New order request', exact: true })).toBeVisible();
  await page.getByRole('row', { name: /NB-DPS_GUR-2611130042/ }).getByRole('button', { name: 'Invoice', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Invoice', exact: true })).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Description', exact: true })).toHaveValue('NB-DPS_GUR-2611130042');
});

test('Operator Superadmin chooses the school explicitly for import and export even when only one is enabled', async ({ page }) => {
  const requests = await session(page, 'OPERATOR_SUPERADMIN');
  await page.goto('/dashboard?panel=photoimport');
  await expect(page.getByRole('combobox', { name: 'School', exact: true })).toHaveValue('');
  await expect(page.getByRole('button', { name: /Start manual import|Provision folder|Verify and start/ })).toHaveCount(0);
  expect(requests.filter(path => path === '/student-photo-imports')).toEqual([]);
  await page.getByRole('combobox', { name: 'School', exact: true }).selectOption('7');
  await expect(page.getByRole('button', { name: 'Start manual import', exact: true })).toBeEnabled();
  await expect.poll(() => requests.filter(path => path === '/student-photo-imports').length).toBe(1);
  await page.goto('/dashboard?panel=studentexport');
  await expect(page.getByRole('combobox', { name: 'School', exact: true })).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Download Excel and all photos', exact: true })).toBeDisabled();
  expect(requests.some(path => path.includes('/export/archive'))).toBe(false);
  await page.getByRole('combobox', { name: 'School', exact: true }).selectOption('7');
  await expect(page.getByRole('button', { name: 'Download Excel and all photos', exact: true })).toBeEnabled();
});

test('Operator Superadmin opens zones without platform:admin and a zone reader sees no mutation controls', async ({ page }) => {
  const requests = await session(page, 'OPERATOR_SUPERADMIN', ['zone:read']);
  await page.goto('/zones');
  await expect(page).toHaveURL(/\/zones$/);
  await expect(page.getByRole('row', { name: /North zone/ })).toBeVisible();
  await expect(page.getByRole('button', { name: /New zone|Set admin|Create zone|Save admin/ })).toHaveCount(0);
  // The source server runs React StrictMode, which may repeat this read during its effect probe.
  expect(requests.filter(path => path === '/zones').length).toBeGreaterThan(0);
});

for (const role of ['SUPERADMIN', 'OPERATOR_SUPERADMIN'] as const) {
  test(`${role} sees notebook source pages/books and nonzero title-card quantities`, async ({ page }) => {
    await session(page, role);
    await page.goto('/dashboard?panel=nb-work&order=CK-1015');
    await expect(page.getByRole('heading', { name: 'NB-DPS_GUR-2611130042', exact: true })).toBeVisible();
    const planning = page.getByRole('region', { name: 'Placed notebook specifications', exact: true });
    await expect(planning.getByRole('row', { name: 'Sub Item 1 King · Single rule 196 8,600', exact: true })).toBeVisible();
    await expect(planning.getByRole('row', { name: 'Sub Item 2 Long · Math rule 140 4,000', exact: true })).toBeVisible();
    await expect(planning.getByRole('row', { name: 'Total books 15,600', exact: true })).toBeVisible();
    await expect(page.getByText('FA notebooks', { exact: true })).toHaveCount(0);
    await expect(page.getByText('Jumbo King', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('region', { name: 'Notebook title card quantities', exact: true }).getByRole('row', { name: /^FA / })).toHaveCount(0);
  });
}
