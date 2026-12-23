import {describe,expect,it} from 'vitest';
import {medalCount, awardsErrors, sourceNeeded} from './awardsRules';
import type {FormInput} from './types';
const line=(selections:Record<string,string>,bookCount=3)=>({lineKey:'stable',selections,bookCount,pageCount:1});
describe('native award quantities and supply',()=>{
 it('derives medal total without rounding malformed or overflow quantities',()=>{
  expect(medalCount({GOLD_QTY:'2',SILVER_QTY:'0',BRONZE_QTY:'1'})).toBe(3);
  for(const value of ['-1','1.5','2147483648','bad'])expect(medalCount({GOLD_QTY:value,SILVER_QTY:'0',BRONZE_QTY:'0'})).toBeNull();
  expect(medalCount({GOLD_QTY:'2147483647',SILVER_QTY:'1',BRONZE_QTY:'0'})).toBeNull();
 });
 it('requires component sources only for positive school-provided medal colours',()=>{
  const input:FormInput={orderSelections:{},lines:[line({GOLD_QTY:'3',GOLD_STICKER_ONLY:'YES',HOOK_NEEDED:'YES'})]};
  expect(sourceNeeded('RIBBON_SOURCE',input)).toBe(true);expect(sourceNeeded('HOOK_SOURCE',input)).toBe(true);
  input.lines[0].selections.GOLD_QTY='0';expect(sourceNeeded('RIBBON_SOURCE',input)).toBe(false);
 });
 it('blocks zero medal totals and missing distinct award text or flags',()=>{
  const input:FormInput={orderSelections:{},lines:[line({GOLD_QTY:'0',SILVER_QTY:'0',BRONZE_QTY:'0',AWARD_TEXT:'Winner'})]};
  expect(Object.values(awardsErrors('MEDALS',input)).join(' ')).toMatch(/positive/);
  expect(Object.values(awardsErrors('TROPHIES',{orderSelections:{},lines:[line({VARIANT:'T_A'})]})).join(' ')).toMatch(/award text/i);
 });
});
