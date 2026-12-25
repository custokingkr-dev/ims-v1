import { useCallback, useEffect, useId, useState } from 'react';
import { Plus, RefreshCw } from 'lucide-react';
import { Modal } from '../../../components/Modal';
import { Field, ModuleShell } from '../../../pages/workspace/ui';
import { Alert } from '../../../shared/components/Alert';
import { useAuth } from '../../../contexts/AuthContext';
import { usePermissions } from '../../../hooks/usePermissions';
import { setupApi, workflowError, type VendorCategoryView } from './api';
import './setup.css';

/**
 * Shared by the dedicated category screen and the vendor directory. As its own screen (`asPage`)
 * it takes the portal's page header and card; inside the directory it keeps its compact heading.
 */
export function VendorCategoriesPanel({ onSaved, asPage = false }: { onSaved?: () => void; asPage?: boolean } = {}) {
  const { user } = useAuth();
  const allowed = useCanManageVendorCategories();
  return allowed ? <CategoryEditor key={`${user?.userId}:${user?.role}`} onSaved={onSaved} asPage={asPage} /> : null;
}

export function useCanManageVendorCategories() {
  const { user } = useAuth();
  const { can } = usePermissions();
  return (user?.role === 'SUPERADMIN' || user?.role === 'OPERATOR_SUPERADMIN') && can('vendor-category:manage');
}

function CategoryEditor({ onSaved, asPage }: { onSaved?: () => void; asPage: boolean }) {
  const titleId = useId();
  const [categories, setCategories] = useState<VendorCategoryView[] | null>(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [editing, setEditing] = useState<{ category: VendorCategoryView | null } | null>(null);
  const [name, setName] = useState('');
  const [position, setPosition] = useState('1');
  const [active, setActive] = useState(true);
  const [formError, setFormError] = useState('');
  const [nameError, setNameError] = useState('');
  const [positionError, setPositionError] = useState('');
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => {
    try { setCategories(await setupApi.vendorCategories()); setError(''); }
    catch (e) { setError(workflowError(e, 'Unable to load the vendor categories.')); }
  }, []);
  useEffect(() => { void load(); }, [load]);

  const open = (category: VendorCategoryView | null) => {
    setEditing({ category }); setName(category?.name ?? ''); setActive(category?.active ?? true);
    setPosition(String(category?.sortOrder ?? Math.min(9999, Math.max(0, ...(categories ?? []).map((c) => c.sortOrder)) + 1)));
    setFormError(''); setNameError(''); setPositionError('');
  };
  const save = async () => {
    if (!editing || busy) return;
    const clean = name.trim();
    const sortOrder = Number(position);
    const invalidName = !clean ? 'Enter a category name.' : clean.length > 100 ? 'Use at most 100 characters.' : '';
    const invalidPosition = !Number.isInteger(sortOrder) || sortOrder < 1 || sortOrder > 9999 ? 'Use a whole number from 1 to 9999.' : '';
    setNameError(invalidName); setPositionError(invalidPosition);
    if (invalidName || invalidPosition) return;
    setBusy(true); setFormError(''); setNotice('');
    try {
      const request = { name: clean, active, sortOrder };
      const saved = editing.category
        ? await setupApi.updateVendorCategory(editing.category.code, request)
        : await setupApi.createVendorCategory(request);
      setCategories((current) => [...(current ?? []).filter((c) => c.code !== saved.code), saved]);
      setEditing(null); setNotice(`${saved.name} ${editing.category ? 'saved' : 'added'}.`); onSaved?.();
    } catch (e) { setFormError(workflowError(e, 'Unable to save the category. Refresh the list before trying again if the result is uncertain.')); }
    finally { setBusy(false); }
  };

  const description = 'Manage supplier categories and their display order. Existing vendors and orders keep their category when its name changes.';
  const addButton = <button type="button" className="ck-btn ck-btn-g" disabled={!categories} onClick={() => open(null)}><Plus size={16} aria-hidden="true" />Add category</button>;
  const content = <>
    {notice && <p className="ck-setup-notice" role="status">{notice}</p>}
    {error && <Alert tone="danger" action={<button type="button" className="ck-btn ck-btn-ghost" onClick={() => void load()}><RefreshCw size={15} aria-hidden="true" />Retry</button>}>{error}</Alert>}
    {!categories && !error && <p role="status" className="ck-setup-muted ck-vd-loading">Loading categories…</p>}
    {categories && <div className="ck-table-wrap"><table className="ck-table ck-vd-table">
      <caption className="ck-sr-only">Vendor categories</caption>
      <thead><tr><th scope="col">Position</th><th scope="col">Name</th><th scope="col">Active vendors</th><th scope="col">Status</th><th scope="col"><span className="ck-sr-only">Edit category</span></th></tr></thead>
      <tbody>{[...categories].sort((a, b) => a.sortOrder - b.sortOrder || a.name.localeCompare(b.name)).map((category) => <tr key={category.code}>
        <td>{category.sortOrder}</td><td><strong>{category.name}</strong></td><td>{category.vendorCount}</td><td>{category.active ? <span className="ck-status sg">Active</span> : <span className="ck-muted">Inactive</span>}</td>
        <td><button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" aria-label={`Edit category ${category.name}`} onClick={() => open(category)}>Edit</button></td>
      </tr>)}</tbody>
    </table></div>}
  </>;
  const editor = editing && <Modal title={editing.category ? `Edit ${editing.category.name}` : 'Add category'} disabled={busy} onClose={() => { if (!busy) setEditing(null); }}
      footer={<><button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setEditing(null)}>Cancel</button><button type="button" className="ck-btn ck-btn-g" disabled={busy} onClick={() => void save()}>{busy ? 'Saving…' : 'Save category'}</button></>}>
      <div className="ck-vd-form">
        {formError && <p className="ck-setup-error" role="alert">{formError}</p>}
        <Field label="Category name" error={nameError}><input value={name} maxLength={100} disabled={busy} onChange={(e) => { setName(e.target.value); setNameError(''); }} /></Field>
        <Field label="Position" error={positionError}><input type="number" min={1} max={9999} step={1} value={position} disabled={busy} onChange={(e) => { setPosition(e.target.value); setPositionError(''); }} /></Field>
        <label className="ck-vd-check"><input type="checkbox" checked={active} disabled={busy} onChange={(e) => setActive(e.target.checked)} /><span>Active</span></label>
        <p className="ck-setup-muted">Inactive categories remain on existing vendors and orders. New vendors are offered active categories.</p>
      </div>
    </Modal>;

  if (asPage) return <ModuleShell title="Vendor categories" subtitle={description} actions={addButton}>
    <div className="ck-card">{content}</div>
    {editor}
  </ModuleShell>;
  return <section className="ck-vd" aria-labelledby={titleId}>
    <div className="ck-vd-head">
      <div><h3 id={titleId}>Vendor categories</h3><p className="ck-setup-muted">{description}</p></div>
      {addButton}
    </div>
    {content}
    {editor}
  </section>;
}
