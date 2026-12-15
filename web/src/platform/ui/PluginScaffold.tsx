"use client";
import { useEffect, type ReactNode } from "react";
import type { IconName } from "@/generated/icons";
import { useOnline } from "../online";
import { reserveHeight } from "./reserveHeight";
import { Icon } from "./Icon";

const measureAccessory = reserveHeight("--accessory-space");

/**
 * A plugin screen's body with its bottom accessory (FloatingChrome.kt SuperinScaffold): the accessory
 * floats above the tab bar. DetailChrome reserves its height outside the scrolling content. With an iOS keyboard
 * up (`data-keyboard`, useVisualViewport) the tab bar hides and the accessory rides 8px above the
 * keyboard instead, as Android's `ime.union` does. While mounted with an accessory it sets
 * `data-accessory` on <html>, so the shell's snackbar sits above the accessory, not over it. Offline it
 * rides above the shell's offline note (`--offline-note`).
 */
export function PluginScaffold({ accessory, children }: { accessory?: ReactNode; children: ReactNode }) {
  const hasAccessory = !!accessory;
  useEffect(() => {
    if (!hasAccessory) return;
    const root = document.documentElement;
    root.dataset.accessory = "";
    return () => {
      delete root.dataset.accessory;
    };
  }, [hasAccessory]);
  return (
    <>
      {children}
      {hasAccessory && (
        <div className="app-accessory fixed bottom-0 z-10 pb-[var(--dock)] [[data-keyboard]_&]:bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px)] [[data-keyboard]_&]:pb-0">
          {/* Keep a full target's clearance between a partially scrolled row and the fixed controls.
              Measure only that gap and the controls. The tab bar already reserves its own space. */}
          <div ref={measureAccessory} className="pt-6">
            {accessory}
          </div>
        </div>
      )}
    </>
  );
}

/**
 * The accessory as a one-line field (FloatingChrome.kt AccessoryField): an optional `leading` circle
 * outside a frosted capsule. Return submits, except the Enter that commits an IME composition (Telex).
 * Offline the field stays editable (disabling it would drop focus and the keyboard mid-draft): Return still
 * submits and the write's controller refuses it, and the caller rests its `leading` add circle (spec decision 4).
 */
export function AccessoryField({ value, onChange, placeholder, onSubmit, leading, disabled }: {
  value: string;
  onChange(v: string): void;
  placeholder: string;
  onSubmit(): void;
  leading?: ReactNode;
  disabled?: boolean;
}) {
  return (
    <div className="flex items-center gap-2">
      {leading}
      <div className="flex min-h-12 min-w-0 flex-1 items-center entry-field rounded-lg">
        <input
          type="text"
          enterKeyHint="done"
          autoCapitalize="sentences"
          value={value}
          disabled={disabled}
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={(e) => {
            if (e.key !== "Enter" || e.nativeEvent.isComposing) return;
            e.preventDefault();
            onSubmit();
          }}
          placeholder={placeholder}
          // The placeholder goes once there is text: it names the field too.
          aria-label={placeholder}
          className="min-w-0 flex-1 bg-transparent px-4 py-3 text-body-large text-label transition-opacity duration-200 outline-none placeholder:text-label2 disabled:opacity-38"
        />
      </div>
    </div>
  );
}

/**
 * The accessory as one action (FloatingChrome.kt AccessoryButton): "⊕ Add expense" in a frosted capsule.
 * Offline it rests (spec decision 4: no write starts offline).
 */
export function AccessoryButton({ icon, label, onClick, disabled }: {
  icon: IconName;
  label: string;
  onClick(): void;
  disabled?: boolean;
}) {
  const online = useOnline();
  return (
    <button
      type="button"
      onClick={onClick}
      disabled={disabled || !online}
      className="group flex min-h-12 w-full items-center gap-2 paper-button justify-center rounded-md px-5 text-tint"
    >
      {/* The icon and the label ease to 38%, not the capsule. */}
      <Icon name={icon} size={24} className="shrink-0 transition-opacity duration-200 group-disabled:opacity-38" />
      <span className="text-title-medium transition-opacity duration-200 group-disabled:opacity-38">{label}</span>
    </button>
  );
}
