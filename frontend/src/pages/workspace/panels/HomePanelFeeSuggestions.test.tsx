import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HomePanel } from './HomePanel';
import api from '../../../services/api';
import type { WorkspaceData } from '../../../types/workspace';

// Fee suggestions were gated on fee:report, a permission no role has ever held, so nobody saw
// them. They now follow fee:read, the permission the fee screens and reports they lead to require.
const permissions = vi.hoisted(() => ({ granted: [] as string[] }));
vi.mock('../../../services/api');
vi.mock('../../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: (code: string) => permissions.granted.includes(code) }) }));
vi.mock('../../../api/dashboardCommandCenterApi', () => ({ fetchCommandCenterMetrics: () => Promise.resolve({
  fees: { defaulterCount: 0, totalOverdueAmountPaise: 0, oldestDueDays: 0 },
  photography: { eventId: null, collectedAmount: 0, pendingAmount: 0, targetAmount: 0 },
  lifecycle: { pendingReviewCount: 0, longAbsenceCount: 0 },
  attendance: { sectionsBelowThresholdCount: 0, thresholdPercent: 75 },
  vendorDues: { catalogOrderCount: 0, catalogOrderTotalPaise: 0, firefightingCount: 0, firefightingTotalPaise: 0, totalDuesPaise: 0 },
  reorderSignals: { alertCount: 0 },
}) }));
vi.mock('../dashboard/components/BroadcastDrafts', () => ({ BroadcastDrafts: () => null }));
vi.mock('../dashboard/drawers/FeeDefaultersDrawer', () => ({ FeeDefaultersDrawer: () => null }));
vi.mock('../dashboard/drawers/ClassPhotographyDrawer', () => ({ ClassPhotographyDrawer: () => null }));
vi.mock('../dashboard/drawers/StudentReviewDrawer', () => ({ StudentReviewDrawer: () => null }));
vi.mock('../dashboard/drawers/LowAttendanceDrawer', () => ({ LowAttendanceDrawer: () => null }));
vi.mock('../dashboard/drawers/VendorDuesDrawer', () => ({ VendorDuesDrawer: () => null }));
vi.mock('../dashboard/drawers/ReorderSignalsDrawer', () => ({ ReorderSignalsDrawer: () => null }));

const workspace = {
  school: { name: 'Test School', meta: '2026-27' },
  dashboard: { students: 12, sections: 2, attendancePercent: 0, attendancePresent: 0, attendanceSubmittedSections: 0, attendanceState: 'NOT_STARTED', feeCollectedLakh: 0, feeTargetLakh: 0, feesConfigured: false, feeOverdueCount: 0, firefightingActive: 0, pendingApprovals: 0 },
  recentActivity: [], staff: [], annualPlan: { terms: [] }, orders: [], firefighting: { requests: [] },
} as WorkspaceData;

const suggestion = (id: string, module: string, title: string) => ({
  id, module, urgency: 'MEDIUM', sourceType: 'test', sourceId: id, createdAt: '2026-12-24T10:00:00Z',
  title, reason: 'Synthetic suggestion', impact: 'Test impact', currentState: null, targetState: null, ctaLabel: null,
});

describe('Fee suggestions on the dashboard', () => {
  beforeEach(() => {
    vi.mocked(api.get).mockImplementation((url: string) => Promise.resolve({ data: url === '/reporting/command-center/actions'
      ? [suggestion('fee-1', 'fees', 'Follow up overdue fee balances'), suggestion('att-1', 'attendance', 'Submit the attendance register')]
      : [] }) as never);
  });
  afterEach(() => { cleanup(); vi.clearAllMocks(); });

  it('shows a fee suggestion to a role that holds fee:read', async () => {
    permissions.granted = ['report:read', 'fee:read', 'attendance:read'];
    render(<HomePanel workspace={workspace} setPanel={vi.fn()} moduleAccess={{ erp: true, supplyOs: true }} />);
    expect(await screen.findByText('Submit the attendance register')).toBeInTheDocument();
    expect(screen.getByText('Follow up overdue fee balances')).toBeInTheDocument();
  });

  it('hides fee suggestions from a Teacher, who has no fee access', async () => {
    permissions.granted = ['report:read', 'attendance:read', 'attendance:manage', 'student:read'];
    render(<HomePanel workspace={workspace} setPanel={vi.fn()} moduleAccess={{ erp: true, supplyOs: true }} />);
    expect(await screen.findByText('Submit the attendance register')).toBeInTheDocument();
    expect(screen.queryByText('Follow up overdue fee balances')).not.toBeInTheDocument();
  });
});
