import { useEffect, useRef, type RefObject } from 'react';

const FOCUSABLE_SELECTOR = [
  'button:not([disabled])',
  '[href]',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ');

function getFocusableElements(container: HTMLElement): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (el) => el.offsetParent !== null || el === document.activeElement,
  );
}

/**
 * WAI-ARIA modal focus helper:
 * - Captures the opener element on mount and restores focus to it on unmount.
 * - Moves initial focus inside the modal on mount (`initialFocusRef` or first focusable control).
 * - Traps Tab / Shift+Tab inside `containerRef` while `active` is true (pause `active` when a
 *   nested dialog like `ConfirmDialog` sits above this modal).
 */
export function useModalFocusTrap(
  containerRef: RefObject<HTMLElement | null>,
  options: {
    active?: boolean;
    initialFocusRef?: RefObject<HTMLElement | null>;
  } = {},
): void {
  const { active = true, initialFocusRef } = options;
  const openerRef = useRef<HTMLElement | null>(null);
  const initialFocusTargetRef = useRef(initialFocusRef);
  initialFocusTargetRef.current = initialFocusRef;

  // Capture opener, set initial focus on mount, and restore opener on unmount.
  useEffect(() => {
    openerRef.current =
      document.activeElement instanceof HTMLElement ? document.activeElement : null;

    const frame = requestAnimationFrame(() => {
      const explicit = initialFocusTargetRef.current?.current;
      if (explicit && typeof explicit.focus === 'function') {
        explicit.focus();
        return;
      }
      const container = containerRef.current;
      if (!container) return;
      // Prefer the first interactive control inside body/tabs before the header close button.
      const preferredArea =
        container.querySelector<HTMLElement>('.modal-body') ??
        container.querySelector<HTMLElement>('.vault-tabs') ??
        container;
      const preferred = getFocusableElements(preferredArea)[0];
      const fallback = getFocusableElements(container)[0];
      (preferred ?? fallback ?? container).focus();
    });

    return () => {
      cancelAnimationFrame(frame);
      const opener = openerRef.current;
      if (opener && document.contains(opener) && typeof opener.focus === 'function') {
        opener.focus();
      }
    };
  }, [containerRef]);

  // Trap Tab / Shift+Tab within the modal while active.
  useEffect(() => {
    if (!active) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Tab') return;
      const container = containerRef.current;
      if (!container) return;

      const focusables = getFocusableElements(container);
      if (focusables.length === 0) {
        event.preventDefault();
        container.focus();
        return;
      }

      const first = focusables[0];
      const last = focusables[focusables.length - 1];
      const current = document.activeElement;

      if (!current || !container.contains(current)) {
        event.preventDefault();
        (event.shiftKey ? last : first).focus();
        return;
      }

      if (event.shiftKey && (current === first || current === container)) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && current === last) {
        event.preventDefault();
        first.focus();
      }
    };

    document.addEventListener('keydown', onKeyDown, true);
    return () => document.removeEventListener('keydown', onKeyDown, true);
  }, [active, containerRef]);
}
