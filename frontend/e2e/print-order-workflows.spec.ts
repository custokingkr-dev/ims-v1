import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { makeRuntime, makeProductSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import { savedNotebook, tieDefinition } from '../src/features/catalog/catalogTestFixtures';
import type { OrderWorkflowSummary, WorkflowTemplate } from '../src/features/orders/workflow/types';
import { signInAs } from './support/session';

const shipped = (id: string) => normaliseTemplate(JSON.parse(readFileSync(new URL(`../../services/operations-service/src/main/resources/workflow-templates/${id}.json`, import.meta.url), 'utf8')));
// GENERAL variants captured from the actual JVM effective-template resolver; all variants refreshed from the current resolver on 2026-12-13.
// They are fixture-backed browser responses; Operations tests cover live resolver/owner agreement.
const effective = (category: string) => normaliseTemplate(JSON.parse(readFileSync(new URL(`./fixtures/print-order-templates/${category}.json`, import.meta.url), 'utf8')));
const templates: Record<string, WorkflowTemplate> = {
  FLIERS: shipped('FLIER_ORDER_WORKFLOW'), FLEX: shipped('FLEX_ORDER_WORKFLOW'),
  ...Object.fromEntries(['BELTS', 'TIES', 'FLUTE_BOARDS', 'STANDEES', 'CERTIFICATES', 'REPORT_CARDS', 'BROCHURES'].map(category => [category, effective(category)])),
};

async function openProduct(page: Page, summary: OrderWorkflowSummary, template = templates[summary.category], quoteRole?: 'SUPERADMIN' | 'OPERATOR_SUPERADMIN', allOrders = false) {
  await signInAs(page, { role: quoteRole ?? 'OPERATIONS', branchId: 81, fullName: 'Asha Operator', modules: ['SUPPLY_OS'],
    permissions: ['workspace:access', 'order:read', 'notebook-tracker:read', 'notebook-tracker:act', ...(quoteRole ? ['catalog:quote'] : [])] });
  const view = makeView(template, { active: 1, orderId: summary.orderId, orderNumber: summary.orderNumber,
    itemCode: summary.itemCode ?? 'ITEM', itemNoun: summary.category === 'FLIERS' ? 'flier' : 'item', categoryCode: summary.category,
    steps: { 1: { data: { orderPdfLink: 'https://legacy.example.test/retained-pdf', introChecks: [0], introText: 'Already sent' } } },
    view: { schoolId: summary.schoolId, schoolName: summary.schoolName, orderedCount: summary.orderedCount },
  });
  const runtimeReads:string[]=[];
  const replies: Record<string, unknown> = {
    [`/catalog/orders/${summary.orderId}/tracker-summary`]: summary, [`/catalog/orders/${summary.orderId}/assets`]: [],
    '/workflows/item-orders/templates': [template], [`/workflows/item-orders/${summary.orderId}/runtime`]: makeRuntime(template,view),
    [`/workflows/item-orders/${summary.orderId}/calls`]: [], [`/workflows/item-orders/${summary.orderId}/activity`]: { entries: [], nextBefore: null },
    '/catalog/orders/page': { content: [{ id: summary.orderId, orderNumber: summary.orderNumber, category: summary.category, schoolName: summary.schoolName, status: 'ORDER_RECEIVED', formVersion: 2, trackerManaged: true }], totalPages: 1, totalElements: 1 },
    '/catalog/orders/summary': { totalOrders: 1 },
    '/workflows/vendors': [], '/workflows/vendor-categories': [], '/workflows/designers': [], '/rbac/operators': [],
  };
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace('/api/v1', '');
    if (path === `/workflows/item-orders/templates/${template.definitionId}`) {

      return route.fulfill({ json: template });
    }
    if (path===`/workflows/item-orders/${summary.orderId}/runtime`)runtimeReads.push(path);
    if (path in replies) return route.fulfill({ json: replies[path] });
    return route.fallback();
  });
  await page.goto(allOrders ? '/dashboard?panel=sa-all-orders' : `/dashboard?panel=nb-work&order=${summary.orderId}`);
  if (allOrders) {
    await page.getByLabel('Search', { exact: true }).fill(summary.orderNumber!);
    await page.getByRole('row').filter({ hasText: summary.orderNumber! }).getByRole('button', { name: 'View', exact: true }).click();
  }
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(page.getByRole('heading', { name: 'Step 1: Order Details', exact: true })).toBeVisible();
  expect(runtimeReads).toEqual([`/workflows/item-orders/${summary.orderId}/runtime`]);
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

