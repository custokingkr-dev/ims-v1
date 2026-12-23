import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { VendorCategoriesPanel } from './VendorCategoriesPanel';

const state = vi.hoisted(() => ({ role: 'SUPERADMIN', permissions: ['vendor-category:manage'] }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => ({ user: { userId: 1, role: state.role, permissions: state.permissions } }) }));
vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));
const category = { code: 'BOARD_SUPPLIERS', name: 'DUPLEX BOARD', sortOrder: 22, active: true, vendorCount: 3, updatedAt: null, updatedBy: null };
beforeEach(() => {
  vi.clearAllMocks(); state.role = 'SUPERADMIN'; state.permissions = ['vendor-category:manage'];
  vi.mocked(api.get).mockResolvedValue({ data: [category] });
});
afterEach(cleanup);

async function openCreation() {
  await screen.findByRole('table', { name: 'Vendor categories' });
  fireEvent.click(screen.getByRole('button', { name: 'Add category' }));
  return screen.getByRole('dialog', { name: 'Add category' });
}

describe('vendor category management', () => {
  it.each(['SUPERADMIN', 'OPERATOR_SUPERADMIN'])('creates a category as %s using only its editable fields', async (role) => {
    state.role = role;
    vi.mocked(api.post).mockResolvedValue({ data: { ...category, code: 'CAPS', name: 'CAPS', sortOrder: 5, vendorCount: 0 } });
    render(<VendorCategoriesPanel />);
    const form = await openCreation();
    fireEvent.change(within(form).getByRole('textbox', { name: 'Category name' }), { target: { value: ' CAPS ' } });
    fireEvent.change(within(form).getByRole('spinbutton', { name: 'Position' }), { target: { value: '5' } });
    fireEvent.click(within(form).getByRole('button', { name: 'Save category' }));
    await screen.findByText('CAPS added.');
    expect(api.post).toHaveBeenCalledWith('/workflows/vendor-categories', { name: 'CAPS', active: true, sortOrder: 5 });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(within(screen.getByRole('table')).getByText('CAPS')).toBeInTheDocument();
  });

  it('edits name, position and active state through the original stable code', async () => {
    vi.mocked(api.put).mockResolvedValue({ data: { ...category, name: 'Board stock', sortOrder: 7, active: false } });
    render(<VendorCategoriesPanel />);
    fireEvent.click(await screen.findByRole('button', { name: 'Edit category DUPLEX BOARD' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Category name' }), { target: { value: 'Board stock' } });
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Position' }), { target: { value: '7' } });
    fireEvent.click(screen.getByRole('checkbox', { name: 'Active' }));
    fireEvent.click(screen.getByRole('button', { name: 'Save category' }));
    await screen.findByText('Board stock saved.');
    expect(api.put).toHaveBeenCalledWith('/workflows/vendor-categories/BOARD_SUPPLIERS', { name: 'Board stock', active: false, sortOrder: 7 });
    expect(screen.getByText('Inactive')).toBeInTheDocument();
  });

  it('validates required fields and preserves a conflict for correction', async () => {
    vi.mocked(api.post).mockRejectedValue({ response: { status: 409, data: { message: 'Category already exists' } } });
    render(<VendorCategoriesPanel />);
    const form = await openCreation();
    fireEvent.change(within(form).getByRole('spinbutton', { name: 'Position' }), { target: { value: '0' } });
    fireEvent.click(within(form).getByRole('button', { name: 'Save category' }));
    expect(screen.getByText('Enter a category name.')).toBeInTheDocument();
    expect(screen.getByText('Use a whole number from 1 to 9999.')).toBeInTheDocument();
    expect(api.post).not.toHaveBeenCalled();
    fireEvent.change(screen.getByRole('textbox', { name: 'Category name' }), { target: { value: 'CAPS' } });
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Position' }), { target: { value: '5' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save category' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Category already exists');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(api.post).toHaveBeenCalledTimes(1);
  });

  it('keeps an unconfirmed creation open without automatically repeating its write', async () => {
    vi.mocked(api.post).mockResolvedValue({ data: {} });
    render(<VendorCategoriesPanel />);
    await openCreation();
    fireEvent.change(screen.getByRole('textbox', { name: 'Category name' }), { target: { value: 'CAPS' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save category' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The response was not understood.');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(api.post).toHaveBeenCalledTimes(1);
  });

  it('requires a platform primary role and the category permission and discards open forms on access loss', async () => {
    const view = render(<VendorCategoriesPanel />);
    await openCreation();
    state.permissions = ['workflow:setup']; view.rerender(<VendorCategoriesPanel />);
    expect(screen.queryByRole('dialog')).toBeNull(); expect(screen.queryByRole('button')).toBeNull();
    state.permissions = ['vendor-category:manage']; state.role = 'OPERATIONS'; view.rerender(<VendorCategoriesPanel />);
    expect(screen.queryByRole('button')).toBeNull();
    state.role = 'SUPERADMIN'; view.rerender(<VendorCategoriesPanel />);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Add category' })).toBeInTheDocument());
    expect(screen.queryByRole('dialog')).toBeNull();
  });
});
