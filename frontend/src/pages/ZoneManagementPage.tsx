import { useEffect, useState } from 'react';
import { Navigate, Link } from 'react-router-dom';
import api from '../services/api';
import { usePermissions } from '../hooks/usePermissions';
import { useAuth } from '../contexts/AuthContext';

type ZoneRow = {
  id: number;
  name: string;
  code: string;
  city: string;
  active: boolean;
  schoolCount: number;
  adminEmail: string;
};

const defaultZoneForm = { name: '', code: '', city: '', state: '', description: '' };
const defaultAdminForm = { fullName: '', email: '', temporaryPassword: '' };

export default function ZoneManagementPage() {
  const { user } = useAuth();
  const { can } = usePermissions();
  const canRead = user?.role === 'OPERATOR_SUPERADMIN' && can('zone:read');
  const canManage = canRead && can('zone:manage');
  const canAssign = canRead && can('zone:assign_school') && can('user:create');
  const [zones, setZones] = useState<ZoneRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [showZoneModal, setShowZoneModal] = useState(false);
  const [showAdminModal, setShowAdminModal] = useState(false);
  const [zoneForm, setZoneForm] = useState(defaultZoneForm);
  const [adminForm, setAdminForm] = useState(defaultAdminForm);
  const [selectedZoneId, setSelectedZoneId] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);

  function load() {
    if (!canRead) return;
    setLoading(true);
    api.get('/zones').then(r => {
      setZones(r.data);
      setLoading(false);
    }).catch(() => {
      setError('Failed to load zones');
      setLoading(false);
    });
  }

  useEffect(() => { if (canRead) load(); }, [canRead]);

  if (!canRead) return <Navigate to="/dashboard" replace />;

  async function createZone(e: React.FormEvent) {
    e.preventDefault();
    if (!canManage) return;
    setError('');
    setSaving(true);
    try {
      await api.post('/zones', zoneForm);
      setNotice('Zone created');
      setShowZoneModal(false);
      setZoneForm(defaultZoneForm);
      load();
    } catch (err: unknown) {
      const e = err as { response?: { data?: { message?: string } }; message?: string };
      setError(e?.response?.data?.message || e?.message || 'Failed to create zone');
    } finally {
      setSaving(false);
    }
  }

  async function createAdmin(e: React.FormEvent) {
    e.preventDefault();
    if (!canAssign || !selectedZoneId) return;
    setError('');
    setSaving(true);
    try {
      await api.post(`/users/provisioning/zones/${selectedZoneId}/admin`, adminForm);
      setNotice('Zone admin set');
      setShowAdminModal(false);
      setAdminForm(defaultAdminForm);
      load();
    } catch (err: unknown) {
      const e = err as { response?: { data?: { message?: string } }; message?: string };
      setError(e?.response?.data?.message || e?.message || 'Failed to set zone admin');
    } finally {
      setSaving(false);
    }
  }

  return (
    <div style={{ padding: '2rem', maxWidth: 960, margin: '0 auto' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '1.5rem' }}>
        <div>
          <Link to={can('school:read') ? '/schools' : '/dashboard'} style={{ fontSize: 13, color: 'var(--ck-text-secondary)', textDecoration: 'none' }}>&larr; {can('school:read') ? 'Schools' : 'Workspace'}</Link>
          <h1 style={{ margin: '0.25rem 0 0', fontSize: '1.4rem', fontWeight: 700 }}>Zone management</h1>
        </div>
        {canManage && <button onClick={() => setShowZoneModal(true)}
          style={{ background: 'var(--ck-color-ink)', color: 'var(--ck-text-inverse)', border: 'none', borderRadius: 8, padding: '0.5rem 1rem', cursor: 'pointer', fontWeight: 600 }}>
          + New zone
        </button>}
      </div>

      {error && <div style={{ background: 'var(--ck-color-danger-soft)', color: 'var(--ck-color-danger)', padding: '0.75rem 1rem', borderRadius: 8, marginBottom: '1rem' }}>{error}</div>}
      {notice && <div style={{ background: 'var(--ck-color-primary-soft)', color: 'var(--ck-color-primary)', padding: '0.75rem 1rem', borderRadius: 8, marginBottom: '1rem' }}>{notice}</div>}

      {loading ? <p>Loading zones…</p> : (
        <div className="ck-table-wrap">
        <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 14 }}>
          <thead>
            <tr style={{ borderBottom: '2px solid var(--ck-border-subtle)' }}>
              {['Zone', 'Code', 'City', 'Schools', 'Admin', 'Actions'].map(h => (
                <th key={h} style={{ textAlign: 'left', padding: '0.5rem 0.75rem', fontWeight: 600, color: 'var(--ck-text-primary)' }}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {zones.length === 0 && (
              <tr><td colSpan={6} style={{ textAlign: 'center', color: 'var(--ck-text-muted)', padding: '1rem' }}>No zones created yet.</td></tr>
            )}
            {zones.map(z => (
              <tr key={z.id} style={{ borderBottom: '1px solid var(--ck-border-subtle)' }}>
                <td style={{ padding: '0.75rem' }}>{z.name}</td>
                <td style={{ padding: '0.75rem', color: 'var(--ck-text-muted)' }}>{z.code}</td>
                <td style={{ padding: '0.75rem' }}>{z.city || '—'}</td>
                <td style={{ padding: '0.75rem' }}>{z.schoolCount}</td>
                <td style={{ padding: '0.75rem', color: z.adminEmail ? 'var(--ck-text-primary)' : 'var(--ck-text-muted)' }}>{z.adminEmail || 'Not set'}</td>
                <td style={{ padding: '0.75rem' }}>
                  {canAssign && <button onClick={() => { setSelectedZoneId(z.id); setShowAdminModal(true); }}
                    style={{ fontSize: 12, background: 'var(--ck-bg-app)', border: 'none', borderRadius: 6, padding: '0.3rem 0.6rem', cursor: 'pointer' }}>
                    Set admin
                  </button>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        </div>
      )}

      {showZoneModal && canManage && (
        <div style={{ position: 'fixed', inset: 0, background: 'rgba(0,0,0,0.4)', display: 'flex', alignItems: 'center', justifyContent: 'center', zIndex: 1000 }}>
          <form onSubmit={createZone} style={{ background: 'var(--ck-bg-surface)', borderRadius: 12, padding: '2rem', width: 420, display: 'flex', flexDirection: 'column', gap: '1rem' }}>
            <h2 style={{ margin: 0, fontSize: '1.1rem', fontWeight: 700 }}>Create zone</h2>
            {(['name', 'code', 'city', 'state', 'description'] as const).map(f => (
              <input key={f} required={f === 'name' || f === 'code'} placeholder={f.charAt(0).toUpperCase() + f.slice(1)}
                value={zoneForm[f]} onChange={e => setZoneForm(p => ({ ...p, [f]: e.target.value }))}
                style={{ padding: '0.5rem 0.75rem', border: '1px solid var(--ck-border-subtle)', borderRadius: 8, fontSize: 14 }} />
            ))}
            <div style={{ display: 'flex', gap: '0.5rem', justifyContent: 'flex-end' }}>
              <button type="button" onClick={() => setShowZoneModal(false)}
                style={{ padding: '0.5rem 1rem', border: '1px solid var(--ck-border-subtle)', borderRadius: 8, background: 'var(--ck-bg-surface)', cursor: 'pointer' }}>Cancel</button>
              <button type="submit" disabled={saving}
                style={{ padding: '0.5rem 1rem', border: 'none', borderRadius: 8, background: 'var(--ck-color-ink)', color: 'var(--ck-text-inverse)', cursor: 'pointer', fontWeight: 600 }}>
                {saving ? 'Creating…' : 'Create zone'}
              </button>
            </div>
          </form>
        </div>
      )}

      {showAdminModal && canAssign && (
        <div style={{ position: 'fixed', inset: 0, background: 'rgba(0,0,0,0.4)', display: 'flex', alignItems: 'center', justifyContent: 'center', zIndex: 1000 }}>
          <form onSubmit={createAdmin} style={{ background: 'var(--ck-bg-surface)', borderRadius: 12, padding: '2rem', width: 420, display: 'flex', flexDirection: 'column', gap: '1rem' }}>
            <h2 style={{ margin: 0, fontSize: '1.1rem', fontWeight: 700 }}>Set zone admin</h2>
            {(['fullName', 'email', 'temporaryPassword'] as const).map(f => (
              <input key={f} required type={f === 'email' ? 'email' : f === 'temporaryPassword' ? 'password' : 'text'} minLength={f === 'temporaryPassword' ? 12 : undefined} autoComplete={f === 'temporaryPassword' ? 'new-password' : undefined} placeholder={f === 'fullName' ? 'Full name' : f === 'temporaryPassword' ? 'Temporary password' : 'Email'}
                value={adminForm[f]} onChange={e => setAdminForm(p => ({ ...p, [f]: e.target.value }))}
                style={{ padding: '0.5rem 0.75rem', border: '1px solid var(--ck-border-subtle)', borderRadius: 8, fontSize: 14 }} />
            ))}
            <div style={{ display: 'flex', gap: '0.5rem', justifyContent: 'flex-end' }}>
              <button type="button" onClick={() => setShowAdminModal(false)}
                style={{ padding: '0.5rem 1rem', border: '1px solid var(--ck-border-subtle)', borderRadius: 8, background: 'var(--ck-bg-surface)', cursor: 'pointer' }}>Cancel</button>
              <button type="submit" disabled={saving}
                style={{ padding: '0.5rem 1rem', border: 'none', borderRadius: 8, background: 'var(--ck-color-ink)', color: 'var(--ck-text-inverse)', cursor: 'pointer', fontWeight: 600 }}>
                {saving ? 'Saving…' : 'Save admin'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
