import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';
import { signInAs } from './support/session';
import { makeBillBookSummary, makeProductSummary, makeRuntime, makeSummary, makeView, normaliseTemplate } from '../src/features/orders/workflow/testFixtures';

const cases = [
  { category:'FLIERS', definition:'FLIER_ORDER_WORKFLOW', customised:true },
  { category:'BILLBOOKS', definition:'BILL_BOOK_ORDER_WORKFLOW', customised:true },
  { category:'BELTS', definition:'GENERAL_ITEM_ORDER_WORKFLOW', customised:true },
  { category:'CUSTOM_PRINTS', definition:'GENERAL_ITEM_ORDER_WORKFLOW', customised:true },
  { category:'NOTEBOOKS', definition:'NOTEBOOK_ORDER_TRACKER', customised:true },
  { category:'NOTEBOOKS', definition:'NOTEBOOK_ORDER_TRACKER', customised:false },
  { category:'NOTEBOOKS', definition:'NOTEBOOK_ORDER_TRACKER', customised:true, stage:5 },
  { category:'NOTEBOOKS', definition:'NOTEBOOK_ORDER_TRACKER', customised:false, stage:5 },
];
const image=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAE0lEQVR4nGMUy/ZkgAEmOAsvBwAoRQDSBP8+8gAAAABJRU5ErkJggg==','base64');

for(const item of cases)for(const width of [1440,390]) {
  test(`${item.category} ${item.customised?'customised':'standard'} stage ${item.stage??1} has a read-only gallery and PDF-only export at ${width}px`,async({page})=>{
    await page.setViewportSize({width,height:1000});
    await signInAs(page,{role:'OPERATOR_SUPERADMIN',permissions:['workspace:access','order:read','order:update','notebook-tracker:read'],modules:['ORDERS','SUPPLY_OS']});
    const template=normaliseTemplate(JSON.parse(readFileSync(new URL(`../../services/operations-service/src/main/resources/workflow-templates/${item.definition}.json`,import.meta.url),'utf8')));
    const id=`CK-PDF-${item.category}-${item.customised?'C':'S'}`;
    const summary=item.category==='NOTEBOOKS'?makeSummary():item.category==='BILLBOOKS'?makeBillBookSummary():item.category==='CUSTOM_PRINTS'
      ?makeSummary({category:'CUSTOM_PRINTS',itemCode:'CP',itemLabel:'Custom prints',titleCards:null}):makeProductSummary(item.category);
    summary.orderId=id;
    if(item.category==='CUSTOM_PRINTS'&&summary.quantities)summary.quantities.lines=summary.quantities.lines.map(line=>({...line,label:`Sub Item ${line.lineNo}`}));
    const view=makeView(template,{orderId:id,orderNumber:summary.orderNumber,categoryCode:item.category,itemCode:summary.itemCode,itemNoun:'item',customised:item.customised,active:item.stage??1});
    const assets=[401,402].map((id,index)=>({id,assetKind:index?'PRINT_REFERENCE':'DESIGN',originalFilename:`placement-design-${index+1}.png`,contentType:'image/png',sizeBytes:image.length,uploadedAt:`2026-12-14T12:0${index}:00Z`,supersededAt:null}));
    const values:Record<string,unknown>={
      '/workflows/item-orders/templates':[template],[`/workflows/item-orders/${id}/runtime`]:makeRuntime(template,view),
      [`/catalog/orders/${id}/tracker-summary`]:summary,[`/catalog/orders/${id}/assets`]:assets,
      [`/workflows/item-orders/${id}/calls`]:[],[`/workflows/item-orders/${id}/activity`]:{entries:[],nextBefore:null},
      '/workflows/designers':[],'/workflows/vendors':[],'/workflows/vendor-categories':[],
    };
    const exported:string[]=[];
    await page.route('**/api/v1/**',route=>{
      const url=new URL(route.request().url()),path=url.pathname.replace('/api/v1','');
      if(/\/assets\/\d+\/content$/.test(path))return route.fulfill({contentType:'image/png',body:image});
      if(path===`/catalog/orders/${id}/export`){exported.push(url.searchParams.get('format')!);return route.fulfill({contentType:'application/pdf',body:Buffer.from('synthetic browser download fixture')});}
      if(path in values)return route.fulfill({json:values[path]});return route.fallback();
    });
    await page.goto(`/dashboard?panel=nb-work&order=${id}`);
    const gallery=page.getByRole('list',{name:'Current uploaded designs'});
    await expect(gallery.getByRole('img')).toHaveCount(2);
    await expect.poll(()=>gallery.getByRole('img').evaluateAll(images=>images.every(image=>(image as HTMLImageElement).complete&&(image as HTMLImageElement).naturalWidth>0))).toBe(true);
    await expect(page.getByRole('button',{name:'Export Excel',exact:true})).toHaveCount(0);
    await expect(page.locator('input[type=file]')).toHaveCount(0);
    if(item.category==='CUSTOM_PRINTS')await expect(page.getByRole('table').filter({has:page.getByRole('columnheader',{name:'Sub Item',exact:true})}).getByText('Sub Item 1',{exact:true})).toHaveCount(1);
    const pending=page.waitForEvent('download');await page.getByRole('button',{name:'Export PDF',exact:true}).click();const downloaded=await pending;
    expect(downloaded.suggestedFilename()).toMatch(/\.pdf$/);expect(await downloaded.failure()).toBeNull();expect(exported).toEqual(['pdf']);
    await expect(page.getByRole('link',{name:/Upload images in Google Drive/})).toHaveAttribute('href','https://drive.google.com/drive/folders/1avI0LroZ1KNtCLBTm5OlMRkxlunaT9Mh');
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true);
  });
}
