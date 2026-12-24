import { FormEvent, useEffect, useMemo, useState } from 'react';
import api from '../../../services/api';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { Field, ModuleShell, PanelMessage } from '../ui';

// School Admins create and manage their own school's Accountant, Teacher and Viewer logins
// (owner decision 2026-12-24). The identity service enforces the same limits; this screen only
// offers what it will accept. Staff & HR records are separate and are not sign-in accounts.

export const STAFF_LOGIN_ROLES = [
  { value: 'ACCOUNTANT', label: 'Accountant', hint: 'Fee set-up, assignment and collection' },
  { value: 'TEACHER', label: 'Teacher', hint: 'Students, attendance and timetable' },
  { value: 'VIEWER', label: 'Viewer', hint: 'Read-only students, attendance, fees and orders' },
] as const;

type StaffRole = (typeof STAFF_LOGIN_ROLES)[number]['value'];

type LoginRow = { id: number; fullName: string; email: string; role: string; active: boolean };

type Dialog =
  | { kind: 'add' }
  | { kind: 'edit'; row: LoginRow }
  | { kind: 'password'; row: LoginRow }
  | { kind: 'disable'; row: LoginRow }
  | null;

const roleLabel = (role: string) => STAFF_LOGIN_ROLES.find((r) => r.value === role.toUpperCase())?.label ?? role;
const isStaffRole = (role: string) => STAFF_LOGIN_ROLES.some((r) => r.value === String(role).toUpperCase());
const errorText = (error: any, fallback: string) => error?.response?.data?.message || fallback;

