import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import ProtectedRoute from './ProtectedRoute';

const auth = vi.hoisted(() => ({ user: { role: 'SUPERADMIN', permissions: ['platform:admin', 'school:read'] }, loading: false }));
vi.mock('../contexts/AuthContext', () => ({ useAuth: () => auth }));
afterEach(cleanup);

describe('platform management routes', () => {
  it.each(['/schools', '/zones'])('does not mount management on %s for Superadmin with stale grants', path => {
    render(<MemoryRouter initialEntries={[path]}><Routes>
      <Route path={path} element={<ProtectedRoute platformManagement><p>Management</p></ProtectedRoute>} />
      <Route path="/dashboard" element={<p>Workspace</p>} />
    </Routes></MemoryRouter>);
    expect(screen.queryByText('Management')).not.toBeInTheDocument();
    expect(screen.getByText('Workspace')).toBeInTheDocument();
  });
});
