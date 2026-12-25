import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { FirefightingDashboardPanel } from './FirefightingDashboardPanel';

vi.mock('../../../services/api');

const requests = [
  { code: 'FF-1', title: 'Projector for 9B', category: 'Electronics', urgency: 'HIGH', status: 'AWAITING_PRINCIPAL', amount: 46500 },
  { code: 'FF-2', title: 'Tent hire', category: 'Events', urgency: 'NORMAL', status: 'CUSTOKING_APPROVED', amount: 28000 },
  { code: 'FF-3', title: 'Bus seats', category: 'Transport', urgency: 'NORMAL', status: 'REJECTED', amount: 9400 },
  { code: 'FF-4', title: 'Glassware', category: 'Lab', urgency: 'NORMAL', status: 'FULFILLED', amount: 18900 },
];

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((r) => { resolve = r; });
  return { promise, resolve };
}

describe('Urgent Procurement request pipeline', () => {
  afterEach(() => { vi.clearAllMocks(); cleanup(); });

  it('makes every card that leads somewhere a button, and leaves a rejected request as a plain card', async () => {
    vi.mocked(api.get).mockResolvedValue({ data: requests });
    const setPanel = vi.fn();
    render(<FirefightingDashboardPanel isSuperAdmin setPanel={setPanel} onOpenFfDraft={vi.fn()} />);
    const pending = await screen.findByRole('button', { name: /FF-1/ });
    fireEvent.click(pending);
    expect(setPanel).toHaveBeenCalledWith('ff-approvals');
    expect(screen.queryByRole('button', { name: /FF-3/ })).toBeNull();
    expect(screen.getByText('Bus seats')).toBeInTheDocument();
    // Urgency is a single pill, not a pill plus "· Urgent" repeated in the meta line.
    expect(within(pending).getByText('High urgency')).toBeInTheDocument();
    expect(within(pending).queryByText(/· Urgent/)).toBeNull();
    // A column with nothing in it says so.
    expect(screen.getByRole('region', { name: 'Draft: 0' })).toHaveTextContent('None');
  });

  it('shows the timeline of the request opened last, not the one that answered last', async () => {
    const first = deferred<{ data: unknown }>();
    const second = deferred<{ data: unknown }>();
    vi.mocked(api.get).mockImplementation(((url: string) => {
      if (url === '/ff/requests') return Promise.resolve({ data: requests });
      if (url === '/ff/requests/FF-2/timeline') return first.promise;
      return second.promise;
    }) as never);
    render(<FirefightingDashboardPanel isSuperAdmin setPanel={vi.fn()} onOpenFfDraft={vi.fn()} />);
    fireEvent.click(await screen.findByRole('button', { name: /FF-2/ }));
    fireEvent.click(screen.getByRole('button', { name: /Close Tent hire/ }));
    fireEvent.click(screen.getByRole('button', { name: /FF-4/ }));
    await act(async () => { second.resolve({ data: [{ status: 'FULFILLED', at: '2026-12-01T10:00:00Z' }] }); });
    await act(async () => { first.resolve({ data: [{ status: 'CUSTOKING_APPROVED', at: '2026-11-01T10:00:00Z' }] }); });
    const dialog = screen.getByRole('dialog', { name: 'Glassware' });
    // The status reads as words, not the stored code.
    expect(within(dialog).getByText(/FF-4 · Fulfilled/)).toBeInTheDocument();
    await waitFor(() => expect(within(dialog).getByText('Fulfilled')).toBeInTheDocument());
    expect(within(dialog).queryByText('Custoking Approved')).toBeNull();
  });
});
