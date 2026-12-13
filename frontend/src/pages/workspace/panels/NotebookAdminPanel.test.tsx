import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { setupApi, type WhatsAppGroupLinkChange, type WorkflowTemplate } from '../../../features/orders/vendors/api';
import { NotebookAdminPanel } from './NotebookAdminPanel';

// The test run loads no stylesheets, so the layout rule a time slot row relies on is read from its source.
const { readFileSync } = await vi.importActual<{ readFileSync: (path: string, encoding: string) => string }>('node:fs');
const { cwd } = await vi.importActual<{ cwd: () => string }>('node:process');
const setupCss = readFileSync(`${cwd()}/src/features/orders/vendors/setup.css`, 'utf8');

const auth = vi.hoisted(() => ({ user: { role: 'OPERATOR_SUPERADMIN', userId: 1, permissions: ['workflow:setup'] as string[] } as { role: string; userId: number; permissions: string[] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), patch: vi.fn(), delete: vi.fn() } }));
vi.mock('../../../features/orders/vendors/VendorDirectory', () => ({ VendorDirectory: () => <p>vendor directory</p> }));
vi.mock('../../../features/orders/vendors/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../../features/orders/vendors/api')>();
  const mocked = Object.fromEntries(Object.keys(actual.setupApi).map((key) => [key, vi.fn()]));
  return { ...actual, setupApi: mocked };
});

const UNAVAILABLE = 'The order workflow service is not available right now. Try again in a moment.';
const INVITE = 'https://chat.whatsapp.com/AbCdEf12345';

function template(definitionId: WorkflowTemplate['definitionId'], steps: Array<[number, string, number | null, boolean?]>): WorkflowTemplate {
  return {
    definitionId, title: definitionId, introMessage: '',
    steps: steps.map(([order, title, hours, customisedOnly = false]) => ({
      order, code: `S${order}`, title, description: '', phase: 'INTAKE', defaultSla: hours === null ? null : { value: hours, unit: 'HOURS' },
      customisedOnly, icon: 'Circle', tabs: ['WORK'], blocks: [], fields: {}, checklists: {}, gates: [], signOff: null, superadminCompletes: false,
    })),
  };
}

const TEMPLATES = [
  template('NOTEBOOK_ORDER_TRACKER', [[1, 'Order Details', 2], [2, 'Designing Activity', 72, true], [7, 'Pre-Print Quality Check', null]]),
  template('FLIER_ORDER_WORKFLOW', [[1, 'Order Details', 2], [8, 'Final Approval', 4]]),
];

beforeEach(() => {
  vi.clearAllMocks();
  auth.user = { role: 'OPERATOR_SUPERADMIN', userId: 1, permissions: ['workflow:setup'] };
  vi.mocked(setupApi.schools).mockResolvedValue([{ id: 7, name: 'School Seven' }]);
  vi.mocked(setupApi.operators).mockResolvedValue([]);
  vi.mocked(setupApi.operatorUsers).mockResolvedValue([{ userId: 12, fullName: 'Op Twelve', email: 'op12@x.test' }]);
  vi.mocked(setupApi.categories).mockResolvedValue([{ code: 'NOTEBOOKS', label: 'Notebooks' }, { code: 'FLIERS', label: 'Fliers' }]);
  vi.mocked(setupApi.designers).mockResolvedValue([]);
  vi.mocked(setupApi.templates).mockResolvedValue(TEMPLATES);
  vi.mocked(setupApi.timingCategories).mockResolvedValue([
    { code:'NOTEBOOKS',label:'Notebooks',active:true,sortOrder:1,workflowDefinition:'NOTEBOOK_ORDER_TRACKER' },
    { code:'FLIERS',label:'Fliers',active:true,sortOrder:2,workflowDefinition:'FLIER_ORDER_WORKFLOW' },
    { code:'CALENDARS',label:'Calendars',active:false,sortOrder:3,workflowDefinition:'GENERAL_ITEM_ORDER_WORKFLOW' },
    { code:'TROPHIES',label:'Trophies',active:true,sortOrder:4,workflowDefinition:null },
  ]);
  vi.mocked(setupApi.timingTemplate).mockImplementation(async scope => TEMPLATES.find(t=>t.definitionId===scope.definitionId) ?? TEMPLATES[1]);
  vi.mocked(setupApi.timingSlots).mockResolvedValue([]);
  vi.mocked(setupApi.internalApprovalGroup).mockResolvedValue({ inviteUrl: null, updatedAt: null, updatedBy: null });
  vi.mocked(setupApi.schoolGroups).mockResolvedValue({});
  vi.mocked(setupApi.schoolItemGroups).mockResolvedValue([]);
  vi.mocked(setupApi.vendors).mockResolvedValue([]);
  vi.mocked(setupApi.allCategories).mockResolvedValue([
    { code: 'NOTEBOOKS', label: 'Notebooks', active: true }, { code: 'FLIERS', label: 'Fliers', active: true },
    { code: 'CALENDARS', label: 'Calendars', active: false },
  ]);
  vi.mocked(setupApi.groupLinkChanges).mockResolvedValue({ changes: [], nextBefore: null });
});
afterEach(cleanup);

const tab = (name: string) => screen.getByRole('tab', { name });

