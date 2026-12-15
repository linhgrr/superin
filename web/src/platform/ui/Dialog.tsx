"use client";
import { useEffect, useId, useRef, type ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { fast } from "./motion";
import { Icon } from "./Icon";

const BUTTON = "min-h-12 rounded-full px-3 py-2 text-label-large disabled:opacity-50";
/** The button row. Its 48px targets reach 12px into the card's 24px padding, where M3's 40dp buttons
 *  sit on it: otherwise the target's lower half plus the full padding left a tall band under the labels. */
const ACTIONS = "-mb-3 flex flex-wrap justify-end gap-2";

/**
 * A modal on the native `<dialog>` (showModal, iOS 15.4+): the browser owns the focus trap, inertness
 * and the top layer. `open` drives it; the card scales out before `close()`, and the scrim fades
 * with it (`@starting-style` where WebKit has it, an instant scrim where it does not).
 *
 * @param dismissible false while a request is in flight: Escape and a backdrop tap then do nothing,
 *   and a close the browser forces anyway (Chrome lets a second Escape through) is undone.
 */
function ModalDialog({
  open, dismissible, onCancel, titleId, bodyId, children,
}: {
  open: boolean;
  dismissible: boolean;
  onCancel(): void;
  titleId: string;
  bodyId?: string;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (open && el && !el.open) el.showModal();
  }, [open]);

  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      aria-describedby={bodyId}
      data-closing={open ? undefined : ""}
      onCancel={(e) => {
        e.preventDefault();
        if (dismissible) onCancel();
      }}
      // Only a tap on the dialog box itself, outside the card, is a backdrop tap.
      onClick={(e) => e.target === e.currentTarget && dismissible && onCancel()}
      onClose={() => {
        if (!open) return;
        if (dismissible) onCancel();
        else ref.current?.showModal();
      }}
      className="m-auto w-[min(312px,calc(100%-48px))] max-w-none overflow-visible bg-transparent p-0 text-label outline-none backdrop:bg-scrim backdrop:transition-opacity backdrop:duration-200 starting:backdrop:opacity-0 data-closing:backdrop:opacity-0"
    >
      <AnimatePresence onExitComplete={() => ref.current?.close()}>
        {open && (
          <motion.div
            key="card"
            initial={{ opacity: 0, scale: 0.96 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.96 }}
            transition={fast}
            className="flex max-h-[calc(100dvh-48px)] flex-col overflow-y-auto overscroll-contain rounded-xl bg-elevated p-6"
          >
            {children}
          </motion.div>
        )}
      </AnimatePresence>
    </dialog>
  );
}

/**
 * A yes/no question (UninstallConfirmDialog, DeleteAccountDialog). `destructive` colours the
 * confirm in red, the error colour being the whole of the warning.
 *
 * @param busy the request is in flight: both buttons are disabled and nothing dismisses the
 *   dialog. The modality is load-bearing: it keeps the tab bar out of reach while the request
 *   the user is waiting on is out.
 */
export function ConfirmDialog({
  open, title, body, confirmLabel, cancelLabel, destructive, busy = false, onConfirm, onCancel,
}: {
  open: boolean;
  title: string;
  body?: string;
  confirmLabel: string;
  cancelLabel: string;
  destructive?: boolean;
  busy?: boolean;
  onConfirm(): void;
  onCancel(): void;
}) {
  const id = useId();
  return (
    <ModalDialog open={open} dismissible={!busy} onCancel={onCancel} titleId={`${id}t`} bodyId={body ? `${id}b` : undefined}>
      <h2 id={`${id}t`} className="text-title-large">{title}</h2>
      {body && <p id={`${id}b`} className="mt-4 text-body-medium text-label2">{body}</p>}
      <div className={`mt-6 ${ACTIONS}`}>
        <button type="button" onClick={onCancel} disabled={busy} className={`${BUTTON} text-tint`}>{cancelLabel}</button>
        <button
          type="button"
          onClick={onConfirm}
          disabled={busy}
          className={`${BUTTON} flex items-center gap-2 ${destructive ? "text-red" : "text-tint"}`}
        >
          {/* Beside the label, not instead of it: a spinner-only button has no accessible name.
              No initial={false} here: a spinner mounted under it never turns. */}
          {confirmLabel}
          <AnimatePresence>
            {busy && (
              <motion.span key="spinner" aria-hidden initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast}>
                <Icon name="superin_ic_progress_activity" size={16} className="animate-spin" />
              </motion.span>
            )}
          </AnimatePresence>
        </button>
      </div>
    </ModalDialog>
  );
}

