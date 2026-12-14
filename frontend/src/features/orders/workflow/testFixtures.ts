import type {
  BlockSpec, ChecklistSpec, FieldSpec, GateSpec, OrderWorkflowSummary, OrderWorkflowView, SignOffSpec, StepSpec, StepView, WorkflowTemplate,
} from './types';

/**
 * Test fixtures for the order workflow screens. Templates come from the operations-service template files as they are on
 * disk, normalised the way the server serialises them (every optional member present, `sla` served as `defaultSla`), so
 * the screens are tested against the real step definitions rather than a copy that could drift.
 */

type Raw = Record<string, unknown>;
const record = (value: unknown): Raw => (value && typeof value === 'object' ? value as Raw : {});
const orNull = <T>(value: unknown): T | null => (value === undefined ? null : value as T);

function field(raw: Raw): FieldSpec {
  return {
    kind: raw.kind as FieldSpec['kind'], label: String(raw.label ?? ''), placeholder: orNull(raw.placeholder), min: orNull(raw.min), max: orNull(raw.max),
    choices: orNull(raw.choices), legacy: raw.legacy === true,
  };
}

function checklist(raw: Raw): ChecklistSpec {
  return { items: (raw.items as string[]) ?? [], signOffItem: orNull(raw.signOffItem), source: (raw.source as ChecklistSpec['source']) ?? 'ours' };
}

function block(raw: Raw): BlockSpec {
  return {
    type: raw.type as BlockSpec['type'], title: orNull(raw.title), fields: orNull(raw.fields), checklist: orNull(raw.checklist), save: orNull(raw.save),
    categories: orNull(raw.categories), suggestedByItem: orNull(raw.suggestedByItem),
  };
}

function gate(raw: Raw): GateSpec {
  return {
    type: raw.type as GateSpec['type'], fields: orNull(raw.fields), field: orNull(raw.field), values: orNull(raw.values), checklist: orNull(raw.checklist),
    except: orNull(raw.except), categories: orNull(raw.categories),
  };
}

export function normaliseTemplate(json: unknown): WorkflowTemplate {
  const raw = record(json);
  return {
    definitionId: raw.definitionId as WorkflowTemplate['definitionId'],
    title: String(raw.title ?? ''),
    introMessage: String(raw.introMessage ?? ''),
    steps: ((raw.steps as Raw[]) ?? []).map((step): StepSpec => ({
      order: Number(step.order), code: String(step.code), title: String(step.title), description: String(step.description ?? ''),
      phase: step.phase as StepSpec['phase'], defaultSla: orNull(step.defaultSla ?? step.sla), customisedOnly: step.customisedOnly === true,
      icon: String(step.icon ?? ''), tabs: (step.tabs as StepSpec['tabs']) ?? ['WORK', 'SCHOOL_VENDOR', 'CHECKLIST', 'ACTIVITY'],
      blocks: ((step.blocks as Raw[]) ?? []).map(block),
      fields: Object.fromEntries(Object.entries(record(step.fields)).map(([key, value]) => [key, field(record(value))])),
      checklists: Object.fromEntries(Object.entries(record(step.checklists)).map(([key, value]) => [key, checklist(record(value))])),
      gates: ((step.gates as Raw[]) ?? []).map(gate),
      signOff: step.signOff ? { label: String(record(step.signOff).label), role: (record(step.signOff).role ?? 'SUPERADMIN') as SignOffSpec['role'], banner: orNull(record(step.signOff).banner) } : null,
      superadminCompletes: step.superadminCompletes === true,
    })),
  };
}

export const NOW = '2026-11-13T06:30:00Z';
const HOUR = 3_600_000;
const at = (offsetHours: number) => new Date(Date.parse(NOW) + offsetHours * HOUR).toISOString();

export interface ViewOptions {
  orderId?: string;
  orderNumber?: string | null;
  customised?: boolean;
  /** The active step's order; null for a finished order. */
  active?: number | null;
  /** Lets the signed-in user edit and complete the active step. */
  canAct?: boolean;
  superadmin?: boolean;
  operatorSuperadmin?: boolean;
  itemCode?: string;
  itemNoun?: string;
  categoryCode?: string;
  steps?: Record<number, Partial<StepView>>;
  view?: Partial<OrderWorkflowView>;
}

