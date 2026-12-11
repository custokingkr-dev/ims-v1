import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { createPortal } from 'react-dom';
import { Modal } from '../../components/Modal';
import { useAuth } from '../../contexts/AuthContext';
import { usePermissions } from '../../hooks/usePermissions';
import { Field } from '../../pages/workspace/ui';
import api from '../../services/api';

type Form = { fullName: string; email: string; password: string; confirmation: string; reason: string };
const emptyForm: Form = { fullName: '', email: '', password: '', confirmation: '', reason: '' };
type CreatedAccount = { userId: number; fullName: string; email: string; role: 'OPERATOR_SUPERADMIN' };

export function CreateOperatorSuperadminAction() {
  const { user } = useAuth();
  const { can } = usePermissions();
  // Unmount the stateful dialog if the principal or its current grant changes.
  return user?.role === 'SUPERADMIN' && can('operator-superadmin:create')
    ? <CreationAction creatorEmail={user.email ?? ''} /> : null;
}

function CreationAction({ creatorEmail }: { creatorEmail: string }) {
  const formId = useId();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState<Form>(emptyForm);
  const [errors, setErrors] = useState<Partial<Record<keyof Form, string>>>({});
  const [error, setError] = useState('');
  const [created, setCreated] = useState<CreatedAccount | null>(null);
  const [saving, setSaving] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const inFlight = useRef(false);
  const mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);

  function close() {
    if (inFlight.current) return;
    setOpen(false); setForm(emptyForm); setErrors({}); setError(''); setCreated(null); setUncertain(false);
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current || uncertain) return;
    const invalid: Partial<Record<keyof Form, string>> = {};
    if (!form.fullName.trim() || form.fullName.trim().length > 255) invalid.fullName = 'Enter a full name of at most 255 characters.';
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(form.email.trim()) || form.email.trim().length > 254) invalid.email = 'Enter a valid email address.';
    else if (form.email.trim().toLowerCase() === creatorEmail.trim().toLowerCase()) invalid.email = 'Use a different email for the Operator Superadmin account.';
    if (form.password !== form.password.trim()) invalid.password = 'Password must not start or end with spaces.';
    else if (form.password.length < 12 || new TextEncoder().encode(form.password).length > 72) invalid.password = 'Use at least 12 characters and at most 72 bytes.';
    else if (!/\p{Uppercase}/u.test(form.password) || !/\p{Lowercase}/u.test(form.password) || !/\p{Nd}/u.test(form.password) || !/[^\p{L}\p{Nd}]/u.test(form.password)) invalid.password = 'Include an uppercase letter, lowercase letter, number and symbol.';
    if (form.password !== form.confirmation) invalid.confirmation = 'Passwords do not match.';
    if (!form.reason.trim() || form.reason.trim().length > 1000) invalid.reason = 'Enter a reason of at most 1,000 characters.';
    setErrors(invalid); setError('');
    const first = (Object.keys(invalid) as (keyof Form)[])[0];
    if (first) { document.getElementById(`${formId}-${first}`)?.focus(); return; }
    const payload = { fullName: form.fullName.trim(), email: form.email.trim().toLowerCase(),
      temporaryPassword: form.password, reason: form.reason.trim() };
    inFlight.current = true; setSaving(true);
    try {
      const response = await api.post('/users/provisioning/platform/operator-superadmin', payload);
      if (!mounted.current) return;
      const account: unknown = response.data;
      const value = account as Partial<CreatedAccount> | null;
      if (!value || !Number.isSafeInteger(value.userId) || Number(value.userId) <= 0 || value.role !== 'OPERATOR_SUPERADMIN'
        || value.email !== payload.email || value.fullName !== payload.fullName) throw new Error('UNCONFIRMED_CREATION');
      setCreated(value as CreatedAccount); setForm(emptyForm);
    } catch (failure: unknown) {
      if (!mounted.current) return;
      const status = (failure as { response?: { status?: number } })?.response?.status;
      if (status === 403) setError('You no longer have permission to create this account.');
      else if (status === 409) setError('That email is already in use. Choose a different email.');
      else if (status === 400) setError('Check the account details and password requirements, then try again.');
      else if (status === 429) setError('Too many requests. Wait before trying again.');
      else {
        setError('Account creation could not be confirmed. Try signing in with the new credentials in a separate browser session before trying again.');
        setUncertain(true);
      }
    } finally {
      inFlight.current = false;
      if (mounted.current) setSaving(false);
    }
  }

  function field(key: keyof Form, label: string, type = 'text', hint?: string) {
    return <Field label={label} error={errors[key]} hint={hint}>
      <input id={`${formId}-${key}`} type={type} value={form[key]} disabled={saving || uncertain}
        autoComplete={type === 'password' ? 'new-password' : 'off'}
        onChange={event => setForm(current => ({ ...current, [key]: event.target.value }))} />
    </Field>;
  }

  return <>
    <button type="button" className="ck-btn ck-btn-ghost ck-btn-sm" onClick={() => setOpen(true)}>Create Operator Superadmin</button>
    {open && createPortal(<Modal title={created ? 'Operator Superadmin created' : 'Create Operator Superadmin'}
      subtitle="Create a separate login. Your Superadmin account stays unchanged."
      onClose={close} disabled={saving} footer={<>
        <button type="button" className="ck-btn ck-btn-ghost" onClick={close} disabled={saving}>{created ? 'Close' : 'Cancel'}</button>
        {!created && <button type="submit" form={formId} className="ck-btn ck-btn-primary" disabled={saving || uncertain}>{saving ? 'Creating…' : 'Create account'}</button>}
      </>}>
      {created ? <div role="status" className="ck-alert ck-alert-g"><div><strong>{created.fullName}</strong>
        <p>{created.email}</p><p>Use this email and the password you set to sign in as Operator Superadmin.</p></div></div>
        : <form id={formId} onSubmit={submit} noValidate>
          {error && <div role="alert" className="ck-alert ck-alert-re">{error}</div>}
          {field('fullName', 'Full name')}
          {field('email', 'Email', 'email', 'Use their own email, separate from your Superadmin login.')}
          {field('password', 'Password', 'password', 'At least 12 characters with uppercase, lowercase, a number and a symbol. Maximum 72 bytes.')}
          {field('confirmation', 'Confirm password', 'password')}
          <Field label="Reason" error={errors.reason} hint="Why does this person need operator administration access?">
            <textarea id={`${formId}-reason`} value={form.reason} disabled={saving || uncertain} rows={3}
              onChange={event => setForm(current => ({ ...current, reason: event.target.value }))} />
          </Field>
        </form>}
    </Modal>, document.body)}
  </>;
}