describe('Workflow set-up shell (section 4.7)', () => {
  it.each([
    ['SUPERADMIN', ['platform:admin', 'workflow:setup']],
    ['OPERATOR_SUPERADMIN', ['platform:admin']],
  ])('rejects %s without the required role and setup permission before loading directories', async (role, permissions) => {
    auth.user = { role, userId: 1, permissions };
    render(<NotebookAdminPanel />);
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    await Promise.resolve();
    expect(setupApi.schools).not.toHaveBeenCalled();
  });
  it('is titled for every item and opens on the vendor directory', async () => {
    render(<NotebookAdminPanel />);
    expect(screen.getByRole('heading', { name: 'Workflow set-up' })).toBeInTheDocument();
    expect(screen.getAllByRole('tab').map((item) => item.textContent)).toEqual(['Vendors', 'Designers', 'Time slots', 'Groups', 'Operators']);
    expect(screen.getByRole('tabpanel', { name: 'Vendors' })).toHaveTextContent('vendor directory');
    await waitFor(() => expect(setupApi.schools).toHaveBeenCalled());
  });

  it('moves between sections with the arrow keys, Home and End, and labels each panel by its tab', async () => {
    render(<NotebookAdminPanel />);
    expect(tab('Vendors')).toHaveAttribute('tabindex', '0');
    expect(tab('Designers')).toHaveAttribute('tabindex', '-1');
    fireEvent.keyDown(tab('Vendors'), { key: 'ArrowRight' });
    expect(tab('Designers')).toHaveAttribute('aria-selected', 'true');
    expect(tab('Designers')).toHaveFocus();
    expect(screen.getByRole('tabpanel', { name: 'Designers' })).toBeInTheDocument();
    fireEvent.keyDown(tab('Designers'), { key: 'End' });
    expect(tab('Operators')).toHaveFocus();
    fireEvent.keyDown(tab('Operators'), { key: 'ArrowRight' });
    expect(tab('Vendors')).toHaveFocus();
    fireEvent.keyDown(tab('Vendors'), { key: 'ArrowLeft' });
    expect(tab('Operators')).toHaveAttribute('aria-selected', 'true');
    fireEvent.keyDown(tab('Operators'), { key: 'Home' });
    expect(tab('Vendors')).toHaveFocus();
    expect(await screen.findByRole('tabpanel', { name: 'Vendors' })).toBeInTheDocument();
  });

  it('reports a school list that cannot load', async () => {
    vi.mocked(setupApi.schools).mockRejectedValue({ response: { status: 400, data: { message: 'Schools are unavailable' } } });
    render(<NotebookAdminPanel />);
    expect(await screen.findByText('Schools are unavailable')).toHaveAttribute('role', 'alert');
  });

  it('is shown to superadmin only: an operator sees why, and nothing is asked of the server', async () => {
    auth.user = { role: 'OPERATIONS', userId: 42, permissions: ['notebook-tracker:read', 'notebook-tracker:act'] };
    render(<NotebookAdminPanel />);
    expect(screen.getByRole('heading', { name: 'Workflow set-up' })).toBeInTheDocument();
    expect(screen.getByText(/Only an Operator Superadmin with workflow setup access manages workflow set-up/)).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(screen.queryByText('vendor directory')).not.toBeInTheDocument();
    await Promise.resolve();
    expect(setupApi.schools).not.toHaveBeenCalled();
  });
});

describe('Time slots', () => {
  it('edits a template step\'s default after choosing the template', async () => {
    vi.mocked(setupApi.setTimingDefault).mockResolvedValue(TEMPLATES[1]);
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Time slots'));
    const defaults = await screen.findByRole('table', { name: 'Default time slots of Notebooks — customised' });
    expect(within(defaults).getByRole('row', { name: /2\. Designing Activity/ })).toHaveTextContent('Customised orders only');
    expect(within(defaults).getByRole('row', { name: /2\. Designing Activity/ })).toHaveTextContent('72 hours · 24/7');
    expect(within(defaults).getByRole('row', { name: /7\. Pre-Print Quality Check/ })).toHaveTextContent('No timer');

    fireEvent.change(screen.getByRole('combobox', { name: 'Workflow template' }), { target: { value: 'FLIER_ORDER_WORKFLOW:FLIERS:STANDARD' } });
    const flier = await screen.findByRole('table', { name: 'Default time slots of Fliers' });
    expect(within(flier).getAllByRole('row')).toHaveLength(3);
    const value = within(flier).getByRole('textbox', { name: 'Default value for step 8' });
    const save = within(flier).getByRole('button', { name: 'Save default for step 8' });
    fireEvent.change(value, { target: { value: '0' } });
    expect(save).toBeDisabled();
    fireEvent.change(value, { target: { value: '6' } });
    fireEvent.change(within(flier).getByRole('combobox', { name: 'Default unit for step 8' }), { target: { value: 'WORKING_DAYS' } });
    fireEvent.click(save);
    await waitFor(() => expect(setupApi.setTimingDefault).toHaveBeenCalledWith({definitionId:'FLIER_ORDER_WORKFLOW',categoryCode:'FLIERS',customised:null}, 8, 6, 'WORKING_DAYS'));
    expect(await screen.findByText('Step 8 default saved.')).toBeInTheDocument();
    expect(setupApi.timingTemplate).toHaveBeenCalledTimes(3);
  });

  it('overrides a step at one school for the chosen template and returns an override to the default', async () => {
    vi.mocked(setupApi.timingSlots).mockResolvedValue([
      { step: 1, code: 'ORDER_DETAILS', title: 'Order Details', overridden:false, defaultSla: { value: 2, unit: 'HOURS' }, effective: { value: 2, unit: 'HOURS', source: 'DEFAULT' } },
      { step: 2, code: 'DESIGNING_ACTIVITY', title: 'Designing Activity', overridden:true, defaultSla: { value: 72, unit: 'HOURS' }, effective: { value: 3, unit: 'WORKING_DAYS', source: 'SCHOOL' } },
      { step: 7, code: 'PRE_PRINT_QUALITY_GATE', title: 'Pre-Print Quality Check', overridden:false, defaultSla: null, effective: null },
    ]);
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Time slots'));
    fireEvent.change(await screen.findByRole('combobox', { name: 'Workflow template' }), { target: { value: 'FLIER_ORDER_WORKFLOW:FLIERS:STANDARD' } });
    fireEvent.change(screen.getByRole('combobox', { name: 'School' }), { target: { value: '7' } });
    const school = await screen.findByRole('table', { name: 'Time slots at the chosen school' });
    expect(setupApi.timingSlots).toHaveBeenLastCalledWith(7, {definitionId:'FLIER_ORDER_WORKFLOW',categoryCode:'FLIERS',customised:null});
    expect(within(school).getByText('School override')).toBeInTheDocument();
    expect(within(school).getByText('3 working days · Mon–Fri')).toBeInTheDocument();
    fireEvent.change(within(school).getByRole('textbox', { name: 'School value for step 1' }), { target: { value: '6' } });
    fireEvent.click(within(school).getByRole('button', { name: 'Save school for step 1' }));
    await waitFor(() => expect(setupApi.setTimingSlot).toHaveBeenCalledWith(7, {definitionId:'FLIER_ORDER_WORKFLOW',categoryCode:'FLIERS',customised:null}, 1, 6, 'HOURS'));
    fireEvent.click(within(school).getByRole('button', { name: 'Use the default for step 2' }));
    await waitFor(() => expect(setupApi.clearTimingSlot).toHaveBeenCalledWith(7, {definitionId:'FLIER_ORDER_WORKFLOW',categoryCode:'FLIERS',customised:null}, 2));
  });

  it('keeps a time slot\'s value, unit and Save on one wrapping line, and explains the clock', async () => {
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Time slots'));
    expect(screen.getByText(/Hour slots use continuous elapsed time, including weekends. Working-day slots run Monday to Friday./)).toBeInTheDocument();
    const value = await screen.findByRole('textbox', { name: 'Default value for step 1' });
    const line = value.parentElement!;
    expect(line).toHaveClass('ck-setup-slot');
    expect(screen.getByRole('combobox', { name: 'Default unit for step 1' }).parentElement).toBe(line);
    expect(screen.getByRole('button', { name: 'Save default for step 1' }).parentElement).toBe(line);
    expect(setupCss).toMatch(/\.ck-setup-slot\s*\{[^}]*display:\s*flex;[^}]*flex-wrap:\s*wrap;/);
  });

  it('reports templates and school slots that cannot load instead of showing them as empty', async () => {
    vi.mocked(setupApi.timingTemplate).mockRejectedValueOnce({ response: { status: 503 } });
    vi.mocked(setupApi.timingSlots).mockRejectedValue({ response: { status: 400, data: { message: 'Time slots are unavailable' } } });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Time slots'));
    expect(await screen.findByText(UNAVAILABLE)).toHaveAttribute('role', 'alert');
    fireEvent.change(screen.getByRole('combobox', { name: 'School' }), { target: { value: '7' } });
    expect(await screen.findByText('Time slots are unavailable')).toHaveAttribute('role', 'alert');
    fireEvent.click(screen.getAllByRole('button', { name: /Retry/ })[0]);
    expect(await screen.findByRole('table', { name: /Default time slots/ })).toBeInTheDocument();
  });
});

