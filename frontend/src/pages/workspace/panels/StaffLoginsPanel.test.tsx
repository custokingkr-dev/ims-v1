import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { StaffLoginsPanel } from './StaffLoginsPanel';

vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), patch: vi.fn() } }));
const ALL = ['user:read', 'user:create', 'user:update', 'user:disable', 'user:reset_password'];
const auth = vi.hoisted(() => ({ user: { role: 'ADMIN', branchId: 4 as number | null, permissions: [] as string[] } }));
vi.mock('../../../contexts/AuthContext', () => ({ useAuth: () => auth }));

const directory = [
  { id: 11, fullName: 'Asha Accountant', email: 'asha@school.example', role: 'ACCOUNTANT', active: true },
  { id: 12, fullName: 'Tarun Teacher', email: 'tarun@school.example', role: 'TEACHER', active: true },
  { id: 13, fullName: 'Vani Viewer', email: 'vani@school.example', role: 'VIEWER', active: false },
  { id: 14, fullName: 'Other Admin', email: 'admin@school.example', role: 'ADMIN', active: true },
  { id: 15, fullName: 'Ops Person', email: 'ops@school.example', role: 'OPERATIONS', active: true },
];

beforeEach(() => {
  vi.clearAllMocks();
  auth.user = { role: 'ADMIN', branchId: 4, permissions: [...ALL] };
  vi.mocked(api.get).mockResolvedValue({ data: directory });
  vi.mocked(api.post).mockResolvedValue({ data: {} });
  vi.mocked(api.patch).mockResolvedValue({ data: {} });
});
afterEach(cleanup);

describe('Staff logins', () => {
  it('lists only the school\'s Accountant, Teacher and Viewer logins', async () => {
    render(<StaffLoginsPanel />);
    expect(await screen.findByText('Asha Accountant')).toBeInTheDocument();
    expect(api.get).toHaveBeenCalledWith('/users', { params: { branchId: 4, limit: 500 } });
    expect(screen.getByText('Tarun Teacher')).toBeInTheDocument();
    expect(within(screen.getByRole('row', { name: /Vani Viewer/ })).getByText('Disabled')).toBeInTheDocument();
    expect(screen.queryByText('Other Admin')).not.toBeInTheDocument();
    expect(screen.queryByText('Ops Person')).not.toBeInTheDocument();
  });

  it('creates a login for the chosen staff role in the admin\'s own school', async () => {
    render(<StaffLoginsPanel />);
    fireEvent.click(await screen.findByRole('button', { name: '+ Add login' }));
    const dialog = screen.getByRole('dialog', { name: 'Add staff login' });
    expect(within(dialog).getAllByRole('option').map((o) => o.textContent)).toEqual(['Accountant', 'Teacher', 'Viewer']);
    fireEvent.change(within(dialog).getByLabelText('Full name'), { target: { value: ' New Accountant ' } });
    fireEvent.change(within(dialog).getByLabelText('Email'), { target: { value: 'new@school.example' } });
    fireEvent.change(within(dialog).getByLabelText('Role'), { target: { value: 'ACCOUNTANT' } });
    fireEvent.change(within(dialog).getByLabelText('Temporary password'), { target: { value: 'Staff!Login2026x' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Create login' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/users/provisioning/schools/4/users/ACCOUNTANT',
      { fullName: 'New Accountant', email: 'new@school.example', temporaryPassword: 'Staff!Login2026x' }));
    expect(await screen.findByRole('status')).toHaveTextContent('Accountant login created for new@school.example');
    expect(api.get).toHaveBeenCalledTimes(2);
  });

  it('keeps the dialog open and shows the server\'s reason when creation is refused', async () => {
    vi.mocked(api.post).mockRejectedValueOnce({ response: { data: { message: 'email is already used by an active account' } } });
    render(<StaffLoginsPanel />);
    fireEvent.click(await screen.findByRole('button', { name: '+ Add login' }));
    const dialog = screen.getByRole('dialog', { name: 'Add staff login' });
    fireEvent.change(within(dialog).getByLabelText('Full name'), { target: { value: 'Dup' } });
    fireEvent.change(within(dialog).getByLabelText('Email'), { target: { value: 'asha@school.example' } });
    fireEvent.change(within(dialog).getByLabelText('Temporary password'), { target: { value: 'Staff!Login2026x' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Create login' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('email is already used by an active account');
  });

  it('edits, sets a new password, disables and enables a login', async () => {
    render(<StaffLoginsPanel />);
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Tarun Teacher' }));
    let dialog = screen.getByRole('dialog', { name: 'Edit Tarun Teacher' });
    expect(within(dialog).queryByLabelText('Role')).not.toBeInTheDocument();
    fireEvent.change(within(dialog).getByLabelText('Full name'), { target: { value: 'Tarun Kumar' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(api.patch).toHaveBeenCalledWith('/users/12', { fullName: 'Tarun Kumar', email: 'tarun@school.example' }));

    fireEvent.click(await screen.findByRole('button', { name: 'Set a new password for Tarun Teacher' }));
    dialog = screen.getByRole('dialog', { name: 'New password for Tarun Teacher' });
    fireEvent.change(within(dialog).getByLabelText('New password'), { target: { value: 'Another!Pass2026' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Set password' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/users/12/password-reset', { password: 'Another!Pass2026' }));

    fireEvent.click(await screen.findByRole('button', { name: 'Disable Asha Accountant' }));
    dialog = screen.getByRole('dialog', { name: 'Disable Asha Accountant' });
    expect(api.post).not.toHaveBeenCalledWith('/users/11/disable');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Disable login' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/users/11/disable'));

    fireEvent.click(await screen.findByRole('button', { name: 'Enable Vani Viewer' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/users/13/enable'));
  });

  it('offers only the actions the admin\'s permissions allow', async () => {
    auth.user = { role: 'ADMIN', branchId: 4, permissions: ['user:read'] };
    render(<StaffLoginsPanel />);
    expect(await screen.findByText('Asha Accountant')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '+ Add login' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^(Edit|Disable|Enable|Set a new password)/ })).not.toBeInTheDocument();
  });

  it('does not query accounts without a school', async () => {
    auth.user = { role: 'ADMIN', branchId: null, permissions: [...ALL] };
    render(<StaffLoginsPanel />);
    expect(await screen.findByText('Staff logins are managed from a school account.')).toBeInTheDocument();
    expect(api.get).not.toHaveBeenCalled();
  });
});
