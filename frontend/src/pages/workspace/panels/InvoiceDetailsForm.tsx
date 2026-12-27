import { useEffect, useState } from 'react';
import { catalogClient } from '../../../services/catalogApi';
import type { InvoiceSellerProfile, InvoiceSellerProfileUpdate } from '../../../generated/catalogClient';
import { Modal } from '../../../components/Modal';
import { Alert } from '../../../shared/components/Alert';
import { Field, PanelMessage } from '../ui';

/** Custoking's seller details, snapshotted onto each order invoice when it is issued. Nothing here is prefilled or invented. */
type Draft = Omit<InvoiceSellerProfileUpdate, 'version' | 'defaultDueDays'> & { defaultDueDays: string };

const TEXT_FIELDS = ['name', 'addressLine1', 'addressLine2', 'stateName', 'stateCode', 'contactPhone', 'contactEmail',
  'gstin', 'pan', 'bankName', 'bankAccountNumber', 'bankIfsc', 'terms'] as const;

/** Format checks, applied to the upper-cased value; an empty value is allowed. */
const FORMATS = {
  gstin: { pattern: /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/, hint: '15 characters, such as 29ABCDE1234F1Z5', error: 'Enter a 15-character GSTIN, such as 29ABCDE1234F1Z5.' },
  pan: { pattern: /^[A-Z]{5}[0-9]{4}[A-Z]$/, hint: '10 characters, such as ABCDE1234F', error: 'Enter a 10-character PAN, such as ABCDE1234F.' },
  bankIfsc: { pattern: /^[A-Z]{4}0[A-Z0-9]{6}$/, hint: '11 characters, the fifth is 0, such as SBIN0001234', error: 'Enter an 11-character IFSC whose fifth character is 0, such as SBIN0001234.' },
} as const;

function toDraft(profile: InvoiceSellerProfile): Draft {
  const draft = { defaultDueDays: String(profile.defaultDueDays ?? '') } as Draft;
  for (const key of TEXT_FIELDS) draft[key] = String(profile[key] ?? '');
  return draft;
}

function reason(e: any, fallback: string): string {
  return e?.response?.data?.message || fallback;
}

