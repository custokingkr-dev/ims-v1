import { useEffect } from 'react';
import { useSearchParams } from 'react-router-dom';
import type { AuthUser } from '../../types/auth';
import { isPlatformRole } from '../../types/auth';
import { ORDER_WORKFLOW_URL_KEYS } from '../../features/orders/list/filters';
import {
  type PanelKey,
  ACCOUNTANT_NAV_SECTIONS, ADMIN_NAV_SECTIONS, OPERATIONS_NAV_SECTIONS,
  SUPERADMIN_NAV_SECTIONS, OPERATOR_SUPERADMIN_NAV_SECTIONS, TEACHER_NAV_SECTIONS, VIEWER_NAV_SECTIONS,
  ZONE_ADMIN_NAV_SECTIONS, PANEL_TITLES, filterNavSectionsForModules,
} from './config';

interface WorkspaceNavigationOptions {
  role: AuthUser['role'] | undefined;
  activeModules: Set<string> | null;
  can: (permission: string) => boolean;
  canAny: (permissions: string[]) => boolean;
  /** An operator whose only assignments are catalogue items at a school; see {@link isItemOnlyOperator}. */
  itemOnlyOperator?: boolean;
}

/**
 * An operator assigned only to catalogue items (for example NOTEBOOKS or FLIERS at a school) and to no school as a whole.
 * They work those items' orders in the order workflows and nothing else (owner decision D2), so their workspace offers
 * order workflows and explicitly granted Telegram messaging, even though they hold order:read for workflow calls.
 */
export function isItemOnlyOperator(user: Pick<AuthUser, 'role' | 'operatorSchools' | 'operatorScopes'> | null | undefined): boolean {
  return user?.role === 'OPERATIONS' && !user.operatorSchools?.length && !!user.operatorScopes?.length;
}

const ITEM_ONLY_PANELS: PanelKey[] = ['nb-work', 'telegram'];

