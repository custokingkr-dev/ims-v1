import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import api from '../../services/api';
import { OwnWhatsappContactAction } from './StaffWhatsappContacts';
import { OperationalWhatsappSettingsPanel } from './OperationalWhatsappSettingsPanel';
import { OrderWhatsappPanel } from './OrderWhatsappPanel';

const auth = vi.hoisted(() => ({ role: 'OPERATIONS', permissions: [] as string[] }));
vi.mock('../../contexts/AuthContext', () => ({ useAuth: () => ({ user: { userId: 7, role: auth.role, permissions: auth.permissions } }) }));
vi.mock('../../services/api', () => ({ default: { get: vi.fn(), put: vi.fn(), post: vi.fn() } }));
const contact = { userId: 7, fullName: 'Operator Seven', role: 'OPERATIONS', phone: null, enabled: false, version: 0, consentedAt: null };
const settings = { mode: 'DISABLED', dailyAttemptLimit: 100, monthlyBudgetInr: 100, version: 2, liveSince: null, estimatedUnitFeeInr: .115,
  readiness: ['TEMPLATE_NOT_APPROVED'], attemptsToday: 0, estimatedReservedThisMonthInr: 0, liveAdmission: false, lastProviderFailure: null };
const consent = { enabled: false, phone: '+919876543210', version: 0, consentedAt: null, canEdit: true };
const event = { eventId: 'event-one', orderId: 'CK-1', stepOrder: 1, stepTitle: 'Planning', stepVersion: 2, oldDate: '2026-12-15', newDate: '2026-12-18',
  occurredAt: new Date().toISOString(), handoffStatus: 'RELAYED', handoffReason: null,
  delivery: { eventId: 'event-one', orderId: 'CK-1', recordedMode: 'LIVE', status: 'UNKNOWN', recipients: [
    { key: 'SCHOOL', role: 'SCHOOL', state: 'UNKNOWN', maskedPhone: '••••3210', reason: 'SUBMISSION_UNCERTAIN', attempts: 1, updatedAt: new Date().toISOString() }] } };
