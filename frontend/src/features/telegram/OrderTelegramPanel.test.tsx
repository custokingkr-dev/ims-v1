import { afterEach, expect, it, vi } from 'vitest';
import { act, cleanup, render, screen } from '@testing-library/react';
import api from '../../services/api';
import { OrderTelegramPanel } from './OrderTelegramPanel';
vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));
afterEach(() => {cleanup();vi.clearAllMocks();});
const event = { eventId: '00000000-0000-0000-0000-000000000001', orderId: 'CK-1', stepOrder: 5, stepTitle: 'Planning', stepVersion: 1, oldDate: '2026-12-15', newDate: '2026-12-18', occurredAt: new Date().toISOString(), handoffStatus: 'RELAYED', handoffReason: null, delivery: { eventId: '00000000-0000-0000-0000-000000000001', orderId: 'CK-1', recordedMode: 'LIVE', status: 'PREPARED', reason: null, messages: [{ id: '00000000-0000-0000-0000-000000000002', recipientKeys: ['SCHOOL'], state: 'SENT', reason: null, attempts: 1, updatedAt: new Date().toISOString() }] } };
it('shows accepted order alerts without claiming delivery or reading', async () => {
  vi.mocked(api.get).mockResolvedValue({ data: [event] });render(<OrderTelegramPanel orderId="CK-1" />);
  expect(await screen.findByText('Sent to Telegram')).toBeInTheDocument();expect(screen.getByText('School contact')).toBeInTheDocument();expect(screen.queryByText('Delivered')).toBeNull();expect(screen.queryByRole('button', { name: /retry/i })).toBeNull();
});
it('retains an explicit absence of Telegram evidence for an older date event', async () => {
  vi.mocked(api.get).mockResolvedValue({ data: [{ ...event, delivery: { ...event.delivery, recordedMode: 'NOT_RECORDED', status: 'NOT_RECORDED', reason: 'NO_TELEGRAM_RECORD', messages: [] } }] });
  render(<OrderTelegramPanel orderId="CK-1" />);expect(await screen.findByText('No Telegram record')).toBeInTheDocument();expect(screen.getByText(/2026-12-18/)).toBeInTheDocument();
});
it('does not show malformed history as an empty history', async () => {
  vi.mocked(api.get).mockResolvedValue({ data: {} });render(<OrderTelegramPanel orderId="CK-1" />);expect(await screen.findByText('Unable to load Telegram date-alert history.')).toBeInTheDocument();expect(screen.queryByText('No displayed-date changes recorded.')).toBeNull();
});
it('ignores a late response after a different order opens', async () => {
  let finish!: (value: unknown) => void;vi.mocked(api.get).mockImplementation(async path => String(path).includes('CK-1/') ? new Promise(resolve => {finish = resolve;}) : { data: [] });
  const view = render(<OrderTelegramPanel orderId="CK-1" />);view.rerender(<OrderTelegramPanel orderId="CK-2" />);expect(await screen.findByText('No displayed-date changes recorded.')).toBeInTheDocument();
  await act(async () => finish({ data: [event] }));expect(screen.queryByText('Sent to Telegram')).toBeNull();
});
