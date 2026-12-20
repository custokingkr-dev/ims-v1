import api from '../../services/api';

export const automationTriggers = { OPERATIONS_IMAGE_UPLOADED: 'Operations image upload', ESTIMATED_COMPLETION_OVERDUE: 'Estimated Completion overdue', ORDER_PLACED: 'Order placed', ORDER_COMPLETED: 'Order completed' } as const;
export type AutomationTrigger = keyof typeof automationTriggers;
/** How an image rule counts uploads; null for other triggers. Rules saved before the choice existed count across the order. */
export type UploadScope = 'ORDER' | 'SUB_ITEM';
export type AutomationRole = 'SCHOOL' | 'OPERATOR' | 'OPERATOR_SUPERADMIN';
export type AutomationChange = { requestId: string | null; expectedVersion: number | null; name: string; trigger: AutomationTrigger; nthUpload: number | null; uploadScope: UploadScope | null; includeAdmins: boolean; categoryCodes: string[]; schoolIds: number[]; destinationIds: string[]; recipientRoles: AutomationRole[]; portalOrigin: string; template: string; delayMinutes: number; enabled: boolean; mode: 'DRY_RUN' | 'LIVE' };
export type Automation = Omit<AutomationChange, 'requestId' | 'expectedVersion'> & { id: string; version: number; createdAt: string; updatedAt: string };
export type AutomationPreview = { text: string; recipients: { key: string; label: string; eligible: boolean; reason: string | null }[]; dueAt: string; trackingBoundary: string };
export type AutomationOccurrence = { id: string; eventId: string; orderId: string; trigger: AutomationTrigger; ruleVersion: number; dueAt: string; state: string; reason: string | null; messages: { id: string; destinationId: string; recipientKeys: string[]; text: string; state: string; reason: string | null; attempts: number }[] };
export type AutomationHistory = { versions: Automation[]; occurrences: AutomationOccurrence[] };
const base = '/notifications/telegram/automations';
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const strings = (v: unknown): v is string[] => Array.isArray(v) && v.every(x => typeof x === 'string');
export function readAutomation(v: unknown): Automation {
  if (!object(v) || typeof v.id !== 'string' || typeof v.name !== 'string' || !Object.prototype.hasOwnProperty.call(automationTriggers, String(v.trigger)) || !Number.isSafeInteger(v.version) || Number(v.version) < 1
    || typeof v.enabled !== 'boolean' || typeof v.includeAdmins !== 'boolean' || !['DRY_RUN', 'LIVE'].includes(String(v.mode)) || typeof v.portalOrigin !== 'string' || typeof v.template !== 'string' || !Number.isSafeInteger(v.delayMinutes)
    || v.uploadScope != null && !['ORDER', 'SUB_ITEM'].includes(String(v.uploadScope))
    || !strings(v.categoryCodes) || !strings(v.destinationIds) || !strings(v.recipientRoles) || !Array.isArray(v.schoolIds) || v.schoolIds.some(x => !Number.isSafeInteger(x) || x <= 0)
    || typeof v.createdAt !== 'string' || !Number.isFinite(Date.parse(v.createdAt)) || typeof v.updatedAt !== 'string' || !Number.isFinite(Date.parse(v.updatedAt))) throw new Error('Unable to read automation');
  return { ...v, uploadScope: v.trigger === 'OPERATIONS_IMAGE_UPLOADED' ? v.uploadScope ?? 'ORDER' : null } as unknown as Automation;
}
export const automations = {
  async list(): Promise<Automation[]> { const { data } = await api.get(base);if (!Array.isArray(data)) throw new Error('Unable to read automations');return data.map(readAutomation); },
  async save(id: string | null, body: AutomationChange): Promise<Automation> { const { data } = id ? await api.put(`${base}/${encodeURIComponent(id)}`, body) : await api.post(base, body);return readAutomation(data); },
  async preview(rule: AutomationChange, orderId: string): Promise<AutomationPreview> {
    const { data } = await api.post(`${base}/preview`, { rule, orderId });
    if (!object(data) || typeof data.text !== 'string' || !Array.isArray(data.recipients) || data.recipients.some(r => !object(r) || typeof r.key !== 'string' || typeof r.label !== 'string' || typeof r.eligible !== 'boolean') || typeof data.dueAt !== 'string' || !Number.isFinite(Date.parse(data.dueAt)) || typeof data.trackingBoundary !== 'string') throw new Error('Unable to read preview');
    return data as unknown as AutomationPreview;
  },
  async history(id: string): Promise<AutomationHistory> {
    const { data } = await api.get(`${base}/${encodeURIComponent(id)}/history`);
    if (!object(data) || !Array.isArray(data.versions) || !Array.isArray(data.occurrences) || data.occurrences.some(o => !object(o) || typeof o.id !== 'string' || typeof o.orderId !== 'string' || typeof o.state !== 'string' || !Array.isArray(o.messages))) throw new Error('Unable to read history');
    return { versions: data.versions.map(readAutomation), occurrences: data.occurrences as AutomationOccurrence[] };
  },
};
