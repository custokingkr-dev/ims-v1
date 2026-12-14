import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { makeSummary } from '../testFixtures';
import { SummaryRow } from '../SummaryRow';
import { ItemQuantitiesBlock, SavedTitleCardsBlock, TitleCardQuantitiesBlock } from './QuantityBlocks';
import type { BillBookLine } from '../types';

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

const billLine: BillBookLine = {
  lineNo: 1, size: 'A5', pagesPerBook: 75, pageCopies: 3, paperColorFirstPage: 'White', paperColorFirstCopy: 'Pink',
  paperColorSecondCopy: 'Yellow', slipsPerPage: 2, printColorFirstPage: 'Blue', printColorFirstCopy: 'Black', printColorSecondCopy: 'Black',
  bookCount: 24, numberingRequired: true, numberingStart: 501, numberingBasedOn: 'Slips',
};
function setupBillBook(lines: BillBookLine[] = [billLine], designFileLink: string | null = 'https://design.example.test/bill-book') {
  setup();
  state.current.summary = makeSummary({
    orderId: 'CK-3482', orderNumber: 'BB-RIVER-2612120008', category: 'BILLBOOKS', itemCode: 'BB', itemLabel: 'Bill Books',
    schoolName: 'River School', requiredByDate: '2027-01-10', titleCards: null,
    quantities: { total: 24, lines: [{ lineNo: 1, label: 'Flattened bill-book specifications', details: 'Do not parse this description', quantity: 24 }] },
    billBookDetails: { designFileLink, lines },
  });
  state.current.view = { ...state.current.view as object, itemNoun: 'bill book', itemCode: 'BB', categoryCode: 'BILLBOOKS',
    orderId: 'CK-3482', orderNumber: 'BB-RIVER-2612120008', schoolId: 81, schoolName: 'River School' };
}