/** Owns task URLs and UI permission/entitlement policy; server authorization remains authoritative. */
export function useWorkspaceNavigation({ role, activeModules, can, canAny, itemOnlyOperator = false }: WorkspaceNavigationOptions) {
  const [searchParams, setSearchParams] = useSearchParams();
  const isPlatformAdmin = isPlatformRole(role);
  const isOperatorSuperadmin = role === 'OPERATOR_SUPERADMIN';
  const isZoneAdmin = !isPlatformAdmin && (role === 'ZONE_ADMIN' || can('zone:manage'));
  const isOperations = role === 'OPERATIONS';
  const isAccountant = role === 'ACCOUNTANT';
  const isTeacher = role === 'TEACHER';
  const isViewer = role === 'VIEWER';
  const defaultPanel: PanelKey = isOperatorSuperadmin
    ? 'nb-work'
    : isPlatformAdmin
    ? 'orders'
    : itemOnlyOperator
      ? 'nb-work'
    : isOperations
      ? 'nb-work'
    : isZoneAdmin
      ? 'za-overview'
      : 'home';

  const requestedPanel = searchParams.get('panel');
  const panel = requestedPanel && Object.prototype.hasOwnProperty.call(PANEL_TITLES, requestedPanel) ? requestedPanel as PanelKey : defaultPanel;
  const setPanel = (nextPanel: PanelKey, replace = false) => {
    setSearchParams(previous => {
      const next = new URLSearchParams(previous);
      next.set('panel', nextPanel);
      if (nextPanel !== 'ff-new') next.delete('request');
      // Choosing a panel shows its first screen: an open order closes, and the order workflow list's filters only belong
      // to that list (design section 4.1).
      next.delete('order');
      if (nextPanel !== 'nb-work') for (const key of ORDER_WORKFLOW_URL_KEYS) next.delete(key);
      return next;
    }, { replace });
  };

  // ffEditingCode: passed into FirefightingNewPanel when opening a draft from the dashboard.
  const ffEditingCode = panel === 'ff-new' ? searchParams.get('request') : null;
  const openFfDraft = (code: string) => setSearchParams({ panel: 'ff-new', request: code });

  const currentTitle = isPlatformAdmin && panel === 'orders'
    ? 'Supply order approvals'
    : PANEL_TITLES[panel];

  const rawNavSections = isOperatorSuperadmin
    ? OPERATOR_SUPERADMIN_NAV_SECTIONS
    : isPlatformAdmin
    ? SUPERADMIN_NAV_SECTIONS
    : isZoneAdmin
      ? ZONE_ADMIN_NAV_SECTIONS
      : isOperations
        ? OPERATIONS_NAV_SECTIONS
        : isAccountant
          ? ACCOUNTANT_NAV_SECTIONS
          : isTeacher
            ? TEACHER_NAV_SECTIONS
            : isViewer
              ? VIEWER_NAV_SECTIONS
              : ADMIN_NAV_SECTIONS;

  // Filter out nav items gated by a module the school hasn't been entitled to.
  // Items without a `module` field, and everything for platform admins, are always shown.
  const panelPermissionAny = (key: PanelKey): string[] | null => {
    switch (key) {
      case 'students': return ['student:read'];
      case 'addstudent': return ['student:create'];
      case 'bulkimport': return ['student:import'];
      case 'photoimport': return ['student:photo-import'];
      case 'studentexport': return ['student:export'];
      case 'attendance': return ['attendance:read'];
      case 'timetable': return ['timetable:read'];
      case 'staff': return ['staff:read'];
      case 'staff-logins': return ['user:create'];
      case 'classsetup': return ['school:update'];
      case 'fees': return ['fee:read', 'payment:read'];
      case 'feestructure': return ['fee_structure:read', 'fee:read'];
      case 'catalog': return ['order:read'];
      case 'orders': return ['order:read'];
      case 'sa-all-orders': return ['order:read'];
      case 'sa-nb-admin': return ['workflow:setup'];
      case 'vendor-categories': return ['vendor-category:manage'];
      case 'whatsapp-alerts': return ['notification:read'];
      case 'telegram': return ['telegram:read'];
      case 'sa-new-order': return ['order:create'];
      case 'sa-invoices': return ['invoice:read'];
      case 'sa-schools': return ['school:read'];
      case 'sa-erp': return ['report:read'];
      case 'sa-revenue': return ['report:read'];
      case 'sa-catalog': return ['catalog:manage'];
      case 'nb-work': return ['notebook-tracker:read'];
      case 'planning': return ['plan:read', 'order:read'];
      case 'ff-dashboard': return ['firefighting:read'];
      case 'ff-new': return ['firefighting:create'];
      case 'ff-approvals': return ['firefighting:approve'];
      case 'ff-orders': return ['firefighting:read'];
      default: return null;
    }
  };
  const panelAllowedByPermission = (key: PanelKey) => {
    const required = panelPermissionAny(key);
    return !required || canAny(required);
  };
  const entitlementsReady = isPlatformAdmin || activeModules !== null;
  const resolvedActiveModules = activeModules ?? new Set<string>();
  const moduleFilteredSections = isPlatformAdmin || !entitlementsReady
    ? rawNavSections
    : filterNavSectionsForModules(rawNavSections, resolvedActiveModules);
  const navSections = moduleFilteredSections
        .map(section => ({ ...section, items: section.items.filter(item => panelAllowedByPermission(item.key)
          && (!itemOnlyOperator || ITEM_ONLY_PANELS.includes(item.key))) }))
        .filter(section => section.items.length > 0);
  const allowedPanelKeys = navSections.flatMap(section => section.items.map(item => item.key));
  const studentSubpanelAllowed = (panel === 'addstudent' || panel === 'bulkimport')
    && allowedPanelKeys.includes('students')
    && panelAllowedByPermission(panel);
  const feeSubpanelAllowed = panel === 'feestructure' && allowedPanelKeys.includes('fees') && panelAllowedByPermission(panel);
  const panelAllowed = allowedPanelKeys.includes(panel) || studentSubpanelAllowed || feeSubpanelAllowed;
  const dashboardModuleAccess = {
    erp: isPlatformAdmin || resolvedActiveModules.has('ERP'),
    supplyOs: isPlatformAdmin || resolvedActiveModules.has('SUPPLY_OS'),
  };

  useEffect(() => {
    if (!entitlementsReady) return;
    if (!panelAllowed && allowedPanelKeys.length) {
      setPanel(allowedPanelKeys.includes(defaultPanel) ? defaultPanel : allowedPanelKeys[0], true);
    } else if (!requestedPanel || !Object.prototype.hasOwnProperty.call(PANEL_TITLES, requestedPanel)) {
      setPanel(panel, true);
    }
  }, [allowedPanelKeys.join('|'), defaultPanel, panel, panelAllowed, entitlementsReady, requestedPanel]);

  return {
    role, isPlatformAdmin, isOperatorSuperadmin, isZoneAdmin, isOperations, isTeacher,
    panel, setPanel, openFfDraft, ffEditingCode, currentTitle,
    navSections, panelAllowed, entitlementsReady, dashboardModuleAccess,
  };
}
