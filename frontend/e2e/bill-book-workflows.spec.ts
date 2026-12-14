import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { makeRuntime, makeBillBookSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import type { OrderWorkflowSummary } from '../src/features/orders/workflow/types';
import { signInAs } from './support/session';

const template = normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/BILL_BOOK_ORDER_WORKFLOW.json', import.meta.url), 'utf8')));

async function openBillBook(page: Page, summary: OrderWorkflowSummary) {
  await signInAs(page, { role: 'OPERATIONS', branchId: 81, fullName: 'Asha Operator', modules: ['SUPPLY_OS'],
    permissions: ['workspace:access', 'order:read', 'notebook-tracker:read', 'notebook-tracker:act'] });
  const view = makeView(template, { active: 5, orderId: summary.orderId, orderNumber: summary.orderNumber,
    itemCode: 'BBK', itemNoun: 'bill book', categoryCode: 'BILLBOOKS',
    steps: {
      1: { data: { orderPdfLink: 'https://legacy.example.test/retained-pdf', introChecks: [0], introText: 'Already sent' } },
      6: { data: { qcChecks: [0, 1, 2], billBookQcChecks: [0, 1, 7] } },
    },
    view: { schoolId: summary.schoolId, schoolName: summary.schoolName, orderedCount: summary.orderedCount },
  });
  const replies: Record<string, unknown> = {
    [`/catalog/orders/${summary.orderId}/tracker-summary`]: summary, [`/catalog/orders/${summary.orderId}/assets`]: [],
    '/workflows/item-orders/templates': [template], '/workflows/item-orders/templates/BILL_BOOK_ORDER_WORKFLOW': template,
    [`/workflows/item-orders/${summary.orderId}/runtime`]: makeRuntime(template,view), [`/workflows/item-orders/${summary.orderId}/calls`]: [],
    [`/workflows/item-orders/${summary.orderId}/activity`]: { entries: [], nextBefore: null },
    '/workflows/vendors': [], '/workflows/vendor-categories': [], '/workflows/designers': [], '/rbac/operators': [],
  };
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname.replace('/api/v1', '');
    if (path in replies) return route.fulfill({ json: replies[path] });
    return route.fallback();
  });
  await page.goto(`/dashboard?panel=nb-work&order=${summary.orderId}`);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(page.getByRole('heading', { name: 'Step 5: Production Planning', exact: true })).toBeVisible();
}

async function expectNoPageOverflow(page: Page) {
  const widths = await page.evaluate(() => ({ actual: document.documentElement.scrollWidth, viewport: document.documentElement.clientWidth }));
  expect(widths.actual).toBeLessThanOrEqual(widths.viewport + 1);
}

async function chooseStage(page: Page, step: number, title: string) {
  const stageSelect = page.getByRole('combobox', { name: 'Stage', exact: true });
  if (await stageSelect.isVisible()) await stageSelect.selectOption(String(step));
  else await page.getByRole('navigation', { name: 'Workflow stages', exact: true }).getByRole('button', { name: new RegExp(`^Step ${step}:`) }).click();
  await expect(page.getByRole('heading', { name: `Step ${step}: ${title}`, exact: true })).toBeVisible();
}

