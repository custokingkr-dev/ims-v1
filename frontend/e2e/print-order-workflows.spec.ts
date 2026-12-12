import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { makeProductSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import { savedNotebook, tieDefinition } from '../src/features/catalog/catalogTestFixtures';
import type { OrderWorkflowSummary, WorkflowTemplate } from '../src/features/orders/workflow/types';
import { signInAs } from './support/session';

const shipped = (id: string) => normaliseTemplate(JSON.parse(readFileSync(new URL(`../../services/operations-service/src/main/resources/workflow-templates/${id}.json`, import.meta.url), 'utf8')));
// GENERAL variants captured from the actual JVM effective-template resolver; BELTS refreshed on 2026-12-13.
// They are fixture-backed browser responses; Operations tests cover live resolver/owner agreement.
const effective = (category: string) => normaliseTemplate(JSON.parse(readFileSync(new URL(`./fixtures/print-order-templates/${category}.json`, import.meta.url), 'utf8')));
const templates: Record<string, WorkflowTemplate> = {
  FLIERS: shipped('FLIER_ORDER_WORKFLOW'), FLEX: shipped('FLEX_ORDER_WORKFLOW'),
  BELTS: effective('BELTS'), TIES: effective('TIES'), FLUTE_BOARDS: effective('FLUTE_BOARDS'),
};

async function openProduct(page: Page, summary: OrderWorkflowSummary, template = templates[summary.category], quoteRole?: 'SUPERADMIN' | 'OPERATOR_SUPERADMIN') {
  await signInAs(page, { role: quoteRole ?? 'OPERATIONS', branchId: 81, fullName: 'Asha Operator', modules: ['SUPPLY_OS'],
    permissions: ['workspace:access', 'order:read', 'notebook-tracker:read', 'notebook-tracker:act', ...(quoteRole ? ['catalog:quote'] : [])] });
  const view = makeView(template, { active: 1, orderId: summary.orderId, orderNumber: summary.orderNumber,
    itemCode: summary.itemCode ?? 'ITEM', itemNoun: summary.category === 'FLIERS' ? 'flier' : 'item', categoryCode: summary.category,
    steps: { 1: { data: { orderPdfLink: 'https://legacy.example.test/retained-pdf', introChecks: [0], introText: 'Already sent' } } },
    view: { schoolId: summary.schoolId, schoolName: summary.schoolName, orderedCount: summary.orderedCount },
  });
  const templateQueries: Array<string | null> = [];
  const replies: Record<string, unknown> = {
    [`/catalog/orders/${summary.orderId}/tracker-summary`]: summary, [`/catalog/orders/${summary.orderId}/assets`]: [],
    '/workflows/item-orders/templates': [template], [`/workflows/item-orders/${summary.orderId}`]: view,
    [`/workflows/item-orders/${summary.orderId}/calls`]: [], [`/workflows/item-orders/${summary.orderId}/activity`]: { entries: [], nextBefore: null },
    '/workflows/vendors': [], '/workflows/vendor-categories': [], '/workflows/designers': [], '/rbac/operators': [],
  };
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace('/api/v1', '');
    if (path === `/workflows/item-orders/templates/${template.definitionId}`) {
      templateQueries.push(url.searchParams.get('categoryCode'));
      return route.fulfill({ json: template });
    }
    if (path in replies) return route.fulfill({ json: replies[path] });
    return route.fallback();
  });
  await page.goto(`/dashboard?panel=nb-work&order=${summary.orderId}`);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(page.getByRole('heading', { name: 'Step 1: Order Details', exact: true })).toBeVisible();
  expect(templateQueries).toEqual([summary.category]);
}

async function chooseStage(page: Page, step: number, title: string) {
  const select = page.getByRole('combobox', { name: 'Stage', exact: true });
  if (await select.isVisible()) await select.selectOption(String(step));
  else await page.getByRole('navigation', { name: 'Workflow stages', exact: true }).getByRole('button', { name: new RegExp(`^Step ${step}:`) }).click();
  await expect(page.getByRole('heading', { name: `Step ${step}: ${title}`, exact: true })).toBeVisible();
}

async function expectNoPageOverflow(page: Page) {
  const widths = await page.evaluate(() => ({ actual: document.documentElement.scrollWidth, viewport: document.documentElement.clientWidth }));
  expect(widths.actual).toBeLessThanOrEqual(widths.viewport + 1);
}

