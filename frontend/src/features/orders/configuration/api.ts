import api from '../../../services/api';
import {createWorkflowConfigurationClient,type CompiledWorkflow,type MigrationCandidates,type MigrationPreview,type MigrationReceipt,type MigrationReceiptState,type Sla,type TimingProfile,type WorkflowDocument,type WorkflowDraft,type WorkflowPalette,type WorkflowRevision,type WorkflowScope} from '../../../generated/workflowConfigurationClient';
import {createCatalogClient,type WorkflowAssignment} from '../../../generated/catalogClient';
import {NOT_UNDERSTOOD,parseList} from '../shared/errors';

export type * from '../../../generated/workflowConfigurationClient';
const owner=createWorkflowConfigurationClient(api),catalog=createCatalogClient(api);
const object=(value:unknown):value is Record<string,unknown>=>!!value&&typeof value==='object'&&!Array.isArray(value);
export const scopeKey=(scope:WorkflowScope)=>JSON.stringify([scope.definitionId,scope.categoryCode,scope.customised]);
const query=(scope:WorkflowScope)=>({definitionId:scope.definitionId,categoryCode:scope.categoryCode,...(scope.customised===null?{}:{customised:scope.customised})});
function draft(value:unknown):WorkflowDraft{
 if(!object(value)||typeof value.id!=='string'||!object(value.scope)||!object(value.document)||!Array.isArray(value.document.stages)||typeof value.draftVersion!=='number')throw new Error(NOT_UNDERSTOOD);
 return value as WorkflowDraft;
}
function compiled(value:unknown):CompiledWorkflow{
 if(!object(value)||!object(value.document)||!Array.isArray(value.document.stages)||!object(value.template)||!Array.isArray(value.template.steps)||!object(value.stageKeys))throw new Error(NOT_UNDERSTOOD);
 return value as CompiledWorkflow;
}
function revision(value:unknown):WorkflowRevision{
 if(!object(value)||typeof value.id!=='string'||!object(value.scope))throw new Error(NOT_UNDERSTOOD);compiled(value.compiled);return value as WorkflowRevision;
}
function timing(value:unknown,scope:WorkflowScope,id:string,school?:number):TimingProfile{
 if(!object(value)||!object(value.scope)||scopeKey(value.scope as WorkflowScope)!==scopeKey(scope)||!object(value.revision)||value.revision.revisionId!==id
  ||value.schoolId!==(school??null)||typeof value.profileVersion!=='number'||!Array.isArray(value.stages)||!object(value.template))throw new Error(NOT_UNDERSTOOD);
 return value as TimingProfile;
}
const timingBody=(scope:WorkflowScope,stageKey:string,expectedProfileVersion:number,sla:Sla|null)=>({scope,stageKey,expectedProfileVersion,value:sla?.value??null,unit:sla?.unit??null});
export const configurationApi={
 categories:async()=>parseList<Awaited<ReturnType<typeof catalog.listAdminProductCategories>>[number]>(await catalog.listAdminProductCategories()),
 list:async(scope:WorkflowScope)=>parseList<unknown>(await owner.listWorkflowDrafts(query(scope))).map(value=>{const row=draft(value);if(scopeKey(row.scope)!==scopeKey(scope))throw new Error(NOT_UNDERSTOOD);return row;}),
 draft:async(id:string)=>{const row=draft(await owner.getWorkflowDraft({id}));if(row.id!==id)throw new Error(NOT_UNDERSTOOD);return row;},
 create:async(scope:WorkflowScope,name:string,copyRevisionId:string|null=null,minimum=false,operationId:string=crypto.randomUUID())=>draft(await owner.createWorkflowDraft({scope,name,copyRevisionId,minimum,operationId})),
 save:async(id:string,expectedDraftVersion:number,document:WorkflowDocument)=>draft(await owner.saveWorkflowDraft({id},{expectedDraftVersion,document})),
 compile:async(id:string,document:WorkflowDocument)=>compiled(await owner.previewWorkflowDraft({id},document)),
 publish:async(id:string,expectedDraftVersion:number,expectedAssignmentRevisionId:string|null)=>revision(await owner.publishWorkflowDraft({id},{expectedDraftVersion,expectedAssignmentRevisionId})),
 versions:async(id:string)=>parseList<unknown>(await owner.listWorkflowVersions({id})).map(revision),
 revision:async(id:string)=>revision(await owner.getWorkflowRevision({id})),
 palette:async(scope:WorkflowScope,protection:WorkflowDraft['protection']):Promise<WorkflowPalette>=>{
  const result=await owner.getWorkflowPalette({...query(scope),protection});if(!object(result)||!Array.isArray(result.stages)||!Array.isArray(result.requiredStageKeys)||scopeKey(result.scope)!==scopeKey(scope))throw new Error(NOT_UNDERSTOOD);return result;
 },
 timingRevisions:async(scope:WorkflowScope)=>parseList<Awaited<ReturnType<typeof owner.listWorkflowTimingRevisions>>[number]>(await owner.listWorkflowTimingRevisions(query(scope))),
 timingProfile:async(scope:WorkflowScope,revisionId:string,schoolId?:number)=>timing(await owner.getWorkflowTimingProfile({...query(scope),revisionId,schoolId}),scope,revisionId,schoolId),
 setDefaultTiming:async(scope:WorkflowScope,revisionId:string,stageKey:string,version:number,sla:Sla|null,schoolId?:number)=>timing(await owner.setWorkflowTimingDefault({revisionId,schoolId},timingBody(scope,stageKey,version,sla)),scope,revisionId,schoolId),
 setSchoolTiming:async(scope:WorkflowScope,revisionId:string,schoolId:number,stageKey:string,version:number,sla:Sla|null)=>timing(await owner.setWorkflowTimingSchool({revisionId,schoolId},timingBody(scope,stageKey,version,sla)),scope,revisionId,schoolId),
 resetSchoolTiming:async(scope:WorkflowScope,revisionId:string,schoolId:number,stageKey:string,expectedProfileVersion:number)=>timing(await owner.resetWorkflowTimingSchool({revisionId,schoolId},{scope,stageKey,expectedProfileVersion}),scope,revisionId,schoolId),
 candidates:async(targetRevisionId:string,offset=0):Promise<MigrationCandidates>=>{
  const result=await owner.listWorkflowMigrationCandidates({targetRevisionId,offset});if(!object(result)||!Array.isArray(result.orders)||typeof result.total!=='number')throw new Error(NOT_UNDERSTOOD);return result;
 },
 previewMigration:async(targetRevisionId:string,orderIds:string[]):Promise<MigrationPreview>=>{
  const result=await owner.previewWorkflowMigration({targetRevisionId,orderIds});if(!object(result)||typeof result.id!=='string'||result.targetRevisionId!==targetRevisionId||!Array.isArray(result.orders))throw new Error(NOT_UNDERSTOOD);return result;
 },
 applyMigration:async(id:string):Promise<MigrationReceipt>=>{
  const result=await owner.applyWorkflowMigration({id});if(!object(result)||result.previewId!==id||!Array.isArray(result.orders))throw new Error(NOT_UNDERSTOOD);return result;
 },
 migrationReceipt:async(id:string):Promise<MigrationReceiptState>=>{
  const result=await owner.getWorkflowMigrationReceipt({id});if(!object(result)||result.previewId!==id||!['PENDING','APPLIED'].includes(result.status))throw new Error(NOT_UNDERSTOOD);return result;
 },
 history:async(orderId:string)=>parseList<Awaited<ReturnType<typeof owner.getOrderWorkflowRevisionHistory>>[number]>(await owner.getOrderWorkflowRevisionHistory({orderId})),
 assignCategory:(code:string,request:WorkflowAssignment)=>catalog.assignCategoryWorkflow({code},request),
};
