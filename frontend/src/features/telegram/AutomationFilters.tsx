import { useEffect, useState } from 'react';
import { usePermissions } from '../../hooks/usePermissions';
import { Field } from '../../pages/workspace/ui';
import { createCatalogClient } from '../../generated/catalogClient';
import { createTenantSchoolClient } from '../../generated/tenantSchoolClient';
import api from '../../services/api';

const catalog = createCatalogClient(api);const tenant = createTenantSchoolClient(api);
type Choice = { key: string; label: string };
type Directory = { categories: Choice[] | null; schools: Choice[] | null; categoryError: string; schoolError: string; loading: boolean };
/** Uses the same authorized directories as existing workflow and Telegram destination setup. */
export function AutomationFilters({ categories, schools, onCategories, onSchools }: { categories: string; schools: string; onCategories: (value: string) => void; onSchools: (value: string) => void }) {
  const { can } = usePermissions();const canSchools = can('school:read');
  const [directory, setDirectory] = useState<Directory>({ categories: null, schools: null, categoryError: '', schoolError: '', loading: true });
  useEffect(() => {
    let active = true;
    Promise.allSettled([catalog.listProductCategories(), canSchools ? tenant.listSuperadminSchools() : Promise.resolve([])]).then(([categoryResult, schoolResult]) => {
      if (!active) return;
      const categories = categoryResult.status === 'fulfilled' && Array.isArray(categoryResult.value) && categoryResult.value.every(c => typeof c.code === 'string' && typeof c.label === 'string') ? categoryResult.value.filter(c => c.active).map(c => ({ key: c.code, label: c.label })) : null;
      const schools = canSchools && schoolResult.status === 'fulfilled' && Array.isArray(schoolResult.value) && schoolResult.value.every(s => Number.isSafeInteger(s.id) && s.id > 0 && typeof s.name === 'string') ? schoolResult.value.map(s => ({ key: String(s.id), label: s.city ? `${s.name} · ${s.city}` : s.name })) : null;
      setDirectory({ categories, schools, loading: false, categoryError: categories?.length ? '' : 'Category choices are unavailable. You can use advanced category codes below.', schoolError: !canSchools ? 'School directory access requires school:read. You can use advanced school IDs below.' : schools?.length ? '' : 'School choices are unavailable. You can use advanced school IDs below.' });
    });return () => {active = false;};
  }, [canSchools]);
  if (directory.loading) return <p role="status" className="ck-tg-muted">Loading category and school choices…</p>;
  return <div className="ck-tg-rule-grid">
    {directory.categoryError ? <div><p className="ck-tg-muted">{directory.categoryError}</p><Field label="Category codes" hint="Advanced: comma-separated uppercase codes; blank means all categories."><input value={categories} onChange={e => onCategories(e.target.value)} /></Field></div> : <FilterChoices title="Categories" allLabel="All categories" choices={directory.categories ?? []} value={categories} onChange={onCategories} />}
    {directory.schoolError ? <div><p className="ck-tg-muted">{directory.schoolError}</p><Field label="School IDs" hint="Advanced: comma-separated positive IDs; blank means all schools."><input value={schools} onChange={e => onSchools(e.target.value)} /></Field></div> : <FilterChoices title="Schools" allLabel="All schools" choices={directory.schools ?? []} value={schools} onChange={onSchools} />}
  </div>;
}

function FilterChoices({ title, allLabel, choices, value, onChange }: { title: string; allLabel: string; choices: Choice[]; value: string; onChange: (value: string) => void }) {
  const selected = value.split(',').map(v => v.trim()).filter(Boolean);
  const toggle = (key: string) => onChange((selected.includes(key) ? selected.filter(v => v !== key) : [...selected, key]).join(', '));
  return <fieldset className="ck-tg-grants"><legend>{title}</legend><label className="ck-tg-check"><input type="checkbox" checked={!selected.length} onChange={() => onChange('')} />{allLabel}</label>{choices.map(choice => <label className="ck-tg-check" key={choice.key}><input type="checkbox" checked={selected.includes(choice.key)} onChange={() => toggle(choice.key)} />{choice.label}</label>)}{selected.filter(key => !choices.some(c => c.key === key)).map(key => <label className="ck-tg-check" key={key}><input type="checkbox" checked onChange={() => toggle(key)} />Unavailable selection ({key})</label>)}</fieldset>;
}
