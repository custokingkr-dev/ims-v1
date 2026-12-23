import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import api from '../../services/api';
import { TelegramPanel } from './TelegramPanel';
import type { TelegramMessage, TelegramSettings } from '../../generated/telegramClient';
import { indiaInput } from './time';

const auth = vi.hoisted(() => ({ userId: 77, fullName: 'Ravi Operator', role: 'OPERATIONS', permissions: ['telegram:read', 'telegram:send'] }));
vi.mock('../../contexts/AuthContext', () => ({ useAuth: () => ({ user: auth }) }));
vi.mock('../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: (code: string) => auth.permissions.includes(code) }) }));
vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));

const settings: TelegramSettings = { mode: 'DRY_RUN', dailyLimit: 100, version: 2, username: 'CustokingOpsBot', configured: true, verified: true, liveAdmission: false, setupAvailable: true, readiness: ['Live sending is disabled in deployment settings'], lastFailure: null };
const destination = { id: '00000000-0000-0000-0000-000000000001', kind: 'GROUP', bindingType: 'GROUP', subjectId: null, label: 'Factory group', chatTitle: 'Factory team', schoolId: null, vendorId: null, active: true, version: 0, grantedUserIds: [] };
const message = (state: TelegramMessage['state'] = 'QUEUED'): TelegramMessage => ({ id: '00000000-0000-0000-0000-000000000002', sequence: 1, actorId: 77, destinationId: destination.id, text: 'Please confirm tomorrow’s dispatch.', dueAt: new Date().toISOString(), state, mode: 'DRY_RUN', eventId: null, orderId: null, version: 0, attempts: 0, reason: null, telegramMessageId: null, createdAt: new Date().toISOString() });
let initialMessages: ReturnType<typeof message>[];
let currentSettings: typeof settings;

beforeEach(() => {
  vi.clearAllMocks();sessionStorage.clear();auth.role = 'OPERATIONS';auth.permissions = ['telegram:read', 'telegram:send'];initialMessages = [];currentSettings = { ...settings };
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/settings') ? currentSettings : String(path).endsWith('/destinations') ? [destination] : String(path).endsWith('/messages') ? initialMessages : [] }));
});
afterEach(cleanup);

async function compose() {
  render(<TelegramPanel />);
  fireEvent.change(await screen.findByLabelText('Recipient'), { target: { value: destination.id } });
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'Please confirm tomorrow’s dispatch.' } });
}