export function InvoiceDetailsForm({ onClose }: { onClose: () => void }) {
  const [version, setVersion] = useState<number | null>(null);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState('');
  const [conflict, setConflict] = useState('');
  const [saved, setSaved] = useState(false);
  const [touched, setTouched] = useState(false);

  const load = async () => {
    setLoading(true); setLoadError(''); setConflict(''); setSaveError(''); setSaved(false); setTouched(false);
    try {
      const profile = await catalogClient.getInvoiceSellerProfile();
      setDraft(toDraft(profile)); setVersion(Number(profile.version));
    } catch (e: any) {
      setLoadError(reason(e, 'Could not load the invoice details.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { void load(); }, []);

  const set = (key: keyof Draft, value: string) => { setDraft((d) => (d ? { ...d, [key]: value } : d)); setSaved(false); };

  const formatError = (key: keyof typeof FORMATS): string | undefined => {
    const value = (draft?.[key] ?? '').trim().toUpperCase();
    return value && !FORMATS[key].pattern.test(value) ? FORMATS[key].error : undefined;
  };
  const dueDays = Number(draft?.defaultDueDays);
  const dueDaysError = draft && !(Number.isInteger(dueDays) && dueDays >= 1 && dueDays <= 365) ? 'Enter a whole number of days from 1 to 365.' : undefined;
  const nameError = draft && !draft.name.trim() ? 'Enter the seller name.' : undefined;
  const invalid = Boolean(nameError || dueDaysError || formatError('gstin') || formatError('pan') || formatError('bankIfsc'));

  const save = async () => {
    setTouched(true);
    if (!draft || version === null || invalid) return;
    setSaving(true); setSaveError(''); setConflict(''); setSaved(false);
    const request: InvoiceSellerProfileUpdate = {
      version,
      name: draft.name.trim(), addressLine1: draft.addressLine1.trim(), addressLine2: draft.addressLine2.trim(),
      stateName: draft.stateName.trim(), stateCode: draft.stateCode.trim(),
      contactPhone: draft.contactPhone.trim(), contactEmail: draft.contactEmail.trim(),
      gstin: draft.gstin.trim().toUpperCase(), pan: draft.pan.trim().toUpperCase(),
      bankName: draft.bankName.trim(), bankAccountNumber: draft.bankAccountNumber.trim(), bankIfsc: draft.bankIfsc.trim().toUpperCase(),
      defaultDueDays: dueDays, terms: draft.terms,
    };
    try {
      const profile = await catalogClient.updateInvoiceSellerProfile(request);
      setDraft(toDraft(profile)); setVersion(Number(profile.version)); setSaved(true); setTouched(false);
    } catch (e: any) {
      if (e?.response?.status === 409) setConflict(reason(e, 'Someone else changed the invoice details. Reload to see their changes.'));
      else setSaveError(reason(e, 'Could not save the invoice details.'));
    } finally {
      setSaving(false);
    }
  };

  const text = (key: (typeof TEXT_FIELDS)[number], label: string, extra: { hint?: string; error?: string; upper?: boolean } = {}) => (
    <Field label={label} hint={extra.hint} error={touched ? extra.error : undefined}>
      <input value={draft?.[key] ?? ''} disabled={saving} onChange={(e) => set(key, extra.upper ? e.target.value.toUpperCase() : e.target.value)} />
    </Field>
  );

  return (
    <Modal
      title="Invoice details"
      subtitle="Custoking's seller details. Each order invoice keeps the details it was issued with."
      onClose={onClose}
      disabled={saving}
      footer={(
        <>
          <button type="button" className="ck-btn ck-btn-ghost" disabled={saving} onClick={onClose}>Close</button>
          {draft && <button type="button" className="ck-btn ck-btn-g" disabled={saving || Boolean(conflict)} onClick={() => void save()}>{saving ? 'Saving…' : 'Save details'}</button>}
        </>
      )}
    >
      {loading ? <PanelMessage>Loading invoice details…</PanelMessage>
      : loadError ? <Alert tone="danger" action={<button type="button" className="ck-btn ck-btn-ghost" onClick={() => void load()}>Retry</button>}>{loadError}</Alert>
      : draft && (
        <>
          {conflict && <Alert tone="danger" action={<button type="button" className="ck-btn ck-btn-ghost" onClick={() => void load()}>Reload</button>}>{conflict}</Alert>}
          {saveError && <Alert tone="danger">{saveError}</Alert>}
          {saved && <Alert tone="success">Invoice details saved.</Alert>}
          <div className="ck-form-grid ck-fg-2">
            {text('name', 'Seller name', { error: nameError })}
            {text('addressLine1', 'Address line 1')}
            {text('addressLine2', 'Address line 2')}
            {text('stateName', 'State')}
            {text('stateCode', 'State code')}
            {text('contactPhone', 'Phone')}
            {text('contactEmail', 'E-mail')}
            {text('gstin', 'GSTIN', { hint: FORMATS.gstin.hint, error: formatError('gstin'), upper: true })}
            {text('pan', 'PAN', { hint: FORMATS.pan.hint, error: formatError('pan'), upper: true })}
            {text('bankName', 'Bank name')}
            {text('bankAccountNumber', 'Account number')}
            {text('bankIfsc', 'IFSC', { hint: FORMATS.bankIfsc.hint, error: formatError('bankIfsc'), upper: true })}
            <Field label="Default due days" hint="Days from the invoice date to the due date, 1 to 365" error={touched ? dueDaysError : undefined}>
              <input type="number" min={1} max={365} step={1} value={draft.defaultDueDays} disabled={saving} onChange={(e) => set('defaultDueDays', e.target.value)} />
            </Field>
          </div>
          <Field label="Terms" hint="One term per line, printed on each invoice">
            <textarea rows={4} value={draft.terms} disabled={saving} onChange={(e) => set('terms', e.target.value)} />
          </Field>
        </>
      )}
    </Modal>
  );
}
