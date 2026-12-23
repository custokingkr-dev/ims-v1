import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { signInAs } from './support/session';
import { makeRuntime, makeSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import type { OrderAsset } from '../src/generated/catalogClient';

const template = normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/NOTEBOOK_ORDER_TRACKER.json', import.meta.url), 'utf8')));
const image = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAE0lEQVR4nGMUy/ZkgAEmOAsvBwAoRQDSBP8+8gAAAABJRU5ErkJggg==', 'base64');
const asset = (id:number,assetKind:string,name:string,uploadedAt:string,extra:Partial<OrderAsset>={}):OrderAsset => ({id,assetKind,originalFilename:name,contentType:'image/png',sizeBytes:image.length,uploadedAt,supersededAt:null,...extra});

async function fixture(page:Page,requiredByDate:string|null,calculated:string|null='2026-12-18') {
  await signInAs(page,{role:'OPERATOR_SUPERADMIN',permissions:['order:read','notebook-tracker:read'],modules:['ORDERS','SUPPLY_OS']});
  const view=makeView(template,{active:1,view:{slaCompletionDate:calculated}});
  view.steps[0].data={targetCompletion:'2026-12-25',revisedCompletion:'2026-12-30'};
  const files=[
    asset(41,'DESIGN','order-artwork.png','2026-12-14T08:00:00Z'),
    asset(42,'PRINT_REFERENCE','print-reference.png','2026-12-14T09:00:00Z'),
    asset(43,'DESIGN_DRAFT','latest-draft.png','2026-12-14T10:00:00Z'),
    asset(44,'DESIGN_DRAFT','removed.png','2026-12-14T11:00:00Z',{supersededAt:'2026-12-14T11:30:00Z'}),
    asset(45,'PRE_DELIVERY_PHOTO','delivery-proof.png','2026-12-14T12:00:00Z'),
  ];
  const values:Record<string,unknown>={
    '/workflows/item-orders/templates':[template],
    '/workflows/item-orders/CK-1015/runtime':makeRuntime(template,view),
    '/catalog/orders/CK-1015/tracker-summary':makeSummary({requiredByDate}),
    '/catalog/orders/CK-1015/assets':files,
    '/workflows/item-orders/CK-1015/calls':[],
    '/workflows/item-orders/CK-1015/activity':{entries:[],nextBefore:null},
    '/workflows/designers':[],
  };
  await page.route('**/api/v1/**',async route=>{
    const path=new URL(route.request().url()).pathname.replace('/api/v1','');
    if (/\/assets\/\d+\/content$/.test(path)) return route.fulfill({contentType:'image/png',body:image});
    if (path in values) return route.fulfill({json:values[path]});
    return route.fallback();
  });
  await page.goto('/dashboard?panel=nb-work&order=CK-1015');
  return {files};
}

for(const width of [1440,390]) {
  test(`order intake and multiple current designs appear newest first at ${width}px`,async({page},info)=>{
    await page.setViewportSize({width,height:1000});await fixture(page,'2026-12-15');
    const gallery=page.getByRole('list',{name:'Current uploaded designs'});
    await expect(gallery.getByRole('img')).toHaveCount(3);
    await expect.poll(()=>gallery.getByRole('img').evaluateAll(images=>images.every(img=>(img as HTMLImageElement).complete&&(img as HTMLImageElement).naturalWidth>0))).toBe(true);
    await expect(gallery.getByRole('img').first()).toHaveAttribute('src',/blob:/);
    const names=await gallery.getByRole('img').evaluateAll(images=>images.map(img=>img.getAttribute('alt')));
    expect(names).toEqual(['Latest uploaded design: latest-draft.png','Latest uploaded design: print-reference.png','Latest uploaded design: order-artwork.png']);
    await expect(gallery.getByText('removed.png',{exact:true})).toHaveCount(0);
    await expect(gallery.getByText('delivery-proof.png',{exact:true})).toHaveCount(0);
    await gallery.getByRole('button',{name:'Expand latest uploaded design: print-reference.png',exact:true}).click();
    await expect(page.getByRole('dialog',{name:'Latest uploaded design',exact:true})).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await gallery.scrollIntoViewIfNeeded();await page.screenshot({path:info.outputPath(`design-gallery-${width}.png`),fullPage:true});
  });
  test(`completion uses the required date despite planning and revised dates at ${width}px`,async({page})=>{
    await page.setViewportSize({width,height:1000});await fixture(page,'2026-12-15');
    await expect(page.getByText('Required by (from order)',{exact:true})).toBeVisible();
    const card=page.getByText('Estimated completion',{exact:true}).locator('..');
    await expect(card).toContainText('15 Dec 2026');await expect(card).not.toContainText('25 Dec 2026');
  });
  test(`completion falls back to the owner full-path SLA estimate at ${width}px`,async({page})=>{
    await page.setViewportSize({width,height:1000});await fixture(page,null);
    await expect(page.getByText('Order placed + total workflow SLA',{exact:true})).toBeVisible();
    await expect(page.getByText('Estimated completion',{exact:true}).locator('..')).toContainText('18 Dec 2026');
  });
}
test('completion stays unavailable when no required date or timed path is available',async({page})=>{
  await fixture(page,null,null);await expect(page.getByText('No target date yet',{exact:true})).toBeVisible();
});
