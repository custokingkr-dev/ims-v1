import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SummaryRow } from './SummaryRow';
import { makeSummary, makeView, normaliseTemplate } from './testFixtures';

const state = vi.hoisted(() => ({ current: {} as Record<string, unknown> }));
vi.mock('./context', () => ({ useWorkflow: () => state.current }));
afterEach(cleanup);

const template = normaliseTemplate({ definitionId: 'GENERAL_ITEM_ORDER_WORKFLOW', steps: [
  { order: 1, code: 'ORDER_DETAILS', title: 'Order details', phase: 'INTAKE', blocks: [] },
] });

describe('Estimated completion tile', () => {
  it('keeps the order required date ahead of planning, revised and SLA dates', () => {
    state.current = {
      view: makeView(template, { view: { slaCompletionDate: '2026-12-20' }, steps: { 1: { data: { targetCompletion: '2026-12-21', revisedCompletion: '2026-12-22' } } } }),
      summary: makeSummary({ requiredByDate: '2026-12-15' }),
    };
    render(<SummaryRow overdue={false} />);
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('15 Dec 2026');
    expect(screen.getByText('Required by (from order)')).toBeInTheDocument();
  });

  it('shows the authoritative full workflow estimate when no required date was provided', () => {
    state.current = {
      view: makeView(template, { active: null, view: { slaCompletionDate: '2026-12-20' }, steps: { 1: { data: { targetCompletion: '2026-12-21', revisedCompletion: '2026-12-22' } } } }),
      summary: makeSummary({ requiredByDate: null }),
    };
    render(<SummaryRow overdue={false} />);
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('20 Dec 2026');
    expect(screen.getByText('Order placed + total workflow SLA')).toBeInTheDocument();
  });

  it('waits for the required date lookup before showing an SLA fallback', () => {
    state.current = { view: makeView(template, { view: { slaCompletionDate: '2026-12-20' } }), summary: null, summaryError: '' };
    const { rerender } = render(<SummaryRow overdue={false} />);
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('—');
    expect(screen.getByText('Loading order date…')).toBeInTheDocument();
    state.current.summary = makeSummary({ requiredByDate: '2026-12-15' });
    rerender(<SummaryRow overdue={false} />);
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('15 Dec 2026');
  });

  it('shows the unavailable date state when the order lookup fails', () => {
    state.current = { view: makeView(template, { view: { slaCompletionDate: '2026-12-20' } }), summary: null, summaryError: 'Order read failed' };
    render(<SummaryRow overdue={false} />);
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('—');
    expect(screen.getByText('Order date unavailable')).toBeInTheDocument();
    expect(screen.queryByText('20 Dec 2026')).not.toBeInTheDocument();
  });
});