/** An order on `template` with every step before `active` completed and every one after it locked. */
export function makeView(template: WorkflowTemplate, options: ViewOptions = {}): OrderWorkflowView {
  const customised = options.customised ?? true;
  const path = template.steps.filter((step) => customised || !step.customisedOnly);
  const active = options.active === undefined ? path[0].order : options.active;
  const canAct = options.canAct ?? true;
  const operatorSuperadmin = options.operatorSuperadmin ?? false;
  const superadmin = (options.superadmin ?? false) || operatorSuperadmin;
  const steps = path.map((spec, index): StepView => {
    const status = active == null || spec.order < active ? 'COMPLETED' : spec.order === active ? 'ACTIVE' : 'LOCKED';
    const base: StepView = {
      step: spec.order, code: spec.code, title: spec.title, phase: spec.phase, customisedOnly: spec.customisedOnly, status,
      assigneeUserId: 42, assigneeName: 'Asha Operator',
      startedAt: status === 'LOCKED' ? null : at(-2 - (path.length - index)), dueAt: status === 'ACTIVE' ? at(3) : status === 'COMPLETED' ? at(-1) : null,
      overdue: false, sla: spec.defaultSla ? { ...spec.defaultSla, source: 'DEFAULT' } : null,
      completedAt: status === 'COMPLETED' ? at(-1 - (path.length - index)) : null, completedBy: status === 'COMPLETED' ? 42 : null,
      completedByName: status === 'COMPLETED' ? 'Asha Operator' : null,
      data: {}, dataSavedAt: null, dataSavedBy: null, dataSavedByName: null, signOff: null, reviewRequest: null, notes: [], unmet: [], version: 3,
      can: {
        canEdit: status === 'ACTIVE' ? canAct : status === 'COMPLETED' && superadmin,
        canComplete: status === 'ACTIVE' && canAct && (!spec.superadminCompletes || superadmin),
        canReopen: superadmin && status !== 'LOCKED',
        canSignOff: status === 'ACTIVE' && !!spec.signOff
          && (template.definitionId === 'NOTEBOOK_ORDER_TRACKER' && spec.code === 'PRE_PRINT_QUALITY_GATE' ? operatorSuperadmin : superadmin),
        // WorkflowProgress.canAddNote: a stage not reached yet takes no notes.
        canAddNote: status !== 'LOCKED',
        canRequestReview: status === 'ACTIVE' && canAct && (spec.code === 'HEAD_APPROVAL'
          || (template.definitionId === 'NOTEBOOK_ORDER_TRACKER' && spec.code === 'PRE_PRINT_QUALITY_GATE')),
      },
    };
    return { ...base, ...options.steps?.[spec.order] };
  });
  const completed = steps.filter((step) => step.status === 'COMPLETED').length;
  const current = steps.find((step) => step.status === 'ACTIVE');
  return {
    orderId: options.orderId ?? 'CK-1015', orderNumber: options.orderNumber === undefined ? 'NB-DPS_GUR-26-11-13-0042' : options.orderNumber,
    definitionId: template.definitionId, categoryCode: options.categoryCode ?? 'NOTEBOOKS', itemCode: options.itemCode ?? 'NB', itemNoun: options.itemNoun ?? 'notebook',
    schoolId: 7, schoolName: 'Delhi Public School', customised, orderedCount: 15600, placedAt: at(-48), timeZone: 'Asia/Kolkata', slaCompletionDate: null,
    instanceStatus: current ? 'IN_PROGRESS' : 'COMPLETED', status: current?.code ?? 'COMPLETED',
    progress: { completed, total: steps.length, currentStep: current?.step ?? null, currentCode: current?.code ?? null, currentTitle: current?.title ?? null, finished: !current },
    assigneeUserId: 42, assigneeName: 'Asha Operator',
    design: { state: 'NOT_SENT', comment: null, decidedAt: null, decidedBy: null, decidedByName: null, approvedCdrLink: null },
    vendorSelections: {}, groups: { school: { url: 'https://chat.whatsapp.com/SchoolGroup1234', source: 'SCHOOL' }, internalApproval: { url: null, source: 'NONE' }, vendors: [] },
    designer: null, contacts: { schoolContactName: 'Rajesh Kumar', schoolContactPhone: '+91 98765 43210', factoryContactName: null, factoryContactPhone: null },
    internalNotes: [], upcomingActions: [],
    can: {
      canAssign: superadmin, canClaim: false,
      canSelectVendors: template.definitionId === 'NOTEBOOK_ORDER_TRACKER' ? operatorSuperadmin : superadmin || canAct,
      canSetDesigner: superadmin || canAct, canSetContacts: superadmin || canAct,
      canSetSchoolGroup: superadmin || canAct, canLogCall: true, canAddNote: true, canManageDesignFiles: canAct, canApproveDesign: operatorSuperadmin,
    },
    now: NOW, version: 5, steps,
    ...options.view,
  };
}