describe('Independent timing selections', () => {
  it('lists every category, both notebook variants, inactive and unconfigured categories',async () => {
    vi.mocked(setupApi.timingTemplate).mockResolvedValue(template('NOTEBOOK_ORDER_TRACKER',[
      [1,'Order Details',2],[2,'Design',72,true],[3,'Review',2,true],[4,'Approval',2,true],[5,'Planning',2],
      [6,'Board',2,true],[7,'QC',2,true],[8,'Print',2,true],[9,'Handover',2,true],[10,'Binding',2],[11,'QC signoff',2],[12,'Delivery',2],
    ]));
    render(<NotebookAdminPanel />);fireEvent.click(tab('Time slots'));
    const select=await screen.findByRole('combobox',{name:'Workflow template'});
    expect(within(select).getByRole('option',{name:'Notebooks — customised'})).toBeInTheDocument();
    expect(within(select).getByRole('option',{name:'Notebooks — non-customised'})).toBeInTheDocument();
    expect(within(select).getByRole('option',{name:'Calendars (inactive)'})).toBeEnabled();
    expect(within(select).getByRole('option',{name:'Trophies — no workflow configured'})).toBeDisabled();
    fireEvent.change(select,{target:{value:'NOTEBOOK_ORDER_TRACKER:NOTEBOOKS:NON_CUSTOMISED'}});
    const table=await screen.findByRole('table',{name:'Default time slots of Notebooks — non-customised'});
    expect(within(table).getAllByRole('row')).toHaveLength(6);
    expect(within(table).queryByText(/2\. Design/)).not.toBeInTheDocument();
    fireEvent.change(within(table).getByRole('textbox',{name:'Default value for step 5'}),{target:{value:'8'}});
    fireEvent.click(within(table).getByRole('button',{name:'Save default for step 5'}));
    await waitFor(() => expect(setupApi.setTimingDefault).toHaveBeenCalledWith({definitionId:'NOTEBOOK_ORDER_TRACKER',categoryCode:'NOTEBOOKS',customised:false},5,8,'HOURS'));
  });

  it('discards old category responses after A to B to A',async () => {
    let resolveOld!:(value:WorkflowTemplate)=>void;
    vi.mocked(setupApi.timingTemplate).mockImplementationOnce(()=>new Promise(resolve=>{resolveOld=resolve;}));
    render(<NotebookAdminPanel />);fireEvent.click(tab('Time slots'));
    const select=await screen.findByRole('combobox',{name:'Workflow template'});
    await waitFor(()=>expect(setupApi.timingTemplate).toHaveBeenCalledTimes(1));
    fireEvent.change(select,{target:{value:'FLIER_ORDER_WORKFLOW:FLIERS:STANDARD'}});
    await screen.findByRole('table',{name:'Default time slots of Fliers'});
    fireEvent.change(select,{target:{value:'NOTEBOOK_ORDER_TRACKER:NOTEBOOKS:CUSTOMISED'}});
    const table=await screen.findByRole('table',{name:'Default time slots of Notebooks — customised'});
    expect(within(table).getByRole('textbox',{name:'Default value for step 1'})).toHaveValue('2');
    resolveOld(template('NOTEBOOK_ORDER_TRACKER',[[1,'Old response',99]]));
    await waitFor(()=>expect(within(table).queryByText(/Old response/)).not.toBeInTheDocument());
    expect(within(table).getByRole('textbox',{name:'Default value for step 1'})).toHaveValue('2');
  });

  it('keeps school drafts and late responses inside their selected school',async () => {
    vi.mocked(setupApi.schools).mockResolvedValue([{id:7,name:'School Seven'},{id:8,name:'School Eight'}]);
    let resolveOld!:(rows:Awaited<ReturnType<typeof setupApi.timingSlots>>)=>void;
    const row={step:1,code:'ORDER_DETAILS',title:'Order Details',defaultSla:{value:2,unit:'HOURS' as const},effective:null,overridden:true};
    vi.mocked(setupApi.timingSlots).mockImplementationOnce(()=>new Promise(resolve=>{resolveOld=resolve;})).mockResolvedValue([row]);
    render(<NotebookAdminPanel />);fireEvent.click(tab('Time slots'));
    const select=await screen.findByRole('combobox',{name:'School'});
    fireEvent.change(select,{target:{value:'7'}});
    await waitFor(()=>expect(setupApi.timingSlots).toHaveBeenCalledTimes(1));
    fireEvent.change(select,{target:{value:'8'}});
    let table=await screen.findByRole('table',{name:'Time slots at the chosen school'});
    fireEvent.change(within(table).getByRole('textbox',{name:'School value for step 1'}),{target:{value:'88'}});
    fireEvent.change(select,{target:{value:'7'}});
    table=await screen.findByRole('table',{name:'Time slots at the chosen school'});
    resolveOld([{...row,title:'Old school response'}]);
    await waitFor(()=>expect(within(table).getByRole('textbox',{name:'School value for step 1'})).toHaveValue(''));
    expect(within(table).queryByText(/Old school response/)).not.toBeInTheDocument();
    fireEvent.click(within(table).getByRole('button',{name:'Use the default for step 1'}));
    await waitFor(()=>expect(setupApi.clearTimingSlot).toHaveBeenCalledWith(7,{definitionId:'NOTEBOOK_ORDER_TRACKER',categoryCode:'NOTEBOOKS',customised:true},1));
  });

  it('sends explicit false through all scoped wire calls',async () => {
    const actual=await vi.importActual<typeof import('../../../features/orders/vendors/api')>('../../../features/orders/vendors/api');
    const scope={definitionId:'NOTEBOOK_ORDER_TRACKER' as const,categoryCode:'NOTEBOOKS',customised:false};
    vi.mocked(api.get).mockResolvedValue({data:TEMPLATES[0]});vi.mocked(api.put).mockResolvedValue({data:TEMPLATES[0]});
    await actual.setupApi.timingTemplate(scope);await actual.setupApi.setTimingDefault(scope,5,8,'HOURS');
    expect(api.get).toHaveBeenLastCalledWith('/workflows/item-orders/timing-profiles/NOTEBOOK_ORDER_TRACKER/NOTEBOOKS',{params:{customised:false}});
    expect(api.put).toHaveBeenLastCalledWith('/workflows/item-orders/timing-profiles/NOTEBOOK_ORDER_TRACKER/NOTEBOOKS/steps/5/sla',{value:8,unit:'HOURS'},{params:{customised:false}});
    vi.mocked(api.get).mockResolvedValue({data:[]});
    await actual.setupApi.timingSlots(7,scope);await actual.setupApi.setTimingSlot(7,scope,5,8,'HOURS');await actual.setupApi.clearTimingSlot(7,scope,5);
    expect(api.get).toHaveBeenLastCalledWith('/workflows/time-slots/7/profiles/NOTEBOOK_ORDER_TRACKER/NOTEBOOKS',{params:{customised:false}});
    expect(api.delete).toHaveBeenLastCalledWith('/workflows/time-slots/7/profiles/NOTEBOOK_ORDER_TRACKER/NOTEBOOKS/5',{params:{customised:false}});
  });
});

