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
  return (
    <div className="confirm-overlay" role="dialog" aria-modal="true" aria-label={title}>
      <div className="confirm-card">
        <div className="confirm-title">{title}</div>
        {body ? <p className="confirm-body">{body}</p> : null}
        <div className="confirm-actions">
          <button className="btn ghost" disabled={busy} onClick={onCancel}>
            Cancel
          </button>
          <button className={`btn ${tone}`} disabled={busy} onClick={onConfirm}>
            {busy ? 'Working…' : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}
