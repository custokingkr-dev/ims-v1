import {cleanup,fireEvent,render,screen} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import api from '../../../services/api';
import {WorkflowDraftPreview} from './WorkflowDraftPreview';
import {addField,newStage} from './model';
import type {CompiledWorkflow} from './api';
vi.mock('../../../services/api',()=>({default:{get:vi.fn(),post:vi.fn(),put:vi.fn(),delete:vi.fn()}}));
afterEach(cleanup);
it('uses the production stage renderer with disabled order controls and no service reads or writes',()=>{
 const stage=addField(newStage('Packing'));const name=stage.fieldOrder[0];stage.spec.blocks=[{type:'FIELDS',title:'Batch details',fields:[name],save:'Save batch',checklist:null,categories:null,suggestedByItem:null}];
 const compiled:CompiledWorkflow={document:{name:'Packing workflow',introMessage:'',stages:[stage]},template:{definitionId:'GENERAL_ITEM_ORDER_WORKFLOW',title:'Packing workflow',introMessage:'',steps:[stage.spec]},stageKeys:{1:stage.key},ruleHashes:{[stage.key]:'fixture'}};
 render(<WorkflowDraftPreview compiled={compiled} scope={{definitionId:'GENERAL_ITEM_ORDER_WORKFLOW',categoryCode:'NEW_ITEM',customised:null}}/>);
 expect(screen.getByRole('heading',{name:'Step 1: Packing'})).toBeInTheDocument();expect(screen.getByRole('textbox',{name:'New field'})).toHaveAttribute('readonly');
 for(const button of screen.getAllByRole('button'))if(!button.hasAttribute('disabled'))fireEvent.click(button);
 expect(api.get).not.toHaveBeenCalled();expect(api.post).not.toHaveBeenCalled();expect(api.put).not.toHaveBeenCalled();expect(api.delete).not.toHaveBeenCalled();
});
