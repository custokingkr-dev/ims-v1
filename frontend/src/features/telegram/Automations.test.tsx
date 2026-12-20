import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import api from '../../services/api';
import { Automations } from './Automations';
import { TelegramPanel } from './TelegramPanel';
import type { Automation, AutomationChange } from './automationApi';
import type { TelegramSettings } from '../../generated/telegramClient';

const auth = vi.hoisted(() => ({ userId: 99, role: 'OPERATOR_SUPERADMIN', permissions: ['telegram:read', 'telegram:manage'] }));
vi.mock('../../contexts/AuthContext', () => ({ useAuth: () => ({ user: auth }) }));
vi.mock('../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: (p: string) => auth.permissions.includes(p) }) }));
vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));
const settings: TelegramSettings = { mode: 'DRY_RUN', dailyLimit: 100, version: 2, username: 'CustokingOpsBot', configured: true, verified: true, liveAdmission: false, setupAvailable: true, readiness: [], lastFailure: null };
const destination = { id: '00000000-0000-0000-0000-000000000001', kind: 'GROUP' as const, bindingType: 'GROUP' as const, subjectId: null, label: 'Factory group', chatTitle: 'Factory team', schoolId: null, vendorId: null, active: true, version: 0, grantedUserIds: [] };
const rule: Automation = { id: '00000000-0000-0000-0000-000000000002', version: 2, name: 'Fourth image', trigger: 'OPERATIONS_IMAGE_UPLOADED', nthUpload: 4, uploadScope: 'SUB_ITEM', includeAdmins: false, categoryCodes: [], schoolIds: [], destinationIds: [destination.id], recipientRoles: ['OPERATOR'], portalOrigin: 'https://ims.example.test', template: '{school_name}: {order_number} upload {upload_number}. {order_link}', delayMinutes: 0, enabled: true, mode: 'DRY_RUN', createdAt: '2026-12-15T05:00:00Z', updatedAt: '2026-12-15T06:00:00Z' };
beforeEach(() => {vi.clearAllMocks();auth.role = 'OPERATOR_SUPERADMIN';auth.permissions = ['telegram:read', 'telegram:manage'];vi.mocked(api.get).mockResolvedValue({ data: [] });});
afterEach(cleanup);
async function create() {render(<Automations settings={settings} destinations={[destination]} />);fireEvent.click(await screen.findByRole('button', { name: 'Create automation' }));fireEvent.change(screen.getByLabelText('Automation name'), { target: { value: 'Fourth image' } });}
it('creates disabled DRY_RUN with ordinal4 and an absolute portal origin without sending', async () => {
  vi.mocked(api.post).mockResolvedValue({ data: { ...rule, enabled: false, version: 1 } });await create();
  expect(screen.getByLabelText('Upload number')).toHaveValue(4);expect(screen.getByLabelText('Count images')).toHaveValue('SUB_ITEM');expect(screen.getByLabelText('Enable for future occurrences')).toBeDisabled();expect(screen.getByLabelText('Automation mode')).toHaveValue('DRY_RUN');expect(screen.getByRole('option', { name: 'Live' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: 'Save disabled automation' }));await waitFor(() => expect(api.post).toHaveBeenCalledTimes(1));
  const [path, body] = vi.mocked(api.post).mock.calls[0];expect(path).toBe('/notifications/telegram/automations');expect(body).toMatchObject({ name: 'Fourth image', enabled: false, mode: 'DRY_RUN', nthUpload: 4, uploadScope: 'SUB_ITEM', includeAdmins: false, recipientRoles: ['OPERATOR'], portalOrigin: window.location.origin });expect((body as AutomationChange).requestId).toMatch(/^[0-9a-f-]{36}$/);expect(api.put).not.toHaveBeenCalled();
});
it.each([
  ['a new rule', false, { mode: 'LIVE' }, 'To choose Live: save this automation first.'],
  ['a new rule while delivery is Dry run', false, { mode: 'DRY_RUN' }, 'To choose Live: save this automation first, then set Delivery mode to Live in Bot setup.'],
  ['a saved rule while delivery is Dry run', true, { mode: 'DRY_RUN' }, 'To choose Live: set Delivery mode to Live in Bot setup.'],
  ['a saved rule without a verified bot', true, { mode: 'DISABLED', verified: false }, 'To choose Live: verify the bot and set Delivery mode to Live in Bot setup.'],
  ['a site that does not admit Live', true, { mode: 'DRY_RUN', liveAdmission: false }, 'Live sending is switched off for this site, so automations can only use Dry run.'],
  ['a saved rule once Live is available', true, { mode: 'LIVE' }, null],
] as const)('says why Live cannot be chosen for %s', async (_case, saved, change, hint) => {
  vi.mocked(api.get).mockResolvedValue({ data: [{ ...rule, enabled: false, mode: 'DRY_RUN' }] });
  render(<Automations settings={{ ...settings, liveAdmission: true, ...change }} destinations={[destination]} />);
  fireEvent.click(await screen.findByRole('button', { name: saved ? 'Edit Fourth image' : 'Create automation' }));
  const live = screen.getByRole('option', { name: 'Live' });
  if (hint) {expect(live).toBeDisabled();expect(screen.getByText(hint)).toBeInTheDocument();}
  else {expect(live).toBeEnabled();expect(screen.queryByText(/To choose Live|Live sending is switched off/)).toBeNull();}
});
it('previews current eligible recipients and plain text through the preview endpoint only', async () => {
  vi.mocked(api.post).mockResolvedValue({ data: { text: 'School: FLX-1 upload4. https://ims.example.test/dashboard?panel=nb-work&order=ORDER-1', recipients: [{ key: 'OPERATOR:77', label: 'Assigned Operator', eligible: true, reason: null }, { key: 'SCHOOL', label: 'School', eligible: false, reason: 'NOT_ENROLLED_AT_OCCURRENCE' }], dueAt: '2026-12-15T06:00:00Z', trackingBoundary: 'Historical files are not counted. Preview never sends.' } });await create();
  fireEvent.change(screen.getByLabelText('Preview order ID'), { target: { value: 'ORDER-1' } });fireEvent.click(screen.getByRole('button', { name: 'Preview recipients and message' }));
  const preview = await screen.findByLabelText('Automation preview');expect(preview).toHaveTextContent('Eligible now');expect(preview).toHaveTextContent('Not enrolled at occurrence');expect(preview).toHaveTextContent('Historical files are not counted');expect(api.post).toHaveBeenCalledWith('/notifications/telegram/automations/preview', expect.objectContaining({ orderId: 'ORDER-1' }));expect(api.post).toHaveBeenCalledTimes(1);
});
it('retains the exact stable create request after an uncertain save', async () => {
  vi.mocked(api.post).mockRejectedValueOnce(new Error('lost response')).mockResolvedValueOnce({ data: { ...rule, enabled: false, version: 1 } });await create();fireEvent.click(screen.getByRole('button', { name: 'Save disabled automation' }));expect(await screen.findByRole('alert')).toHaveTextContent('may have completed');expect(screen.getByLabelText('Automation name')).toBeDisabled();
  const pending = vi.mocked(api.post).mock.calls[0][1];fireEvent.click(screen.getByRole('button', { name: 'Retry pending save' }));await waitFor(() => expect(api.post).toHaveBeenCalledTimes(2));expect(vi.mocked(api.post).mock.calls[1][1]).toEqual(pending);
});
it('configures labeled category and authorized school choices', async () => {
  auth.permissions.push('school:read');vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/categories') ? [{ code: 'FLEX', label: 'Flex banners', active: true }] : String(path).endsWith('/sa/schools') ? [{ id: 12, name: 'Springfield School', city: 'Pune' }] : [] }));vi.mocked(api.post).mockResolvedValue({ data: { ...rule, enabled: false, version: 1 } });await create();
  fireEvent.click(await screen.findByLabelText('Flex banners'));fireEvent.click(await screen.findByLabelText('Springfield School · Pune'));fireEvent.click(screen.getByRole('button', { name: 'Save disabled automation' }));await waitFor(() => expect(api.post).toHaveBeenCalledTimes(1));expect(vi.mocked(api.post).mock.calls[0][1]).toMatchObject({ categoryCodes: ['FLEX'], schoolIds: [12] });expect(screen.queryByLabelText('School IDs')).toBeNull();
});
it('retains advanced filters with a clear directory-permission reason', async () => {
  await create();expect(await screen.findByText(/School directory access requires school:read/)).toBeInTheDocument();expect(screen.getByLabelText('School IDs')).toBeInTheDocument();expect(vi.mocked(api.get).mock.calls.some(([path]) => String(path).endsWith('/sa/schools'))).toBe(false);
});
it('uses expectedVersion and requires a fresh review on a stale edit', async () => {
  vi.mocked(api.get).mockResolvedValue({ data: [rule] });vi.mocked(api.put).mockRejectedValue({ response: { status: 409 } });render(<Automations settings={settings} destinations={[destination]} />);fireEvent.click(await screen.findByRole('button', { name: 'Edit Fourth image' }));fireEvent.click(screen.getByLabelText('Enable for future occurrences'));fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Automation changed');expect(api.put).toHaveBeenCalledWith(`/notifications/telegram/automations/${rule.id}`, expect.objectContaining({ expectedVersion: 2, enabled: false }));expect((vi.mocked(api.put).mock.calls[0][1] as Record<string, unknown>).id).toBeUndefined();expect(screen.queryByRole('button', { name: 'Retry pending save' })).toBeNull();
});
it('keeps a rule saved before the count choice existed order-wide until it is changed', async () => {
  const { uploadScope: _scope, ...older } = rule;vi.mocked(api.get).mockResolvedValue({ data: [older] });vi.mocked(api.put).mockResolvedValue({ data: { ...rule, version: 3 } });
  render(<Automations settings={settings} destinations={[destination]} />);expect(await screen.findByText(/Upload 4 per order/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Edit Fourth image' }));expect(screen.getByLabelText('Count images')).toHaveValue('ORDER');fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledTimes(1));expect(vi.mocked(api.put).mock.calls[0][1]).toMatchObject({ uploadScope: 'ORDER' });
  expect(await screen.findByText(/Upload 4 per Sub Item/)).toBeInTheDocument();fireEvent.click(screen.getByRole('button', { name: 'Edit Fourth image' }));
  fireEvent.change(screen.getByLabelText('Trigger'), { target: { value: 'ORDER_PLACED' } });expect(screen.queryByLabelText('Count images')).toBeNull();fireEvent.click(screen.getByRole('button', { name: 'Save new version' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledTimes(2));expect(vi.mocked(api.put).mock.calls[1][1]).toMatchObject({ trigger: 'ORDER_PLACED', nthUpload: null, uploadScope: null });
});
it('shows immutable versions, due time, rule source and UNKNOWN without a resend action', async () => {
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/history') ? { versions: [rule, { ...rule, version: 1, enabled: false }], occurrences: [{ id: 'work-1', eventId: 'event-1', orderId: 'ORDER-1', trigger: 'OPERATIONS_IMAGE_UPLOADED', ruleVersion: 2, dueAt: '2026-12-15T06:00:00Z', state: 'PREPARED', reason: null, messages: [{ id: 'm-1', destinationId: destination.id, recipientKeys: ['OPERATOR:77'], text: 'Fourth upload', state: 'UNKNOWN', reason: 'SUBMISSION_UNCONFIRMED', attempts: 1 }] }] } : [rule] }));
  render(<Automations settings={settings} destinations={[destination]} />);fireEvent.click(await screen.findByRole('button', { name: 'History for Fourth image' }));const history = await screen.findByLabelText('Automation history');expect(await within(history).findByText('Version 1')).toBeInTheDocument();expect(within(history).getByText('Needs review')).toBeInTheDocument();expect(within(history).getByRole('link', { name: 'Order ORDER-1' })).toBeInTheDocument();expect(within(history).queryByRole('button', { name: /resend/i })).toBeNull();
});
it.each(['OPERATIONS', 'SUPERADMIN'])('does not expose rule management to %s with forged permissions', async role => {
  auth.role = role;vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/settings') ? settings : [] }));render(<TelegramPanel />);if (role === 'OPERATIONS') await screen.findByRole('button', { name: 'Messages' });expect(screen.queryByRole('button', { name: 'Automations / Scheduler' })).toBeNull();expect(vi.mocked(api.get).mock.calls.some(([path]) => String(path).endsWith('/automations'))).toBe(false);
});

it('keeps the rule editable and lets a pending order preview be retried without sending', async () => {
  vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 409, data: { code: 'ORDER_PREVIEW_NOT_READY', message: 'Order data is not ready for preview. New orders may still be syncing. Check the order ID and retry shortly.' } } })
    .mockResolvedValueOnce({ data: { text: 'Ready preview', recipients: [], dueAt: '2026-12-15T06:00:00Z', trackingBoundary: 'Preview never sends.' } });
  await create();fireEvent.change(screen.getByLabelText('Preview order ID'), { target: { value: 'CK-NEW' } });
  fireEvent.click(screen.getByRole('button', { name: 'Preview recipients and message' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('may still be syncing');expect(screen.getByLabelText('Automation name')).toHaveValue('Fourth image');expect(screen.getByLabelText('Automation name')).not.toBeDisabled();expect(api.post).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: 'Preview recipients and message' }));expect(await screen.findByLabelText('Automation preview')).toHaveTextContent('Ready preview');
  expect(api.post).toHaveBeenCalledTimes(2);expect(vi.mocked(api.post).mock.calls.every(([path]) => path === '/notifications/telegram/automations/preview')).toBe(true);expect(api.put).not.toHaveBeenCalled();
});