for (const width of [1440, 390]) {
  test(`bill-book saved fields and compact header remain readable at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 1000 });
    await openBillBook(page, makeBillBookSummary());
    const header = page.locator('.ck-wf-summary');
    await expect(header).toContainText('BB-RIVER-2612120008');
    await expect(header).toContainText('River School');
    for (const [label, value] of [['Size of bill book', 'A5'], ['Pages per book', '75'], ['Page copies', '3'], ['Slips per page', '2']]) {
      await expect(header.locator('.ck-wf-kpi').filter({ has: page.getByText(label, { exact: true }) }).locator('.ck-wf-kpi-v')).toHaveText(value);
    }
    await expect(header).toContainText('10 Jan 2027');
    await expect(header).toContainText('4 of 9 steps');
    const specifications = page.getByRole('table', { name: 'Bill book sub item 1', exact: true });
    await expect(page.getByRole('table', { name: 'Bill book order', exact: true }).getByRole('row', { name: 'Order ID BB-RIVER-2612120008', exact: true })).toBeVisible();
    await expect(specifications.getByRole('row', { name: 'Paper color — first copy Pink', exact: true })).toBeVisible();
    await expect(specifications.getByRole('row', { name: 'Numbering start 501', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: /Open bill book design file/ })).toHaveAttribute('href', 'https://design.example.test/bill-book');
    await expect(page.getByText(/Legacy flattened description|retained-pdf|Fetched from CSV/)).toHaveCount(0);
    await expect(page.getByRole('region', { name: /School order folder/i })).toHaveCount(0);
    await expectNoPageOverflow(page);
    const contrast = await new AxeBuilder({ page }).withRules(['color-contrast']).analyze();
    expect(contrast.violations).toEqual([]);
    await page.screenshot({ path: info.outputPath('bill-book-planning.png'), fullPage: true });

    await chooseStage(page, 1, 'Order Details');
    await expect(page.getByRole('table', { name: 'Bill book sub item 1', exact: true }).getByRole('row', { name: 'Numbering start 501', exact: true })).toBeVisible();
    await expect(page.getByLabel('School order PDF link', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Save PDF link', exact: true })).toHaveCount(0);
    await expectNoPageOverflow(page);
    await page.screenshot({ path: info.outputPath('bill-book-order-details.png'), fullPage: true });

    await chooseStage(page, 6, 'Pre-Print Quality Check');
    const qc = page.getByRole('group', { name: /Pre.print quality checklist/i });
    await expect(qc.getByRole('checkbox')).toHaveCount(8);
    await expect(qc.getByRole('checkbox', { name: /perforation/i })).toBeVisible();
    await expect(qc.getByRole('checkbox', { name: /design file/i })).toBeChecked();
    await expect(qc.getByRole('checkbox', { name: /color of first page/i })).not.toBeChecked();
    await expect(page.getByRole('checkbox', { name: /Flier artwork/i })).toHaveCount(0);
    await expectNoPageOverflow(page);
    await page.screenshot({ path: info.outputPath('bill-book-quality-check.png'), fullPage: true });
  });

  test(`bill-book mixed values and unsafe design links remain explicit at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeBillBookSummary();
    const line = summary.billBookDetails!.lines[0];
    summary.billBookDetails = { designFileLink: 'javascript:alert(document.cookie)', lines: [
      line, { ...line, lineNo: 2, size: 'A4', pagesPerBook: null, pageCopies: 2, bookCount: 6, numberingRequired: false, numberingStart: null },
    ] };
    summary.orderedCount = 30;
    summary.quantities.total = 30;
    summary.lines.push({ ...summary.lines[0], lineNo: 2, bookCount: 6 });
    await openBillBook(page, summary);
    const header = page.locator('.ck-wf-summary');
    for (const label of ['Size of bill book', 'Pages per book', 'Page copies']) {
      await expect(header.locator('.ck-wf-kpi').filter({ has: page.getByText(label, { exact: true }) }).locator('.ck-wf-kpi-v')).toHaveText('Varies by line');
    }
    const second = page.getByRole('table', { name: 'Bill book sub item 2', exact: true });
    await expect(second.getByRole('row', { name: 'Size of bill book A4', exact: true })).toBeVisible();
    await expect(second.getByRole('row', { name: 'Pages per book Not provided', exact: true })).toBeVisible();
    await expect(second.getByRole('row', { name: 'Numbering required No', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: /Open bill book design file/ })).toHaveCount(0);
    await expect(page.getByText('javascript:alert(document.cookie)', { exact: true })).toBeVisible();
    await expectNoPageOverflow(page);
    await page.screenshot({ path: info.outputPath('bill-book-mixed-lines.png'), fullPage: true });
  });
}