export function StaffLoginsPanel() {
  const { user } = useAuth();
  const { can } = usePermissions();
  const schoolId = user?.branchId ?? null;
  const canCreate = can('user:create');
  const canUpdate = can('user:update');
  const canReset = can('user:reset_password');
  const canDisable = can('user:disable');

  const [rows, setRows] = useState<LoginRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [dialog, setDialog] = useState<Dialog>(null);
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState('');
  const [toast, setToast] = useState('');
  const [form, setForm] = useState({ fullName: '', email: '', role: 'TEACHER' as StaffRole, password: '' });

  const load = async () => {
    if (!schoolId) { setLoading(false); return; }
    setLoading(true); setLoadError('');
    try {
      const res = await api.get('/users', { params: { branchId: schoolId, limit: 500 } });
      const all = Array.isArray(res.data) ? res.data : [];
      setRows(all.filter((row: any) => isStaffRole(row.role)).map((row: any) => ({
        id: Number(row.id), fullName: String(row.fullName ?? ''), email: String(row.email ?? ''),
        role: String(row.role).toUpperCase(), active: row.active !== false,
      })));
    } catch (error) {
      setLoadError(errorText(error, 'Could not load staff logins.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { void load(); }, [schoolId]);
  useEffect(() => {
    if (!toast) return;
    const timer = setTimeout(() => setToast(''), 3500);
    return () => clearTimeout(timer);
  }, [toast]);

  const counts = useMemo(() => ({
    active: rows.filter((r) => r.active).length,
    disabled: rows.filter((r) => !r.active).length,
  }), [rows]);

  const open = (next: Dialog) => {
    setFormError('');
    setForm(next && next.kind === 'edit'
      ? { fullName: next.row.fullName, email: next.row.email, role: next.row.role as StaffRole, password: '' }
      : { fullName: '', email: '', role: 'TEACHER', password: '' });
    setDialog(next);
  };
  const close = () => { if (!saving) setDialog(null); };

  const run = async (action: () => Promise<unknown>, done: string) => {
    setSaving(true); setFormError('');
    try {
      await action();
      setDialog(null);
      setToast(done);
      await load();
    } catch (error) {
      setFormError(errorText(error, 'That did not save. Please try again.'));
    } finally {
      setSaving(false);
    }
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!dialog) return;
    if (dialog.kind === 'add') {
      void run(() => api.post(`/users/provisioning/schools/${schoolId}/users/${form.role}`, {
        fullName: form.fullName.trim(), email: form.email.trim(), temporaryPassword: form.password,
      }), `${roleLabel(form.role)} login created for ${form.email.trim()}`);
    } else if (dialog.kind === 'edit') {
      void run(() => api.patch(`/users/${dialog.row.id}`, { fullName: form.fullName.trim(), email: form.email.trim() }),
        `Saved ${form.fullName.trim()}`);
    } else if (dialog.kind === 'password') {
      void run(() => api.post(`/users/${dialog.row.id}/password-reset`, { password: form.password }),
        `New password set for ${dialog.row.fullName}. They are signed out everywhere.`);
    } else if (dialog.kind === 'disable') {
      void run(() => api.post(`/users/${dialog.row.id}/disable`), `${dialog.row.fullName} can no longer sign in`);
    }
  };

  const enable = (row: LoginRow) => {
    void run(() => api.post(`/users/${row.id}/enable`), `${row.fullName} can sign in again`);
  };

  if (!schoolId) {
    return <ModuleShell title="Staff logins" subtitle="Sign-in accounts for your school's staff"><PanelMessage>Staff logins are managed from a school account.</PanelMessage></ModuleShell>;
  }

  return (
    <>
      <ModuleShell
        title="Staff logins"
        subtitle={`Accountant, Teacher and Viewer sign-in accounts for your school · ${counts.active} active${counts.disabled ? ` · ${counts.disabled} disabled` : ''}`}
        actions={canCreate ? <button className="ck-btn ck-btn-g" onClick={() => open({ kind: 'add' })}>+ Add login</button> : undefined}
      >
        <div className="ck-card">
          {loading ? <PanelMessage>Loading staff logins…</PanelMessage>
            : loadError ? (
              <div className="ck-alert ck-alert-re" role="alert" style={{ margin: 16 }}>
                <div>{loadError}</div>
                <button className="ck-btn ck-btn-ghost" onClick={() => void load()}>Retry</button>
              </div>
            )
            : rows.length === 0 ? <PanelMessage>No staff logins yet. Add one for each accountant, teacher or viewer who needs to sign in.</PanelMessage>
            : (
              <div className="ck-table-wrap"><table className="ck-table">
                <thead><tr><th>Name</th><th>Email</th><th>Role</th><th>Status</th><th /></tr></thead>
                <tbody>
                  {rows.map((row) => (
                    <tr key={row.id}>
                      <td className="tb">{row.fullName}</td>
                      <td>{row.email}</td>
                      <td>{roleLabel(row.role)}</td>
                      <td><span className={`ck-status ${row.active ? 'sg' : 'sam'}`}>{row.active ? 'Active' : 'Disabled'}</span></td>
                      <td>
                        <div className="ck-row-actions">
                          {canUpdate && row.active && <button className="ck-btn ck-btn-ghost" aria-label={`Edit ${row.fullName}`} onClick={() => open({ kind: 'edit', row })}>Edit</button>}
                          {canReset && row.active && <button className="ck-btn ck-btn-ghost" aria-label={`Set a new password for ${row.fullName}`} onClick={() => open({ kind: 'password', row })}>New password</button>}
                          {canDisable && row.active && <button className="ck-btn ck-btn-ghost" aria-label={`Disable ${row.fullName}`} onClick={() => open({ kind: 'disable', row })}>Disable</button>}
                          {canUpdate && !row.active && <button className="ck-btn ck-btn-ghost" aria-label={`Enable ${row.fullName}`} disabled={saving} onClick={() => enable(row)}>Enable</button>}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table></div>
            )}
        </div>
      </ModuleShell>

      {dialog && (
        <div className="ck-modal-bg" onClick={close}>
          <div className="ck-modal" role="dialog" aria-modal="true" aria-label={dialogTitle(dialog)} onClick={(e) => e.stopPropagation()}>
            <div className="ck-modal-h">
              <div className="ck-modal-title">{dialogTitle(dialog)}</div>
              <button type="button" className="ck-modal-x" aria-label="Close" onClick={close}>×</button>
            </div>
            <form onSubmit={submit}>
              <div className="ck-modal-body">
                {formError && <div className="ck-alert ck-alert-re" role="alert" style={{ marginBottom: 16 }}><div>{formError}</div></div>}
                {(dialog.kind === 'add' || dialog.kind === 'edit') && (
                  <div className="ck-form-grid">
                    <Field label="Full name"><input value={form.fullName} required maxLength={255} onChange={(e) => setForm({ ...form, fullName: e.target.value })} /></Field>
                    <Field label="Email"><input type="email" value={form.email} required maxLength={254} onChange={(e) => setForm({ ...form, email: e.target.value })} /></Field>
                    {dialog.kind === 'add' && (
                      <Field label="Role" hint={STAFF_LOGIN_ROLES.find((r) => r.value === form.role)?.hint}>
                        <select value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value as StaffRole })}>
                          {STAFF_LOGIN_ROLES.map((r) => <option key={r.value} value={r.value}>{r.label}</option>)}
                        </select>
                      </Field>
                    )}
                    {dialog.kind === 'add' && (
                      <Field label="Temporary password" hint="At least 12 characters, with an upper-case letter, a lower-case letter, a number and a symbol. Share it privately.">
                        <input type="password" autoComplete="new-password" minLength={12} required value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
                      </Field>
                    )}
                  </div>
                )}
                {dialog.kind === 'password' && (
                  <Field label="New password" hint={`${dialog.row.fullName} is signed out everywhere and signs in with this password.`}>
                    <input type="password" autoComplete="new-password" minLength={12} required value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
                  </Field>
                )}
                {dialog.kind === 'disable' && (
                  <p style={{ margin: 0 }}>{dialog.row.fullName} ({dialog.row.email}) will be signed out and unable to sign in until you enable the login again.</p>
                )}
              </div>
              <div className="ck-modal-foot">
                <button type="button" className="ck-btn ck-btn-ghost" onClick={close}>Cancel</button>
                <button type="submit" className={`ck-btn ${dialog.kind === 'disable' ? 'ck-btn-re' : 'ck-btn-g'}`} disabled={saving}>
                  {saving ? 'Saving…' : dialog.kind === 'add' ? 'Create login' : dialog.kind === 'edit' ? 'Save' : dialog.kind === 'password' ? 'Set password' : 'Disable login'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {toast && <div className="ck-command-toast ok" role="status">{toast}</div>}
    </>
  );
}

function dialogTitle(dialog: NonNullable<Dialog>): string {
  switch (dialog.kind) {
    case 'add': return 'Add staff login';
    case 'edit': return `Edit ${dialog.row.fullName}`;
    case 'password': return `New password for ${dialog.row.fullName}`;
    case 'disable': return `Disable ${dialog.row.fullName}`;
  }
}