/**
 * M3's simple dialog (LanguageDialog, AppearanceDialog): tapping an option is the choice, so
 * there is nothing to confirm, only a way out. The caller closes the dialog first, then applies
 * the pick only if it differs from `selected`.
 */
export function ChoiceDialog<T extends string>({
  open, title, options, selected, cancelLabel, onSelect, onCancel,
}: {
  open: boolean;
  title: string;
  options: { value: T; label: string }[];
  selected: T;
  cancelLabel: string;
  onSelect(v: T): void;
  onCancel(): void;
}) {
  const id = useId();
  const group = useRef<HTMLDivElement>(null);
  // Runs after ModalDialog's showModal (a child's effects run first), which focused the first option.
  useEffect(() => {
    if (open) group.current?.querySelector<HTMLElement>('[aria-checked="true"]')?.focus();
  }, [open]);
  return (
    <ModalDialog open={open} dismissible onCancel={onCancel} titleId={id}>
      <h2 id={id} className="text-title-large">{title}</h2>
      <div ref={group} role="radiogroup" aria-labelledby={id} className="mt-4 flex flex-col">
        {options.map((o) => {
          const on = o.value === selected;
          return (
            <button
              key={o.value}
              type="button"
              role="radio"
              aria-checked={on}
              onClick={() => onSelect(o.value)}
              className="flex min-h-12 items-center gap-3 text-start text-body-large"
            >
              <span className={`grid size-5 shrink-0 place-items-center rounded-full border-2 transition-colors duration-200 ${on ? "border-tint" : "border-outline"}`}>
                <motion.span initial={false} animate={{ scale: on ? 1 : 0 }} transition={fast} className="size-2.5 rounded-full bg-tint" />
              </span>
              {o.label}
            </button>
          );
        })}
      </div>
      <div className={`mt-4 ${ACTIONS}`}>
        <button type="button" onClick={onCancel} className={`${BUTTON} text-tint`}>{cancelLabel}</button>
      </div>
    </ModalDialog>
  );
}

/**
 * A question with fields (Todo's due date): the title, the caller's
 * `children`, then Cancel and Confirm. A backdrop tap or Escape is Cancel.
 */
export function FormDialog({
  open, title, confirmLabel, cancelLabel, confirmDisabled, onConfirm, onCancel, children,
}: {
  open: boolean;
  title: string;
  confirmLabel: string;
  cancelLabel: string;
  confirmDisabled?: boolean;
  onConfirm(): void;
  onCancel(): void;
  children: ReactNode;
}) {
  const id = useId();
  return (
    <ModalDialog open={open} dismissible onCancel={onCancel} titleId={id}>
      <h2 id={id} className="text-title-large">{title}</h2>
      <div className="mt-4">{children}</div>
      <div className={`mt-6 ${ACTIONS}`}>
        <button type="button" onClick={onCancel} className={`${BUTTON} text-tint`}>{cancelLabel}</button>
        <button
          type="button"
          onClick={onConfirm}
          disabled={confirmDisabled}
          className={`${BUTTON} text-tint transition-opacity duration-200`}
        >
          {confirmLabel}
        </button>
      </div>
    </ModalDialog>
  );
}