describe('Groups', () => {
  it('saves the global internal approval group in its canonical form, and refuses anything but an invite', async () => {
    vi.mocked(setupApi.setInternalApprovalGroup).mockResolvedValue({ inviteUrl: INVITE, updatedAt: '2026-11-13T05:00:00Z', updatedBy: 1 });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    const input = await screen.findByRole('textbox', { name: 'Internal approval group invite link' });
    expect(screen.getAllByText('Not set')).toHaveLength(1);
    fireEvent.change(input, { target: { value: 'https://wa.me/123' } });
    expect(screen.getByText(/Paste a WhatsApp group invite link/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save internal approval group link' })).toBeDisabled();
    fireEvent.change(input, { target: { value: ` HTTPS://Chat.WhatsApp.com/AbCdEf12345 ` } });
    fireEvent.click(screen.getByRole('button', { name: 'Save internal approval group link' }));
    await waitFor(() => expect(setupApi.setInternalApprovalGroup).toHaveBeenCalledWith(INVITE));
    expect(await screen.findByText('Internal approval group saved.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Open internal approval group/ })).toHaveAttribute('href', INVITE);
  });

  it('removes the global group when the link is emptied', async () => {
    vi.mocked(setupApi.internalApprovalGroup).mockResolvedValue({ inviteUrl: INVITE, updatedAt: null, updatedBy: null });
    vi.mocked(setupApi.setInternalApprovalGroup).mockResolvedValue({ inviteUrl: null, updatedAt: null, updatedBy: 1 });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Internal approval group invite link' }), { target: { value: '' } });
    fireEvent.click(screen.getByRole('button', { name: 'Remove internal approval group link' }));
    await waitFor(() => expect(setupApi.setInternalApprovalGroup).toHaveBeenCalledWith(null));
    expect(await screen.findByText('Internal approval group removed.')).toBeInTheDocument();
  });

  it('edits a school\'s own group and approval group links', async () => {
    vi.mocked(setupApi.schoolGroups).mockResolvedValue({ SCHOOL_GROUP: INVITE });
    vi.mocked(setupApi.saveSchoolGroup).mockResolvedValue({ SCHOOL_GROUP: INVITE, INTERNAL_APPROVAL: 'https://chat.whatsapp.com/ZyXwVu98765' });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    fireEvent.change(await screen.findByRole('combobox', { name: 'School' }), { target: { value: '7' } });
    expect(await screen.findByRole('link', { name: /Open school group/ })).toHaveAttribute('href', INVITE);
    fireEvent.change(screen.getByRole('textbox', { name: 'School internal approval group invite link' }), { target: { value: 'https://chat.whatsapp.com/ZyXwVu98765' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save school internal approval group link' }));
    await waitFor(() => expect(setupApi.saveSchoolGroup).toHaveBeenCalledWith(7, 'INTERNAL_APPROVAL', 'https://chat.whatsapp.com/ZyXwVu98765'));
    expect(await screen.findByText('School internal approval group link saved.')).toBeInTheDocument();
  });

  it("shows, removes and adds a school's item groups", async () => {
    const FLIER = 'https://chat.whatsapp.com/FlierGroup000001';
    vi.mocked(setupApi.schoolItemGroups).mockResolvedValue([{ categoryCode: 'FLIERS', inviteUrl: FLIER, updatedAt: '2026-11-15T05:00:00Z', updatedBy: 12 }]);
    vi.mocked(setupApi.saveSchoolItemGroup).mockResolvedValueOnce([])
      .mockResolvedValueOnce([{ categoryCode: 'NOTEBOOKS', inviteUrl: INVITE, updatedAt: '2026-11-15T06:00:00Z', updatedBy: 1 }]);
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    fireEvent.change(await screen.findByRole('combobox', { name: 'School' }), { target: { value: '7' } });
    expect(await screen.findByRole('link', { name: /Open fliers group/ })).toHaveAttribute('href', FLIER);
    await waitFor(() => expect(setupApi.schoolItemGroups).toHaveBeenCalledWith(7));

    fireEvent.change(screen.getByRole('textbox', { name: 'Fliers group invite link' }), { target: { value: '' } });
    fireEvent.click(screen.getByRole('button', { name: 'Remove fliers group link' }));
    await waitFor(() => expect(setupApi.saveSchoolItemGroup).toHaveBeenCalledWith(7, 'FLIERS', ''));
    expect(await screen.findByText('Fliers group link removed.')).toBeInTheDocument();
    expect(screen.getByText('No item has its own group at this school.')).toBeInTheDocument();

    const add = screen.getByRole('button', { name: 'Add item group' });
    expect(add).toBeDisabled();
    fireEvent.change(screen.getByRole('combobox', { name: 'Item' }), { target: { value: 'NOTEBOOKS' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'New item group invite link' }), { target: { value: `${INVITE}?mode=ems_copy_t` } });
    fireEvent.click(add);
    await waitFor(() => expect(setupApi.saveSchoolItemGroup).toHaveBeenLastCalledWith(7, 'NOTEBOOKS', INVITE));
    expect(await screen.findByText('Notebooks group link saved.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Open notebooks group/ })).toHaveAttribute('href', INVITE);
  });

  it('names a group saved for a switched-off item, but offers new groups only for items the catalogue still has', async () => {
    vi.mocked(setupApi.schoolItemGroups).mockResolvedValue([{ categoryCode: 'CALENDARS', inviteUrl: INVITE, updatedAt: '2026-11-15T05:00:00Z', updatedBy: 1 }]);
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    fireEvent.change(await screen.findByRole('combobox', { name: 'School' }), { target: { value: '7' } });
    expect(await screen.findByRole('link', { name: /Open calendars group/ })).toHaveAttribute('href', INVITE);
    const items = within(screen.getByRole('combobox', { name: 'Item' })).getAllByRole('option').map((option) => option.textContent);
    expect(items).toEqual(['Select item…', 'Notebooks', 'Fliers']);
  });

  it("starts a school's item groups afresh when another school is chosen, so a half-filled add never reaches it", async () => {
    vi.mocked(setupApi.schools).mockResolvedValue([{ id: 7, name: 'School Seven' }, { id: 8, name: 'School Eight' }]);
    vi.mocked(setupApi.schoolItemGroups).mockImplementation(async (schoolId: number) => (schoolId === 8
      ? [{ categoryCode: 'FLIERS', inviteUrl: 'https://chat.whatsapp.com/EightFliers0001', updatedAt: '2026-11-15T05:00:00Z', updatedBy: 1 }] : []));
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    const school = await screen.findByRole('combobox', { name: 'School' });
    await waitFor(() => expect(within(school).getAllByRole('option')).toHaveLength(3));
    fireEvent.change(school, { target: { value: '7' } });
    fireEvent.change(await screen.findByRole('combobox', { name: 'Item' }), { target: { value: 'FLIERS' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'New item group invite link' }), { target: { value: INVITE } });
    expect(screen.getByRole('button', { name: 'Add item group' })).toBeEnabled();

    fireEvent.change(school, { target: { value: '8' } });
    expect(await screen.findByRole('link', { name: /Open fliers group/ })).toHaveAttribute('href', 'https://chat.whatsapp.com/EightFliers0001');
    expect(screen.getByRole('combobox', { name: 'Item' })).toHaveValue('');
    expect(screen.getByRole('textbox', { name: 'New item group invite link' })).toHaveValue('');
    expect(screen.getByRole('button', { name: 'Add item group' })).toBeDisabled();
    expect(setupApi.saveSchoolItemGroup).not.toHaveBeenCalled();
  });
});

describe('Group link change history', () => {
  const change = (id: number, fields: Partial<WhatsAppGroupLinkChange>): WhatsAppGroupLinkChange => ({
    id, changedAt: '2026-11-15T05:00:00Z', kind: 'SCHOOL_GROUP', schoolId: 7, categoryCode: null, vendorId: null, vendorName: null,
    before: null, after: INVITE, outcome: 'ADDED', source: 'SETUP', orderId: null, orderNumber: null, changedBy: 1, changedByName: 'Asha Superadmin', ...fields,
  });
  const history = () => screen.getByRole('table', { name: /Group link changes/ });

  it('lists who changed which group, when, from where, and the link before and after, then older changes on request', async () => {
    const OLD = 'https://chat.whatsapp.com/OldFlierGroup01';
    vi.mocked(setupApi.groupLinkChanges)
      .mockResolvedValueOnce({ changes: [
        change(9, { kind: 'ITEM', categoryCode: 'FLIERS', before: OLD, after: INVITE, outcome: 'CHANGED', source: 'ORDER', orderId: 'CK-101',
          orderNumber: 'FE-DPS_GUR-26-11-13-0042', changedBy: 12, changedByName: null, changedAt: '2026-11-15T10:30:00Z' }),
        change(8, { kind: 'VENDOR', schoolId: null, vendorId: 4, vendorName: 'Metro Offset', before: INVITE, after: null, outcome: 'REMOVED',
          source: 'VENDOR_DIRECTORY' }),
      ], nextBefore: 8 })
      .mockResolvedValueOnce({ changes: [change(3, { kind: 'GLOBAL_INTERNAL_APPROVAL', schoolId: null, source: 'IMPORT' }),
        change(2, { kind: 'ITEM', categoryCode: 'FLIERS', source: 'ORDER', orderId: 'CK-7', orderNumber: null })], nextBefore: null });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    await screen.findByRole('table', { name: /Group link changes/ });
    expect(setupApi.groupLinkChanges).toHaveBeenCalledWith(null, null);
    const rows = within(history()).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent('15 Nov 2026, 4:00 pm');
    expect(rows[0]).toHaveTextContent('User 12');
    expect(rows[0]).toHaveTextContent('Fliers group · School Seven');
    expect(rows[0]).toHaveTextContent('Order FE-DPS_GUR-2611130042');
    expect(rows[0]).toHaveTextContent('Ref CK-101');
    expect(within(rows[0]).getByRole('link', { name: /OldFlierGroup01/ })).toHaveAttribute('href', OLD);
    expect(within(rows[0]).getByRole('link', { name: /AbCdEf12345/ })).toHaveAttribute('href', INVITE);
    expect(rows[0]).toHaveTextContent(/Changed\s*from chat\.whatsapp\.com\/OldFlierGroup01\s*to chat\.whatsapp\.com\/AbCdEf12345/);
    expect(rows[1]).toHaveTextContent('Asha Superadmin');
    expect(rows[1]).toHaveTextContent('Vendor group · Metro Offset');
    expect(rows[1]).toHaveTextContent(/Removed\s*was chat\.whatsapp\.com\/AbCdEf12345/);
    expect(rows[1]).toHaveTextContent('Vendor directory');

    expect(screen.queryByText(/This is the start of the log/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Show older changes' }));
    await waitFor(() => expect(within(history()).getAllByRole('row')).toHaveLength(5));
    expect(setupApi.groupLinkChanges).toHaveBeenLastCalledWith(null, 8);
    const older = within(history()).getAllByRole('row');
    expect(older[3]).toHaveTextContent('Internal approval group (every school without its own)');
    expect(older[3]).toHaveTextContent('Spreadsheet import');
    expect(older[4]).toHaveTextContent('Order CK-7');
    expect(older[4]).not.toHaveTextContent('Ref');
    expect(screen.queryByRole('button', { name: 'Show older changes' })).not.toBeInTheDocument();
    expect(screen.getByText('This is the start of the log. Changes made before it was added were not recorded.')).toBeInTheDocument();
  });

  it("shows one school's changes when it is chosen, and says so when there are none", async () => {
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    expect(await screen.findByText('No group link change has been logged.')).toBeInTheDocument();
    const show = screen.getByRole('combobox', { name: 'Show' });
    await waitFor(() => expect(within(show).getAllByRole('option')).toHaveLength(2));
    fireEvent.change(show, { target: { value: '7' } });
    await waitFor(() => expect(setupApi.groupLinkChanges).toHaveBeenLastCalledWith(7, null));
    expect(await screen.findByText('No change to a group link at School Seven has been logged.')).toBeInTheDocument();
  });

  it('shows a save made on the tab without a reload', async () => {
    vi.mocked(setupApi.setInternalApprovalGroup).mockResolvedValue({ inviteUrl: INVITE, updatedAt: '2026-11-15T05:00:00Z', updatedBy: 1 });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    await screen.findByText('No group link change has been logged.');
    vi.mocked(setupApi.groupLinkChanges).mockResolvedValue({ changes: [change(1, { kind: 'GLOBAL_INTERNAL_APPROVAL', schoolId: null })], nextBefore: null });
    fireEvent.change(screen.getByRole('textbox', { name: 'Internal approval group invite link' }), { target: { value: INVITE } });
    fireEvent.click(screen.getByRole('button', { name: 'Save internal approval group link' }));
    expect(await screen.findByRole('table', { name: /Group link changes/ })).toHaveTextContent('Internal approval group (every school without its own)');
    expect(setupApi.groupLinkChanges).toHaveBeenCalledTimes(2);
  });

  it('says why the history cannot load and retries on request', async () => {
    vi.mocked(setupApi.groupLinkChanges).mockRejectedValueOnce({ response: { status: 403, data: { code: 'SUPERADMIN_ONLY', message: 'Only superadmin can see who changed WhatsApp group links' } } });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    expect(await screen.findByText('Only superadmin can see who changed WhatsApp group links')).toBeInTheDocument();
    fireEvent.click(within(screen.getByText('Only superadmin can see who changed WhatsApp group links').closest('.ck-alert') as HTMLElement)
      .getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('No group link change has been logged.')).toBeInTheDocument();
  });
});

describe('Importing group links from a spreadsheet', () => {
  const HEADER = 'Type,School ID,School,Item,Vendor ID,Vendor,WhatsApp group link';
  const ADDED = { line: 2, kind: 'SCHOOL_GROUP', schoolId: 7, categoryCode: null, vendorId: null, before: null, after: INVITE, outcome: 'ADDED' } as const;
  const choose = async (csv: string) => fireEvent.change(await screen.findByLabelText('Choose filled-in sheet'),
    { target: { files: [new File([csv], 'links.csv', { type: 'text/csv' })] } });

  it('checks the file with the server first, shows each change, and applies it only when asked', async () => {
    vi.mocked(setupApi.importGroupLinks)
      .mockResolvedValueOnce({ dryRun: true, applied: false, changes: [ADDED], errors: [] })
      .mockResolvedValueOnce({ dryRun: false, applied: true, changes: [ADDED], errors: [] });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    await choose(`${HEADER}\nSchool group,7,School Seven,,,,${INVITE}?mode=ems_copy_t\nInternal approval group,7,School Seven,,,,\n`);
    const rows = [{ line: 2, kind: 'SCHOOL_GROUP', inviteUrl: INVITE, schoolId: 7 }];
    await waitFor(() => expect(setupApi.importGroupLinks).toHaveBeenCalledWith({ dryRun: true, rows }));
    const check = await screen.findByRole('region', { name: 'Check of links.csv' });
    expect(within(check).getByText('1 to add · 0 to change · 0 to remove · 0 already saved')).toBeInTheDocument();
    expect(within(check).getByText(/1 line left blank keeps what is saved/)).toBeInTheDocument();
    expect(within(check).getByRole('cell', { name: 'School group · School Seven' })).toBeInTheDocument();

    fireEvent.click(within(check).getByRole('button', { name: 'Apply 1 change' }));
    await waitFor(() => expect(setupApi.importGroupLinks).toHaveBeenLastCalledWith({ dryRun: false, rows }));
    expect(await screen.findByText('Imported: 1 added, 0 changed, 0 removed.')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Check of links.csv' })).not.toBeInTheDocument();
  });

  it('reads back a group saved for an item the catalogue has since switched off', async () => {
    const item = { ...ADDED, kind: 'ITEM', categoryCode: 'CALENDARS', before: INVITE, outcome: 'UNCHANGED' } as const;
    vi.mocked(setupApi.importGroupLinks).mockResolvedValue({ dryRun: true, applied: false, changes: [item], errors: [] });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    await choose(`${HEADER}\nItem group,7,School Seven,CALENDARS,,,${INVITE}\n`);
    await waitFor(() => expect(setupApi.importGroupLinks).toHaveBeenCalledWith({
      dryRun: true, rows: [{ line: 2, kind: 'ITEM', inviteUrl: INVITE, schoolId: 7, categoryCode: 'CALENDARS' }],
    }));
    const check = await screen.findByRole('region', { name: 'Check of links.csv' });
    expect(within(check).queryByRole('alert')).not.toBeInTheDocument();
    expect(within(check).getByText('Nothing to change: every link in the file is already saved.')).toBeInTheDocument();
  });

  it('applies nothing while any line needs fixing, whether the screen or the server found it', async () => {
    vi.mocked(setupApi.importGroupLinks).mockResolvedValue({ dryRun: true, applied: false, changes: [ADDED], errors: [{ line: 4, message: 'This sets the same group as line 2' }] });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    await choose(`${HEADER}\nSchool group,7,,,,,${INVITE}\nSchool group,,Nowhere,,,,${INVITE}\nSchool group,7,,,,,${INVITE}\n`);
    const check = await screen.findByRole('region', { name: 'Check of links.csv' });
    const alert = within(check).getByRole('alert');
    expect(alert).toHaveTextContent('2 lines need fixing before anything can be imported:');
    expect(within(alert).getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      'Line 3: There is no school named "Nowhere"',
      'Line 4: This sets the same group as line 2',
    ]);
    expect(within(check).getByRole('button', { name: 'Apply 1 change' })).toBeDisabled();
    expect(setupApi.importGroupLinks).toHaveBeenCalledTimes(1);
  });

  it('downloads the saved links of every school and vendor as CSV', async () => {
    const createObjectURL = vi.fn(() => 'blob:links');
    const revokeObjectURL = vi.fn();
    Object.assign(URL, { createObjectURL, revokeObjectURL });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    vi.mocked(setupApi.schoolGroups).mockResolvedValue({ SCHOOL_GROUP: INVITE });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Groups'));
    const download = await screen.findByRole('button', { name: /Download saved links/ });
    await waitFor(() => expect(download).toBeEnabled());
    fireEvent.click(download);
    expect(await screen.findByText(/^Downloaded\./)).toBeInTheDocument();
    expect(setupApi.schoolGroups).toHaveBeenCalledWith(7);
    expect(setupApi.schoolItemGroups).toHaveBeenCalledWith(7);
    expect(setupApi.vendors).toHaveBeenCalled();
    expect(createObjectURL).toHaveBeenCalledWith(expect.any(Blob));
    expect(click).toHaveBeenCalled();
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:links');
    click.mockRestore();
  });
});

describe('Designers and operators', () => {
  it('adds a designer and toggles one inactive', async () => {
    vi.mocked(setupApi.designers).mockResolvedValue([{ id: 1, name: 'Priya Singh', phone: '999', active: true }]);
    vi.mocked(setupApi.createDesigner).mockResolvedValue({ id: 2, name: 'New One', phone: '1', active: true });
    vi.mocked(setupApi.updateDesigner).mockResolvedValue({ id: 1, name: 'Priya Singh', phone: '999', active: false });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Designers'));
    expect(await screen.findByText('Priya Singh')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Deactivate Priya Singh' }));
    await waitFor(() => expect(setupApi.updateDesigner).toHaveBeenCalledWith(1, { name: 'Priya Singh', phone: '999', active: false }));
    fireEvent.change(screen.getByLabelText('Name'), { target: { value: ' New One ' } });
    fireEvent.change(screen.getByLabelText('Phone'), { target: { value: '1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add designer' }));
    await waitFor(() => expect(setupApi.createDesigner).toHaveBeenCalledWith('New One', '1'));
  });

  it('scopes an operator to an item at a school, and confirms a revoke before sending it', async () => {
    vi.mocked(setupApi.operators).mockResolvedValue([{ assignmentId: 9, userId: 3, fullName: 'Op Three', email: 'op3@x.test', schoolId: 7, catalogCategory: 'FLIERS' }]);
    vi.mocked(setupApi.revokeAssignment).mockResolvedValue(undefined);
    vi.mocked(setupApi.scopeOperator).mockResolvedValue(undefined);
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Operators'));
    expect(await screen.findByText('Op Three')).toBeInTheDocument();
    await waitFor(() => expect(within(screen.getByRole('row', { name: /Op Three/ })).getByText('Fliers')).toBeInTheDocument());
    const assign = screen.getByRole('button', { name: 'Assign scope' });
    fireEvent.change(await screen.findByLabelText('Operator'), { target: { value: '12' } });
    fireEvent.change(screen.getByLabelText('School to scope'), { target: { value: '7' } });
    expect(assign).toBeDisabled();
    fireEvent.change(screen.getByLabelText('Catalogue item'), { target: { value: 'FLIERS' } });
    fireEvent.click(assign);
    await waitFor(() => expect(setupApi.scopeOperator).toHaveBeenCalledWith(12, 7, 'FLIERS'));

    fireEvent.click(screen.getByRole('button', { name: 'Revoke Op Three at School Seven' }));
    const dialog = screen.getByRole('dialog', { name: 'Revoke operator assignment' });
    expect(dialog).toHaveTextContent('Fliers orders at School Seven');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(setupApi.revokeAssignment).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Revoke Op Three at School Seven' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Revoke assignment' }));
    await waitFor(() => expect(setupApi.revokeAssignment).toHaveBeenCalledWith(3, 9));
    expect(await screen.findByText('Assignment revoked.')).toBeInTheDocument();
  });

  it('creates an item-specific operator and refreshes the lists', async () => {
    vi.mocked(setupApi.createScopedOperator).mockResolvedValue({ userId: 30, fullName: 'N', email: 'n@x.test', branchId: 7, branchName: 'School Seven' });
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Operators'));
    const create = await screen.findByRole('button', { name: 'Create operator' });
    expect(create).toBeDisabled();
    fireEvent.change(await screen.findByLabelText('School for new operator'), { target: { value: '7' } });
    fireEvent.change(await screen.findByLabelText('Catalogue item for new operator'), { target: { value: 'NOTEBOOKS' } });
    fireEvent.change(screen.getByLabelText('Full name'), { target: { value: ' New Op ' } });
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'new@x.test' } });
    fireEvent.change(screen.getByLabelText('Temporary password'), { target: { value: 'Temp#12345' } });
    fireEvent.click(create);
    await waitFor(() => expect(setupApi.createScopedOperator).toHaveBeenCalledWith(7, { fullName: 'New Op', email: 'new@x.test', temporaryPassword: 'Temp#12345' }, 'NOTEBOOKS'));
    expect(await screen.findByText('Operator created for that item at that school.')).toBeInTheDocument();
    expect(setupApi.operatorUsers).toHaveBeenCalledTimes(2);
  });

  it('says plainly that the service is down when a list fails on the server, and retries it', async () => {
    vi.mocked(setupApi.operators).mockRejectedValueOnce({ response: { status: 503, data: { message: 'Upstream connect error' } } })
      .mockResolvedValue([{ assignmentId: 9, userId: 3, fullName: 'Op Three', email: 'op3@x.test', schoolId: 7, catalogCategory: null }]);
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Operators'));
    expect(await screen.findByText(UNAVAILABLE)).toHaveAttribute('role', 'alert');
    expect(screen.queryByText(/Upstream connect error/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Retry/ }));
    expect(await screen.findByText('School-wide')).toBeInTheDocument();
  });
});

describe('set-up responses the screen cannot read', () => {
  it('rejects a non-list or non-object from every guarded call instead of showing an empty list', async () => {
    const actual = await vi.importActual<typeof import('../../../features/orders/vendors/api')>('../../../features/orders/vendors/api');
    vi.mocked(api.get).mockResolvedValue({ data: {} });
    vi.mocked(api.put).mockResolvedValue({ data: [] });
    const NOT_UNDERSTOOD = 'The response was not understood.';
    await expect(actual.setupApi.vendors()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.vendorCategories()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.designers()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.templates()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.timeSlots(7, 'NOTEBOOK_ORDER_TRACKER')).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.operators()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.operatorUsers()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.schools()).rejects.toThrow(NOT_UNDERSTOOD);
    await expect(actual.setupApi.categories()).rejects.toThrow();
    await expect(actual.setupApi.setInternalApprovalGroup(null)).rejects.toThrow(NOT_UNDERSTOOD);
    vi.mocked(api.get).mockResolvedValue({ data: { SCHOOL_GROUP: 7 } });
    await expect(actual.setupApi.schoolGroups(7)).rejects.toThrow(NOT_UNDERSTOOD);
  });

  it('shows the not-understood state with Retry for each list a tab reads, and stays standing', async () => {
    // The real calls run against a transport that answers `{}` where a list belongs, as a misbehaving gateway can.
    const actual = await vi.importActual<typeof import('../../../features/orders/vendors/api')>('../../../features/orders/vendors/api');
    vi.mocked(api.get).mockResolvedValue({ data: {} });
    for (const key of ['schools', 'operators', 'operatorUsers', 'designers'] as const) {
      vi.mocked(setupApi[key]).mockImplementation(actual.setupApi[key] as never);
    }
    render(<NotebookAdminPanel />);
    fireEvent.click(tab('Operators'));
    // Schools, assignments and operators each fail on their own, with a Retry each.
    await waitFor(() => expect(screen.getAllByText('The response was not understood.')).toHaveLength(3));
    expect(screen.getAllByRole('button', { name: /Retry/ })).toHaveLength(3);
    expect(screen.queryByText('No operator assignments.')).not.toBeInTheDocument();
    fireEvent.click(tab('Designers'));
    await waitFor(() => expect(screen.getAllByText('The response was not understood.')).toHaveLength(2));
    expect(screen.queryByText('No designers yet.')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Workflow set-up' })).toBeInTheDocument();
  });
});
