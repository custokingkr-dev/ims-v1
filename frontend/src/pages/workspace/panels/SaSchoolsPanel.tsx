import { photoImportClient } from '../../../services/photoImportApi';
import { useEffect, useState } from 'react';
import api from '../../../services/api';
import { createTenantSchoolClient } from '../../../generated/tenantSchoolClient';
import { ModuleShell, Field, PanelMessage, Stat } from '../ui';
import { formatMoney } from '../utils';
import { DEFAULT_SCHOOL_TIME_ZONE, SCHOOL_TIME_ZONES } from '../../../utils/timeZones';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { DEFAULT_SCHOOL_LOCALIZATION, SCHOOL_COUNTRY_PRESETS, formatSchoolCurrency, localizationForCountry } from '../../../utils/schoolLocalization';
import {
  SCHOOL_ORDER_CODE_HELPER, firstFreeSchoolOrderCode, normaliseSchoolOrderCode, schoolOrderCodeError, suggestSchoolOrderCode,
} from '../../../features/orders/vendors/codes';

type RoleAssignmentRow = {
  userId: number;
  userEmail?: string;
  userFullName?: string;
  schoolId: number | null;
  roleName: string;
  active: boolean;
};

type AccountSummary = {
  userId: number;
  email: string;
  fullName?: string;
};

function addAccountOnce(list: AccountSummary[], account: AccountSummary) {
  if (!account.email) return;
  if (!list.some((value) => value.userId === account.userId || value.email.toLowerCase() === account.email.toLowerCase())) {
    list.push(account);
  }
}

function accountList(school: any, listField: 'adminAccounts' | 'operatorAccounts', fallbackField: 'adminEmail' | 'operationsEmail') {
  const accounts = Array.isArray(school[listField]) ? school[listField] : [];
  if (accounts.length > 0) return accounts as AccountSummary[];
  return school[fallbackField] ? [{ userId: 0, email: school[fallbackField] }] : [];
}

function renderAccountList(accounts: AccountSummary[]) {
  if (accounts.length === 0) return <span style={{ color: 'var(--ink3)' }}>-</span>;
  return (
    <div style={{ display: 'grid', gap: 4, minWidth: 180 }}>
      {accounts.map((account) => (
        <span key={`${account.userId}:${account.email}`} style={{ overflowWrap: 'anywhere', fontSize: 13 }}>
          {account.email}
        </span>
      ))}
    </div>
  );
}

const YEAR_START_MONTHS = [
  ['1', 'January'],
  ['2', 'February'],
  ['3', 'March'],
  ['4', 'April'],
  ['5', 'May'],
  ['6', 'June'],
  ['7', 'July'],
  ['8', 'August'],
  ['9', 'September'],
  ['10', 'October'],
  ['11', 'November'],
  ['12', 'December'],
] as const;

const MAX_CLASS_COUNT = 15;
// School create and patch carry the order code (design D12), so they go through the typed tenant-school contract.
const tenantSchools = createTenantSchoolClient(api);
const EMPTY_ONBOARD_FORM = { name: '', shortCode: '', orderCode: '', city: '', state: '', contactEmail: '', contactPhone: '', classCount: '15', sectionCount: '2', academicYearStartMonth: '4', financialYearStartMonth: '4', ...DEFAULT_SCHOOL_LOCALIZATION };

function academicStartLabel(value?: number | string) {
  const month = String(value || 4);
  return YEAR_START_MONTHS.find(([id]) => id === month)?.[1] || 'April';
}

function financialStartLabel(value?: number | string) {
  const month = String(value || 4);
  return YEAR_START_MONTHS.find(([id]) => id === month)?.[1] || 'April';
}

function setupStatus(school: any) {
  const hasAdmin = accountList(school, 'adminAccounts', 'adminEmail').length > 0;
  const driveReady = school.photoImportFolder?.status === 'READY';
  return { ready: hasAdmin && driveReady, hasAdmin, driveReady };
}

