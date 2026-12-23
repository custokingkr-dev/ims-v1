import type { ReactNode } from 'react';
import { ExternalLink } from 'lucide-react';

export const displaySavedValue = (value: string | number | boolean | null | undefined): string => {
  if (value == null || (typeof value === 'string' && !value.trim())) return 'Not provided';
  if (typeof value === 'boolean') return value ? 'Yes' : 'No';
  return typeof value === 'number' ? value.toLocaleString('en-IN') : value;
};

/** Saved design files may use HTTP or HTTPS; other schemes remain visible text. */
function designHref(value: string | null | undefined): string | null {
  const link = value?.trim();
  if (!link || /\s/.test(link) || !/^https?:\/\//i.test(link)) return null;
  try {
    const url = new URL(link);
    return (url.protocol === 'http:' || url.protocol === 'https:') && url.hostname ? link : null;
  } catch { return null; }
}

export function SavedDesignLink({ value, label = 'Open design file' }: { value: string | null | undefined; label?: string }) {
  const href = designHref(value);
  return href
    ? <a className="ck-wf-link" href={href} target="_blank" rel="noopener noreferrer">{label} <ExternalLink size={13} aria-hidden="true" /><span className="ck-sr-only"> (opens in a new tab)</span></a>
    : displaySavedValue(value);
}

export function FieldValues({ name, rows }: { name: string; rows: Array<[string, ReactNode]> }) {
  return (
    <table className="ck-wf-bill-details" aria-label={name}>
      <tbody>{rows.map(([label, value]) => <tr key={label}><th scope="row">{label}</th><td>{value}</td></tr>)}</tbody>
    </table>
  );
}
