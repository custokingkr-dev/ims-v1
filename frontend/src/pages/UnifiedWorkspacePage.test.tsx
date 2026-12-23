import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import UnifiedWorkspacePage from './UnifiedWorkspacePage';
import api from '../services/api';
import { useDraftDirty, useWorkspaceDraft } from './workspace/WorkspaceDrafts';

const state = vi.hoisted(() => ({ user: { userId: 1, branchId: 7, zoneId: null as number | null, role: 'ADMIN', fullName: 'School admin' }, permissions: ['student:read', 'student:create'], modules: ['ERP'], logout: vi.fn() }));
vi.mock('../services/api');
vi.mock('../contexts/AuthContext', () => ({ useAuth: () => ({ user: state.user, logout: state.logout }) }));
vi.mock('../hooks/usePermissions', () => ({ usePermissions: () => ({ can: (code: string) => state.permissions.includes(code), canAny: (codes: string[]) => codes.some(code => state.permissions.includes(code)) }) }));
vi.mock('./workspace/panels/HomePanel', () => ({ HomePanel: () => <p>School dashboard content</p> }));
vi.mock('./workspace/panels/StudentsPanel', () => ({ StudentsPanel: ({ setPanel }: { setPanel: (key: string) => void }) => <button onClick={() => setPanel('addstudent')}>Start admission</button> }));
vi.mock('./workspace/panels/AddStudentPanel', () => ({ AddStudentPanel: () => {
  const [name, setName] = useWorkspaceDraft('test-admission', '');
  useDraftDirty('test-admission', !!name);
  return <><p>Admission form content</p><input aria-label="Draft student name" value={name} onChange={event => setName(event.target.value)} /></>;
} }));

function LocationControls() {
  const location = useLocation();
  const navigate = useNavigate();
  return <><output aria-label="Current URL">{location.search}</output><button onClick={() => navigate(-1)}>Browser Back</button></>;
}
function mount(url: string) {
  return render(<MemoryRouter initialEntries={[url]}><LocationControls /><UnifiedWorkspacePage /></MemoryRouter>);
}
afterEach(() => { cleanup(); vi.restoreAllMocks(); });
beforeEach(() => {
  localStorage.clear();
  state.logout.mockClear();
  state.user = { userId: 1, branchId: 7, zoneId: null, role: 'ADMIN', fullName: 'School admin' };
  state.permissions = ['student:read', 'student:create'];
  state.modules = ['ERP'];
  vi.mocked(api.get).mockReset();
  vi.mocked(api.get).mockImplementation((url: string) => Promise.resolve({ data: url.endsWith('/modules/active') ? state.modules.map(moduleCode => ({ moduleCode })) : { school: { name: 'School' }, dashboard: {}, recentActivity: [], staff: [] } }));
});