export function SaSchoolsPanel() {
  const { user } = useAuth();
  const { can } = usePermissions();
  const platformOperator = user?.role === 'OPERATOR_SUPERADMIN';
  const canCreate = platformOperator && can('school:create');
  const canUpdate = platformOperator && can('school:update');
  const canProvision = platformOperator && can('student:photo-import');
  const [saSchools, setSaSchools] = useState<any[]>([]);
  const [saSchoolsLoading, setSaSchoolsLoading] = useState(false);
  const [saSchoolsError, setSaSchoolsError] = useState('');
  const [saOnboardOpen, setSaOnboardOpen] = useState(false);
  const [saOnboardForm, setSaOnboardForm] = useState(EMPTY_ONBOARD_FORM);
  const [saOnboardErrors, setSaOnboardErrors] = useState<Record<string, string>>({});
  const [saOnboardSaving, setSaOnboardSaving] = useState(false);
  // The order code follows the name and city as a suggestion until it is typed in; then it is left alone (design D12).
  const [orderCodeTyped, setOrderCodeTyped] = useState(false);
  const [toast, setToast] = useState<string | null>(null);
  const [editSchool, setEditSchool] = useState<any | null>(null);
  const [editForm, setEditForm] = useState({ classCount: '15', sectionCount: '2', orderCode: '', ...DEFAULT_SCHOOL_LOCALIZATION });
  const [editError, setEditError] = useState('');
  const [editSaving, setEditSaving] = useState(false);

  const openEdit = (school: any) => {
    if (!canUpdate) return;
    setEditSchool(school);
    setEditForm({
      orderCode: school.orderCode || '',
      classCount: String(school.configuredClassCount ?? MAX_CLASS_COUNT),
      sectionCount: String(school.configuredSectionCount ?? 2),
      timeZone: school.timeZone || DEFAULT_SCHOOL_TIME_ZONE,
      countryCode: school.countryCode || DEFAULT_SCHOOL_LOCALIZATION.countryCode,
      locale: school.locale || DEFAULT_SCHOOL_LOCALIZATION.locale,
      currencyCode: school.currencyCode || DEFAULT_SCHOOL_LOCALIZATION.currencyCode,
      phoneRegion: school.phoneRegion || school.countryCode || DEFAULT_SCHOOL_LOCALIZATION.phoneRegion,
    });
    setEditError('');
  };

  const submitEdit = async () => {
    if (!canUpdate || !editSchool) return;
    const classCount = Number(editForm.classCount || 0);
    const sectionCount = Number(editForm.sectionCount || 0);
    if (!Number.isInteger(classCount) || classCount < 1 || classCount > MAX_CLASS_COUNT) { setEditError(`Classes must be between 1 and ${MAX_CLASS_COUNT}`); return; }
    if (!Number.isInteger(sectionCount) || sectionCount < 1 || sectionCount > 26) { setEditError('Sections must be between 1 and 26'); return; }
    // A school keeps an order code once it has one; a changed code applies to new orders only.
    const orderCode = normaliseSchoolOrderCode(editForm.orderCode);
    const codeChanged = orderCode !== (editSchool.orderCode || '');
    const codeError = codeChanged ? schoolOrderCodeError(orderCode, { allowBlank: false }) : '';
    if (codeError) { setEditError(`Order code: ${codeError}`); return; }
    setEditError(''); setEditSaving(true);
    try {
      await api.put(`/schools/${editSchool.id}/structure`, { classCount, sectionCount });
      await tenantSchools.updateSchool({ id: editSchool.id }, {
        ...(codeChanged ? { orderCode } : {}),
        timeZone: editForm.timeZone,
        countryCode: editForm.countryCode,
        locale: editForm.locale,
        currencyCode: editForm.currencyCode,
        phoneRegion: editForm.phoneRegion,
      });
      setToast(`${editSchool.name} structure updated`);
      setEditSchool(null);
      await loadSaSchools();
    } catch (e: any) {
      setEditError(e?.response?.data?.message || 'Update failed. Please try again.');
    } finally {
      setEditSaving(false);
    }
  };

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(null), 3500);
    return () => clearTimeout(t);
  }, [toast]);

  const loadSaSchools = async () => {
    setSaSchoolsLoading(true); setSaSchoolsError('');
    try {
      const [schoolsRes, assignmentsRes] = await Promise.all([
        api.get('/sa/schools'),
        api.get<RoleAssignmentRow[]>('/rbac/user-role-assignments', { params: { active: true, limit: 500 } })
          .catch(() => ({ data: [] as RoleAssignmentRow[] })),
      ]);
      const schools = Array.isArray(schoolsRes.data) ? schoolsRes.data : [];
      const accountMap: Record<number, { adminAccounts: AccountSummary[]; operatorAccounts: AccountSummary[] }> = {};
      for (const row of assignmentsRes.data || []) {
        if (row.schoolId == null || row.active === false) continue;
        const role = (row.roleName || '').toUpperCase();
        if (role !== 'ADMIN' && role !== 'OPERATIONS') continue;
        const account = {
          userId: row.userId,
          email: row.userEmail || `user #${row.userId}`,
          fullName: row.userFullName,
        };
        const bucket = accountMap[row.schoolId] ?? { adminAccounts: [], operatorAccounts: [] };
        if (role === 'ADMIN') addAccountOnce(bucket.adminAccounts, account);
        if (role === 'OPERATIONS') addAccountOnce(bucket.operatorAccounts, account);
        accountMap[row.schoolId] = bucket;
      }
      setSaSchools(schools.map((school: any) => ({ ...school, ...(accountMap[school.id] ?? {}) })));
    } catch (e: any) {
      setSaSchoolsError(e?.response?.data?.message || 'Failed to load schools.');
    } finally {
      setSaSchoolsLoading(false);
    }
  };

  useEffect(() => { void loadSaSchools(); }, []);

  const updateOnboardPlace = (patch: Partial<typeof EMPTY_ONBOARD_FORM>) => {
    setSaOnboardForm((current) => {
      const next = { ...current, ...patch };
      // The suggestion skips the codes the listed schools already use, as the server's derivation does (DPS2_GUR).
      const suggested = suggestSchoolOrderCode({ name: next.name, city: next.city, state: next.state });
      return orderCodeTyped ? next : { ...next, orderCode: firstFreeSchoolOrderCode(suggested, saSchools.map((school: any) => school.orderCode)) };
    });
  };

  const applyOnboardCountry = (countryCode: string) => {
    const localization = localizationForCountry(countryCode);
    setSaOnboardForm((current) => ({ ...current, ...(localization || { countryCode, phoneRegion: countryCode }) }));
  };

  const applyEditCountry = (countryCode: string) => {
    const localization = localizationForCountry(countryCode);
    setEditForm((current) => ({ ...current, ...(localization || { countryCode, phoneRegion: countryCode }) }));
  };

  const retryDriveProvisioning = async (school: any) => {
    if (!canProvision) return;
    try {
      const result = await photoImportClient.provisionFolder({ schoolId: school.id });
      setToast(result.status === 'READY' ? `${school.name} Drive folder is ready` : `${school.name} Drive status: ${result.status || 'unknown'}`);
      await loadSaSchools();
    } catch (e: any) {
      setToast(e?.response?.data?.message || `Drive provisioning failed for ${school.name}`);
    }
  };

  const submitSaOnboard = async () => {
    if (!canCreate) return;
    const errors: Record<string, string> = {};
    if (!saOnboardForm.name) errors.name = 'School name is required';
    if (!saOnboardForm.shortCode) errors.shortCode = 'Short code is required';
    if (!saOnboardForm.city) errors.city = 'City is required';
    const orderCodeError = schoolOrderCodeError(saOnboardForm.orderCode, { allowBlank: true });
    if (orderCodeError) errors.orderCode = orderCodeError;
    const classCount = Number(saOnboardForm.classCount || 0);
    const sectionCount = Number(saOnboardForm.sectionCount || 0);
    const academicYearStartMonth = Number(saOnboardForm.academicYearStartMonth || 0);
    const financialYearStartMonth = Number(saOnboardForm.financialYearStartMonth || 0);
    if (!Number.isInteger(classCount) || classCount < 1 || classCount > MAX_CLASS_COUNT) errors.classCount = `Classes must be between 1 and ${MAX_CLASS_COUNT}`;
    if (!Number.isInteger(sectionCount) || sectionCount < 1 || sectionCount > 26) errors.sectionCount = 'Sections must be between 1 and 26';
    if (!Number.isInteger(academicYearStartMonth) || academicYearStartMonth < 1 || academicYearStartMonth > 12) errors.academicYearStartMonth = 'Select a valid start month';
    if (!Number.isInteger(financialYearStartMonth) || financialYearStartMonth < 1 || financialYearStartMonth > 12) errors.financialYearStartMonth = 'Select a valid start month';
    if (Object.keys(errors).length) { setSaOnboardErrors(errors); return; }
    setSaOnboardErrors({}); setSaOnboardSaving(true);
    try {
      // An untouched suggestion or a blank code is sent as null: the server derives the code from the name and city and
      // adds a 2–9 suffix on a collision (design D12). Only a typed code is sent as it is, and refused if it is taken.
      const orderCode = orderCodeTyped ? normaliseSchoolOrderCode(saOnboardForm.orderCode) || null : null;
      const created = await tenantSchools.createSchool({ ...saOnboardForm, orderCode, classCount, sectionCount, academicYearStartMonth, financialYearStartMonth });
      const folderStatus = created?.photoImportFolder?.status;
      const codeNote = created?.orderCode ? ` with order code ${created.orderCode}` : '';
      setToast(folderStatus === 'READY'
        ? `${saOnboardForm.name} created${codeNote}. Add an administrator to complete setup.`
        : `${saOnboardForm.name} created${codeNote}. Drive setup needs attention (${folderStatus || 'unknown'}).`);
      setSaOnboardOpen(false);
      setSaOnboardForm(EMPTY_ONBOARD_FORM);
      setOrderCodeTyped(false);
      await loadSaSchools();
    } catch (e: any) {
      setSaOnboardErrors({ _: e?.response?.data?.message || 'Save failed. Please try again.' });
    } finally {
      setSaOnboardSaving(false);
    }
  };

  return (
    <>
      <ModuleShell title="School accounts" subtitle="All schools with admin and order value stats" actions={canCreate ? <button className="ck-btn ck-btn-g" onClick={() => setSaOnboardOpen(true)}>+ Onboard school</button> : undefined}>
        {!saSchoolsLoading && saSchools.length > 0 && (() => {
          const activeSchools = saSchools.filter((s: any) => s.active).length;
          const totalOrders = saSchools.reduce((n: number, s: any) => n + (s.ordersYTD ?? 0), 0);
          const totalGmvPaise = saSchools.reduce((n: number, s: any) => n + Number(s.gmvYTD ?? 0), 0);
          const pendingSetup = saSchools.filter((school: any) => !setupStatus(school).ready).length;
          return (
            <div className="ck-stats ck-s4" style={{ marginBottom: 18 }}>
              <Stat label="Active schools" value={activeSchools} sub={`${saSchools.length} total onboarded`} pill="Platform" tone="blue" />
              <Stat label="Orders YTD" value={totalOrders} sub="Supply orders across all schools" pill="All schools" tone="green" />
              <Stat label="Order value YTD" value={`₹${formatMoney(totalGmvPaise / 100)}`} sub="Platform GMV" pill="Gross" tone="orange" />
              <Stat label="Pending setup" value={pendingSetup} sub="Administrator or Drive action needed" pill={pendingSetup > 0 ? 'Action needed' : 'All set'} tone={pendingSetup > 0 ? 'red' : 'green'} />
            </div>
          );
        })()}
        <div className="ck-card">
          {saSchoolsLoading ? <PanelMessage>Loading schools…</PanelMessage>
          : saSchoolsError ? (
            <div className="ck-alert ck-alert-re" role="alert" style={{ margin: 16 }}>
              <div>{saSchoolsError}</div>
              <button className="ck-btn ck-btn-ghost" onClick={() => void loadSaSchools()}>Retry</button>
            </div>
          )
          : <div className="ck-table-wrap"><table className="ck-table">
            <thead><tr><th>School</th><th>Setup</th><th>Short code</th><th>Order code</th><th>City</th><th>Timezone</th><th>Classes</th><th>Sections / class</th><th>Academic start</th><th>Financial start</th><th>Admins</th><th>Operators</th><th className="ck-num">Orders YTD</th><th className="ck-num">Order Value YTD</th><th>ERP since</th><th></th></tr></thead>
            <tbody>
              {saSchools.length === 0
                ? <tr><td colSpan={16}><PanelMessage>No schools found.</PanelMessage></td></tr>
                : saSchools.map((school: any) => (
                  <tr key={school.id}>
                    <td><div className="tb">{school.name}</div><div className="ts">{school.active ? 'Active' : 'Inactive'} · {school.countryCode || 'IN'} · {school.currencyCode || 'INR'}</div></td>
                    <td><span className={`ck-pill ${setupStatus(school).ready ? 'ck-pill-gr' : 'ck-pill-am'}`}>{setupStatus(school).ready ? 'Ready' : 'Action needed'}</span><div className="ts">Admin {setupStatus(school).hasAdmin ? 'ready' : 'missing'} · Drive {school.photoImportFolder?.status || 'unknown'}</div></td>
                    <td>{school.shortCode || '—'}</td>
                    <td className="ck-whole">{school.orderCode || '—'}</td>
                    <td>{school.city || '—'}</td>
                    <td>{school.timeZone || DEFAULT_SCHOOL_TIME_ZONE}</td>
                    <td>{school.configuredClassCount ?? '—'}</td>
                    <td>{school.configuredSectionCount ?? '—'}</td>
                    <td>{academicStartLabel(school.academicYearStartMonth)}</td>
                    <td>{financialStartLabel(school.financialYearStartMonth)}</td>
                    <td>{renderAccountList(accountList(school, 'adminAccounts', 'adminEmail'))}</td>
                    <td>{renderAccountList(accountList(school, 'operatorAccounts', 'operationsEmail'))}</td>
                    <td className="ck-num">{school.ordersYTD ?? 0}</td>
                    <td className="ck-num">{formatSchoolCurrency(Number(school.gmvYTD || 0) / 100, school)}</td>
                    <td>{school.erpSince || '—'}</td>
                    <td>
                      <div className="ck-actions-inline">
                        {canUpdate && <button className="ck-btn ck-btn-ghost" onClick={() => openEdit(school)}>Edit structure</button>}
                        {canProvision && school.photoImportFolder?.status !== 'READY' ? <button className="ck-btn ck-btn-ghost" onClick={() => void retryDriveProvisioning(school)}>Retry Drive</button> : null}
                      </div>
                    </td>
                  </tr>
                ))}
            </tbody>
          </table></div>}
        </div>
      </ModuleShell>

      {saOnboardOpen && canCreate && (
        <div className="ck-modal-bg" onClick={() => setSaOnboardOpen(false)}>
          <div className="ck-modal" role="dialog" aria-modal="true" aria-label="Onboard school" onClick={(e) => e.stopPropagation()}>
            <div className="ck-modal-h">
              <div className="ck-modal-title">Onboard school</div>
              <button className="ck-modal-x" onClick={() => setSaOnboardOpen(false)}>×</button>
            </div>
            <div className="ck-modal-body">
              {saOnboardErrors._ && <div className="ck-alert ck-alert-re" style={{ marginBottom: 16 }}><span>✕</span><div>{saOnboardErrors._}</div></div>}
              <div className="ck-form-grid ck-fg-2">
                <Field label="School name *"><input value={saOnboardForm.name} onChange={(e) => updateOnboardPlace({ name: e.target.value })} /></Field>
                <Field label="Short code *"><input value={saOnboardForm.shortCode} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, shortCode: e.target.value })} /></Field>
                <Field label="Order code" error={saOnboardErrors.orderCode} hint={`${SCHOOL_ORDER_CODE_HELPER} Leave it blank to derive it from the name and city.`}>
                  <input value={saOnboardForm.orderCode} placeholder="DPS_GUR" autoComplete="off"
                    onChange={(e) => { setOrderCodeTyped(true); setSaOnboardForm({ ...saOnboardForm, orderCode: e.target.value.toUpperCase() }); }} />
                </Field>
                <Field label="City *"><input value={saOnboardForm.city} onChange={(e) => updateOnboardPlace({ city: e.target.value })} /></Field>
                <Field label="State"><input value={saOnboardForm.state} onChange={(e) => updateOnboardPlace({ state: e.target.value })} /></Field>
                <Field label="No. of classes *">
                  <input type="number" min={1} max={MAX_CLASS_COUNT} value={saOnboardForm.classCount} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, classCount: e.target.value })} />
                  {saOnboardErrors.classCount ? <div className="ts" style={{ color: 'var(--re)', marginTop: 6 }}>{saOnboardErrors.classCount}</div> : <div className="ts" style={{ marginTop: 6 }}>Order: Nursery/Pre-Nursery/Playgroup, LKG, UKG, then 1 to 12</div>}
                </Field>
                <Field label="Sections per class *">
                  <input type="number" min={1} max={26} value={saOnboardForm.sectionCount} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, sectionCount: e.target.value })} />
                  {saOnboardErrors.sectionCount ? <div className="ts" style={{ color: 'var(--re)', marginTop: 6 }}>{saOnboardErrors.sectionCount}</div> : <div className="ts" style={{ marginTop: 6 }}>Creates sections A to {String.fromCharCode(64 + Math.max(1, Math.min(26, Number(saOnboardForm.sectionCount || 2))))}</div>}
                </Field>
                <Field label="Academic year starts *">
                  <select value={saOnboardForm.academicYearStartMonth} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, academicYearStartMonth: e.target.value })}>
                    {YEAR_START_MONTHS.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
                  </select>
                  {saOnboardErrors.academicYearStartMonth ? <div className="ts" style={{ color: 'var(--re)', marginTop: 6 }}>{saOnboardErrors.academicYearStartMonth}</div> : null}
                </Field>
                <Field label="Financial year starts *">
                  <select value={saOnboardForm.financialYearStartMonth} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, financialYearStartMonth: e.target.value })}>
                    {YEAR_START_MONTHS.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
                  </select>
                  {saOnboardErrors.financialYearStartMonth ? <div className="ts" style={{ color: 'var(--re)', marginTop: 6 }}>{saOnboardErrors.financialYearStartMonth}</div> : null}
                </Field>
                <Field label="Timezone *"><select value={saOnboardForm.timeZone} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, timeZone: e.target.value })}>{SCHOOL_TIME_ZONES.map((timeZone) => <option key={timeZone} value={timeZone}>{timeZone}</option>)}</select></Field>
                <Field label="Country *"><select value={saOnboardForm.countryCode} onChange={(e) => applyOnboardCountry(e.target.value)}>{SCHOOL_COUNTRY_PRESETS.map((country) => <option key={country.countryCode} value={country.countryCode}>{country.name}</option>)}</select></Field>
                <Field label="Locale *"><input value={saOnboardForm.locale} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, locale: e.target.value })} /></Field>
                <Field label="Currency *"><input value={saOnboardForm.currencyCode} maxLength={3} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, currencyCode: e.target.value.toUpperCase() })} /></Field>
                <Field label="Contact email"><input value={saOnboardForm.contactEmail} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, contactEmail: e.target.value })} /></Field>
                <Field label="Contact phone"><input value={saOnboardForm.contactPhone} onChange={(e) => setSaOnboardForm({ ...saOnboardForm, contactPhone: e.target.value })} /></Field>
              </div>
            </div>
            <div className="ck-modal-foot">
              <button className="ck-btn ck-btn-ghost" onClick={() => setSaOnboardOpen(false)}>Cancel</button>
              <button className="ck-btn ck-btn-g" disabled={saOnboardSaving} onClick={submitSaOnboard}>{saOnboardSaving ? 'Saving…' : 'Create school'}</button>
            </div>
          </div>
        </div>
      )}

      {editSchool && canUpdate && (
        <div className="ck-modal-bg" onClick={() => setEditSchool(null)}>
          <div className="ck-modal" role="dialog" aria-modal="true" aria-label="Edit structure" onClick={(e) => e.stopPropagation()}>
            <div className="ck-modal-h">
              <div className="ck-modal-title">Edit structure — {editSchool.name}</div>
              <button className="ck-modal-x" onClick={() => setEditSchool(null)}>×</button>
            </div>
            <div className="ck-modal-body">
              {editError && <div className="ck-alert ck-alert-re" style={{ marginBottom: 16 }}><span>✕</span><div>{editError}</div></div>}
              <div className="ck-form-grid ck-fg-2">
                <Field label="Order code" hint={SCHOOL_ORDER_CODE_HELPER}>
                  <input value={editForm.orderCode} autoComplete="off" onChange={(e) => setEditForm({ ...editForm, orderCode: e.target.value.toUpperCase() })} />
                </Field>
                <Field label="No. of classes *"><input type="number" min={1} max={MAX_CLASS_COUNT} value={editForm.classCount} onChange={(e) => setEditForm({ ...editForm, classCount: e.target.value })} /></Field>
                <Field label="Sections per class *"><input type="number" min={1} max={26} value={editForm.sectionCount} onChange={(e) => setEditForm({ ...editForm, sectionCount: e.target.value })} /></Field>
                <Field label="Timezone *"><select value={editForm.timeZone} onChange={(e) => setEditForm({ ...editForm, timeZone: e.target.value })}>{SCHOOL_TIME_ZONES.map((timeZone) => <option key={timeZone} value={timeZone}>{timeZone}</option>)}</select></Field>
                <Field label="Country *"><select value={editForm.countryCode} onChange={(e) => applyEditCountry(e.target.value)}>{SCHOOL_COUNTRY_PRESETS.map((country) => <option key={country.countryCode} value={country.countryCode}>{country.name}</option>)}</select></Field>
                <Field label="Locale *"><input value={editForm.locale} onChange={(e) => setEditForm({ ...editForm, locale: e.target.value })} /></Field>
                <Field label="Currency *"><input value={editForm.currencyCode} maxLength={3} onChange={(e) => setEditForm({ ...editForm, currencyCode: e.target.value.toUpperCase() })} /></Field>
              </div>
              <div className="ts" style={{ marginTop: 10 }}>Reducing a count is blocked if a removed class or section still has students.</div>
            </div>
            <div className="ck-modal-foot">
              <button className="ck-btn ck-btn-ghost" onClick={() => setEditSchool(null)}>Cancel</button>
              <button className="ck-btn ck-btn-g" disabled={editSaving} onClick={submitEdit}>{editSaving ? 'Saving…' : 'Save changes'}</button>
            </div>
          </div>
        </div>
      )}

      {toast && (
        <div className="ck-command-toast ok">
          {toast}
        </div>
      )}
    </>
  );
}
