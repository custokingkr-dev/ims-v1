import type {FormInput} from './types';
export const COLOURS=['GOLD','SILVER','BRONZE'] as const;
export function medalCount(values:Record<string,string>):number|null {
 const counts=COLOURS.map(colour=>Number(values[`${colour}_QTY`]||0));
 const total=counts.reduce((a,b)=>a+b,0);
 return counts.every(n=>Number.isInteger(n)&&n>=0&&n<=2147483647)&&total<=2147483647?total:null;
}
export function sourceNeeded(key:string,input:FormInput):boolean {
 if(!['RIBBON_SOURCE','HOOK_SOURCE'].includes(key))return true;
 return input.lines.some(({selections:s})=>COLOURS.some(c=>Number(s[`${c}_QTY`])>0&&s[`${c}_STICKER_ONLY`]==='YES')&&(key!=='HOOK_SOURCE'||s.HOOK_NEEDED==='YES'));
}
export function awardsErrors(category:string,input:FormInput):Record<string,string> {
 const errors:Record<string,string>={};
 input.lines.forEach((line,index)=>{
  const s=line.selections,key=`lines[${index}]`;
  if(!Number.isInteger(line.bookCount)||line.bookCount<=0||line.bookCount>2147483647)errors[`${key}.bookCount`]='Enter a positive whole count up to 2147483647.';
  if(category==='MEDALS'||category==='TROPHIES'){
   if(!s.AWARD_TEXT?.trim())errors[`${key}.AWARD_TEXT`]='Enter award text for each Sub Item.';
   if(category==='TROPHIES'&&!['YES','NO'].includes(s.STICKER_ONLY))errors[`${key}.STICKER_ONLY`]='Choose whether the school supplies this trophy (sticker only).';
  }
  if(category==='MEDALS'){
   const total=medalCount(s);
   if(total===null||total<=0)errors[`${key}.quantity`]='Enter positive whole medal quantities; the combined count must not exceed 2147483647.';
   else if(total!==line.bookCount)errors[`${key}.bookCount`]='Medal count must equal the colour quantities.';
   for(const c of COLOURS)if(Number(s[`${c}_QTY`])>0&&!['YES','NO'].includes(s[`${c}_STICKER_ONLY`]))errors[`${key}.${c}_STICKER_ONLY`]=`Choose sticker only YES or NO for ${c.toLowerCase()}.`;
   if(!s.RIBBON_TYPE)errors[`${key}.RIBBON_TYPE`]='Choose a ribbon type.';
   if(!['YES','NO'].includes(s.HOOK_NEEDED))errors[`${key}.HOOK_NEEDED`]='Choose whether hooks are needed.';
  }
  if(category==='TIES'&&(!s.TIE_TYPE||!s.LENGTH))errors[`${key}.LENGTH`]='Select the tie type and an explicit supported length.';
 });
 if(category==='MEDALS')for(const key of ['RIBBON_SOURCE','HOOK_SOURCE'])if(sourceNeeded(key,input)&&!['SCHOOL','CUSTOKING'].includes(input.orderSelections[key]))errors[`orderSelections.${key}`]=`Choose ${key==='RIBBON_SOURCE'?'ribbon':'hook'} supply source.`;
 return errors;
}
