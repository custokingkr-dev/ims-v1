import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { signInAs } from './support/session';
import { makeRuntime, makeProductSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';
import { savedFlex } from '../src/features/catalog/catalogTestFixtures';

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
  const form=savedFlex();form.order.id=id;form.version=23;
  form.lines=summary.lines.map((line,index)=>({...form.lines[0],id:index+1,lineNo:line.lineNo,lineKey:line.lineKey,bookCount:line.bookCount,requestedBookCount:line.bookCount}));
  const replies:Record<string,unknown>={
    '/workflows/item-orders/templates':[template],[`/workflows/item-orders/${id}/runtime`]:makeRuntime(template,view),
    [`/workflows/item-orders/${id}`]:view,[`/supply/orders/${id}/form`]:form,
    [`/catalog/orders/${id}/tracker-summary`]:summary,[`/catalog/orders/${id}/assets`]:[1,2].map(lineNo=>({id:lineNo,assetKind:'DESIGN',lineNo,lineKey:summary.lines[lineNo-1].lineKey,contentType:'image/png',sizeBytes:image.length,originalFilename:`line-${lineNo}.png`,uploadedAt:`2026-12-14T12:0${lineNo}:00Z`,supersededAt:null,designRootId:lineNo,revisionNumber:1,uploadedRole:'OPERATIONS',uploadedBy:42,subItemAtUpload:`Sub Item ${lineNo}`,itemLabelAtUpload:'Flex'})),
    [`/workflows/item-orders/${id}/calls`]:[],[`/workflows/item-orders/${id}/activity`]:{entries:[],nextBefore:null},'/workflows/designers':[],
  };
  const exports:string[]=[];const uploads:string[]=[];const revisions:string[]=[];
  await page.route('**/api/v1/**',route=>{
    const url=new URL(route.request().url()),path=url.pathname.replace('/api/v1','');
    if(/\/assets\/\d+\/content$/.test(path))return route.fulfill({contentType:'image/png',body:image});
    if(path===`/catalog/orders/${id}/design-revisions`&&route.request().method()==='POST') {
      revisions.push(route.request().postDataBuffer()?.toString('utf8') || '');
      const files=replies[`/catalog/orders/${id}/assets`] as Array<Record<string,unknown>>;
      const previous=files.find(file=>file.id===2)!;previous.supersededAt='2026-12-15T03:00:00Z';
      const saved={...previous,id:42,revisionNumber:2,replacesAssetId:2,changeReason:'Correct school emblem',originalFilename:'replacement-line-two.png',supersededAt:null,uploadedAt:'2026-12-15T03:00:00Z'};
      files.push(saved);form.version++;return route.fulfill({json:saved});
    }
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
  await page.goto(`/dashboard?panel=nb-work&order=${id}${designId?`#design-asset-${designId}`:''}`);return {exports,uploads,revisions};
}

for(const width of [1440,390]) test(`replacing one Sub Item design preserves its original and sibling at ${width}px`,async({page})=>{
  await page.setViewportSize({width,height:1000});const state=await fixture(page,'OPERATOR_SUPERADMIN');
  await page.getByRole('button',{name:'Replace design line-2.png',exact:true}).click();
  const dialog=page.getByRole('dialog',{name:'Replace design',exact:true});await expect(dialog.getByLabel('Design for')).toHaveValue('22222222-2222-4222-8222-222222222222');
  await expect(dialog.getByLabel('Design for')).toBeDisabled();
  await dialog.getByLabel('Reason for design change').fill('Correct school emblem');
  await dialog.getByLabel('Choose replacement file').setInputFiles({name:'replacement-line-two.png',mimeType:'image/png',buffer:image});
  await dialog.getByRole('button',{name:'Save new version',exact:true}).click();await expect(dialog).toHaveCount(0);
  const gallery=page.getByRole('list',{name:'Current uploaded designs'});await expect(gallery.getByRole('img')).toHaveCount(2);
  await expect(gallery.getByText('line-1.png',{exact:true})).toBeVisible();await expect(gallery.getByText('replacement-line-two.png',{exact:true})).toBeVisible();
  await page.getByRole('button',{name:'Design history',exact:true}).click();const history=page.getByRole('dialog',{name:'Design history',exact:true});
  await expect(history.getByText('line-2.png',{exact:true})).toBeVisible();await expect(history.getByText('Correct school emblem',{exact:true})).toBeVisible();
  await expect(history.getByText('Replaced file #2',{exact:true})).toBeVisible();await expect(history.getByText('Version 2 · Current',{exact:true})).toBeVisible();
  expect(state.revisions).toHaveLength(1);expect(state.revisions[0]).toContain('name="requestId"');expect(state.revisions[0]).toContain('name="expectedVersion"');
  expect(state.revisions[0]).toContain('Correct school emblem');
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true);
});

for(const width of [1440,390]) {
  test(`Flex shows both line artworks, exports and manual Drive instructions at ${width}px`,async({page},info)=>{
    await page.setViewportSize({width,height:1000});const state=await fixture(page);
    const gallery=page.getByRole('list',{name:'Current uploaded designs'});await expect(gallery.getByRole('img')).toHaveCount(2);
    await expect.poll(()=>gallery.getByRole('img').evaluateAll(images=>images.every(img=>(img as HTMLImageElement).naturalWidth>0))).toBe(true);
    await expect(gallery.getByText(/Sub Item 1 · Order artwork/)).toBeVisible();await expect(gallery.getByText(/Sub Item 2 · Order artwork/)).toBeVisible();
    await expect(page.getByRole('table',{name:'Product sub item 1'})).toContainText('321');await expect(page.getByRole('table',{name:'Product sub item 2'})).toContainText('11');
    const folder=page.getByRole('link',{name:/Upload images in Google Drive/});await expect(folder).toHaveAttribute('href','https://drive.google.com/drive/folders/1avI0LroZ1KNtCLBTm5OlMRkxlunaT9Mh');await expect(folder).toHaveAttribute('target','_blank');
    await expect(page.getByText('SCHOOL_NAME_ORDER_NO_DDMMYYY')).toBeVisible();
    await expect(page.getByRole('button',{name:'Export Excel',exact:true})).toHaveCount(0);
    await expect(page.locator('input[type=file]')).toHaveCount(0);
    const downloaded=page.waitForEvent('download');await page.getByRole('button',{name:'Export PDF',exact:true}).click();const file=await downloaded;
    expect(file.suggestedFilename()).toBe('Order_Details_FX-TEST-2612140009.pdf');expect(await file.failure()).toBeNull();
    expect(state.exports).toEqual(['pdf']);
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=document.documentElement.clientWidth+1)).toBe(true);
    const results=await new AxeBuilder({page}).include('.ck-wf-order-actions').analyze();expect(results.violations).toEqual([]);
    await page.getByRole('group',{name:'Export order details'}).scrollIntoViewIfNeeded();await page.screenshot({path:info.outputPath(`flex-details-${width}.png`),fullPage:true});
  });
}
test('Superadmin can export order details without the operational Drive shortcut',async({page})=>{
  await fixture(page,'SUPERADMIN');await expect(page.getByRole('button',{name:'Export PDF',exact:true})).toBeVisible();await expect(page.getByRole('link',{name:/Upload images in Google Drive/})).toHaveCount(0);
});
test('an exported artwork link opens the gallery even after the active stage advances',async({page})=>{
  await fixture(page,'OPERATIONS',3,1);await expect(page.getByRole('heading',{name:'Step 1: Order Details',exact:true})).toBeVisible();
  await expect(page.locator('#design-asset-1').getByRole('img')).toBeVisible();
});
test('workflow details stay read-only and retain both Sub Item designs for Operator Superadmin',async({page})=>{
  const state=await fixture(page,'OPERATOR_SUPERADMIN');
  await expect(page.getByRole('heading',{name:'Sub Item 1',exact:true})).toBeVisible();
  await expect(page.getByRole('heading',{name:'Sub Item 2',exact:true})).toBeVisible();
  await expect(page.locator('input[type=file]')).toHaveCount(0);
  await expect(page.getByRole('button',{name:/Upload .*design/i})).toHaveCount(0);
  await expect(page.getByRole('list',{name:'Current uploaded designs'}).getByRole('img')).toHaveCount(2);
  expect(state.uploads).toHaveLength(0);
});
