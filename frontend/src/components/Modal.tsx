import { useId, useRef } from 'react';
import { X } from 'lucide-react';
import { useDialogFocus } from '../hooks/useDialogFocus';

interface ModalProps {
  title: string;
  subtitle?: string;
  onClose: () => void;
  disabled?: boolean;
  children: React.ReactNode;
  footer: React.ReactNode;
}

export function Modal({ title, subtitle, onClose, disabled, children, footer }: ModalProps) {
  const titleId = useId();
  const descriptionId = useId();
  const ref = useRef<HTMLDivElement>(null);
  useDialogFocus(ref, true, onClose, disabled);
  return (
    <div className="ck-modal-bg" onClick={() => { if (!disabled) onClose(); }}>
      <div ref={ref} className="ck-modal" role="dialog" aria-modal="true" aria-labelledby={titleId} aria-describedby={subtitle ? descriptionId : undefined} tabIndex={-1} onClick={(e) => e.stopPropagation()}>
        <div className="ck-modal-h">
          <div>
            <div id={titleId} className="ck-modal-title">{title}</div>
            {subtitle && <div id={descriptionId} className="ck-modal-sub">{subtitle}</div>}
          </div>
          <ModalCloseButton label={`Close ${title}`} onClick={onClose} disabled={disabled} />
        </div>
        <div className="ck-modal-body">{children}</div>
        <div className="ck-modal-foot">{footer}</div>
      </div>
    </div>
  );
}

/** The dialog close control: a drawn icon in a fixed target, named for screen readers. */
export function ModalCloseButton({ label, onClick, disabled }: { label: string; onClick: () => void; disabled?: boolean }) {
  return (
    <button type="button" className="ck-modal-x" aria-label={label} onClick={onClick} disabled={disabled}>
      <X size={18} strokeWidth={2} aria-hidden />
    </button>
  );
}
