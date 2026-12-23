import { afterEach,beforeEach,describe,expect,it } from 'vitest';
import api from '../../../services/api';
import { isConflict,workflowApi,workflowApiForRevision } from './api';

const adapter=api.defaults.adapter;
const one='11111111-1111-4111-8111-111111111111',two='22222222-2222-4222-8222-222222222222';
const requests:Array<{url:string;revision:unknown;body:unknown}>=[];
const view={orderId:'ORDER-A',definitionId:'GENERAL_ITEM_ORDER_WORKFLOW',customised:false,steps:[],progress:{},can:{},groups:{}};
const runtime={view,template:{definitionId:view.definitionId,steps:[]},revisionId:two,initialRevisionId:one,stageKeys:{},configured:true};
const formOrder=(version:number,lineKey:string)=>({order:{id:'ORDER-A',status:'ORDER_DETAILS'},version,pricingStatus:'PENDING_PRICING',orderSelections:{},assets:[],
 lines:[{id:1,lineNo:1,lineKey,bookCount:400,pageCount:198,optionSelections:{}}],
 formDefinition:{enabled:true,groups:[],rules:[],dependencies:[],category:{code:'NOTEBOOKS',label:'Notebooks',description:'',emoji:'',orderType:'Recurring',active:true,formEnabled:true,sortOrder:1}}});
beforeEach(()=>{
 requests.length=0;api.defaults.adapter=async config=>{
  requests.push({url:config.url??'',revision:config.headers.get('X-Workflow-Revision'),body:typeof config.data==='string'?JSON.parse(config.data):config.data});
  return {data:config.url?.endsWith('/runtime')?runtime:view,status:200,statusText:'OK',headers:{},config};
 };
});
afterEach(()=>{api.defaults.adapter=adapter;});
describe('captured workflow revision transport',()=>{
 it('keeps an older screen on its loaded revision after another screen loads the new revision',async()=>{
  const older=workflowApiForRevision(one);expect((await workflowApi.runtime('ORDER-A')).revisionId).toBe(two);
  const newer=workflowApiForRevision(two);await newer.assignStep('ORDER-A',2,42);await older.assignStep('ORDER-A',2,43);
  await older.saveStepData('ORDER-A',2,{batch:'A'},7);await newer.addNote('ORDER-A','Reviewed',2);
  expect(requests.map(r=>r.revision)).toEqual([undefined,two,one,one,two]);
 });
 it('carries the captured revision through managed uploads and deletion without adding it to reads',async()=>{
  const bound=workflowApiForRevision(one);await bound.uploadDesignFile('ORDER-A',new File(['fixture'],'design.pdf',{type:'application/pdf'}));await bound.deleteDesignFile('ORDER-A',7);
  await workflowApi.runtime('ORDER-A');expect(requests.map(r=>r.revision)).toEqual([one,one,undefined]);
 });
 it("files a Sub Item's designs through the revision endpoint, reading the order version before each one",async()=>{
  let version=7;const line='33333333-3333-4333-8333-333333333333';const posts:Array<{url:string;params:unknown;body:FormData}>=[];
  api.defaults.adapter=async config=>{const url=config.url??'';
   if(config.method==='post'){posts.push({url,params:config.params,body:config.data as FormData});version+=1;return {data:{id:version},status:200,statusText:'OK',headers:{},config};}
   expect(url).toBe('/supply/orders/ORDER-A/form');return {data:formOrder(version,line),status:200,statusText:'OK',headers:{},config};};
  const bound=workflowApiForRevision(one);for(const name of ['front.png','back.png'])await bound.uploadDesignFile('ORDER-A',new File(['fixture'],name,{type:'image/png'}),line);
  expect(posts.map(p=>p.url)).toEqual(Array(2).fill('/catalog/orders/ORDER-A/design-revisions'));expect(posts.map(p=>p.params)).toEqual(Array(2).fill({workflowRevision:one}));
  expect(posts.map(p=>p.body.get('expectedVersion'))).toEqual(['7','8']);expect(posts.map(p=>p.body.get('lineKey'))).toEqual([line,line]);expect(posts.map(p=>p.body.get('assetKind'))).toEqual(['DESIGN_DRAFT','DESIGN_DRAFT']);
  expect(new Set(posts.map(p=>p.body.get('requestId'))).size).toBe(2);
 });
 it('refuses a runtime whose view and template name different stage paths',async()=>{
  api.defaults.adapter=async config=>({data:{...runtime,template:{...runtime.template,steps:[{order:1,code:'DIFFERENT',customisedOnly:false}]}},status:200,statusText:'OK',headers:{},config});
  await expect(workflowApi.runtime('ORDER-A')).rejects.toThrow('not understood');
 });
 it('treats missing revision confirmation as requiring a fresh runtime',()=>{
  expect(isConflict({response:{status:428,data:{message:'Reload the current revision'}}})).toBe(true);
 });
 it('sends approval comments and the captured stage version with revision confirmation',async()=>{
  const captured=workflowApiForRevision(one);await captured.approveStage('ORDER-A',2,'Inspected',7);await captured.requestStageChanges('ORDER-A',2,'Replace the label',8);
  expect(requests.map(r=>r.revision)).toEqual([one,one]);expect(requests[0].url).toContain('/steps/2/approval');expect(requests[1].url).toContain('/steps/2/request-changes');
  expect(requests.map(r=>r.body)).toEqual([{comment:'Inspected',expectedVersion:7},{comment:'Replace the label',expectedVersion:8}]);
 });
});
