import type { ReactNode } from "react";

/**
 * The 44px frosted circle that floats over content: the Store's search, My apps' "+", a detail's Back
 * and Ask Superin, and Chat's history, new conversation and composer "+". The icon is its child.
 */
export function CircleButton({ label, disabled, onClick, children }: {
  label: string;
  disabled?: boolean;
  onClick(): void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      aria-label={label}
      disabled={disabled}
      onClick={onClick}
      className="pointer-events-auto grid size-11 shrink-0 place-items-center rounded-full border border-hairline bg-frosted text-label backdrop-blur-xl transition-opacity duration-200 disabled:opacity-40"
    >
      {children}
    </button>
  );
}