export function makeSummary(over: Partial<OrderWorkflowSummary> = {}): OrderWorkflowSummary {
  return {
    orderId: 'CK-1015', orderNumber: 'NB-DPS_GUR-26-11-13-0042', category: 'NOTEBOOKS', itemCode: 'NB', itemLabel: 'Notebooks', schoolId: 7,
    schoolName: 'Delhi Public School', schoolCity: 'Gurugram', schoolContactEmail: 'office@dps.test', schoolContactPhone: '+91 98765 43210',
    status: 'PRODUCTION_PLANNING', customised: true, requiredByDate: '2026-12-15', placedAt: at(-48), schoolNotes: 'Please make the logo bigger.',
    orderedCount: 15600, lines: [
      { lineNo: 1, selections: { SIZE: { code: 'KING', label: 'King' }, RULING: { code: 'SINGLE_RULE', label: 'Single rule' } }, bookCount: 8600, pageCount: 196 },
      { lineNo: 2, selections: { SIZE: { code: 'LONG', label: 'Long' }, RULING: { code: 'MATH_RULE', label: 'Math rule' } }, bookCount: 4000, pageCount: 140 },
      { lineNo: 3, selections: { SIZE: { code: 'JUMBO_LONG', label: 'Jumbo Long' }, RULING: { code: 'SINGLE_RULE', label: 'Single rule' } }, bookCount: 3000, pageCount: 112 },
    ], trackerPending: false,
    quantities: { total: 15600, lines: [{ lineNo: 1, label: 'King', details: 'Single rule · 196 pages', quantity: 8600 }] },
    billBookDetails: null,
    productDetails: null,
    titleCards: {
      counts: { king: 8600, long: 4000, jumboKing: 0, jumboLong: 3000, fa: 0, other: 0 },
      rows: [
        { type: 'KING_JUMBO_KING', label: 'King / Jumbo King', size: '80*105', notebooks: 8600, sheets: 1088 },
        { type: 'LONG', label: 'Long', size: '72*112', notebooks: 4000, sheets: 513 },
        { type: 'JUMBO_LONG', label: 'Jumbo Long', size: '63.5*76', notebooks: 3000, sheets: 775 },
        { type: 'FA', label: 'FA', size: '23*36', notebooks: 0, sheets: 0 },
      ],
      unmatched: [],
    },
    ...over,
  };
}

export function makeBillBookSummary(over: Partial<OrderWorkflowSummary> = {}): OrderWorkflowSummary {
  return makeSummary({
    orderId: 'CK-3482', orderNumber: 'BB-RIVER-2612120008', category: 'BILLBOOKS', itemCode: 'BB', itemLabel: 'Bill Books',
    schoolId: 81, schoolName: 'River School', schoolCity: 'Pune', requiredByDate: '2027-01-10', titleCards: null, orderedCount: 24,
    lines: [{ lineNo: 1, selections: { SIZE: { code: 'A5', label: 'A5' }, PAGES: { code: 'P75', label: '75' } }, bookCount: 24, pageCount: 0 }],
    quantities: { total: 24, lines: [{ lineNo: 1, label: 'Bill books', details: 'Legacy flattened description', quantity: 24 }] },
    billBookDetails: { designFileLink: 'https://design.example.test/bill-book', lines: [{
      lineNo: 1, size: 'A5', pagesPerBook: 75, pageCopies: 3, paperColorFirstPage: 'White', paperColorFirstCopy: 'Pink',
      paperColorSecondCopy: 'Yellow', slipsPerPage: 2, printColorFirstPage: 'Blue', printColorFirstCopy: 'Black', printColorSecondCopy: 'Black',
      bookCount: 24, numberingRequired: true, numberingStart: 501, numberingBasedOn: 'Slips',
    }] },
    ...over,
  });
}

