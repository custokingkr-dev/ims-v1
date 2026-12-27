import type { ReactNode } from 'react';
import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from 'lucide-react';

export type AlertTone = 'danger' | 'success' | 'warning' | 'info';

const TONES: Record<AlertTone, { className: string; Icon: LucideIcon }> = {
  danger: { className: 'ck-alert-re', Icon: CircleAlert },
  success: { className: 'ck-alert-g', Icon: CircleCheck },
  warning: { className: 'ck-alert-am', Icon: TriangleAlert },
  info: { className: 'ck-alert-b', Icon: Info },
};

interface AlertProps {
  tone: AlertTone;
  children: ReactNode;
  /** Prose with bold mid-sentence: keeps `strong` inline instead of a label line. */
  flow?: boolean;
  /** A trailing control, such as Retry, kept on the alert's right edge. */
  action?: ReactNode;
  className?: string;
}

/**
 * The panel alert. It replaces hand-written `ck-alert` markup whose leading ✕ / ✓ / ✦ text
 * characters stood in for icons. Errors are announced (`role="alert"`); other tones are not,
 * because a notice that appears with the page is not news.
 */
export function Alert({ tone, children, flow = false, action, className }: AlertProps) {
  const { className: toneClass, Icon } = TONES[tone];
  return (
    <div className={`ck-alert ${toneClass}${className ? ` ${className}` : ''}`} role={tone === 'danger' ? 'alert' : undefined}>
      <Icon className="ck-alert-icon" size={16} strokeWidth={2} aria-hidden />
      <div className={flow ? 'ck-alert-body ck-alert-flow' : 'ck-alert-body'}>{children}</div>
      {action}
    </div>
  );
}
