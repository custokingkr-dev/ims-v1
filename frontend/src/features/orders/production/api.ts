import api from '../../../services/api';
export interface ProductionField {key:string;label:string;type:'TEXT'|'URL'|'DATE'|'NUMBER'|'SELECT'|'CHECKBOX';required:boolean;options?:Array<string|{value?:string;code?:string;label:string}>}
export interface ProductionStage {key:string;title:string;slaHours:number|null;status:string;version:number;startedAt?:string|null;dueAt?:string|null;fields:ProductionField[];checks:{key:string;label:string;required:boolean}[];approvalRole?:string|null;data:Record<string,unknown>;canSave:boolean;canApprove:boolean;canComplete:boolean;canReopen:boolean;errors:string[]}
export interface ProductionTrack {key:string;label:string;orderedCount:number;lineKeys:string[];revisionId:string;version:number;assigneeUserId?:number|null;currentStage:string;completedStages:number;stages:ProductionStage[]}
export interface ProductionOrder {orderId:string;orderNumber?:string|null;categoryCode:string;schoolId:number;schoolName:string;orderedCount:number;placedAt:string;timeZone:string;requiredByDate?:string|null;estimatedCompletionDate?:string|null;status:string;version:number;orderDetailsBilling?:boolean;tracks:ProductionTrack[];history:{id:string;trackKey:string;stageKey:string;action:string;actorUserId:number;at:string;details:unknown}[]}
export interface ProductionProfile {key:string;categoryCode:string;variant:string;label:string;version:number;revisionId:string;stages:ProductionStage[]}
export interface ProductionAction {action:'SAVE'|'COMPLETE'|'APPROVE'|'REQUEST_CHANGES'|'REOPEN'|'CLAIM';expectedVersion:number;requestId:string;values?:Record<string,unknown>;comment?:string}
const root='/workflows/production-orders',path=(id:string)=>`${root}/${encodeURIComponent(id)}`;
export function parseProductionOrder(data:unknown):ProductionOrder {
 const value=data as ProductionOrder;
 if(!value||typeof value.orderId!=='string'||!Number.isSafeInteger(value.version)||!Array.isArray(value.history)||!Array.isArray(value.tracks)||!value.tracks.length||!value.tracks.every(track=>typeof track.key==='string'&&typeof track.revisionId==='string'&&Array.isArray(track.lineKeys)&&Array.isArray(track.stages)&&track.stages.every(stage=>Number.isSafeInteger(stage.version)&&Array.isArray(stage.fields)&&Array.isArray(stage.checks)&&!!stage.data)))throw new Error('Production response could not be read. Refresh the order.');
 return value;
}
export const productionApi={
 get:async(id:string)=>{const data=parseProductionOrder((await api.get(path(id))).data);if(data.orderId!==id)throw new Error('Production response belongs to a different order.');return data;},
 list:async(params:Record<string,unknown>={})=>{const {data}=await api.get(root,{params});if(!data||!Array.isArray(data.items)||!Number.isSafeInteger(data.total))throw new Error('Production orders could not be read.');return {items:data.items.map(parseProductionOrder),total:data.total as number};},
 action:async(id:string,track:string,stage:string,body:ProductionAction)=>{const data=parseProductionOrder((await api.post(`${path(id)}/tracks/${encodeURIComponent(track)}/stages/${encodeURIComponent(stage)}/actions`,body)).data);if(data.orderId!==id)throw new Error('Production action response belongs to a different order.');return data;},
 profiles:async(schoolId?:number)=>{const {data}=await api.get('/workflows/production-templates',schoolId?{params:{schoolId}}:undefined);if(!data||!Array.isArray(data.profiles))throw new Error('Production profiles could not be read.');return data.profiles as ProductionProfile[];},
 preview:async(profile:ProductionProfile,stages:ProductionStage[],requestId:string,schoolId?:number)=>(await api.post(`/workflows/production-templates/${encodeURIComponent(profile.key)}/preview`,{expectedVersion:profile.version,requestId,stages,...(schoolId?{schoolId}:{})})).data,
 publish:async(profile:ProductionProfile,stages:ProductionStage[],requestId:string,schoolId?:number)=>(await api.post(`/workflows/production-templates/${encodeURIComponent(profile.key)}/publish`,{expectedVersion:profile.version,requestId,stages,...(schoolId?{schoolId}:{})})).data,
};
