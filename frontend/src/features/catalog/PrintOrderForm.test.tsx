import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../services/api';
import { ProductFormBuilder } from './ProductFormBuilder';
import { billBookDetailDefinition, savedBillBook, tieDefinition } from './catalogTestFixtures';
import type { FormDefinition, ProductGroup } from './types';

vi.mock('../../services/api', () => ({ default: { post: vi.fn(), patch: vi.fn(), get: vi.fn() } }));
vi.mock('../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: () => true }) }));
beforeEach(() => vi.clearAllMocks());
afterEach(cleanup);

const slips: ProductGroup = { id: 81, categoryCode: 'BILLBOOKS', code: 'SLIPS_PER_PAGE', label: 'Slips per page', level: 2,
  scope: 'LINE', required: true, active: true, selectionType: 'SINGLE', render: 'SELECT', inputType: 'SELECT', options: [
    ['S1', '1'], ['S2', '2'], ['S6', '6'], ['CUSTOM', 'Custom'],
  ].map(([code, label], sortOrder) => ({ id: 810 + sortOrder, groupId: 81, code, label, sortOrder, active: true,
    specText: null, widthMm: null, heightMm: null, specStatus: 'CONFIRMED' })) };
const custom: ProductGroup = { id: 82, categoryCode: 'BILLBOOKS', code: 'SLIPS_PER_PAGE_CUSTOM', label: 'Custom slips per page',
  scope: 'LINE', level: 3, required: false, active: true, selectionType: 'SINGLE', render: 'FIELD', inputType: 'INTEGER', options: [] };
const definition: FormDefinition = { ...billBookDetailDefinition, groups: [billBookDetailDefinition.groups[0], slips, custom] };

function add(value: string) {
  fireEvent.change(screen.getByLabelText('Slips per page'), { target: { value: 'CUSTOM' } });
  fireEvent.change(screen.getByLabelText('Custom slips per page'), { target: { value } });
  fireEvent.change(screen.getByLabelText('Count'), { target: { value: '12' } });
  fireEvent.click(screen.getByRole('button', { name: 'Add' }));
}

describe('current and frozen print order forms', () => {
  it('shows the custom slips field only for Custom and clears it when leaving Custom', () => {
    render(<ProductFormBuilder definition={definition} preview />);
    expect(screen.queryByLabelText('Custom slips per page')).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Slips per page'), { target: { value: 'CUSTOM' } });
    fireEvent.change(screen.getByLabelText('Custom slips per page'), { target: { value: '8' } });
    fireEvent.change(screen.getByLabelText('Slips per page'), { target: { value: 'S6' } });
    expect(screen.queryByLabelText('Custom slips per page')).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Slips per page'), { target: { value: 'CUSTOM' } });
    expect(screen.getByLabelText('Custom slips per page')).toHaveValue(null);
  });

  it('places the conditional custom input immediately after its slips choice even when appended in the definition', () => {
    render(<ProductFormBuilder definition={{ ...definition, groups: [definition.groups[0], slips, { ...custom, level: 16 },
      { ...slips, id: 83, code: 'NUMBERING_BASED_ON', label: 'Numbering based on', level: 4 }] }} preview />);
    fireEvent.change(screen.getByLabelText('Slips per page'), { target: { value: 'CUSTOM' } });
    expect(screen.getByLabelText('Slips per page').closest('label')!.nextElementSibling)
      .toBe(screen.getByLabelText('Custom slips per page').closest('label'));
  });

  it.each(['', '0', '-1', '1.5', '2147483648'])('refuses custom slips %s before adding a line', (value) => {
    render(<ProductFormBuilder definition={definition} preview />);
    add(value);
    expect(screen.getByRole('alert')).toHaveTextContent(/custom slips per page/i);
    expect(within(screen.getByRole('region', { name: 'Order' })).queryByRole('listitem')).not.toBeInTheDocument();
  });

  it('saves an exact custom value and omits an irrelevant custom number from a non-custom saved line', async () => {
    const saved = savedBillBook();
    saved.formDefinition = definition;
    saved.lines[0].optionSelections.SLIPS_PER_PAGE = { code: 'S6', label: '6' };
    saved.lines[0].attributes = { SLIPS_PER_PAGE_CUSTOM: 18 };
    vi.mocked(api.patch).mockResolvedValue({ data: saved });
    render(<ProductFormBuilder definition={definition} initialOrder={saved} />);
    add('8');
    fireEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.patch).toHaveBeenCalled());
    const body = vi.mocked(api.patch).mock.calls[0][1] as { orderData: { lines: { selections: Record<string, string> }[] } };
    expect(body.orderData.lines[0].selections).not.toHaveProperty('SLIPS_PER_PAGE_CUSTOM');
    expect(body.orderData.lines[1].selections).toMatchObject({ SLIPS_PER_PAGE: 'CUSTOM', SLIPS_PER_PAGE_CUSTOM: '8' });
  });

  it('uses the frozen form choices when a saved form contains a retired combined numbering option', () => {
    const saved = savedBillBook();
    saved.formDefinition = { ...definition, groups: [...definition.groups, { ...slips, id: 83, code: 'NUMBERING_BASED_ON', label: 'Numbering based on',
      options: [{ ...slips.options[0], code: 'SLIPS_AND_PAGES', label: 'Slips and pages' }] }] };
    saved.lines[0].optionSelections.NUMBERING_BASED_ON = { code: 'SLIPS_AND_PAGES', label: 'Slips and pages' };
    render(<ProductFormBuilder definition={definition} initialOrder={saved} />);
    expect(screen.getByRole('option', { name: 'Slips and pages' })).toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: 'Order' })).getByRole('listitem')).toHaveTextContent('Slips and pages');
  });

  it('renders PC buckle from a current belt definition', () => {
    const belt: FormDefinition = { ...tieDefinition, category: { ...tieDefinition.category, code: 'BELTS', label: 'Belts' },
      groups: [{ ...slips, categoryCode: 'BELTS', code: 'BUCKLE_TYPE', label: 'Buckle type', options: [
        { ...slips.options[0], code: 'BRONZE', label: 'Bronze' }, { ...slips.options[0], id: 999, code: 'PC', label: 'PC' },
      ] }] };
    render(<ProductFormBuilder definition={belt} preview />);
    fireEvent.change(screen.getByLabelText('Buckle type'), { target: { value: 'PC' } });
    fireEvent.change(screen.getByLabelText('Count'), { target: { value: '20' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));
    expect(within(screen.getByRole('region', { name: 'Order' })).getByRole('listitem')).toHaveTextContent('PC');
  });
});