async function expectFluteLines(page: Page) {
  for (const [lineNo, quantity, height, width] of [[1, 200, '1', '1.5'], [2, 50, '4', '3']]) {
    const table = page.getByRole('table', { name: `Product sub item ${lineNo}`, exact: true });
    for (const text of [`Quantity ${quantity}`, `Height ${height} ft`, `Width ${width} ft`]) await expect(table.getByRole('row', { name: text, exact: true })).toBeVisible();
  }
}

for (const width of [1440, 390]) {
  test(`All orders recovers a stale field template without replaying the save at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeProductSummary('FLUTE_BOARDS');
    const current = templates.FLUTE_BOARDS;
    const stale = normaliseTemplate({ ...current, steps: current.steps.map(spec => spec.order === 1 ? {
      ...spec, fields: { ...spec.fields, retiredReference: { kind: 'URL', label: 'Retired reference' } },
      blocks: [{ type: 'FIELDS', title: 'Earlier reference details', fields: ['retiredReference'], save: 'Save retired reference' },
        ...spec.blocks.filter(block => block.type !== 'ITEM_QUANTITIES')],
    } : spec) });
    await openProduct(page, summary, stale, 'OPERATOR_SUPERADMIN', true);
    await page.route(`**/workflows/item-orders/templates/${current.definitionId}?*`, route => route.fulfill({ json: current }));
    await page.route(`**/workflows/item-orders/${summary.orderId}/runtime`, route => route.fulfill({ json: makeRuntime(current,makeView(current, {
      orderId: summary.orderId, categoryCode: summary.category, steps: { 1: { version: 7, data: { introChecks: [0], introText: 'Already sent' } } },
    })) }));
    const writes: Record<string, unknown>[] = [];
    let completions = 0;
    await page.route(`**/workflows/item-orders/${summary.orderId}/steps/1/*`, async route => {
      const body = route.request().postDataJSON();
      if (route.request().url().endsWith('/data')) {
        writes.push(body.data);
        expect(writes).toHaveLength(1);
        return route.fulfill({ status: 400, json: { code: 'INVALID_STEP_DATA', message: 'retiredReference is not a field of Order Details' } });
      }
      completions++;
      expect(body.expectedVersion).toBe(7);
      return route.fulfill({ json: makeView(current, { orderId: summary.orderId, categoryCode: summary.category, active: 2 }) });
    });
    await page.getByLabel('Retired reference', { exact: true }).fill('https://legacy.example.test/stale');
    await page.getByRole('button', { name: 'Save retired reference', exact: true }).click();
    await expect(page.getByText('The order fields have changed. Review the latest workflow and try again.', { exact: true })).toBeVisible();
    await expect(page.getByLabel('Retired reference', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('table', { name: 'Product sub item 1', exact: true })).toBeVisible();
    expect(writes).toHaveLength(1); expect(completions).toBe(0);
    await page.getByRole('button', { name: /Complete stage & continue/ }).click();
    await expect(page.getByRole('heading', { name: 'Step 2: Designing Activity', exact: true })).toBeVisible();
    expect(writes).toHaveLength(1); expect(completions).toBe(1);
  });

  for (const intakeCategory of ['BELTS', 'FLUTE_BOARDS']) {
  test(`fresh ${intakeCategory} intake through All orders saves and completes without submitting the retired PDF at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const summary = makeProductSummary(intakeCategory);
    if (intakeCategory === 'FLUTE_BOARDS') {
      summary.productDetails!.lines = [
        { lineNo: 1, quantity: 200, fields: [{ code: 'HEIGHT_FT', label: 'Height', value: '1', unit: 'ft' }, { code: 'WIDTH_FT', label: 'Width', value: '1.5', unit: 'ft' }] },
        { lineNo: 2, quantity: 50, fields: [{ code: 'HEIGHT_FT', label: 'Height', value: '4', unit: 'ft' }, { code: 'WIDTH_FT', label: 'Width', value: '3', unit: 'ft' }] },
      ];
      summary.orderedCount = 250;
    }
    await openProduct(page, summary, templates[intakeCategory], 'OPERATOR_SUPERADMIN', true);
    if (intakeCategory === 'FLUTE_BOARDS') await expectFluteLines(page);
    const writes: Array<{ data: Record<string, unknown>; expectedVersion: number }> = [];
    let completions = 0;
    await page.route(`**/workflows/item-orders/${summary.orderId}/steps/1/*`, async route => {
      const request = route.request();
      if (request.url().endsWith('/data')) {
        const body = request.postDataJSON();
        writes.push(body);
        expect(Object.keys(body.data).sort()).toEqual(writes.length === 1 ? ['introChecks'] : ['introChecks', 'introText']);
        expect(body.data).not.toHaveProperty('orderPdfLink');
        return route.fulfill({ json: makeView(templates[intakeCategory], { active: 1, orderId: summary.orderId, categoryCode: intakeCategory,
          steps: { 1: { data: body.data, version: 3 + writes.length } } }) });
      }
      expect(request.url()).toMatch(/\/complete$/);
      expect(request.postDataJSON()).toEqual({ expectedVersion: 5 });
      completions++;
      return route.fulfill({ json: makeView(templates[intakeCategory], { active: 2, orderId: summary.orderId, categoryCode: intakeCategory }) });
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
    if (intakeCategory === 'FLUTE_BOARDS') {
      await chooseStage(page, 5, 'Production Planning');
      await expectFluteLines(page);
      await chooseStage(page, 7, 'Production Follow-up');
    }
    for (const label of intakeCategory === 'BELTS' ? ['BUCKLE DESIGN PRINTED', 'NIWAR PRINTED', 'BUCKLE READY FOR STITCHING', 'STITCHING COMPLETED', 'PACKED'] : ['Cutting completed']) {
      await expect(page.getByRole('checkbox', { name: label, exact: true })).toBeVisible();
    }
    await expectNoPageOverflow(page);
  });

  }

  for (const category of Object.keys(templates)) {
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
      const line = page.getByRole('table', { name: 'Product sub item 1', exact: true });
      await expect(page.getByRole('table', { name: 'Product order', exact: true }).getByRole('row', { name: `Order ID ${summary.orderNumber}`, exact: true })).toBeVisible();
      for (const field of summary.productDetails!.lines[0].fields) {
        await expect(line.getByRole('row', { name: `${field.label} ${field.value}${field.unit ? ` ${field.unit}` : ''}`, exact: true })).toBeVisible();
      }
      await expect(line.getByRole('row', { name: 'Quantity 5,000', exact: true })).toBeVisible();
      await expect(page.getByRole('link', { name: /Open design file/ })).toHaveAttribute('href', 'https://design.example.test/saved-file');
      await expect(page.getByLabel('School order PDF link', { exact: true })).toHaveCount(0);
      await expect(page.locator('.ck-wf-main').getByText(/Legacy flattened description|Do not parse|Fetched from CSV/)).toHaveCount(0);
      await expectNoPageOverflow(page);
      expect((await new AxeBuilder({ page }).withRules(['color-contrast']).analyze()).violations).toEqual([]);
      await page.screenshot({ path: info.outputPath(`${category.toLowerCase()}-order-details.png`), fullPage: true });

      await chooseStage(page, 5, 'Production Planning');
      await expect(page.getByRole('table', { name: 'Product sub item 1', exact: true }).getByRole('row', { name: 'Quantity 5,000', exact: true })).toBeVisible();
      await expect(page.getByRole('region', { name: /School order folder/i })).toHaveCount(0);
      await expectNoPageOverflow(page);

      await chooseStage(page, 6, 'Pre-Print Quality Check');
      await expect(page.getByRole('region', { name: 'School Group Chat', exact: true })).toHaveCount(['BELTS', 'TIES'].includes(category) ? 1 : 0);
      await expectNoPageOverflow(page);
      if (category === 'FLEX') {
        await expect(page.getByRole('checkbox', { name: 'CHECKED THE REQUIREMENTS OF RIBITS', exact: true })).toBeVisible();
        await chooseStage(page, 3, 'CDR Conversion');
        for (const label of ['Design is in same dimensions as order details', 'Fonts clearly visible', 'Artwork is in coreldraw file']) await expect(page.getByRole('checkbox', { name: label, exact: true })).toBeVisible();
      }
      if (['FLEX', 'FLUTE_BOARDS', 'STANDEES'].includes(category)) {
        await chooseStage(page, 7, 'Production Follow-up');
        await expect(page.getByRole('checkbox', { name: ({ FLEX: 'Checked the required ribits', FLUTE_BOARDS: 'Cutting completed', STANDEES: 'Pasting completed' })[category]!, exact: true })).toBeVisible();
      }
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
    await expect(page.getByRole('table', { name: 'Product sub item 2', exact: true }).getByRole('row', { name: 'Paper GSM Not provided', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: /Open design file/ })).toHaveCount(0);
    await expect(page.getByText('javascript:alert(document.cookie)', { exact: true })).toBeVisible();
    await expectNoPageOverflow(page);
    await page.screenshot({ path: info.outputPath('flier-mixed-lines.png'), fullPage: true });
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
    await page.getByLabel('Unit price for sub item 1', { exact: true }).fill('45.50');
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
