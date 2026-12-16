import {cleanup,fireEvent,render,screen,waitFor,within} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import api from '../../../services/api';
import type {ProductionStage,ProductionTrack} from './api';
import {ProductionMigrationReview} from './ProductionMigrationReview';
vi.mock('../../../services/api',()=>({default:{post:vi.fn()}}));
afterEach(()=>{cleanup();vi.resetAllMocks();});

const member='d1f00b91-a4b1-41b4-9f33-99a9d75b6d3a';
const currentRevision='11111111-1111-4111-8111-111111111111';
const proposedRevision='22222222-2222-4222-8222-222222222222';
function stage(key:string,title:string,slaHours:number,status='LOCKED'):ProductionStage {
 return {key,title,slaHours,status,version:status==='LOCKED'?0:3,startedAt:null,dueAt:null,fields:[],checks:[],approvalRole:null,data:{},canSave:false,canApprove:false,canComplete:false,canReopen:false,errors:[]};
}
function ownerPreview(){
 const stages=[stage('ORDER_DETAILS','Order Details',2,'COMPLETED'),stage('PRODUCTION_PLANNING','Production Planning',24,'ACTIVE'),stage('PROCUREMENT','Procurement',72),stage('COUNT_VALIDATION','Count Validation',24),stage('DELIVERY_INVOICING','Delivery & Invoicing',4)];
 stages[0].data={specificationsVerified:true,approvedBy:42};
 stages[0].startedAt='2026-12-17T08:00:00Z';stages[0].dueAt='2026-12-17T10:00:00Z';
 stages[1].startedAt='2026-12-17T10:00:00Z';stages[1].dueAt='2026-12-18T10:00:00Z';
 stages[2].checks=[{key:'procurementConfirmed',label:'Procurement confirmed',required:true}];
 stages[3].approvalRole='OPERATOR_SUPERADMIN';
 stages[3].fields=[{key:'count_'+member,label:'Produced quantity for Sub Item 1',type:'NUMBER',required:true}];
 const track:ProductionTrack={key:'READYMADE',label:'Readymade',orderedCount:3,lineKeys:[member],revisionId:currentRevision,version:4,assigneeUserId:42,currentStage:'PRODUCTION_PLANNING',completedStages:1,stages};
 const after=structuredClone(track);after.revisionId=proposedRevision;
 after.stages[1].slaHours=36;
 after.stages[2].slaHours=96;
 after.stages[2].fields=[{key:'receiptReference',label:'Receipt reference',type:'URL',required:true}];
 after.stages[2].checks.push({key:'leadTimeConfirmed',label:'Vendor lead time confirmed',required:true});
 return {orderId:'A',eligible:true,expectedVersion:7,previewId:'preview-7',targetRevisions:{READYMADE:proposedRevision},blockers:[],tracks:[track],afterTracks:[after],beforeEstimatedCompletionDate:'2026-12-20',afterEstimatedCompletionDate:'2026-12-22'};
}
async function openPreview(data:unknown){
 vi.mocked(api.post).mockResolvedValueOnce({data});render(<ProductionMigrationReview/>);
 fireEvent.change(screen.getByLabelText('Existing order ID'),{target:{value:'A'}});
 fireEvent.click(screen.getByRole('button',{name:'Preview production upgrade'}));
}

it('shows current and proposed owner revisions, controls, membership and preserved work before applying the captured preview',async()=>{
 const preview=ownerPreview();vi.mocked(api.post).mockResolvedValueOnce({data:preview}).mockResolvedValueOnce({data:{orderId:'A'}});
 render(<ProductionMigrationReview/>);fireEvent.change(screen.getByLabelText('Existing order ID'),{target:{value:'A'}});fireEvent.click(screen.getByRole('button',{name:'Preview production upgrade'}));
 await screen.findByText(/2026-12-20/);
 expect(screen.getByText(currentRevision)).toBeInTheDocument();expect(screen.getByText(proposedRevision)).toBeInTheDocument();expect(screen.getByText(member)).toBeInTheDocument();
 const procurement=screen.getByRole('group',{name:'Readymade Procurement migration details'});fireEvent.click(within(procurement).getByText(/Procurement/, {selector:'summary'}));
 const proposed=within(procurement).getByRole('region',{name:'Proposed stage'});
 expect(within(proposed).getByText('SLA: 96 hours')).toBeInTheDocument();
 expect(within(proposed).getByText('Receipt reference - URL - Required')).toBeInTheDocument();
 expect(within(proposed).getByText('Vendor lead time confirmed - Required')).toBeInTheDocument();
 const planning=screen.getByRole('group',{name:'Readymade Production Planning migration details'});
 expect(within(planning).getByText(/Active deadline retained: 2026-12-18T10:00:00Z/)).toBeInTheDocument();
 expect(screen.getByText('Completed work retained: Order Details. Saved data and approval metadata are unchanged.')).toBeInTheDocument();
 expect(screen.getAllByText('Reviewer: Operator Superadmin')).toHaveLength(2);
 fireEvent.click(screen.getByRole('button',{name:'Apply reviewed production upgrade'}));
 await waitFor(()=>expect(api.post).toHaveBeenCalledWith('/workflows/production-orders/A/migration/apply',{expectedVersion:7,requestId:expect.any(String),previewId:'preview-7',targetRevisions:{READYMADE:proposedRevision}}));
});

it.each(['missing proposed tracks','foreign track','changed membership','target mismatch','missing proposed controls','changed active deadline','changed completed work','changed reviewer'])(
 'refuses an eligible preview with %s',async defect=>{
  const preview=ownerPreview();
  switch(defect){
   case 'missing proposed tracks':delete (preview as Partial<typeof preview>).afterTracks;break;
   case 'foreign track':preview.afterTracks[0].key='SATIN';break;
   case 'changed membership':preview.afterTracks[0].lineKeys=['foreign-sub-item'];break;
   case 'target mismatch':preview.afterTracks[0].revisionId=currentRevision;break;
   case 'missing proposed controls':delete (preview.afterTracks[0].stages[2] as Partial<ProductionStage>).fields;break;
   case 'changed active deadline':preview.afterTracks[0].stages[1].dueAt='2026-12-19T10:00:00Z';break;
   case 'changed completed work':preview.afterTracks[0].stages[0].data={specificationsVerified:false};break;
   case 'changed reviewer':preview.afterTracks[0].stages[3].approvalRole=null;break;
  }
  await openPreview(preview);await screen.findByText(/Migration preview is incomplete or inconsistent/);
  expect(screen.queryByRole('button',{name:'Apply reviewed production upgrade'})).not.toBeInTheDocument();expect(api.post).toHaveBeenCalledTimes(1);
 });

it('retains legacy blockers without a proposed execution or Apply action',async()=>{
 await openPreview({orderId:'A',eligible:false,blockers:['No trusted composition receipt'],tracks:[]});await screen.findByText('No trusted composition receipt');expect(screen.queryByRole('button',{name:'Apply reviewed production upgrade'})).not.toBeInTheDocument();
});
