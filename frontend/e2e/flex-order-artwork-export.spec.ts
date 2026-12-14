import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { signInAs } from './support/session';
import { makeRuntime, makeProductSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';

const template=normaliseTemplate(JSON.parse(readFileSync(new URL('../../services/operations-service/src/main/resources/workflow-templates/FLEX_ORDER_WORKFLOW.json',import.meta.url),'utf8')));
const image=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAE0lEQVR4nGMUy/ZkgAEmOAsvBwAoRQDSBP8+8gAAAABJRU5ErkJggg==','base64');
async function fixture(page:Page,role='OPERATIONS',active=1,designId?:number) {
  await signInAs(page,{role,branchId:81,fullName:'Asha Operator',modules:['SUPPLY_OS'],permissions:['workspace:access','order:read','order:update','notebook-tracker:read']});
  const summary=makeProductSummary('FLEX',{orderNumber:'FX-TEST-2612140009',schoolName:'Synthetic school',status:active===1?'ORDER_DETAILS':'IN_PROGRESS',requiredByDate:'2026-12-31',orderedCount:332});
  const fields=(length:string,breadth:string)=>[{code:'FLEX_TYPE',label:'Type of flex',value:'Star flex',unit:null},{code:'LENGTH_FT',label:'Length',value:length,unit:'ft'},{code:'BREADTH_FT',label:'Breadth',value:breadth,unit:'ft'}];
  summary.productDetails={designFileLink:null,lines:[{lineNo:1,quantity:321,fields:fields('32','22')},{lineNo:2,quantity:11,fields:fields('3','2')}]};
  summary.lines=[{lineNo:1,lineKey:'11111111-1111-4111-8111-111111111111',selections:{FLEX_TYPE:'Star flex'},bookCount:321,pageCount:1},{lineNo:2,lineKey:'22222222-2222-4222-8222-222222222222',selections:{FLEX_TYPE:'Star flex'},bookCount:11,pageCount:1}];
  summary.quantities={total:332,lines:[{lineNo:1,label:'Star flex',details:'32 ft × 22 ft',quantity:321},{lineNo:2,label:'Star flex',details:'3 ft × 2 ft',quantity:11}]};
  const id=summary.orderId;const view=makeView(template,{active,orderId:id,orderNumber:summary.orderNumber,categoryCode:'FLEX',itemCode:'FX',itemNoun:'flex',view:{schoolName:summary.schoolName,schoolId:summary.schoolId,orderedCount:332}});
  const replies:Record<string,unknown>={
    '/workflows/item-orders/templates':[template],[`/workflows/item-orders/${id}/runtime`]:makeRuntime(template,view),
    [`/catalog/orders/${id}/tracker-summary`]:summary,[`/catalog/orders/${id}/assets`]:[1,2].map(lineNo=>({id:lineNo,assetKind:'DESIGN',lineNo,lineKey:`line-${lineNo}`,contentType:'image/png',sizeBytes:image.length,originalFilename:`line-${lineNo}.png`,uploadedAt:`2026-12-14T12:0${lineNo}:00Z`,supersededAt:null})),
    [`/workflows/item-orders/${id}/calls`]:[],[`/workflows/item-orders/${id}/activity`]:{entries:[],nextBefore:null},'/workflows/designers':[],
  };
  const exports:string[]=[];const uploads:string[]=[];
  await page.route('**/api/v1/**',route=>{
    const url=new URL(route.request().url()),path=url.pathname.replace('/api/v1','');
    if(/\/assets\/\d+\/content$/.test(path))return route.fulfill({contentType:'image/png',body:image});
    if(path===`/supply/orders/${id}/lines/22222222-2222-4222-8222-222222222222/design`&&route.request().method()==='POST') {
      uploads.push(path);const files=replies[`/catalog/orders/${id}/assets`] as Array<Record<string,unknown>>;
      const previous=files.find(file=>file.lineNo===2)!;previous.supersededAt='2026-12-14T13:00:00Z';
      const saved={...previous,id:42,originalFilename:'replacement-line-two.png',supersededAt:null,uploadedAt:'2026-12-14T13:00:00Z'};files.push(saved);
      return route.fulfill({json:saved});
    }
    // Browser contract only; owner tests separately parse real generated workbooks and PDFs.
    if(path===`/catalog/orders/${id}/export`){exports.push(url.searchParams.get('format')!);return route.fulfill({contentType:'application/octet-stream',body:Buffer.from('synthetic download fixture')});}
    if(path in replies)return route.fulfill({json:replies[path]});return route.fallback();
  });
  await page.goto(`/dashboard?panel=nb-work&order=${id}${designId?`#design-asset-${designId}`:''}`);return {exports,uploads};
}

for(const width of [1440,390]) {
  test(`Flex shows both line artworks, exports and manual Drive instructions at ${width}px`,async({page},info)=>{
    await page.setViewportSize({width,height:1000});const state=await fixture(page);
    const gallery=page.getByRole('list',{name:'Current uploaded designs'});await expect(gallery.getByRole('img')).toHaveCount(2);
    await expect.poll(()=>gallery.getByRole('img').evaluateAll(images=>images.every(img=>(img as HTMLImageElement).naturalWidth>0))).toBe(true);
    await expect(gallery.getByText(/Line 1 · Order artwork/)).toBeVisible();await expect(gallery.getByText(/Line 2 · Order artwork/)).toBeVisible();
    await expect(page.getByRole('table',{name:'Product line 1'})).toContainText('321');await expect(page.getByRole('table',{name:'Product line 2'})).toContainText('11');
    const folder=page.getByRole('link',{name:/Upload images in Google Drive/});await expect(folder).toHaveAttribute('href','https://drive.google.com/drive/folders/1avI0LroZ1KNtCLBTm5OlMRkxlunaT9Mh');await expect(folder).toHaveAttribute('target','_blank');
    await expect(page.getByText('SCHOOL_NAME_ORDER_NO_DDMMYYY')).toBeVisible();
    for(const [label,extension] of [['Excel','xlsx'],['PDF','pdf']]) {
      const downloaded=page.waitForEvent('download');await page.getByRole('button',{name:`Export ${label}`,exact:true}).click();const file=await downloaded;
      expect(file.suggestedFilename()).toBe(`Order_Details_FX-TEST-2612140009.${extension}`);expect(await file.failure()).toBeNull();
    }
    expect(state.exports).toEqual(['xlsx','pdf']);
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=document.documentElement.clientWidth+1)).toBe(true);
    const results=await new AxeBuilder({page}).include('.ck-wf-order-actions').analyze();expect(results.violations).toEqual([]);
    await page.getByRole('group',{name:'Export order details'}).scrollIntoViewIfNeeded();await page.screenshot({path:info.outputPath(`flex-details-${width}.png`),fullPage:true});
  });
}
test('Superadmin can export order details without the operational Drive shortcut',async({page})=>{
  await fixture(page,'SUPERADMIN');await expect(page.getByRole('button',{name:'Export Excel',exact:true})).toBeVisible();await expect(page.getByRole('link',{name:/Upload images in Google Drive/})).toHaveCount(0);
});
test('an exported artwork link opens the gallery even after the active stage advances',async({page})=>{
  await fixture(page,'OPERATIONS',3,1);await expect(page.getByRole('heading',{name:'Step 1: Order Details',exact:true})).toBeVisible();
  await expect(page.locator('#design-asset-1').getByRole('img')).toBeVisible();
});
test('Operator Superadmin can supply or replace a second line design during intake and refresh the gallery',async({page})=>{
  const state=await fixture(page,'OPERATOR_SUPERADMIN');
  await page.getByRole('region',{name:'Line 2 design upload'}).locator('input[type=file]').setInputFiles({name:'replacement-line-two.png',mimeType:'image/png',buffer:image});
  await page.getByRole('button',{name:'Upload Line 2 design',exact:true}).click();
  const gallery=page.getByRole('list',{name:'Current uploaded designs'});
  await expect(gallery.getByRole('img',{name:'Latest uploaded design: replacement-line-two.png',exact:true})).toBeVisible();
  await expect(gallery.getByRole('img')).toHaveCount(2);await expect(gallery.getByText('line-1.png',{exact:true})).toBeVisible();
  expect(state.uploads).toHaveLength(1);
});
