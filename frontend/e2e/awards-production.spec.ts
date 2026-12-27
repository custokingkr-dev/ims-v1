import {expect,test} from '@playwright/test';
import {signInAs} from './support/session';
import type {ProductionOrder} from '../src/features/orders/production/api';
const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAE0lEQVR4nGMUy/ZkgAEmOAsvBwAoRQDSBP8+8gAAAABJRU5ErkJggg==','base64');
function order(category:string):ProductionOrder{
 const keys=category==='TIES'?['READYMADE','COTTON','SATIN']:['STANDARD'];return {orderId:`CK-${category}`,orderNumber:`TEST-${category}`,categoryCode:category,schoolId:7,schoolName:'Synthetic School',orderedCount:keys.length*3,placedAt:'2026-12-16T10:00:00Z',timeZone:'Asia/Kolkata',requiredByDate:'2026-12-30',estimatedCompletionDate:'2026-12-24',status:'IN_PROGRESS',version:1,history:[],tracks:keys.map((key,index)=>({key,label:key,orderedCount:3,lineKeys:[`line-${index+1}`],revisionId:'11111111-1111-4111-8111-111111111111',version:1,assigneeUserId:42,currentStage:'ORDER_DETAILS',completedStages:0,stages:[{key:'ORDER_DETAILS',title:'Order Details',slaHours:2,status:'ACTIVE',version:4,fields:[{key:'reference',label:'Production reference',type:'TEXT',required:true}],checks:[{key:'verified',label:'Saved specifications verified',required:true}],data:{},canSave:true,canComplete:true,canApprove:false,canReopen:false,errors:[]}]}))};
}
for(const category of ['MEDALS','TROPHIES','TIES'])for(const width of [1440,390])test(`${category} production owner, independent drafts, assets and PDF at ${width}px`,async({page})=>{
 await page.setViewportSize({width,height:950});await signInAs(page,{role:'OPERATOR_SUPERADMIN',permissions:['workspace:access','order:read','order:update','notebook-tracker:read','notebook-tracker:act'],modules:['ORDERS','SUPPLY_OS']});let current=order(category);const actions:unknown[]=[];
 if(category==='TROPHIES'){
  const track=current.tracks[0];
  track.stages.push(...['Production Planning','Designing','Design Submission for Approval','Head Approval','Pre-Print QC','Production Followup','Final Approval','Delivery'].map((title,index)=>({
   key:`LATER_${index}`,title,slaHours:4,status:'LOCKED',version:0,fields:[],checks:[],data:{},canSave:false,canComplete:false,canApprove:false,canReopen:false,errors:[],
  })));
  track.stages[0].checks=[{key:'specificationsVerified',label:'specifications Verified',required:true}];
  track.stages[0].errors=['specificationsVerified must be confirmed'];
 }
 await page.route('**/api/v1/**',async route=>{const path=new URL(route.request().url()).pathname.replace('/api/v1','');if(path===`/workflows/production-orders/${current.orderId}`)return route.fulfill({json:current});if(path.startsWith(`/workflows/production-orders/${current.orderId}/tracks/`)){const body=route.request().postDataJSON();actions.push(body);const key=path.split('/')[5],track=current.tracks.find(t=>t.key===key)!;track.stages[0].data=body.values;track.stages[0].version++;current={...current,version:current.version+1};return route.fulfill({json:current});}
 if(path===`/catalog/orders/${current.orderId}/assets`)return route.fulfill({json:current.tracks.map((track,index)=>({id:501+index,assetKind:'DESIGN',lineKey:track.lineKeys[0],lineNo:index+1,originalFilename:`sub-item-${index+1}.png`,contentType:'image/png',sizeBytes:png.length,uploadedAt:'2026-12-16T10:00:00Z'}))});
 if(path.endsWith('/content'))return route.fulfill({contentType:'image/png',body:png});if(path.endsWith('/export'))return route.fulfill({contentType:'application/pdf',body:Buffer.from('synthetic PDF download fixture')});if(path.endsWith('/form'))return route.fulfill({status:503,json:{message:'Synthetic form unavailable'}});return route.fallback();});
 await page.goto(`/dashboard?panel=nb-work&order=${current.orderId}`);await expect(page.getByRole('heading',{name:`TEST-${category} · ${category}`})).toBeVisible();await expect(page.getByText('Estimated Completion: 2026-12-30',{exact:false})).toBeVisible();await expect(page.getByRole('img',{name:'Latest uploaded design: sub-item-1.png'})).toBeVisible();if(category==='TROPHIES'){
  const rail=page.getByRole('navigation',{name:'STANDARD stages'});
  const orderDetails=page.getByRole('region',{name:'Order Details',exact:true});
  await expect(rail.getByRole('progressbar')).toHaveAttribute('max','9');
  await expect(orderDetails.getByRole('checkbox',{name:/Specifications verified/})).toBeVisible();
  await expect(orderDetails.getByText('1 required check remaining')).toBeVisible();
  await expect(orderDetails.getByText('specificationsVerified must be confirmed')).toHaveCount(0);
  if(width===390){
   const select=rail.getByRole('combobox',{name:'View stage'});
   await select.selectOption('LATER_0');
   await expect(page.getByRole('region',{name:'Production Planning',exact:true})).toBeVisible();
   await select.selectOption('ORDER_DETAILS');
  }else{
   const currentStage=rail.getByRole('button',{name:/Order Details/});
   await expect(currentStage).toHaveAttribute('aria-current','step');
   const [navBox,stageBox]=await Promise.all([rail.boundingBox(),orderDetails.boundingBox()]);
   expect(navBox).not.toBeNull();expect(stageBox).not.toBeNull();
   expect(Math.abs(navBox!.y-stageBox!.y)).toBeLessThan(2);
   await rail.getByRole('button',{name:/Production Planning/}).click();
   await expect(page.getByRole('region',{name:'Production Planning',exact:true})).toBeVisible();
   await currentStage.click();
  }
 }
 await page.getByLabel('Production reference',{exact:true}).fill('First track');
 if(category==='TIES'){await page.getByRole('tab',{name:/COTTON/}).click();await page.getByLabel('Production reference',{exact:true}).fill('Cotton track');await page.getByRole('tab',{name:/READYMADE/}).click();await expect(page.getByLabel('Production reference',{exact:true})).toHaveValue('First track');await expect(page.getByRole('img',{name:'Latest uploaded design: sub-item-2.png'})).toHaveCount(0);await page.getByRole('tab',{name:/SATIN/}).click();await expect(page.getByRole('img',{name:'Latest uploaded design: sub-item-3.png'})).toBeVisible();await page.getByRole('tab',{name:/READYMADE/}).click();}
 await page.getByRole('button',{name:'Save stage',exact:true}).click();await expect.poll(()=>actions.length).toBe(1);expect(actions[0]).toMatchObject({action:'SAVE',expectedVersion:4,values:{reference:'First track'}});await page.getByRole('button',{name:'Design history',exact:true}).click();await expect(page.getByRole('dialog')).toBeVisible();await page.getByRole('button',{name:'Close',exact:true}).last().click();const download=page.waitForEvent('download');await page.getByRole('button',{name:'Export PDF',exact:true}).click();expect((await download).suggestedFilename()).toMatch(/\.pdf$/);expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true);await page.screenshot({path:`../.superpowers/sdd/medal-trophy-tie/${category}-${width}.png`,fullPage:true});
});
