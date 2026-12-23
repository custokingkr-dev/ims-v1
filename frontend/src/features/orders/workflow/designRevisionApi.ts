import api from '../../../services/api';
import { getFormOrder } from '../../catalog/api';
import type { DesignFile } from './types';

export interface RevisionOrder {
  orderId: string; version: number; lines: { lineKey: string; lineNo: number }[]; accept: string; maxBytes: number;
}
export interface DesignRevisionWrite {
  requestId: string; expectedVersion: number; replacesAssetId?: number; lineKey?: string;
  assetKind: string; reason: string; file: File;
}
export async function readRevisionOrder(orderId: string, kind = 'DESIGN'): Promise<RevisionOrder> {
  const detail = await getFormOrder(orderId);
  if (detail.order.id !== orderId || !Number.isSafeInteger(detail.version) || detail.version < 0) throw new Error('Refresh the order before changing its designs.');
  const rules = detail.formDefinition.rules.filter(rule => rule.active !== false && ['OFFER_ASSET', 'REQUIRE_ASSET'].includes(rule.ruleType) && rule.params.assetKind === kind);
  const params = rules[0]?.params;
  return { orderId, version: detail.version,
    lines: detail.lines.flatMap((line, index) => line.lineKey ? [{ lineKey: line.lineKey, lineNo: line.lineNo || index + 1 }] : []),
    accept: kind === 'DESIGN_DRAFT' ? '.pdf,.cdr,.png,.jpg,.jpeg,application/pdf,image/png,image/jpeg' : String(params?.accept || 'image/png,image/jpeg,image/webp,application/pdf'),
    maxBytes: kind === 'DESIGN_DRAFT' ? 25 * 1024 * 1024 : Number(params?.maxBytes) || 5 * 1024 * 1024 };
}
export async function saveDesignRevision(orderId: string, change: DesignRevisionWrite, workflowRevision?: string): Promise<DesignFile> {
  const body = new FormData();
  for (const [key, value] of Object.entries(change)) if (value !== undefined) body.append(key, value instanceof File ? value : String(value));
  const response = await api.post<DesignFile>(`/catalog/orders/${encodeURIComponent(orderId)}/design-revisions`, body,
    workflowRevision ? { params: { workflowRevision } } : undefined);
  if (!response.data || !Number.isSafeInteger(response.data.id)) throw new Error('Upload outcome could not be confirmed. Refresh design history before starting another upload.');
  return response.data;
}
