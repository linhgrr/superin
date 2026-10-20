import type { RefObject } from "react";
import { Icon } from "./Icon";

/**
 * iOS's search field (FloatingChrome.kt CapsuleSearchField): a gray capsule with a magnifier, one line,
 * with Search as the keyboard action. The caller owns the text and the focus (`inputRef`). The label
 * wraps it all, so a tap on the magnifier focuses the field.
 */
export function SearchField({ value, onChange, placeholder, inputRef, maxLength }: {
  value: string;
  onChange(v: string): void;
  placeholder: string;
  inputRef?: RefObject<HTMLInputElement | null>;
  maxLength?: number;
}) {
  return (
    <label className="flex min-h-12 items-center gap-2 rounded-full bg-gray-fill px-3">
      <Icon name="superin_ic_search" size={20} className="shrink-0 text-label2" />
      <input
        ref={inputRef}
        type="search"
        enterKeyHint="search"
        value={value}
        maxLength={maxLength}
        onChange={(e) => onChange(e.target.value)}
        // Results update as the user types, so Search only puts the keyboard away; an Enter that
        // commits an IME composition (Telex) is the keyboard's, not a search.
        onKeyDown={(e) => e.key === "Enter" && !e.nativeEvent.isComposing && e.currentTarget.blur()}
        placeholder={placeholder}
        aria-label={placeholder}
        className="min-w-0 flex-1 bg-transparent text-base text-label outline-none placeholder:text-label2 [&::-webkit-search-cancel-button]:hidden"
      />
    </label>
  );
}
