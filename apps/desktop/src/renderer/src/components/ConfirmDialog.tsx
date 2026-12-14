import { useEffect, useRef } from 'react';
import { useModalFocusTrap } from './useModalFocusTrap';

/**
 * Modal confirm for destructive or sensitive actions (vault deletes, reveals, skill/server
 * removal). House styling: the onboard-overlay card, danger/cyan button per tone. Values
 * never appear in the body — describe the action with masks only.
 */
export function ConfirmDialog({
  title,
  body,
  confirmLabel,
  tone = 'danger',
  busy = false,
  onConfirm,
  onCancel,
}: {
  title: string;
  body?: string;
  confirmLabel: string;
  tone?: 'danger' | 'primary';
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  const cardRef = useRef<HTMLDivElement>(null);
  const cancelBtnRef = useRef<HTMLButtonElement>(null);

  useModalFocusTrap(cardRef, { active: true, initialFocusRef: cancelBtnRef });

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !busy) {
        event.preventDefault();
        event.stopPropagation();
        onCancel();
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [busy, onCancel]);

  return (
    <div
      className="confirm-overlay"
      role="dialog"
      aria-modal="true"
      aria-label={title}
      onClick={(event) => {
        if (event.target === event.currentTarget && !busy) onCancel();
      }}
    >
      <div className="confirm-card" ref={cardRef} tabIndex={-1}>
        <div className="confirm-title">{title}</div>
        {body ? <p className="confirm-body">{body}</p> : null}
        <div className="confirm-actions">
          <button
            ref={cancelBtnRef}
            type="button"
            className="btn ghost"
            disabled={busy}
            onClick={onCancel}
          >
            Cancel
          </button>
          <button type="button" className={`btn ${tone}`} disabled={busy} onClick={onConfirm}>
            {busy ? 'Working…' : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}