export function makeProductSummary(category = 'FLIERS', over: Partial<OrderWorkflowSummary> = {}): OrderWorkflowSummary {
  const product = {
    FLIERS: { label: 'Fliers', code: 'FE', fields: [{ code: 'SIZE', label: 'Size', value: 'A5', unit: null }, { code: 'GSM', label: 'Paper GSM', value: '90', unit: 'gsm' }] },
    FLEX: { label: 'Flex', code: 'FX', fields: [{ code: 'FLEX_TYPE', label: 'Type of flex', value: 'Star flex', unit: null }, { code: 'LENGTH_FT', label: 'Length', value: '6.5', unit: 'ft' }, { code: 'BREADTH_FT', label: 'Breadth', value: '4.25', unit: 'ft' }] },
    BELTS: { label: 'Belts', code: 'BT', fields: [{ code: 'BELT_TYPE', label: 'Belt type', value: 'Woven belt with logo', unit: null }, { code: 'BUCKLE_TYPE', label: 'Buckle type', value: 'PC', unit: null }, { code: 'LENGTH', label: 'Length', value: '32 inch', unit: null }] },
    TIES: { label: 'Ties', code: 'TI', fields: [{ code: 'TIE_TYPE', label: 'Tie type', value: 'Satin Tie with logo', unit: null }, { code: 'LENGTH', label: 'Length', value: 'Long Tie · 48 inch', unit: null }] },
    FLUTE_BOARDS: { label: 'Flute Boards', code: 'FB', fields: [{ code: 'HEIGHT_FT', label: 'Height', value: '3.25', unit: 'ft' }, { code: 'WIDTH_FT', label: 'Width', value: '2.5', unit: 'ft' }] },
    CERTIFICATES: { label: 'Certificates', code: 'CE', fields: [{ code: 'CATEGORY', label: 'Category', value: 'Generic', unit: null }, { code: 'SIZE', label: 'Size', value: 'A4', unit: null }, { code: 'GSM', label: 'Card (GSM)', value: '300', unit: null }] },
    REPORT_CARDS: { label: 'Report Cards', code: 'RC', fields: [{ code: 'SIZE', label: 'Size', value: 'A4', unit: null }, { code: 'INNER_PAGES', label: 'Inner pages', value: '8', unit: null }, { code: 'FOLDING', label: 'Folding', value: 'Yes', unit: null }] },
    BROCHURES: { label: 'Brochures', code: 'BR', fields: [{ code: 'HEIGHT_AFTER_FOLDING', label: 'Height after folding', value: '8.5 in', unit: null }, { code: 'WIDTH_AFTER_FOLDING', label: 'Width after folding', value: '11 in', unit: null }, { code: 'BROCHURE_TYPE', label: 'Type of brochure', value: 'Tri-fold', unit: null }] },
    STANDEES: { label: 'Standees', code: 'ST', fields: [{ code: 'STANDEE_TYPE', label: 'Type of standee', value: 'Roll-up', unit: null }, { code: 'HEIGHT_FT', label: 'Height', value: '6', unit: 'ft' }, { code: 'WIDTH_FT', label: 'Width', value: '2.5', unit: 'ft' }, { code: 'FLEX_TYPE', label: 'Flex type', value: 'Star flex', unit: null }] },
  }[category];
  if (!product) throw new Error(`No product fixture for ${category}`);
  return makeSummary({
    orderId: `CK-${category}`, orderNumber: `${product.code}-RIVER-2612120009`, category, itemCode: product.code, itemLabel: product.label,
    schoolId: 81, schoolName: 'River School', schoolCity: 'Pune', requiredByDate: '2027-01-10', titleCards: null, orderedCount: 5000,
    lines: [{ lineNo: 1, selections: {}, bookCount: 5000, pageCount: 1 }],
    quantities: { total: 5000, lines: [{ lineNo: 1, label: 'Legacy flattened description', details: 'Do not parse this description', quantity: 5000 }] },
    productDetails: { designFileLink: 'https://design.example.test/saved-file', lines: [{ lineNo: 1, quantity: 5000, fields: product.fields }] },
    ...over,
  });
}

/** A single consistent owner response, including templates with retained historical paths. */
export function makeRuntime(template:WorkflowTemplate,view:OrderWorkflowView):import('../../../generated/orderWorkflowClient').WorkflowRuntime {
 const revisionId='11111111-1111-4111-8111-111111111111';
 return {view,template,revisionId,initialRevisionId:revisionId,configured:false,stageKeys:Object.fromEntries(template.steps.map(step=>[step.order,`stage-${step.code}`]))};
}
