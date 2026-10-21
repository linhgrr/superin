"use client";
import { useEffect, useEffectEvent, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { IconName } from "@/generated/icons";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { fadeMotion, rowMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import type { CategoryIn, CategoryOut } from "./expensesApi";
import { defaultLabelKey, DEFAULT_KEYS, defaultIcon, lookOf, nextEmoji, OTHER_KEY, type CategoryLook } from "./expensesLogic";

/** The edit page's target while adding: a stored key is never empty (`^[a-z0-9_]{1,32}$`). */
export const NEW_CATEGORY = "";

/** The server's name bound (spec §1): 1..40 characters after trim. */
export const CATEGORY_NAME_MAX = 40;

/** Where a list row's text starts: the row's 16px inset, the 40px glyph tile, InsetRow's 8px gap. */
const ROW_TEXT_INDENT = 64;

/**
 * The categories sheet (CategoriesSheet.kt, spec §1.5): one sheet, two pages, cross-faded — the list, and one
 * category's edit page. Sheets never stack (vaul's cannot nest), so editing happens on the second page, not a second
 * sheet. Delete asks first, then ExpensesRoute closes the whole sheet: its Undo is the screen's snackbar, which the
 * scrim would hide.
 *
 * The edit page's back arrow returns to the list without asking, even with unsaved edits: nothing has been written,
 * and the page is one tap away. Only leaving the whole sheet (scrim, Escape, swipe) asks "Discard changes?".
 *
 * @param error a failed write, drawn on the page that tried it; ExpensesRoute passes it only once one was tried.
 * @param onPageChange called whenever the page changes, so the route can drop the last page's error.
 * @param budgetActive whether any currency has a budget on: then Delete also says the category's limit moves to Other
 *   (spec §2.3).
 */
export function CategoriesSheet({
  open, categories, canAdd, error, onCreate, onUpdate, onDelete, onDismiss, onPageChange, budgetActive,
}: {
  open: boolean;
  categories: readonly CategoryOut[];
  canAdd: boolean;
  error: UserMessage | null;
  onCreate(input: CategoryIn, done: () => void): void;
  onUpdate(key: string, input: CategoryIn, done: () => void): void;
  onDelete(category: CategoryOut): void;
  onDismiss(): void;
  onPageChange(): void;
  budgetActive: boolean;
}) {
  const { t } = useT();
  // null: the list; NEW_CATEGORY: the add page; else the key being edited.
  const [page, setPage] = useState<string | null>(null);
  const [name, setName] = useState("");
  const [emoji, setEmoji] = useState("");
  const [confirming, setConfirming] = useState(false);
  // The sheet stays mounted while closed, so it slides out still showing its page; each opening starts on the list,
  // as Kotlin's sheet does on entering composition. Adjusted while rendering, so the first frame is already the list.
  const [wasOpen, setWasOpen] = useState(open);
  if (open !== wasOpen) {
    setWasOpen(open);
    if (open) {
      setPage(null);
      setConfirming(false);
    }
  }

  // A failed write's error belongs to the page that tried it, so every page change drops it.
  function go(to: string | null) {
    if (to === page) return;
    const row = categories.find((c) => c.key === to);
    setPage(to);
    setName(row?.name ?? "");
    setEmoji(row?.emoji ?? "");
    onPageChange();
  }

  const editing = page === null ? undefined : categories.find((c) => c.key === page);
  // A stored category that left the list (deleted from chat, then reloaded) has no page to edit: back to the list,
  // adjusted while rendering. The route hears of the page change once it is committed, as any other. Not while
  // closed: a delete closes the sheet, and it slides out on the page it was on; the next opening starts on the list.
  const [lost, setLost] = useState(0);
  if (open && page !== null && page !== NEW_CATEGORY && editing === undefined) {
    setPage(null);
    setLost(lost + 1);
  }
  const pageLost = useEffectEvent(() => onPageChange());
  useEffect(() => {
    if (lost > 0) pageLost();
  }, [lost]);
  // What the edit page last showed: a delete closes the sheet and the reload drops the row while it slides out, and
  // the page must leave as it was (its Delete, glyph and placeholder) rather than change on the way.
  const [lastEditing, setLastEditing] = useState(editing);
  if (editing !== undefined && editing !== lastEditing) setLastEditing(editing);
  const shownCategory = editing ?? (!open && lastEditing?.key === page ? lastEditing : undefined);
  const dirty = page !== null && (name !== (shownCategory?.name ?? "") || emoji !== (shownCategory?.emoji ?? ""));

  const save = () => {
    if (page === null) return;
    const input: CategoryIn = { name: name.trim() || null, emoji: emoji || null };
    if (page === NEW_CATEGORY) onCreate(input, () => go(null));
    else onUpdate(page, input, () => go(null));
  };

  return (
    <EditorSheet
      open={open}
      title={t("expenses_categories_title")}
      dirty={dirty}
      onDismiss={onDismiss}
      // While the delete question is up, Escape is the dialog's, and reads as Cancel. On the edit page it is Back, as
      // Android's back is (BackHandler): to the list, without asking. Only on the list does it leave the sheet.
      onEscapeKeyDown={(e) => {
        if (confirming) {
          e.preventDefault();
          setConfirming(false);
        } else if (page !== null) {
          e.preventDefault();
          go(null);
        }
      }}
    >
      {/* The outgoing page only fades, and is hidden from assistive tech: one page is read aloud. The sheet's height
          glides between the two pages' (AnimatedContent's size transform) rather than snapping. */}
      <GlideHeight>
        <AnimatePresence mode="popLayout" initial={false}>
          {page === null ? (
            <FadeSwap key="list">
              <CategoryList categories={categories} canAdd={canAdd} onOpen={go} />
            </FadeSwap>
          ) : (
            <FadeSwap key={`edit:${page}`}>
              <CategoryEditPage
                categoryKey={page}
                category={shownCategory}
                name={name}
                onName={setName}
                emoji={emoji}
                onEmoji={setEmoji}
                error={error}
                onBack={() => go(null)}
                onSave={save}
                onRestoreName={() => setName("")}
                onDelete={() => setConfirming(true)}
              />
            </FadeSwap>
          )}
        </AnimatePresence>
      </GlideHeight>
      {/* Inside the sheet's DOM, as EditorSheet's own, so a tap on the dialog is not a press outside the sheet. */}
      <ConfirmDialog
        open={confirming && editing !== undefined}
        title={t("expenses_category_delete_title", editing ? lookOf(editing.key, categories, t).label : "")}
        body={t(budgetActive ? "expenses_category_delete_body_budget" : "expenses_category_delete_body", lookOf(OTHER_KEY, categories, t).label)}
        confirmLabel={t("expenses_delete")}
        cancelLabel={t("expenses_cancel")}
        destructive
        onConfirm={() => {
          setConfirming(false);
          if (editing) onDelete(editing);
        }}
        onCancel={() => setConfirming(false)}
      />
    </EditorSheet>
  );
}

/** Decorative (every caller also shows the label): the user's emoji, or the default's glyph. */
export function CategoryGlyph({ look }: { look: CategoryLook }) {
  return look.emoji !== null ? (
    <span aria-hidden className="w-6 shrink-0 text-center text-title-medium leading-none">{look.emoji}</span>
  ) : (
    <Icon name={look.icon} className="shrink-0" />
  );
}

/** "＋ Add": the plus is a symbol, the same in every language; the word is the resource. */
export const addCategoryLabel = (t: (key: string) => string): string => `＋ ${t("expenses_category_add")}`;

/**
 * The emoji field (CategoriesSheet.kt EmojiField). The web cannot force the emoji keyboard, so any text is accepted
 * and nextEmoji keeps one grapheme of it; while empty, the glyph the category falls back to stands in its place. An
 * account's fallback is its type's emoji glyph (plan 1 deviation 7).
 */
export function EmojiField({ emoji, onEmoji, fallback }: {
  emoji: string;
  onEmoji(e: string): void;
  fallback: IconName | { emoji: string };
}) {
  const { t } = useT();
  return (
    <div className="relative grid w-16 shrink-0 place-items-center self-stretch">
      <AnimatePresence initial={false}>
        {emoji === "" && (
          <motion.span key="fallback" {...fadeMotion} aria-hidden className="pointer-events-none absolute text-label2">
            {typeof fallback === "string" ? <Icon name={fallback} /> : <span className="text-title-large">{fallback.emoji}</span>}
          </motion.span>
        )}
      </AnimatePresence>
      {/* titleLarge, as Kotlin's field: and over iOS's 16px, so it does not zoom on focus. */}
      <input
        type="text"
        value={emoji}
        aria-label={t("expenses_category_field_emoji")}
        onChange={(e) => onEmoji(nextEmoji(emoji, e.target.value))}
        enterKeyHint="next"
        autoComplete="off"
        className="size-full min-h-14 bg-transparent text-center text-title-large text-label outline-none"
      />
    </div>
  );
}

function CategoryList({ categories, canAdd, onOpen }: {
  categories: readonly CategoryOut[];
  canAdd: boolean;
  onOpen(key: string): void;
}) {
  const { t } = useT();
  return (
    <div className="flex flex-col pb-8">
      <div className="flex min-h-12 items-center px-4 pb-2">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="min-w-0 flex-1 text-title-large text-label">{t("expenses_categories_title")}</p>
        {/* Comes and goes with the rollout switch, so it fades rather than pops. */}
        <AnimatePresence initial={false}>
          {canAdd && (
            <motion.button
              key="add"
              {...fadeMotion}
              type="button"
              onClick={() => onOpen(NEW_CATEGORY)}
              className="-me-3 min-h-12 rounded-full px-3 text-label-large text-tint"
            >
              {addCategoryLabel(t)}
            </motion.button>
          )}
        </AnimatePresence>
      </div>
      <InsetGroup className="relative">
        <AnimatePresence initial={false} mode="popLayout">
          {categories.map((category, i) => (
            <motion.div key={category.key} {...rowMotion}>
              <CategoryRow category={category} categories={categories} separator={i > 0} onClick={() => onOpen(category.key)} />
            </motion.div>
          ))}
        </AnimatePresence>
      </InsetGroup>
    </div>
  );
}

/** A settings-shaped row with a leading glyph: the label, a hint for custom ones and for Other, a chevron. */
function CategoryRow({ category, categories, separator, onClick }: {
  category: CategoryOut;
  categories: readonly CategoryOut[];
  separator: boolean;
  onClick(): void;
}) {
  const { t } = useT();
  const look = lookOf(category.key, categories, t);
  const hint = category.key === OTHER_KEY
    ? t("expenses_category_locked_hint")
    : !category.is_default ? t("expenses_category_custom") : undefined;
  return (
    <InsetRow
      title={<span className="line-clamp-1 break-all">{look.label}</span>}
      subtitle={hint}
      leading={
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-tint">
          <CategoryGlyph look={look} />
        </span>
      }
      chevron
      onClick={onClick}
      separator={separator}
      indent={ROW_TEXT_INDENT}
    />
  );
}

/**
 * One category's page, or a new one's (`categoryKey` NEW_CATEGORY, `category` undefined). A default may have a blank
 * name, which means its default label: the name field shows that label as its placeholder, and "Restore default
 * name" blanks it.
 */
function CategoryEditPage({
  categoryKey, category, name, onName, emoji, onEmoji, error, onBack, onSave, onRestoreName, onDelete,
}: {
  categoryKey: string;
  category: CategoryOut | undefined;
  name: string;
  onName(v: string): void;
  emoji: string;
  onEmoji(v: string): void;
  error: UserMessage | null;
  onBack(): void;
  onSave(): void;
  onRestoreName(): void;
  onDelete(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const isNew = categoryKey === NEW_CATEGORY;
  const isDefault = category?.is_default === true;
  const canSave = isDefault || name.trim() !== "";
  const hasDefault = (DEFAULT_KEYS as readonly string[]).includes(categoryKey);
  // Other is where a deleted category's expenses go, so it stays.
  const canDelete = !isNew && category !== undefined && categoryKey !== OTHER_KEY;
  return (
    <div className="flex flex-col pb-8">
      <div className="flex items-center gap-1 px-1 pe-4">
        <button
          type="button"
          onClick={onBack}
          aria-label={t("superin_cd_back")}
          className="grid size-12 shrink-0 place-items-center rounded-full text-label"
        >
          <Icon name="superin_ic_chevron_left" />
        </button>
        <h2 className="min-w-0 flex-1 truncate text-title-large text-label">
          {t(isNew ? "expenses_category_new" : "expenses_category_edit")}
        </h2>
        <button
          type="button"
          onClick={onSave}
          disabled={!canSave}
          className="-me-3 min-h-12 rounded-full px-3 text-label-large text-tint transition-opacity duration-200 disabled:opacity-38"
        >
          {t("expenses_save")}
        </button>
      </div>
      <InsetGroup className="mt-2">
        <div className="flex items-stretch">
          <EmojiField emoji={emoji} onEmoji={onEmoji} fallback={defaultIcon(categoryKey)} />
          <div className="min-w-0 flex-1">
            <InsetTextField
              label={t("expenses_category_field_name")}
              value={name}
              onChange={onName}
              // A default's blank name is its default label, which the empty field offers.
              placeholder={hasDefault ? t(defaultLabelKey(categoryKey)) : undefined}
              maxLength={CATEGORY_NAME_MAX}
              autoCapitalize="sentences"
              enterKeyHint="done"
              onEnter={() => canSave && onSave()}
            />
          </div>
        </div>
      </InsetGroup>
      <AnimatedRow shown={isDefault && name !== ""} className="px-4 pt-2">
        <button type="button" onClick={onRestoreName} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-tint">
          {t("expenses_category_restore_name")}
        </button>
      </AnimatedRow>
      <AnimatedRow shown={error !== null} className="px-4 pt-3">
        {error && <InlineError text={resolve(translator, error)} />}
      </AnimatedRow>
      {canDelete && (
        // Slides as the rows above grow and shrink.
        <motion.div layout="position" className="px-4 pt-6">
          <button type="button" onClick={onDelete} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
            {t("expenses_category_delete")}
          </button>
        </motion.div>
      )}
    </div>
  );
}
