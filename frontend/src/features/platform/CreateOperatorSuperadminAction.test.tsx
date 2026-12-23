import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import api from '../../services/api';
import { CreateOperatorSuperadminAction } from './CreateOperatorSuperadminAction';

const state = vi.hoisted(() => ({ role: 'SUPERADMIN', grants: ['operator-superadmin:create'] }));
vi.mock('../../services/api');
vi.mock('../../contexts/AuthContext', () => ({ useAuth: () => ({ user: {
  userId: 1, role: state.role, email: 'superadmin@example.com', fullName: 'Superadmin',
} }) }));
vi.mock('../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: (p: string) => state.grants.includes(p) }) }));

beforeEach(() => {
  localStorage.clear(); sessionStorage.clear();
  state.role = 'SUPERADMIN'; state.grants = ['operator-superadmin:create'];
  vi.mocked(api.post).mockReset();
  vi.mocked(api.post).mockResolvedValue({ data: { userId: 20, fullName: 'Operator Lead', email: 'operator@example.com', role: 'OPERATOR_SUPERADMIN' } });
});
afterEach(cleanup);

function open() {
  const view = render(<CreateOperatorSuperadminAction />);
  fireEvent.click(screen.getByRole('button', { name: 'Create Operator Superadmin' }));
  return view;
}
function fill(password = 'Independent!2026', confirmation = password, email = ' Operator@Example.com ') {
  fireEvent.change(screen.getByLabelText('Full name'), { target: { value: ' Operator Lead ' } });
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: email } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: password } });
  fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: confirmation } });
  fireEvent.change(screen.getByLabelText('Reason'), { target: { value: ' Manage operator work ' } });
}
function submit() { fireEvent.click(screen.getByRole('button', { name: 'Create account' })); }

it('requires both Superadmin and its narrow creation grant', () => {
  state.role = 'OPERATOR_SUPERADMIN';
  const view = render(<CreateOperatorSuperadminAction />);
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
  state.role = 'SUPERADMIN'; state.grants = ['user:create']; view.rerender(<CreateOperatorSuperadminAction />);
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
  expect(api.post).not.toHaveBeenCalled();
});

it('creates a distinct account without changing the current authentication', async () => {
  open(); fill(); submit();
  await waitFor(() => expect(api.post).toHaveBeenCalledOnce());
  expect(api.post).toHaveBeenCalledWith('/users/provisioning/platform/operator-superadmin', {
    fullName: 'Operator Lead', email: 'operator@example.com', temporaryPassword: 'Independent!2026', reason: 'Manage operator work',
  });
  expect(await screen.findByRole('status')).toHaveTextContent('operator@example.com');
  expect(state.role).toBe('SUPERADMIN');
  expect(sessionStorage.length).toBe(0); expect(localStorage.length).toBe(0);
  fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  fireEvent.click(screen.getByRole('button', { name: 'Create Operator Superadmin' }));
  expect(screen.getByLabelText('Password')).toHaveValue('');
});

it.each< [string, string, string, string, RegExp] >([
  ['mismatched passwords', 'Independent!2026', 'Different!2026', 'operator@example.com', /passwords do not match/i],
  ['creator email', 'Independent!2026', 'Independent!2026', ' SUPERADMIN@example.com ', /different email/i],
  ['oversized password', 'A'.repeat(72) + 'a1!', 'A'.repeat(72) + 'a1!', 'operator@example.com', /72 bytes/i],
])('rejects %s before sending a request', async (_name, password, confirmation, email, message) => {
  open(); fill(password, confirmation, email); submit();
  expect(await screen.findByText(message)).toBeInTheDocument();
  expect(api.post).not.toHaveBeenCalled();
});

it.each<[number, RegExp]>([[403, /permission/i], [409, /email is already in use/i]])('reports a refused %s without claiming success', async (status, message) => {
  vi.mocked(api.post).mockRejectedValue({ response: { status } });
  open(); fill(); submit();
  expect(await screen.findByRole('alert')).toHaveTextContent(message);
  expect(screen.queryByRole('status')).not.toBeInTheDocument();
});

it('does not repeat an unconfirmed creation or display a false success', async () => {
  vi.mocked(api.post).mockRejectedValue(new Error('Network response lost'));
  open(); fill(); submit();
  expect(await screen.findByRole('alert')).toHaveTextContent(/could not be confirmed/i);
  expect(screen.getByRole('button', { name: 'Create account' })).toBeDisabled();
  submit(); expect(api.post).toHaveBeenCalledOnce();
  expect(screen.queryByRole('status')).not.toBeInTheDocument();
});

it('prevents duplicate in-flight requests and clears secrets after capability revocation', async () => {
  let resolveRequest!: (value: unknown) => void;
  vi.mocked(api.post).mockReturnValue(new Promise(resolve => { resolveRequest = resolve; }));
  const view = open(); fill(); submit();
  fireEvent.submit(screen.getByLabelText('Email').closest('form')!);
  expect(api.post).toHaveBeenCalledOnce();
  state.grants = []; view.rerender(<CreateOperatorSuperadminAction />);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  state.grants = ['operator-superadmin:create']; view.rerender(<CreateOperatorSuperadminAction />);
  fireEvent.click(screen.getByRole('button', { name: 'Create Operator Superadmin' }));
  expect(screen.getByLabelText('Password')).toHaveValue('');
  resolveRequest({ data: {} });
});
