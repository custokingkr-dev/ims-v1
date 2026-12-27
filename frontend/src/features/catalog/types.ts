export interface ProductCategory {
  code: string; label: string; emoji: string; description: string;
  orderType: string; formEnabled: boolean; sortOrder: number; active: boolean;
  // Only paged categories (notebooks) collect a printed-page count per line.
  paged?: boolean;
  /** New drafts capture the owner-selected production path; absent preserves legacy snapshots. */
  productionProfile?: string | null;
  // Only fliers collect a free-text note, decided 2026-09-25. Read from the definition so the form
  // never has to name a category in code.
  notesEnabled?: boolean;
  /** The item code in order numbers, e.g. NB or BBK (design D8); null means the category's orders get no number. */
  orderCode?: string | null;
  /** The noun the introduction message uses, e.g. "bill book". */
  itemNoun?: string | null;
  /** The order workflow template new placements start; null means no workflow (the approve, quote and deliver flow). */
  workflowDefinition?: WorkflowDefinitionId | null;
}
export type WorkflowDefinitionId =
  'NOTEBOOK_ORDER_TRACKER' | 'FLIER_ORDER_WORKFLOW' | 'FLEX_ORDER_WORKFLOW' | 'BILL_BOOK_ORDER_WORKFLOW' | 'GENERAL_ITEM_ORDER_WORKFLOW';
/** Where an order's workflow is, as school-core stores it from the workflow's status push (design D5). */
export interface WorkflowStepSummary { order: number; title: string; total: number; completed: number }
export interface ProductOption {
  id: number; groupId: number; code: string; label: string; specText: string | null;
  widthMm: number | null; heightMm: number | null; specStatus: 'CONFIRMED' | 'PENDING_SPEC';
  sortOrder: number; active: boolean;
}
export interface ProductGroup {
  id: number; categoryCode: string; code: string; label: string; level: number;
  selectionType: string; required: boolean; scope: 'ORDER' | 'LINE'; active: boolean; options: ProductOption[];
  // SELECT groups pick from `options`; the others capture a typed value stored on the line's
  // `attributes` rather than a selection. `unit` is a display suffix such as "ft" or "gsm".
  inputType?: 'SELECT' | 'TEXT' | 'INTEGER' | 'DECIMAL'; unit?: string;
  // How the prototypes present this group: a row of buttons, a dropdown, the axis of a
  // quantity table, or a typed entry. Absent means SELECT.
  render?: 'SEGMENTED' | 'SELECT' | 'MATRIX' | 'FIELD';
}
export interface ProductRule {
  id?: number; categoryCode?: string; ruleType: string; targetField?: string | null;
  matchOptions: Record<string, string>; params: Record<string, string | number>;
  priority: number; message: string; active?: boolean;
}
export interface FormDefinition {
  enabled: boolean; category: ProductCategory; groups: ProductGroup[];
  dependencies: { parentOptionId: number; childOptionId: number; allowed: boolean }[]; rules: ProductRule[];
}
export interface FormLine { selections: Record<string, string>; bookCount: number; pageCount: number; lineKey?: string }
export interface FormInput { orderSelections: Record<string, string>; lines: FormLine[] }
export type AssetKind = 'DESIGN' | 'PRE_DELIVERY_PHOTO' | 'PRINT_REFERENCE';
export interface OrderAsset {
  id: number; assetKind: AssetKind; contentType: string; sizeBytes: number; originalFilename: string;
  contentUrl: string; uploadedAt: string; supersededAt?: string | null;
  lineKey?: string | null; lineNo?: number | null;
}
export type SelectionSnapshot = Record<string, string | { code: string; label: string; spec?: string; specText?: string }>;
export interface SavedLine {
  id: number; lineNo: number; optionSelections: SelectionSnapshot;
  lineKey?: string;
  attributes?: Record<string, string | number>;
  requestedBookCount: number; bookCount: number; requestedPageCount: number; pageCount: number;
  unitPricePaise: number | null; lineTotalPaise: number | null;
}
export interface FormOrderDetail {
  order: { id: string; schoolId?: number; status: string; requiredByDate?: string; notes?: string;
    subtotal: number; gst: number; totalAmount: number; approvedDesignAssetId?: number;
    /** True for an order an order workflow runs; absent or false keeps the approval flow (owner decision D1). */
    trackerManaged?: boolean | null;
    /** The SOP order number (design D10); null for drafts and categories without an item code. */
    orderNumber?: string | null;
    /** The workflow's current step for a workflow order; null until the workflow first reports. */
    workflowStep?: WorkflowStepSummary | null; [key: string]: unknown };
  formDefinition: FormDefinition; orderSelections: SelectionSnapshot; lines: SavedLine[]; assets: OrderAsset[];
  orderDetailsBilling?: boolean;
  formVersion: number; pricingStatus: string; version: number; quantityRuleResults: unknown[]; approvedDesignAssetId?: number | null;
}
export function selectionCodes(snapshot: SelectionSnapshot): Record<string, string> {
  return Object.fromEntries(Object.entries(snapshot).map(([key, value]) => [key, typeof value === 'string' ? value : value.code]));
}
/**
 * A saved line as the form edits it: its option codes plus its typed values (a length, a GSM, free text),
 * which the server stores apart on `attributes` and returns as numbers or strings.
 */
export function savedLineSelections(line: Pick<SavedLine, 'optionSelections' | 'attributes'>): Record<string, string> {
  const typed = Object.entries(line.attributes ?? {})
    .filter(([, value]) => typeof value === 'number' || (typeof value === 'string' && value !== ''))
    .map(([key, value]) => [key, String(value)]);
  return { ...selectionCodes(line.optionSelections), ...Object.fromEntries(typed) };
}
export function selectionLabel(snapshot: SelectionSnapshot, key: string): string {
  const value = snapshot[key];
  return typeof value === 'string' ? value : value?.label || '';
}
export function selectionSpec(snapshot: SelectionSnapshot, key: string): string {
  const value = snapshot[key];
  return typeof value === 'string' ? '' : value?.spec || value?.specText || '';
}

/** School admins see only this coarse status for a workflow order (design D5): "Processing" while it runs, "Delivered" once completed. */
export function schoolWorkflowStatus(status: string): 'Processing' | 'Delivered' {
  return String(status).toUpperCase() === 'COMPLETED' ? 'Delivered' : 'Processing';
}

/**
 * Staff see where a workflow order is (design section 4.2): "5 · Production Planning" and "4 of 12 steps done", or
 * "Completed". Before the workflow first reports, the status code is the only clue, so it is shown in words.
 */
export function workflowStepText(status: string, step: WorkflowStepSummary | null | undefined, statusInWords: (status: string) => string): { stage: string; progress: string } {
  const finished = String(status).toUpperCase() === 'COMPLETED';
  if (!step) return { stage: finished ? 'Completed' : statusInWords(status), progress: '' };
  const progress = `${step.completed} of ${step.total} steps done`;
  return { stage: finished || step.completed >= step.total ? 'Completed' : `${step.order} · ${step.title}`, progress };
}