beforeEach(() => { vi.clearAllMocks();auth.role = 'OPERATIONS';auth.permissions = [];
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('whatsapp-contact') ? contact : String(path).endsWith('/settings') ? settings : String(path).endsWith('/whatsapp-consent') ? consent : String(path).endsWith('whatsapp-contacts') ? [contact] : [] }));
});
afterEach(cleanup);
it('shows the active opted-in Operator Superadmin count separately from blocked history', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions = ['notification:read'];
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/summary') ? { activeOptedInOperatorSuperadminCount: 3 } : settings }));
  render(<OperationalWhatsappSettingsPanel />);
  expect(await screen.findByText('Active opted-in Operator Superadmins: 3')).toBeInTheDocument();
  expect(screen.getByText(/Missing consent and inactive accounts are excluded/i)).toBeInTheDocument();
});
it('shows malformed history as unavailable instead of an empty history or broken screen', async () => {
  vi.mocked(api.get).mockResolvedValue({ data: {} });
  render(<OrderWhatsappPanel orderId="CK-1" canEdit={true} contactRevision="one" />);
  expect(await screen.findByText('Unable to load date-alert history.')).toBeInTheDocument();
  expect(screen.queryByText('No displayed-date changes recorded.')).toBeNull();
});
it('lets an item-only Operator explicitly opt in without extra workspace grants', async () => {
  vi.mocked(api.put).mockResolvedValue({ data: { ...contact, phone: '+919876543210', enabled: true, version: 1 } });
  render(<OwnWhatsappContactAction />);fireEvent.click(screen.getByRole('button', { name: 'My WhatsApp' }));
  const dialog = await screen.findByRole('dialog', { name: 'My WhatsApp contact' });
  fireEvent.change(await within(dialog).findByLabelText('WhatsApp number'), { target: { value: '+919876543210' } });
  fireEvent.click(within(dialog).getByLabelText('Receive order date alerts'));
  fireEvent.click(within(dialog).getByRole('button', { name: 'Save contact' }));
  expect(api.put).not.toHaveBeenCalled();expect(within(dialog).getByRole('alert')).toHaveTextContent('consent');
  fireEvent.click(within(dialog).getByLabelText('I confirm consent for this number to receive order date alerts.'));
  fireEvent.click(within(dialog).getByRole('button', { name: 'Save contact' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/users/me/whatsapp-contact', { phone: '+919876543210', enabled: true, expectedVersion: 0, consentConfirmed: true }));
});
it.each(['SUPERADMIN', 'ADMIN', 'TEACHER'])('hides staff preferences from primary role %s', role => {
  auth.role = role;render(<OwnWhatsappContactAction />);expect(screen.queryByRole('button')).toBeNull();expect(api.get).not.toHaveBeenCalled();
});
it('rereads a conflicting contact and clears the consent attestation', async () => {
  vi.mocked(api.put).mockRejectedValue({ response: { status: 409 } });
  vi.mocked(api.get).mockResolvedValueOnce({ data: contact }).mockResolvedValueOnce({ data: { ...contact, version: 3, phone: '+919999999999' } });
  render(<OwnWhatsappContactAction />);fireEvent.click(screen.getByRole('button', { name: 'My WhatsApp' }));
  fireEvent.click(await screen.findByLabelText('I confirm consent for this number to receive order date alerts.'));
  fireEvent.click(screen.getByRole('button', { name: 'Save contact' }));
  await waitFor(() => expect(screen.getByLabelText('WhatsApp number')).toHaveValue('+919999999999'));
  expect(screen.getByLabelText('I confirm consent for this number to receive order date alerts.')).not.toBeChecked();expect(api.put).toHaveBeenCalledTimes(1);
  expect(screen.getByRole('alert')).toHaveTextContent('changed');
});
it('denies settings to Superadmin even with legacy notification permissions', () => {
  auth.role = 'SUPERADMIN';auth.permissions = ['notification:read', 'notification:send', 'user:read'];
  render(<OperationalWhatsappSettingsPanel />);expect(api.get).not.toHaveBeenCalled();expect(screen.queryByText('Delivery mode')).toBeNull();
});
it('shows setup gaps and estimates without offering live mode or staff edits without their grants', async () => {
  auth.role = 'OPERATOR_SUPERADMIN';auth.permissions = ['notification:read', 'notification:send'];render(<OperationalWhatsappSettingsPanel />);
  expect(await screen.findByText(/Template not approved/i)).toBeInTheDocument();
  expect(screen.getByRole('option', { name: 'Live' })).toBeDisabled();expect(screen.getByText(/Estimated Meta fees/i)).toBeInTheDocument();
  expect(api.get).not.toHaveBeenCalledWith('/users/whatsapp-contacts', expect.anything());
});
it('shows uncertain submission without a retry or delivered claim', async () => {
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/whatsapp-consent') ? consent : [event] }));
  render(<OrderWhatsappPanel orderId="CK-1" canEdit={true} contactRevision="one" />);
  expect(await screen.findByText('Submission uncertain')).toBeInTheDocument();expect(screen.queryByRole('button', { name: 'Retry eligible recipients' })).toBeNull();
  expect(screen.queryByText('Delivered')).toBeNull();expect(screen.getByText('••••3210')).toBeInTheDocument();
});
it('keeps dry-run history non-retryable even if recipients are blocked', async () => {
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/whatsapp-consent') ? consent : [{ ...event, delivery: { ...event.delivery, recordedMode: 'DRY_RUN', status: 'BLOCKED', recipients: [{ ...event.delivery.recipients[0], state: 'BLOCKED', attempts: 0, reason: 'CONSENT_MISSING' }] } }] }));
  render(<OrderWhatsappPanel orderId="CK-1" canEdit={true} contactRevision="one" />);
  expect(await screen.findByText('Recorded in dry run')).toBeInTheDocument();expect(screen.queryByRole('button', { name: 'Retry eligible recipients' })).toBeNull();
});
it('uses the saved school number/version and explicit consent', async () => {
  vi.mocked(api.put).mockResolvedValue({ data: { ...consent, enabled: true, version: 1 } });
  render(<OrderWhatsappPanel orderId="CK-1" canEdit={true} contactRevision="one" />);
  fireEvent.click(await screen.findByLabelText('School contact receives date alerts'));
  fireEvent.click(screen.getByLabelText('The school contact consented to WhatsApp date alerts for this number.'));
  fireEvent.click(screen.getByRole('button', { name: 'Save school consent' }));
  await waitFor(() => expect(api.put).toHaveBeenCalledWith('/workflows/item-orders/CK-1/whatsapp-consent', { enabled: true, expectedPhone: '+919876543210', expectedVersion: 0, consentConfirmed: true }));
});
it('isolates late history responses when the open order changes', async () => {
  let finish!: (value: unknown) => void;
  vi.mocked(api.get).mockImplementation(async path => {
    if (String(path).includes('CK-1/whatsapp-alerts')) return new Promise(resolve => { finish = resolve; });
    return { data: String(path).endsWith('whatsapp-consent') ? consent : [] };
  });
  const ui = render(<OrderWhatsappPanel orderId="CK-1" canEdit={true} contactRevision="one" />);
  await waitFor(() => expect(finish).toBeTypeOf('function'));
  ui.rerender(<OrderWhatsappPanel orderId="CK-2" canEdit={true} contactRevision="two" />);
  await screen.findByText('No displayed-date changes recorded.');
  await act(async () => finish({ data: [event] }));expect(screen.queryByText('Planning')).toBeNull();
});
it('distinguishes an unavailable status owner from an empty event history', async () => {
  vi.mocked(api.get).mockImplementation(async path => ({ data: String(path).endsWith('/whatsapp-consent') ? consent : [{ ...event, handoffReason: 'STATUS_UNAVAILABLE', delivery: null }] }));
  render(<OrderWhatsappPanel orderId="CK-1" canEdit={false} contactRevision="one" />);
  expect(await screen.findByText('Delivery status unavailable')).toBeInTheDocument();expect(screen.queryByText('No displayed-date changes recorded.')).toBeNull();
});
