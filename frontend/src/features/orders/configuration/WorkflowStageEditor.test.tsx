import {useState} from 'react';
import {cleanup,fireEvent,render,screen} from '@testing-library/react';
import {afterEach,expect,it} from 'vitest';
import {WorkflowStageEditor} from './WorkflowStageEditor';
import {addField,newStage} from './model';
import type {WorkflowPalette,WorkflowStage} from './api';
const palette:WorkflowPalette={scope:{definitionId:'GENERAL_ITEM_ORDER_WORKFLOW',categoryCode:'NEW_ITEM',customised:null},stages:[],requiredStageKeys:[],approvalRoles:['ASSIGNED_OPERATOR','OPERATOR_SUPERADMIN','SUPERADMIN'],maxStages:30,maxFields:50,maxChecklistItems:100};
afterEach(cleanup);
it('edits typed fields and choices while retaining their stored identity',()=>{
 let current=newStage('Inspection');
 function Editor(){const [stage,setStage]=useState(current);return <WorkflowStageEditor stage={stage} palette={palette} onChange={next=>{current=next;setStage(next);}}/>;}
 render(<Editor/>);fireEvent.click(screen.getByRole('button',{name:'Add field'}));const id=current.fieldOrder[0];
 fireEvent.change(screen.getByRole('textbox',{name:'Field name 1'}),{target:{value:'Batch'}});fireEvent.change(screen.getByRole('combobox',{name:'Field type 1'}),{target:{value:'CHOICE'}});fireEvent.click(screen.getByRole('button',{name:'Add option to field 1'}));
 const option=current.spec.fields[id].choices?.[1][0];fireEvent.change(screen.getByRole('textbox',{name:'Option 2 for field 1'}),{target:{value:'Evening batch'}});fireEvent.click(screen.getByRole('checkbox',{name:'Required field 1'}));
 expect(current.fieldOrder).toEqual([id]);expect(current.requiredFields).toEqual([id]);expect(current.spec.fields[id].choices?.[1]).toEqual([option,'Evening batch']);
});
it('keeps the protected field type, required evidence and review authority locked',()=>{
 let original=addField(newStage('Protected planning'));const id=original.fieldOrder[0];original={...original,requiredFields:[id],spec:{...original.spec,signOff:{label:'Required QC',role:'SUPERADMIN',banner:'QC required'}}};
 function Editor(){const [stage,setStage]=useState<WorkflowStage>(original);return <WorkflowStageEditor stage={stage} original={original} palette={palette} onChange={setStage}/>;}
 render(<Editor/>);expect(screen.getByRole('combobox',{name:'Field type 1'})).toBeDisabled();expect(screen.getByRole('checkbox',{name:'Required field 1'})).toBeDisabled();expect(screen.getByRole('button',{name:'Remove field 1'})).toBeDisabled();expect(screen.getByRole('combobox',{name:'Approval rule'})).toBeDisabled();
});
