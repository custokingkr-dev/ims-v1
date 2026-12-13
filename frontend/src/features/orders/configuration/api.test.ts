import {afterEach,beforeEach,describe,expect,it} from 'vitest';
import api from '../../../services/api';
import {configurationApi,scopeKey} from './api';
import type {WorkflowScope} from '../../../generated/workflowConfigurationClient';
const original=api.defaults.adapter;
const scope:WorkflowScope={definitionId:'NOTEBOOK_ORDER_TRACKER',categoryCode:'NOTEBOOKS',customised:false};
const requests:Array<{url:string;body:unknown}>=[];
const snapshot={scope,revision:{revisionId:'revision-A'},profileVersion:3,schoolId:7,template:{steps:[]},stages:[]};
beforeEach(()=>{requests.length=0;api.defaults.adapter=async config=>{requests.push({url:api.getUri(config),body:typeof config.data==='string'?JSON.parse(config.data):config.data});return {data:snapshot,status:200,statusText:'OK',headers:{},config};};});
afterEach(()=>{api.defaults.adapter=original;});
describe('workflow configuration owner adapter',()=>{
 it('keeps false notebook variants in queries and preserves captured timing versions and explicit no timer',async()=>{
  await configurationApi.timingProfile(scope,'revision-A',7);await configurationApi.setSchoolTiming(scope,'revision-A',7,'sys:ORDER_DETAILS',3,null);
  expect(Object.fromEntries(new URL(requests[0].url,'https://fixture.invalid').searchParams)).toEqual({definitionId:scope.definitionId,categoryCode:'NOTEBOOKS',customised:'false',schoolId:'7'});
  expect(requests[1].body).toEqual({scope,stageKey:'sys:ORDER_DETAILS',expectedProfileVersion:3,value:null,unit:null});
  expect(scopeKey(scope)).not.toBe(scopeKey({...scope,customised:true}));
 });
 it('rejects a timing snapshot from another scope or school',async()=>{
  await expect(configurationApi.timingProfile({...scope,customised:true},'revision-A',7)).rejects.toThrow('not understood');
  await expect(configurationApi.timingProfile(scope,'revision-A',8)).rejects.toThrow('not understood');
 });
});