describe('task-addressable workspace navigation', () => {
  it('exposes own WhatsApp preferences in the Operator header', async () => {
    state.user.role = 'OPERATIONS';state.permissions = ['notebook-tracker:read'];
    mount('/dashboard?panel=nb-work');
    expect(await screen.findByRole('button', { name: 'My WhatsApp' })).toBeInTheDocument();
  });
  const platformGrants = ['platform:admin', 'order:read', 'notebook-tracker:read', 'workflow:setup', 'order:create', 'invoice:read', 'report:read', 'student:photo-import', 'student:export', 'school:read', 'catalog:manage', 'firefighting:read'];
  const archivedGroups = JSON.stringify({ Operations: true, Schools: true, Analytics: true, 'Urgent Procurement': true });

  it('lets Superadmin create a separate Operator Superadmin without adding a fourth panel', async () => {
    state.user.role = 'SUPERADMIN';
    state.permissions = ['order:read', 'notebook-tracker:read', 'operator-superadmin:create'];
    vi.mocked(api.get).mockResolvedValue({ data: [] });
    const view = mount('/dashboard?panel=orders');
    fireEvent.click(await screen.findByRole('button', { name: 'Create Operator Superadmin' }));
    expect(screen.getByRole('dialog', { name: 'Create Operator Superadmin' })).toBeInTheDocument();
    expect(Array.from(document.querySelectorAll('.ck-nav-label')).map(node => node.textContent))
      .toEqual(['Order approvals', 'All orders', 'Order workflows']);
    state.permissions = ['order:read', 'notebook-tracker:read'];
    view.rerender(<MemoryRouter><LocationControls /><UnifiedWorkspacePage /></MemoryRouter>);
    expect(screen.queryByRole('dialog', { name: 'Create Operator Superadmin' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Create Operator Superadmin' })).not.toBeInTheDocument();
  });

  it('does not restore former Superadmin panels from saved expanded navigation groups', async () => {
    state.user.role = 'SUPERADMIN';
    state.permissions = platformGrants;
    localStorage.setItem('ck_nav_groups:SUPERADMIN', archivedGroups);
    localStorage.setItem('ck_nav_groups:OPERATOR_SUPERADMIN', archivedGroups);
    vi.mocked(api.get).mockResolvedValue({ data: [] });
    mount('/dashboard?panel=sa-invoices');
    await waitFor(() => expect(screen.getByLabelText('Current URL')).toHaveTextContent('?panel=orders'));
    expect(Array.from(document.querySelectorAll('.ck-nav-label')).map(node => node.textContent)).toEqual(['Order approvals', 'All orders', 'Order workflows']);
    expect(screen.queryByRole('button', { name: /Manage schools/ })).not.toBeInTheDocument();
    expect(vi.mocked(api.get).mock.calls.some(([path]) => /^\/(billing|reporting|workflows|sa\/schools|schools)/.test(path))).toBe(false);
  });

  it('unmounts open setup and recalculates the menu immediately when the same account changes to Superadmin', async () => {
    state.user.role = 'OPERATOR_SUPERADMIN';
    state.permissions = platformGrants;
    localStorage.setItem('ck_nav_groups:SUPERADMIN', archivedGroups);
    localStorage.setItem('ck_nav_groups:OPERATOR_SUPERADMIN', archivedGroups);
    vi.mocked(api.get).mockResolvedValue({ data: [] });
    const view = mount('/dashboard?panel=sa-nb-admin');
    // Load the real lazy setup module before switching roles; its workbook imports can exceed the default query timeout
    // while the full suite transforms other panels in parallel.
    expect(await screen.findByRole('tablist', { name: 'Set-up sections' }, { timeout: 5000 })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Invoices' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Manage schools/ })).toBeInTheDocument();
    const before = vi.mocked(api.get).mock.calls.length;
    state.user = { ...state.user, role: 'SUPERADMIN' };
    view.rerender(<MemoryRouter><LocationControls /><UnifiedWorkspacePage /></MemoryRouter>);
    expect(screen.queryByRole('tablist', { name: 'Set-up sections' })).not.toBeInTheDocument();
    expect(Array.from(document.querySelectorAll('.ck-nav-label')).map(node => node.textContent)).toEqual(['Order approvals', 'All orders', 'Order workflows']);
    expect(screen.queryByRole('button', { name: /Manage schools/ })).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByLabelText('Current URL')).toHaveTextContent('?panel=orders'));
    expect(vi.mocked(api.get).mock.calls.slice(before).some(([path]) => /^\/(billing|reporting|workflows|sa\/schools|schools)/.test(path))).toBe(false);
  });

  it('retains unsaved admission across task navigation and honors a cancelled sign-out', async () => {
    mount('/dashboard?panel=addstudent');
    fireEvent.change(await screen.findByLabelText('Draft student name'), { target: { value: 'Unfinished admission' } });
    fireEvent.click(screen.getByRole('button', { name: 'Students' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Start admission' }));
    expect(await screen.findByLabelText('Draft student name')).toHaveValue('Unfinished admission');
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(confirm).toHaveBeenCalledOnce();
    expect(state.logout).not.toHaveBeenCalled();
    expect(screen.getByLabelText('Current URL')).toHaveTextContent('?panel=addstudent');
    const refresh = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(refresh);
    expect(refresh.defaultPrevented).toBe(true);
  });
  it('restores a bookmarked panel, writes task URLs, and honors browser Back', async () => {
    mount('/dashboard?panel=students');
    fireEvent.click(await screen.findByRole('button', { name: 'Start admission' }));
    expect(await screen.findByText('Admission form content')).toBeInTheDocument();
    expect(screen.getByLabelText('Current URL')).toHaveTextContent('?panel=addstudent');
    fireEvent.click(screen.getByRole('button', { name: 'Browser Back' }));
    expect(await screen.findByRole('button', { name: 'Start admission' })).toBeInTheDocument();
    expect(document.querySelector('.ck-sidebar')).toHaveClass('pinned');
  });

  it.each(['sa-schools', 'za-schools', 'unknown'])('rejects inaccessible or unknown panel %s', async panel => {
    mount(`/dashboard?panel=${panel}`);
    expect(await screen.findByText('School dashboard content')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByLabelText('Current URL')).toHaveTextContent('?panel=home'));
  });

  it('checks permissions on student subpanel URLs', async () => {
    state.permissions = ['student:read'];
    mount('/dashboard?panel=addstudent');
    expect(await screen.findByText('School dashboard content')).toBeInTheDocument();
    expect(screen.queryByText('Admission form content')).not.toBeInTheDocument();
  });

  it('does not request order data for a denied orders bookmark', async () => {
    mount('/dashboard?panel=orders');
    expect(await screen.findByText('School dashboard content')).toBeInTheDocument();
    expect(vi.mocked(api.get).mock.calls.some(([url]) => url.startsWith('/catalog/orders'))).toBe(false);
  });

  it('checks school module entitlements before opening a bookmark', async () => {
    state.modules = [];
    localStorage.setItem('ck_nav_pinned', '0');
    mount('/dashboard?panel=students');
    expect(await screen.findByText('School dashboard content')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Start admission' })).not.toBeInTheDocument();
    expect(document.querySelector('.ck-sidebar')).not.toHaveClass('pinned');
  });
});
