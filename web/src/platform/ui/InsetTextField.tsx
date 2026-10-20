"use client";
import { useId, useRef, type RefObject } from "react";
import { useAutosize } from "./autosize";
import { Separator } from "./InsetGroup";

/**
 * A text field as a row of an InsetGroup (FloatingChrome.kt insetFieldColors): no fill or outline of
 * its own, the group being the card, and its label kept above the text so the field stays named once
 * it holds text. The <label> wraps both, so the label names the field; `help` describes it.
 *
 * @param onEnter a one-line field's Return, except the Enter that commits an IME composition (Telex).
 * @param inputRef a one-line field's input, for the caller's focus moves (Next to the following field).
 */
export function InsetTextField({
  label, value, onChange, multiline, minRows, maxLength, help, placeholder, inputMode, enterKeyHint, autoCapitalize, onEnter, separator,
  inputRef,
}: {
  label: string;
  value: string;
  onChange(v: string): void;
  /** What an empty field stands for (a default category's own name), in the label's secondary colour. */
  placeholder?: string;
  multiline?: boolean;
  minRows?: number;
  maxLength?: number;
  help?: string;
  inputMode?: "text" | "decimal";
  enterKeyHint?: "next" | "done";
  autoCapitalize?: "sentences" | "none";
  onEnter?(): void;
  separator?: boolean;
  inputRef?: RefObject<HTMLInputElement | null>;
}) {
  const helpId = useId();
  const area = useRef<HTMLTextAreaElement>(null);
  useAutosize(area, value);
  const field = {
    value,
    maxLength,
    inputMode,
    enterKeyHint,
    autoCapitalize,
    placeholder,
    "aria-describedby": help ? helpId : undefined,
    className: "w-full resize-none bg-transparent text-body-large text-label outline-none placeholder:text-label2",
  };
  return (
    <div className="relative px-4 py-2">
      {separator && <Separator />}
      <label className="flex flex-col">
        <span className="text-body-small text-label2">{label}</span>
        {/* minRows is the floor, as Kotlin's minLines: the field grows with its text, and the sheet scrolls. */}
        {multiline ? (
          <textarea {...field} ref={area} rows={minRows} onChange={(e) => onChange(e.target.value)} />
        ) : (
          <input
            {...field}
            ref={inputRef}
            type="text"
            onChange={(e) => onChange(e.target.value)}
            onKeyDown={(e) => {
              if (!onEnter || e.key !== "Enter" || e.nativeEvent.isComposing) return;
              e.preventDefault();
              onEnter();
            }}
          />
        )}
      </label>
      {help && <p id={helpId} className="text-body-small text-label2">{help}</p>}
    </div>
  );
}
