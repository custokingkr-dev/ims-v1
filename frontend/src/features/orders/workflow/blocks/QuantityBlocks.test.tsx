import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { makeSummary } from '../testFixtures';
import { SummaryRow } from '../SummaryRow';
import { ItemQuantitiesBlock, SavedTitleCardsBlock, TitleCardQuantitiesBlock } from './QuantityBlocks';

const state = vi.hoisted(() => ({ current: {} as Record<string, unknown> }));
vi.mock('../context', () => ({ useWorkflow: () => state.current }));
afterEach(cleanup);

const source = [
  { lineNo: 1, selections: { SIZE: { code: 'KING', label: 'King', specText: '18 × 24 cm' }, RULING: { code: 'SINGLE_RULE', label: 'Single rule' } }, bookCount: 250, pageCount: 196 },
  { lineNo: 2, selections: { SIZE: { code: 'LONG', label: 'Long' }, RULING: 'Math rule' }, bookCount: 400, pageCount: 140 },
];
const block = (type: 'ITEM_QUANTITIES' | 'TITLE_CARD_QUANTITIES', title: string) => ({ type, title, fields: null, checklist: null, save: null, categories: null, suggestedByItem: null });
function setup() {
  state.current = { summary: makeSummary({ lines: source }), summaryError: '', stages: [],
    view: { itemNoun: 'notebook', itemCode: 'NB', categoryCode: 'NOTEBOOKS', progress: { completed: 0, total: 12 }, steps: [], can: {}, schoolName: 'School', orderId: 'CK-1' } };
}

describe('notebook quantities', () => {
  it('hides unplaced zero-size tiles', () => {
    setup();
    render(<SummaryRow overdue={false} />);
    expect(screen.queryByText('Jumbo King')).not.toBeInTheDocument();
    expect(screen.queryByText('FA notebooks')).not.toBeInTheDocument();
    expect(screen.getByText('King size')).toBeInTheDocument();
    expect(screen.getByText('Total notebooks').nextSibling).toHaveTextContent('650');
  });
  it.each([['planning', TitleCardQuantitiesBlock], ['saved', SavedTitleCardsBlock]] as const)('hides zero-size title card rows in %s', (_name, Component) => {
    setup();
    render(<Component block={block('TITLE_CARD_QUANTITIES', 'Title cards')} />);
    expect(screen.queryByRole('row', { name: /^FA / })).not.toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Long 72\*112/ })).toBeInTheDocument();
  });
  it('shows placed selections, pages per book and books from source lines instead of the derived quantity summary', () => {
    setup();
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Notebook quantities')} />);
    const table = screen.getByRole('table');
    expect(within(table).getByRole('columnheader', { name: 'Pages per book' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'Books' })).toBeInTheDocument();
    expect(within(table).getByRole('row', { name: /King.*Single rule.*196.*250/ })).toBeInTheDocument();
    expect(within(table).getByRole('row', { name: /Long.*Math rule.*140.*400/ })).toBeInTheDocument();
    expect(within(table).getByRole('row', { name: 'Total books 650' })).toBeInTheDocument();
    expect(screen.queryByText('8,600')).not.toBeInTheDocument();
  });
});
