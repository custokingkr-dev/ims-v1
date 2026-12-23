import api from '../../services/api';
import { createTelegramClient, type TelegramDestination, type TelegramInvitation, type TelegramMessage, type TelegramSettings } from '../../generated/telegramClient';
import { createOrderWorkflowClient } from '../../generated/orderWorkflowClient';
export { httpStatus, workflowError } from '../orders/shared/errors';
export const telegram = createTelegramClient(api);
export const telegramOrders = createOrderWorkflowClient(api);
const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value);
const integer = (value: unknown) => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0;
const date = (value: unknown) => typeof value === 'string' && Number.isFinite(Date.parse(value));
const modes = ['DISABLED', 'DRY_RUN', 'LIVE'];
export const stateLabels: Record<string, string> = { DRAFT: 'Draft', SCHEDULED: 'Scheduled', QUEUED: 'Queued', CLAIMED: 'Checking', SUBMITTING: 'Sending', SENT: 'Sent to Telegram', DRY_RUN: 'Dry run', PAUSED: 'Paused', REJECTED: 'Rejected', UNKNOWN: 'Needs review', CANCELLED: 'Cancelled', SUPPRESSED: 'Suppressed', PREPARED: 'Recipients prepared', NOT_RECORDED: 'No Telegram record' };
const unreadable = () => new Error('Unable to read the Telegram response');
export function readSettings(value: unknown): TelegramSettings {
  if (!record(value) || !modes.includes(String(value.mode)) || !integer(value.version) || !integer(value.dailyLimit)
    || typeof value.configured !== 'boolean' || typeof value.verified !== 'boolean' || typeof value.liveAdmission !== 'boolean' || typeof value.setupAvailable !== 'boolean'
    || !Array.isArray(value.readiness) || value.readiness.some(v => typeof v !== 'string') || value.username !== null && (typeof value.username !== 'string' || !/^[A-Za-z0-9_]{5,32}$/.test(value.username))) throw unreadable();
  return value as unknown as TelegramSettings;
}
export function readDestinations(value: unknown): TelegramDestination[] {
  if (!Array.isArray(value) || value.some(d => !record(d) || typeof d.id !== 'string' || typeof d.label !== 'string' || typeof d.chatTitle !== 'string'
    || !['GROUP', 'PERSON'].includes(String(d.kind)) || !['GROUP', 'STAFF', 'SCHOOL', 'CONTACT'].includes(String(d.bindingType)) || !integer(d.version) || typeof d.active !== 'boolean'
    || !Array.isArray(d.grantedUserIds) || d.grantedUserIds.some((id: unknown) => !integer(id)))) throw unreadable();
  return value as TelegramDestination[];
}
export function readMessage(value: unknown): TelegramMessage {
  if (!record(value) || typeof value.id !== 'string' || typeof value.destinationId !== 'string' || typeof value.text !== 'string' || !integer(value.version)
    || !integer(value.sequence) || !integer(value.actorId) || !integer(value.attempts) || !date(value.dueAt) || !date(value.createdAt) || !modes.includes(String(value.mode))
    || !Object.prototype.hasOwnProperty.call(stateLabels, String(value.state)) || !('eventId' in value) || !('orderId' in value)) throw unreadable();
  return value as unknown as TelegramMessage;
}
export function readMessages(value: unknown): TelegramMessage[] {
  if (!Array.isArray(value)) throw unreadable();return value.map(readMessage);
}
export function readInvitation(value: unknown, username: string | null): TelegramInvitation {
  if (!record(value) || typeof value.url !== 'string' || !date(value.expiresAt) || !['PERSON', 'GROUP'].includes(String(value.kind))) throw unreadable();
  const url = new URL(value.url);const key = value.kind === 'GROUP' ? 'startgroup' : 'start';
  if (url.protocol !== 'https:' || url.hostname !== 't.me' || url.username || url.password || url.pathname !== `/${username}` || url.hash || [...url.searchParams.keys()].length !== 1 || !/^[A-Za-z0-9_-]{32}$/.test(url.searchParams.get(key) ?? '')) throw unreadable();
  return value as unknown as TelegramInvitation;
}
export const reasonText = (reason: string | null) => reason ? reason.toLowerCase().replace(/_/g, ' ').replace(/^./, c => c.toUpperCase()) : '';
export const mutable = (message: TelegramMessage) => !message.eventId && ['DRAFT', 'QUEUED', 'SCHEDULED', 'CLAIMED', 'PAUSED'].includes(message.state);
