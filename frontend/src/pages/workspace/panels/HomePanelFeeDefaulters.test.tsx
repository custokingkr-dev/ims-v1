import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HomePanel } from './HomePanel';
import api from '../../../services/api';
import type { WorkspaceData } from '../../../types/workspace';

// The defaulters list (names, parents' phones, amounts due) now needs fee:read on the server, so
// the dashboard offers its card only to roles that can open it: not Teachers or Operators.
const permissions = vi.hoisted(() => ({ granted: [] as string[] }));
vi.mock('../../../services/api');
vi.mock('../../../hooks/usePermissions', () => ({ usePermissions: () => ({ can: (code: string) => permissions.granted.includes(code) }) }));
vi.mock('../../../api/dashboardCommandCenterApi', () => ({ fetchCommandCenterMetrics: () => Promise.resolve({
  fees: { defaulterCount: 3, totalOverdueAmountPaise: 250000, oldestDueDays: 31 },
  photography: { eventId: null, collectedAmount: 0, pendingAmount: 0, targetAmount: 0 },
  lifecycle: { pendingReviewCount: 0, longAbsenceCount: 0 },
  attendance: { sectionsBelowThresholdCount: 1, thresholdPercent: 75 },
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

describe('Fee Defaulters card', () => {
  beforeEach(() => { vi.mocked(api.get).mockResolvedValue({ data: [] }); });
  afterEach(() => { cleanup(); vi.clearAllMocks(); });

  it('is offered to a role that holds fee:read', async () => {
    permissions.granted = ['report:read', 'fee:read', 'attendance:read'];
    render(<HomePanel workspace={workspace} setPanel={vi.fn()} moduleAccess={{ erp: true, supplyOs: true }} />);
    expect(await screen.findByText('Low Attendance Sections')).toBeInTheDocument();
    expect(screen.getByText('Fee Defaulters')).toBeInTheDocument();
  });

  it('is not offered to a Teacher, who cannot open the list', async () => {
    permissions.granted = ['report:read', 'attendance:read', 'attendance:manage', 'student:read'];
    render(<HomePanel workspace={workspace} setPanel={vi.fn()} moduleAccess={{ erp: true, supplyOs: true }} />);
    expect(await screen.findByText('Low Attendance Sections')).toBeInTheDocument();
    expect(screen.queryByText('Fee Defaulters')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'View Defaulters' })).not.toBeInTheDocument();
  });
});