describe('saved bill-book specifications', () => {
  it('replaces flattened header quantities with compact saved specifications and real identity', () => {
    setupBillBook();
    render(<SummaryRow overdue={false} />);
    for (const [label, value] of [['Size of bill book', 'A5'], ['Pages per book', '75'], ['Page copies', '3'], ['Slips per page', '2']]) {
      expect(screen.getByText(label).nextSibling).toHaveTextContent(value);
    }
    expect(screen.getByRole('heading', { name: 'BB-RIVER-2612120008' })).toBeInTheDocument();
    expect(screen.getByText('River School')).toBeInTheDocument();
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('10 Jan 2027');
    expect(screen.getByText('0 of 12 steps')).toBeInTheDocument();
    expect(screen.queryByText('Flattened bill-book specifications')).not.toBeInTheDocument();
    expect(screen.queryByText('Total bill books')).not.toBeInTheDocument();
  });

  it('shows every saved field as a labelled value, including zero and false', () => {
    setupBillBook([{ ...billLine, numberingRequired: false, numberingStart: 0 }]);
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Bill book order details')} />);
    for (const name of ['Order ID BB-RIVER-2612120008', 'School River School', 'Item Bill Books',
      'Size of bill book A5', 'Pages per book 75', 'Page copies 3', 'Paper color — first page White', 'Paper color — first copy Pink',
      'Paper color — second copy Yellow', 'Slips per page 2', 'Print color — first page Blue', 'Print color — first copy Black',
      'Print color — second copy Black', 'Number of books 24', 'Numbering required No', 'Numbering start 0', 'Numbering based on Slips',
      'Required by 10 Jan 2027']) {
      expect(screen.getByRole('row', { name })).toBeInTheDocument();
    }
    expect(screen.getByRole('link', { name: /Open bill book design file/ })).toHaveAttribute('href', 'https://design.example.test/bill-book');
    expect(screen.queryByText(/CSV/)).not.toBeInTheDocument();
    expect(screen.queryByText('Do not parse this description')).not.toBeInTheDocument();
    expect(screen.queryByRole('row', { name: 'Order ID CK-3482' })).not.toBeInTheDocument();
  });

  it('keeps mixed line specifications separate and never presents the first line as the common header value', () => {
    setupBillBook([billLine, { ...billLine, lineNo: 2, size: 'A4', pagesPerBook: 100, bookCount: 6 }]);
    render(<><SummaryRow overdue={false} /><ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Bill book order details')} /></>);
    const header = within(screen.getByRole('region', { name: 'BB-RIVER-2612120008' }));
    expect(header.getByText('Size of bill book').nextSibling).toHaveTextContent('Varies by line');
    expect(header.getByText('Pages per book').nextSibling).toHaveTextContent('Varies by line');
    expect(header.getByText('Page copies').nextSibling).toHaveTextContent('3');
    const first = screen.getByRole('table', { name: 'Bill book sub item 1' });
    const second = screen.getByRole('table', { name: 'Bill book sub item 2' });
    expect(within(first).getByRole('row', { name: 'Size of bill book A5' })).toBeInTheDocument();
    expect(within(second).getByRole('row', { name: 'Size of bill book A4' })).toBeInTheDocument();
    expect(within(second).getByRole('row', { name: 'Number of books 6' })).toBeInTheDocument();
  });

  it('shows missing structured data clearly without falling back to flattened quantities', () => {
    setupBillBook();
    state.current.summary = { ...state.current.summary as object, billBookDetails: null };
    render(<><SummaryRow overdue={false} /><ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Bill book order details')} /></>);
    expect(screen.getByText('Size of bill book').nextSibling).toHaveTextContent('Not provided');
    expect(screen.getByText('Bill book specifications are not available for this saved order.')).toBeInTheDocument();
    expect(screen.queryByText('Do not parse this description')).not.toBeInTheDocument();
  });

  it.each(['javascript:alert(1)', 'data:text/html,test', '//example.test/file'])('renders unsafe design link %s as text only', (link) => {
    setupBillBook([{ ...billLine, size: null, numberingRequired: null, numberingStart: null }], link);
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Bill book order details')} />);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.getByText(link)).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Size of bill book Not provided' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Numbering required Not provided' })).toBeInTheDocument();
  });

  it('opens a saved HTTP design link in an isolated new tab', () => {
    setupBillBook([billLine], 'http://design.example.test/bill-book');
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Bill book order details')} />);
    const link = screen.getByRole('link', { name: /Open bill book design file/ });
    expect(link).toHaveAttribute('href', 'http://design.example.test/bill-book');
    expect(link).toHaveAttribute('target', '_blank');
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
  });

  it('uses the order ID when the saved order has no order number', () => {
    setupBillBook();
    state.current.summary = { ...state.current.summary as object, orderNumber: null };
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Bill book order details')} />);
    expect(screen.getByRole('row', { name: 'Order ID CK-3482' })).toBeInTheDocument();
  });
});

function setupProduct(category = 'FLIERS', fields = [
  { code: 'SIZE', label: 'Size', value: 'A5', unit: null },
  { code: 'GSM', label: 'Paper GSM', value: '90', unit: 'gsm' as string | null },
]) {
  setup();
  state.current.summary = makeSummary({ category, itemLabel: category, titleCards: null, orderNumber: 'FL-RIVER-2612120009',
    schoolName: 'River School', requiredByDate: '2027-01-10', orderedCount: 5000,
    quantities: { total: 5000, lines: [{ lineNo: 1, label: 'Legacy flattened description', details: 'Do not parse', quantity: 5000 }] },
    productDetails: { designFileLink: 'https://design.example.test/saved-file', lines: [{ lineNo: 1, quantity: 5000, fields }] },
  });
  state.current.view = { ...state.current.view as object, categoryCode: category, itemCode: 'FL', itemNoun: 'flier',
    schoolName: 'River School', orderNumber: 'FL-RIVER-2612120009', orderedCount: 5000 };
}

describe('saved product specifications', () => {
  it('shows compact flier size, GSM and total with real identity and progress', () => {
    setupProduct();
    render(<SummaryRow overdue={false} />);
    for (const [label, value] of [['Size', 'A5'], ['Paper GSM', '90 gsm'], ['Total fliers', '5,000']]) {
      expect(screen.getByText(label).nextSibling).toHaveTextContent(value);
    }
    expect(screen.getByRole('heading', { name: 'FL-RIVER-2612120009' })).toBeInTheDocument();
    expect(screen.getByText('River School')).toBeInTheDocument();
    expect(screen.getByText('Estimated completion').nextSibling).toHaveTextContent('10 Jan 2027');
    expect(screen.getByText('0 of 12 steps')).toBeInTheDocument();
    expect(screen.queryByText('Legacy flattened description')).not.toBeInTheDocument();
  });

  it.each([
    ['FLIERS', 'Size', 'A5', null], ['FLEX', 'Length', '6.5', 'ft'], ['BELTS', 'Buckle type', 'PC', null],
    ['TIES', 'Length', 'Long Tie · 48 inch', null], ['FLUTE_BOARDS', 'Height', '3.25', 'ft'],
    ['CERTIFICATES', 'Size', 'Original A4', null], ['REPORT_CARDS', 'Pages inside', '8', null],
    ['BROCHURES', 'Height after folding', '8.5 in', null], ['STANDEES', 'Height', '6.5', 'ft'],
  ])('renders %s saved line fields with quantity, identity and safe design link', (category, label, value, unit) => {
    setupProduct(category!, [{ code: 'SAVED', label: label!, value: value!, unit }]);
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Saved product details')} />);
    const line = screen.getByRole('table', { name: 'Product sub item 1' });
    expect(screen.queryByRole('button', { name: /Upload .*design/i })).toBeNull();
    expect(screen.queryByLabelText('Choose file')).toBeNull();
    expect(within(line).getByRole('row', { name: `${label} ${value}${unit ? ` ${unit}` : ''}` })).toBeInTheDocument();
    expect(within(line).getByRole('row', { name: 'Quantity 5,000' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Order ID FL-RIVER-2612120009' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'School River School' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Required by 10 Jan 2027' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Open design file/ })).toHaveAttribute('rel', 'noopener noreferrer');
    expect(screen.queryByText('Do not parse')).not.toBeInTheDocument();
  });

  it('keeps mixed and missing flier specifications explicit in header and separate lines', () => {
    setupProduct();
    const summary = state.current.summary as ReturnType<typeof makeSummary>;
    summary.productDetails!.lines.push({ lineNo: 2, quantity: 100, fields: [
      { code: 'SIZE', label: 'Size', value: 'A4', unit: null }, { code: 'GSM', label: 'Paper GSM', value: null, unit: 'gsm' },
    ] });
    render(<><SummaryRow overdue={false} /><ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Saved product details')} /></>);
    const header = within(screen.getByRole('region', { name: 'FL-RIVER-2612120009' }));
    expect(header.getByText('Size').nextSibling).toHaveTextContent('Varies by line');
    expect(header.getByText('Paper GSM').nextSibling).toHaveTextContent('Varies by line');
    expect(header.getByText('Total fliers').nextSibling).toHaveTextContent('5,100');
    expect(within(screen.getByRole('table', { name: 'Product sub item 2' })).getByRole('row', { name: 'Paper GSM Not provided' })).toBeInTheDocument();
  });

  it.each(['javascript:alert(1)', 'data:text/html,test', '//example.test/file'])('keeps unsafe product design link %s as readable text', (link) => {
    setupProduct();
    (state.current.summary as ReturnType<typeof makeSummary>).productDetails!.designFileLink = link;
    render(<ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Saved product details')} />);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.getByText(link)).toBeInTheDocument();
  });

  it('shows missing product data without falling back to a flattened description', () => {
    setupProduct();
    (state.current.summary as ReturnType<typeof makeSummary>).productDetails = null;
    render(<><SummaryRow overdue={false} /><ItemQuantitiesBlock block={block('ITEM_QUANTITIES', 'Saved product details')} /></>);
    expect(screen.getByText('Size').nextSibling).toHaveTextContent('Not provided');
    expect(screen.getByText('Paper GSM').nextSibling).toHaveTextContent('Not provided');
    expect(screen.getByText('Product specifications are not available for this saved order.')).toBeInTheDocument();
    expect(screen.queryByText('Do not parse')).not.toBeInTheDocument();
  });
});
