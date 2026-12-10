import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../services/api';
import ZoneManagementPage from './ZoneManagementPage';

const auth = vi.hoisted(() => ({ user: { role: 'OPERATOR_SUPERADMIN', permissions: [] as string[] } }));
vi.mock('../contexts/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../services/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
const zone = { id: 4, name: 'North zone', code: 'NORTH', city: 'Delhi', active: true, schoolCount: 2, adminEmail: '' };
const grants = ['zone:read', 'zone:manage', 'zone:assign_school', 'user:create', 'school:read'];
const page = () => <MemoryRouter initialEntries={['/zones']}><Routes>
  <Route path="/zones" element={<ZoneManagementPage />} /><Route path="/dashboard" element={<p>Workspace</p>} />
</Routes></MemoryRouter>;
beforeEach(() => {
  vi.clearAllMocks();
  auth.user = { role: 'OPERATOR_SUPERADMIN', permissions: [...grants] };
  vi.mocked(api.get).mockResolvedValue({ data: [zone] });
  vi.mocked(api.post).mockResolvedValue({ data: {} });
});
afterEach(cleanup);

describe('/zones primary-role and capability policy', () => {
  it('loads for Operator Superadmin with realistic zone grants and no platform:admin', async () => {
    render(page());
    expect(await screen.findByRole('heading', { name: 'Zone management' })).toBeInTheDocument();
    expect(await screen.findByRole('row', { name: /North zone/ })).toBeInTheDocument();
    expect(api.get).toHaveBeenCalledWith('/zones');
    expect(screen.getByRole('button', { name: '+ New zone' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Set admin' })).toBeInTheDocument();
  });
  it.each(['SUPERADMIN', 'OPERATIONS', 'ADMIN'])('denies %s before fetching even with stale platform and zone grants', async role => {
    auth.user = { role, permissions: [...grants, 'platform:admin'] };
    render(page());
    expect(await screen.findByText('Workspace')).toBeInTheDocument();
    expect(api.get).not.toHaveBeenCalled();
    expect(api.post).not.toHaveBeenCalled();
  });
  it('denies the new role without zone:read before fetching', async () => {
    auth.user.permissions = grants.filter(code => code !== 'zone:read');
    render(page());
    expect(await screen.findByText('Workspace')).toBeInTheDocument();
    expect(api.get).not.toHaveBeenCalled();
  });
  it('keeps a zone reader read-only', async () => {
    auth.user.permissions = ['zone:read'];
    render(page());
    expect(await screen.findByRole('row', { name: /North zone/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /New zone|Set admin|Create zone|Save admin/ })).not.toBeInTheDocument();
    expect(api.post).not.toHaveBeenCalled();
  });
  it('requires both zone assignment and user creation capabilities to offer administrator provisioning', async () => {
    auth.user.permissions = ['zone:read', 'zone:assign_school'];
    render(page());
    expect(await screen.findByRole('row', { name: /North zone/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Set admin' })).not.toBeInTheDocument();
    expect(api.post).not.toHaveBeenCalled();
  });
  it('creates a zone with zone:manage and provisions its administrator with the corresponding grants', async () => {
    render(page());
    await screen.findByRole('row', { name: /North zone/ });
    fireEvent.click(screen.getByRole('button', { name: '+ New zone' }));
    fireEvent.change(screen.getByPlaceholderText('Name'), { target: { value: 'West zone' } });
    fireEvent.change(screen.getByPlaceholderText('Code'), { target: { value: 'WEST' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create zone' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/zones', expect.objectContaining({ name: 'West zone', code: 'WEST' })));
    fireEvent.click(screen.getByRole('button', { name: 'Set admin' }));
    fireEvent.change(screen.getByPlaceholderText('Full name'), { target: { value: 'Zone administrator' } });
    fireEvent.change(screen.getByPlaceholderText('Email'), { target: { value: 'zone@example.test' } });
    fireEvent.change(screen.getByPlaceholderText('Temporary password'), { target: { value: 'fixture-password-123' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save admin' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/users/provisioning/zones/4/admin', expect.objectContaining({ email: 'zone@example.test' })));
  });
  it('unmounts an open mutation form if its permission is revoked', async () => {
    const view = render(page());
    await screen.findByRole('row', { name: /North zone/ });
    fireEvent.click(screen.getByRole('button', { name: '+ New zone' }));
    expect(screen.getByRole('button', { name: 'Create zone' })).toBeInTheDocument();
    auth.user.permissions = ['zone:read'];
    view.rerender(page());
    expect(screen.queryByRole('button', { name: 'Create zone' })).not.toBeInTheDocument();
    expect(api.post).not.toHaveBeenCalled();
  });
});