it.each(['SUPERADMIN', 'ADMIN', 'TEACHER'])('rejects global Telegram for %s even with forged capabilities', role => {
  auth.role = role;auth.permissions.push('telegram:manage');render(<TelegramPanel />);expect(api.get).not.toHaveBeenCalled();expect(screen.queryByRole('heading', { name: 'Telegram' })).toBeNull();
});
it('lets Operator Superadmin securely enter a write-only bot token', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions.push('telegram:manage');currentSettings = { ...settings, mode: 'DISABLED', username: null, configured: false, verified: false };
  render(<TelegramPanel />);expect(await screen.findByRole('heading', { name: 'Set up the company bot' })).toBeInTheDocument();
  expect(screen.getByRole('link', { name: /BotFather/ })).toHaveAttribute('href', 'https://t.me/BotFather');
  expect(screen.getByRole('button', { name: 'Verify bot' })).toBeDisabled();expect(screen.getByRole('option', { name: 'Live' })).toBeDisabled();
  expect(screen.getByLabelText('Bot token')).toHaveAttribute('type', 'password');expect(screen.getByLabelText('Bot token')).toHaveAttribute('autocomplete', 'new-password');expect(api.post).not.toHaveBeenCalled();
});
it('clears the token before secure submission and never persists or displays it', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions.push('telegram:manage');currentSettings = { ...settings, mode: 'DISABLED', username: null, configured: false, verified: false };
  let finish!: (value: { data: TelegramSettings }) => void;vi.mocked(api.put).mockImplementationOnce(() => new Promise(resolve => {finish = resolve;}));
  render(<TelegramPanel />);const input = await screen.findByLabelText('Bot token');const token = '123456:' + 'a'.repeat(35);fireEvent.change(input, { target: { value: token } });fireEvent.click(screen.getByRole('button', { name: 'Connect bot' }));
  expect(input).toHaveValue('');expect(input).toBeDisabled();expect(sessionStorage.length).toBe(0);expect(document.body.textContent).not.toContain(token);expect(api.put).toHaveBeenCalledWith('/notifications/telegram/bot', { token, expectedVersion: settings.version });
  finish({ data: { ...settings, mode: 'DISABLED', version: 3 } });expect(await screen.findByText(/Bot verified and connected/)).toBeInTheDocument();expect(screen.getByLabelText('Delivery mode')).toHaveValue('DISABLED');expect(api.put).toHaveBeenCalledTimes(1);
});
it('requires a fresh review after a lost setup response without displaying sensitive error bodies', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions.push('telegram:manage');currentSettings = { ...settings, mode: 'DISABLED', username: null, configured: false, verified: false };
  const token = '123456:' + 'a'.repeat(35);vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 503, data: { message: token } } });render(<TelegramPanel />);
  fireEvent.change(await screen.findByLabelText('Bot token'), { target: { value: token } });fireEvent.click(screen.getByRole('button', { name: 'Connect bot' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(/may have saved/);expect(document.body.textContent).not.toContain(token);expect(screen.getByLabelText('Bot token')).toHaveValue('');expect(screen.getByLabelText('Bot token')).toBeDisabled();expect(api.put).toHaveBeenCalledTimes(1);
  currentSettings = { ...settings, mode: 'DISABLED', version: 3 };fireEvent.click(screen.getByRole('button', { name: 'Refresh bot setup' }));expect(await screen.findByText(/Current bot setup refreshed/)).toBeInTheDocument();expect(screen.getByLabelText('Bot token')).not.toBeDisabled();expect(screen.getByRole('button', { name: 'Replace bot' })).toBeDisabled();expect(api.put).toHaveBeenCalledTimes(1);
});
it('keeps bot setup unavailable to ordinary Operators even with a forged manage permission', async () => {
  auth.permissions.push('telegram:manage');render(<TelegramPanel />);await screen.findByLabelText('Recipient');expect(screen.queryByRole('button', { name: 'Bot setup' })).toBeNull();expect(screen.queryByLabelText('Bot token')).toBeNull();
});
it('queues an explicit dry run with one stable request UUID and no delivered claim', async () => {
  vi.mocked(api.post).mockResolvedValue({ data: message() });await compose();fireEvent.click(screen.getByRole('button', { name: 'Queue dry run' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledTimes(1));
  const [path, body] = vi.mocked(api.post).mock.calls[0];expect(path).toBe('/notifications/telegram/messages');
  expect(body).toMatchObject({ destinationId: destination.id, text: 'Please confirm tomorrow’s dispatch.', dueAt: null, draft: false, expectedVersion: null });
  expect((body as { requestId: string }).requestId).toMatch(/^[0-9a-f-]{36}$/i);expect(screen.queryByText('Delivered')).toBeNull();
});
it('uses the selected India time when scheduling and explains the late window', async () => {
  vi.mocked(api.post).mockResolvedValue({ data: message('SCHEDULED') });await compose();fireEvent.click(screen.getByLabelText('Schedule for later'));
  const local = indiaInput(new Date(Date.now() + 3600000).toISOString());fireEvent.change(screen.getByLabelText('Send at (India time)'), { target: { value: local } });
  fireEvent.click(screen.getByRole('button', { name: 'Queue dry run' }));await waitFor(() => expect(api.post).toHaveBeenCalledTimes(1));
  expect((vi.mocked(api.post).mock.calls[0][1] as { dueAt: string }).dueAt).toBe(new Date(local + ':00+05:30').toISOString());
  expect(screen.getByText(/15 minutes late/)).toBeInTheDocument();
});
it('retains an uncertain create payload and retries the exact request after remount', async () => {
  vi.mocked(api.post).mockRejectedValueOnce(new Error('connection lost')).mockResolvedValueOnce({ data: message() });await compose();
  fireEvent.click(screen.getByRole('button', { name: 'Queue dry run' }));expect(await screen.findByRole('button', { name: 'Retry pending request' })).toBeInTheDocument();
  expect(screen.getByLabelText('Message')).toBeDisabled();const original = vi.mocked(api.post).mock.calls[0][1];
  cleanup();render(<TelegramPanel />);fireEvent.click(await screen.findByRole('button', { name: 'Retry pending request' }));
  await waitFor(() => expect(api.post).toHaveBeenCalledTimes(2));expect(vi.mocked(api.post).mock.calls[1][1]).toEqual(original);
});
it('does not offer a delivery retry for unknown provider acceptance', async () => {
  initialMessages = [{ ...message('UNKNOWN'), mode: 'LIVE', reason: 'SUBMISSION_UNCONFIRMED', attempts: 1 }];render(<TelegramPanel />);
  expect(await screen.findByText('Needs review')).toBeInTheDocument();expect(screen.getByText(/may already have been accepted/i)).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /retry delivery/i })).toBeNull();expect(screen.queryByText('Delivered')).toBeNull();
});
it('rereads a cancel conflict without repeating a write or claiming cancellation', async () => {
  initialMessages = [message()];vi.mocked(api.post).mockRejectedValue({ response: { status: 409 } });
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/settings') ? settings : String(path).endsWith('/destinations') ? [destination] : String(path).endsWith('/messages') ? initialMessages : { ...message('SENT'), version: 3, telegramMessageId: 17 } }));
  render(<TelegramPanel />);fireEvent.click(await screen.findByRole('button', { name: 'Cancel message to Factory group' }));
  expect(await screen.findByText('Sent to Telegram')).toBeInTheDocument();expect(api.post).toHaveBeenCalledTimes(1);expect(screen.getByRole('alert')).toHaveTextContent(/changed|review/i);
});
it('enrolls only the current Operator identity through a one-use Start invitation', async () => {
  vi.mocked(api.post).mockResolvedValue({ data: { url: 'https://t.me/CustokingOpsBot?start=' + 'a'.repeat(32), expiresAt: new Date(Date.now() + 1800000).toISOString(), kind: 'PERSON', label: 'My Telegram' } });
  render(<TelegramPanel />);fireEvent.click(await screen.findByRole('button', { name: 'Connect my Telegram' }));
  expect(await screen.findByRole('link', { name: 'Open Telegram and press Start' })).toHaveAttribute('href', expect.stringContaining('https://t.me/CustokingOpsBot?start='));
  expect(api.post).toHaveBeenCalledWith('/notifications/telegram/invitations', expect.objectContaining({ kind: 'PERSON', bindingType: 'STAFF', subjectId: 77, subjectRole: 'OPERATIONS', schoolId: null, vendorId: null }));
});
it('shows malformed history as unavailable rather than empty', async () => {
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/settings') ? settings : String(path).endsWith('/destinations') ? [destination] : {} }));
  render(<TelegramPanel />);expect(await screen.findByText(/Unable to load Telegram workspace/)).toBeInTheDocument();expect(screen.queryByText('No messages yet')).toBeNull();
});
it('edits a draft using its current version without creating another request', async () => {
  initialMessages = [message('DRAFT')];vi.mocked(api.put).mockResolvedValue({ data: { ...message('DRAFT'), text: 'Reviewed update', version: 1 } });render(<TelegramPanel />);
  fireEvent.click(await screen.findByRole('button', { name: 'Edit message to Factory group' }));const dialog = screen.getByRole('dialog', { name: 'Edit message' });
  fireEvent.change(within(dialog).getByLabelText('Message'), { target: { value: 'Reviewed update' } });fireEvent.click(within(dialog).getByRole('button', { name: 'Save draft' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/notifications/telegram/messages/' + message().id, expect.objectContaining({ expectedVersion: 0, text: 'Reviewed update', draft: true, requestId: null })));
  expect(api.post).not.toHaveBeenCalled();
});
it('lets Operator Superadmin grant a named Operator destination access with the current version', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions.push('telegram:manage', 'user:read', 'school:read');
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/settings') ? settings : String(path).endsWith('/destinations') ? [destination] : String(path).endsWith('/users') ? [{ id: 77, fullName: 'Ravi Operator', email: 'ravi@example.invalid' }] : [] }));
  vi.mocked(api.put).mockResolvedValue({ data: { ...destination, grantedUserIds: [77], version: 1 } });render(<TelegramPanel />);
  fireEvent.click(await screen.findByRole('button', { name: 'Destinations' }));fireEvent.click(screen.getByRole('button', { name: 'Edit destination Factory group' }));
  fireEvent.click(await screen.findByRole('checkbox', { name: /Ravi Operator/ }));fireEvent.click(screen.getByRole('button', { name: 'Save destination' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/notifications/telegram/destinations/' + destination.id, expect.objectContaining({ expectedVersion: 0, grantedUserIds: [77] })));
});
it('unlocks a first definitively rejected create so its time and content can be corrected', async () => {
  vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 400, data: { message: 'Schedule is in the past' } } }).mockResolvedValueOnce({ data: message() });await compose();
  fireEvent.click(screen.getByRole('button', { name: 'Queue dry run' }));await waitFor(() => expect(screen.getByLabelText('Message')).not.toBeDisabled());expect(screen.queryByRole('button', { name: 'Retry pending request' })).toBeNull();
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'Corrected update' } });fireEvent.click(screen.getByRole('button', { name: 'Queue dry run' }));await waitFor(() => expect(api.post).toHaveBeenCalledTimes(2));
  const [first, second] = vi.mocked(api.post).mock.calls.map(call => call[1] as { requestId: string });expect(first.requestId).not.toBe(second.requestId);
});
it('keeps an earlier uncertain request locked when its retry later loses permission', async () => {
  vi.mocked(api.post).mockRejectedValueOnce(new Error('lost response')).mockRejectedValueOnce({ response: { status: 403 } });await compose();fireEvent.click(screen.getByRole('button', { name: 'Queue dry run' }));
  const retry = await screen.findByRole('button', { name: 'Retry pending request' });await waitFor(() => expect(retry).not.toBeDisabled());fireEvent.click(retry);await waitFor(() => expect(api.post).toHaveBeenCalledTimes(2));expect(screen.getByLabelText('Message')).toBeDisabled();
  expect(vi.mocked(api.post).mock.calls[1][1]).toEqual(vi.mocked(api.post).mock.calls[0][1]);
});
it('shows a school contact’s enrolled school as fixed and requires a new invitation to reassign it', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions.push('telegram:manage', 'school:read');const schoolContact = { ...destination, kind: 'PERSON', bindingType: 'SCHOOL', subjectId: 7, schoolId: 7, label: 'School A contact' };
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/settings') ? settings : String(path).endsWith('/destinations') ? [schoolContact] : String(path).endsWith('/sa/schools') ? [{ id: 7, name: 'School A' }, { id: 8, name: 'School B' }] : [] }));render(<TelegramPanel />);
  fireEvent.click(await screen.findByRole('button', { name: 'Destinations' }));fireEvent.click(screen.getByRole('button', { name: 'Edit destination School A contact' }));const dialog = screen.getByRole('dialog');
  expect(await within(dialog).findByDisplayValue('School A')).toHaveAttribute('readonly');expect(within(dialog).queryByLabelText('School (optional)')).toBeNull();expect(within(dialog).getByText('Use a new invitation to change the enrolled school.')).toBeInTheDocument();
});