for (const width of [1440, 390]) {
  test(`fresh belt intake saves and completes without submitting the retired PDF at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeProductSummary('BELTS');
    await openProduct(page, summary);
    const writes: Array<{ data: Record<string, unknown>; expectedVersion: number }> = [];
    let completions = 0;
    await page.route(`**/workflows/item-orders/${summary.orderId}/steps/1/*`, async route => {
      const request = route.request();
      if (request.url().endsWith('/data')) {
        const body = request.postDataJSON();
        writes.push(body);
        expect(Object.keys(body.data).sort()).toEqual(writes.length === 1 ? ['introChecks'] : ['introChecks', 'introText']);
        expect(body.data).not.toHaveProperty('orderPdfLink');
        return route.fulfill({ json: makeView(templates.BELTS, { active: 1, orderId: summary.orderId, categoryCode: 'BELTS',
          steps: { 1: { data: body.data, version: 3 + writes.length } } }) });
      }
      expect(request.url()).toMatch(/\/complete$/);
      expect(request.postDataJSON()).toEqual({ expectedVersion: 5 });
      completions++;
      return route.fulfill({ json: makeView(templates.BELTS, { active: 2, orderId: summary.orderId, categoryCode: 'BELTS' }) });
    });
    const tick = page.getByRole('checkbox', { name: 'Introduction message sent in the school group' });
    await tick.click();
    await expect(tick).not.toBeChecked();
    await expect(page.getByRole('button', { name: /Complete stage & continue/ })).toBeEnabled();
    await tick.click();
    await expect(tick).toBeChecked();
    await expect(page.getByRole('button', { name: /Complete stage & continue/ })).toBeEnabled();
    await page.getByRole('button', { name: /Complete stage & continue/ }).click();
    await expect(page.getByRole('heading', { name: 'Step 2: Designing Activity', exact: true })).toBeVisible();
    expect(writes).toHaveLength(2);expect(completions).toBe(1);
    await chooseStage(page, 7, 'Production Follow-up');
    for (const label of ['BUCKLE DESIGN PRINTED', 'NIWAR PRINTED', 'BUCKLE READY FOR STITCHING', 'STITCHING COMPLETED', 'PACKED']) {
      await expect(page.getByRole('checkbox', { name: label, exact: true })).toBeVisible();
    }
    await expectNoPageOverflow(page);
  });

  for (const category of ['FLIERS', 'FLEX', 'BELTS', 'TIES', 'FLUTE_BOARDS']) {
    test(`${category} saved details and category policy remain readable at ${width}px`, async ({ page }, info) => {
      await page.setViewportSize({ width, height: 1000 });
      const summary = makeProductSummary(category);
      await openProduct(page, summary);
      const header = page.locator('.ck-wf-summary');
      await expect(header).toContainText(summary.orderNumber!);
      await expect(header).toContainText('River School');
      if (category === 'FLIERS') {
        for (const [label, value] of [['Size', 'A5'], ['Paper GSM', '90 gsm'], ['Total fliers', '5,000']]) {
          await expect(header.locator('.ck-wf-kpi').filter({ has: page.getByText(label, { exact: true }) }).locator('.ck-wf-kpi-v')).toHaveText(value);
        }
        await expect(header).toContainText('10 Jan 2027');
        await expect(header).toContainText('0 of 9 steps');
      }
      const line = page.getByRole('table', { name: 'Product line 1', exact: true });
      await expect(page.getByRole('table', { name: 'Product order', exact: true }).getByRole('row', { name: `Order ID ${summary.orderNumber}`, exact: true })).toBeVisible();
      for (const field of summary.productDetails!.lines[0].fields) {
        await expect(line.getByRole('row', { name: `${field.label} ${field.value}${field.unit ? ` ${field.unit}` : ''}`, exact: true })).toBeVisible();
      }
      await expect(line.getByRole('row', { name: 'Quantity 5,000', exact: true })).toBeVisible();
      await expect(page.getByRole('link', { name: /Open design file/ })).toHaveAttribute('href', 'https://design.example.test/saved-file');
      await expect(page.getByLabel('School order PDF link', { exact: true })).toHaveCount(category === 'FLIERS' ? 1 : 0);
      await expect(page.locator('.ck-wf-main').getByText(/Legacy flattened description|Do not parse|Fetched from CSV/)).toHaveCount(0);
      await expectNoPageOverflow(page);
      expect((await new AxeBuilder({ page }).withRules(['color-contrast']).analyze()).violations).toEqual([]);
      await page.screenshot({ path: info.outputPath(`${category.toLowerCase()}-order-details.png`), fullPage: true });

      await chooseStage(page, 5, 'Production Planning');
      await expect(page.getByRole('table', { name: 'Product line 1', exact: true }).getByRole('row', { name: 'Quantity 5,000', exact: true })).toBeVisible();
      await expect(page.getByRole('region', { name: /School order folder/i })).toHaveCount(category === 'FLIERS' ? 1 : 0);
      await expectNoPageOverflow(page);

      await chooseStage(page, 6, 'Pre-Print Quality Check');
      await expect(page.getByRole('region', { name: 'School Group Chat', exact: true })).toHaveCount(['BELTS', 'TIES'].includes(category) ? 1 : 0);
      await expectNoPageOverflow(page);
      if (category === 'BELTS' || category === 'TIES') await page.screenshot({ path: info.outputPath(`${category.toLowerCase()}-quality-check.png`), fullPage: true });
    });
  }

  test(`flier mixed and missing specifications remain explicit at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeProductSummary();
    summary.productDetails!.designFileLink = 'javascript:alert(document.cookie)';
    summary.productDetails!.lines.push({ lineNo: 2, quantity: 100, fields: [
      { code: 'SIZE', label: 'Size', value: 'A4', unit: null }, { code: 'GSM', label: 'Paper GSM', value: null, unit: 'gsm' },
    ] });
    await openProduct(page, summary);
    const header = page.locator('.ck-wf-summary');
    for (const label of ['Size', 'Paper GSM']) {
      await expect(header.locator('.ck-wf-kpi').filter({ has: page.getByText(label, { exact: true }) }).locator('.ck-wf-kpi-v')).toHaveText('Varies by line');
    }
    await expect(header).toContainText('5,100');
    await expect(page.getByRole('table', { name: 'Product line 2', exact: true }).getByRole('row', { name: 'Paper GSM Not provided', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: /Open design file/ })).toHaveCount(0);
    await expect(page.getByText('javascript:alert(document.cookie)', { exact: true })).toBeVisible();
    await expectNoPageOverflow(page);
    await page.screenshot({ path: info.outputPath('flier-mixed-lines.png'), fullPage: true });
  });

  test(`unaffected GENERAL category retains its school PDF policy at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeProductSummary('BELTS', { orderId: 'CK-OTHER', category: 'CERTIFICATES', productDetails: null });
    await openProduct(page, summary, shipped('GENERAL_ITEM_ORDER_WORKFLOW'));
    await expect(page.getByLabel('School order PDF link', { exact: true })).toBeVisible();
    await expect(page.getByRole('table', { name: 'Product order', exact: true })).toHaveCount(0);
    await chooseStage(page, 6, 'Pre-Print Quality Check');
    await expect(page.getByRole('region', { name: 'School Group Chat', exact: true })).toHaveCount(0);
    await expectNoPageOverflow(page);
  });

  for (const role of ['SUPERADMIN', 'OPERATOR_SUPERADMIN'] as const) {
  test(`authorized ${role} reaches the existing managed tie quote and returns at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeProductSummary('TIES');
    await openProduct(page, summary, templates.TIES, role);
    const base = savedNotebook('ORDER_DETAILS', false);
    const detail = { ...base, formDefinition: tieDefinition, orderSelections: {},
      order: { ...base.order, id: summary.orderId, trackerManaged: true, orderNumber: summary.orderNumber },
      lines: [{ ...base.lines[0], optionSelections: { TIE_TYPE: { code: 'SATIN', label: 'Satin Tie' }, LENGTH: { code: 'LONG_TIE', label: 'Long Tie', spec: '48 inch' } } }],
    };
    await page.route(`**/api/v1/supply/orders/${summary.orderId}/form`, route => route.fulfill({ json: detail }));
    let savedQuote: unknown;
    await page.route(`**/api/v1/supply/orders/${summary.orderId}/quote`, async route => {
      savedQuote = route.request().postDataJSON();
      expect(route.request().method()).toBe('PUT');
      return route.fulfill({ json: {} });
    });
    await expect(page.getByRole('button', { name: 'View tie quote', exact: true })).toBeVisible();
    await page.screenshot({ path: info.outputPath('tie-quote-entry.png'), fullPage: true });
    await page.getByRole('button', { name: 'View tie quote', exact: true }).click();
    await page.getByLabel('Unit price for line 1', { exact: true }).fill('45.50');
    await page.getByLabel('GST amount in rupees', { exact: true }).fill('120');
    await page.getByRole('button', { name: 'Save quote', exact: true }).click();
    await expect(page.getByText('Quote saved.', { exact: true })).toBeVisible();
    expect(savedQuote).toEqual({ version: 0, lines: [{ id: 101, unitPricePaise: 4550 }], gstPaise: 12000 });
    await expectNoPageOverflow(page);
    await page.screenshot({ path: info.outputPath('tie-quote.png'), fullPage: true });
    await page.getByRole('button', { name: 'Open order workflow', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Step 1: Order Details', exact: true })).toBeVisible();
  });
  }
}
