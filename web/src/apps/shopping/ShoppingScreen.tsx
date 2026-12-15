"use client";
import { useId, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, animate, motion, useMotionValue } from "motion/react";
import type { IconName } from "@/generated/icons";
import type { PlatformContext } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import { useOnline } from "@/platform/online";
import { useControllerState, usePluginController, useResume } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { CircleButton } from "@/platform/ui/CircleButton";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, Separator } from "@/platform/ui/InsetGroup";
import { Wing } from "@/platform/ui/Brand";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, itemMotion, medium } from "@/platform/ui/motion";
import { AccessoryField, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useErrorSnackbar, useSnackbar } from "@/platform/ui/Snackbar";
import { createShoppingApi, type ShoppingItem } from "./shoppingApi";
import { bought, ShoppingController, toBuy, type ShoppingContent } from "./ShoppingController";
import { ShoppingEditorSheet } from "./ShoppingEditorSheet";
import { aisleIcon, aisleLabelKey, itemDraftOf, itemPatchOf, splitItems, type ItemDraft } from "./shoppingLogic";

/** Where a row's name starts: the checkbox's 48px target and the row's 4px gap. The separator lines up on it. */
const TEXT_INDENT = 52;

/** How far a row slides left (the delete strip's width), and the release past which it deletes. */
const SWIPE_LIMIT = { left: -96, right: 0 };
const SWIPE_DELETES_AT = -72;

/**
 * The item editor (ShoppingScreen.kt's `target`, `seed`, `draft` and `saveAttempted`): the item it opened on,
 * the fields it opened with (the dirty check), what has been typed since, and whether Save was tried in it.
 * Closing keeps it with `open` false, so the sheet slides out still showing what it showed.
 */
export type ShoppingEditor = { id: string; seed: ItemDraft; draft: ItemDraft; attempted: boolean; open: boolean };

/**
 * Shopping's integration half (ShoppingScreen.kt ShoppingRoute, ShoppingAppEntry.kt Content): the controller's
 * state in, its methods out, so ShoppingScreen stays a pure function of its props. It owns what is not the
 * controller's: the add field's text, the editor, the Clear confirm, and the Undo snackbar a delete offers.
 * No params: whatever a card carried, this opens the list (the list is short).
 */
export function ShoppingRoute({ platform }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new ShoppingController(createShoppingApi(platform.http)));
  const state = useControllerState(c);
  const online = useOnline();
  const { t } = useT();
  const snackbar = useSnackbar();
  const [draft, setDraft] = useState("");
  const [editor, setEditor] = useState<ShoppingEditor | null>(null);
  const [confirmClear, setConfirmClear] = useState(false);
  // On arrival, and on a return that finds the first load failed (LifecycleResumeEffect).
  useResume(() => c.refreshIfUnloaded());
  const data = state.kind === "data" ? state : null;
  // The sheet draws its own save failure inline; a snackbar would sit behind its scrim, saying it twice.
  useErrorSnackbar({
    error: editor?.open === true && editor.attempted ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });
  // Closing forgets a save's failure, so it does not resurface as a snackbar.
  const close = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };
  // Not before the first load has landed: an add applies its result through the controller's update, a no-op
  // until then. The text clears once the add landed and stays on a failure.
  const add = () => {
    if (state.kind === "data" && splitItems(draft).length > 0) c.add(draft, () => setDraft(""));
  };
  // Off at once, then Undo, which restores the row DELETE returned. A new snackbar replaces the one up.
  // True when the row went: the controller drops a delete while a write on the item is in flight.
  const remove = (item: ShoppingItem) =>
    c.delete(item, (row) =>
      snackbar.show({ text: t("shopping_deleted"), action: { label: t("shopping_undo"), onClick: () => c.restore(row) }, long: true }),
    );
  const save = () => {
    if (!editor) return;
    setEditor({ ...editor, attempted: true });
    c.update(editor.id, itemPatchOf(editor.draft), () => close(true));
  };
  return (
    <ShoppingScreen
      state={state}
      refreshing={data?.refreshing === true}
      draft={draft}
      online={online}
      editor={editor}
      confirmClear={confirmClear}
      onRefresh={() => c.refresh()}
      onDraft={setDraft}
      onAdd={add}
      onToggle={(item) => c.setChecked(item.id, !item.checked)}
      onOpen={(item) => {
        const seed = itemDraftOf(item);
        setEditor({ id: item.id, seed, draft: seed, attempted: false, open: true });
      }}
      onDelete={remove}
      onEditorDraft={(d) => setEditor((e) => e && { ...e, draft: d })}
      onSave={save}
      onDismissEditor={() => close(editor?.attempted === true)}
      onAskClear={() => setConfirmClear(true)}
      onClear={() => {
        setConfirmClear(false);
        c.clearChecked();
      }}
      onCancelClear={() => setConfirmClear(false)}
    />
  );
}

const sameDraft = (a: ItemDraft, b: ItemDraft) => a.name === b.name && a.quantity === b.quantity && a.aisle === b.aisle;

/**
 * Shopping (ShoppingScreen.kt, layout B): the large title, what is left to buy in one inset group per aisle, then
 * "Bought · N" with Clear, under the "Add items…" accessory. A row's checkbox ticks it, a tap opens its editor,
 * a swipe left deletes it.
 *
 * @param editor the editor sheet's state; null until the first open.
 * @param confirmClear whether "Clear N bought items?" is up.
 */
export function ShoppingScreen({
  state, refreshing, draft, online, editor, confirmClear,
  onRefresh, onDraft, onAdd, onToggle, onOpen, onDelete, onEditorDraft, onSave, onDismissEditor, onAskClear, onClear, onCancelClear,
}: {
  state: ScreenState<ShoppingContent>;
  refreshing: boolean;
  draft: string;
  /** False while the browser is offline: the "+" rests; Return still reaches the controller, which refuses it. */
  online: boolean;
  editor: ShoppingEditor | null;
  confirmClear: boolean;
  onRefresh(): void;
  onDraft(v: string): void;
  onAdd(): void;
  onToggle(item: ShoppingItem): void;
  onOpen(item: ShoppingItem): void;
  /** True when the row went; false when the controller dropped it. */
  onDelete(item: ShoppingItem): boolean;
  onEditorDraft(d: ItemDraft): void;
  onSave(): void;
  onDismissEditor(): void;
  onAskClear(): void;
  onClear(): void;
  onCancelClear(): void;
}) {
  const { t, plural } = useT();
  const data = state.kind === "data" ? state : null;
  const canAdd = data !== null && splitItems(draft).length > 0;
  const boughtCount = data ? bought(data.value).length : 0;
  return (
    <PluginScaffold
      accessory={
        <AccessoryField
          value={draft}
          onChange={onDraft}
          placeholder={t("shopping_add_hint")}
          onSubmit={onAdd}
          // The "+" circle is the add control, as Todo's; there is no send.
          leading={
            <CircleButton label={t("shopping_add")} disabled={!canAdd || !online} onClick={onAdd}>
              <Icon name="superin_ic_add" />
            </CircleButton>
          }
        />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("shopping_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <ShoppingList online={online} content={content} onToggle={onToggle} onOpen={onOpen} onDelete={onDelete} onAskClear={onAskClear} />
          </PullToRefresh>
        )}
      </ScreenContent>
      {editor && (
        <ShoppingEditorSheet
          open={editor.open}
          dirty={!sameDraft(editor.draft, editor.seed)}
          draft={editor.draft}
          // Only once Save was tried in this editor: before that, a standing error is a refresh's, not a save's.
          error={editor.attempted ? (data?.error ?? null) : null}
          onDraft={onEditorDraft}
          onSave={onSave}
          onDismiss={onDismissEditor}
        />
      )}
      <ConfirmDialog
        open={confirmClear}
        title={plural("shopping_clear_title", boughtCount, boughtCount)}
        body={t("shopping_clear_body")}
        confirmLabel={t("shopping_clear_confirm")}
        cancelLabel={t("shopping_cancel")}
        destructive
        onConfirm={onClear}
        onCancel={onCancelClear}
      />
    </PluginScaffold>
  );
}

/**
 * Everything the loaded list shows, as one column: the title, then the empty state, or each aisle's header over
 * its rows as one inset group, then "Bought · N" with Clear over the bought rows. Every row moves with rowMotion,
 * so a ticked item fades out of its aisle and into Bought.
 */
function ShoppingList({ online, content, onToggle, onOpen, onDelete, onAskClear }: {
  online: boolean;
  content: ShoppingContent;
  onToggle(item: ShoppingItem): void;
  onOpen(item: ShoppingItem): void;
  onDelete(item: ShoppingItem): boolean;
  onAskClear(): void;
}) {
  const { t } = useT();
  const done = bought(content);
  const rows = (items: ShoppingItem[]) => (
    <InsetGroup className="relative">
      <AnimatePresence initial={false} mode="popLayout">
        {items.map((item, i) => (
          <motion.div key={item.id} {...itemMotion}>
            <ItemRow
              online={online}
              item={item}
              separator={i > 0}
              onToggle={() => onToggle(item)}
              onOpen={() => onOpen(item)}
              onDelete={() => onDelete(item)}
            />
          </motion.div>
        ))}
      </AnimatePresence>
    </InsetGroup>
  );
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...itemMotion}>
          <LargeTitle companion="shopping">{t("shopping_title")}</LargeTitle>
        </motion.div>
        {content.items.length === 0 && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...itemMotion} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="shopping" title={t("shopping_empty_title")} body={t("shopping_empty_body")} />
          </motion.div>
        )}
        {/* An aisle's code is never "title", "empty" or "bought", so the keys cannot collide. */}
        {toBuy(content).map(({ aisle, rows: items }) => (
          <motion.div key={aisle} {...itemMotion}>
            <ListHeader text={t(aisleLabelKey(aisle))} icon={aisleIcon(aisle)} />
            {rows(items)}
          </motion.div>
        ))}
        {done.length > 0 && (
          <motion.div key="bought" {...itemMotion}>
            <ListHeader
              text={t("shopping_bought", done.length)}
              action={
                <button
                  type="button"
                  aria-label={t("shopping_cd_clear")}
                  disabled={!online}
                  onClick={onAskClear}
                  className="min-h-12 shrink-0 rounded-full px-3 text-label-large text-tint disabled:opacity-50"
                >
                  {t("shopping_clear")}
                </button>
              }
            />
            {rows(done)}
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/**
 * An aisle's or Bought's header over its inset group: glyph and section label at SectionHeader's metrics.
 * Shown in capitals by CSS, spoken as written: a screen reader can spell an all-caps word out.
 */
function ListHeader({ text, icon, action }: { text: string; icon?: IconName; action?: ReactNode }) {
  return (
    <div className="ms-8 me-4 mt-5 mb-2 flex items-center gap-2 text-label2">
      {icon && <Icon name={icon} size={18} className="shrink-0" />}
      <h2 aria-label={text} className="min-w-0 flex-1 text-label-large">{text}</h2>
      {action}
    </div>
  );
}

/**
 * One item: its checkbox, name and quantity; a tap on the body opens its editor, and a swipe left deletes it.
 * The swipe is a horizontal drag that locks to the first axis the finger commits to, so a vertical scroll or
 * a pull to refresh that starts on a row never slides it (motion's `dragDirectionLock`, and `touch-action:
 * pan-y`, which motion sets for `drag="x"`). VoiceOver has no swipe and the web no custom actions: a Delete
 * button is there for it, hidden until focused.
 */
function ItemRow({ online, item, separator, onToggle, onOpen, onDelete }: {
  online: boolean;
  item: ShoppingItem;
  separator: boolean;
  onToggle(): void;
  onOpen(): void;
  onDelete(): boolean;
}) {
  const { t } = useT();
  const nameId = useId();
  const row = useRef<HTMLDivElement>(null);
  const x = useMotionValue(0);
  // Set once the drag locks horizontal (10px): a tap that wobbles less is still a tap. A mouse drag ends in a
  // click on the button under it, and that click is the drag's.
  const dragged = useRef(false);
  const tap = (fn: () => void) => () => {
    if (!dragged.current) fn();
  };
  return (
    <div>
      {/* Above the sliding part, not over it: it stays put while the row slides. In flow, so the row's opaque fill
          cannot cover it. */}
      {separator && (
        <div className="relative h-px">
          <Separator indent={TEXT_INDENT} />
        </div>
      )}
      <div className="relative overflow-hidden">
        <div aria-hidden className="absolute inset-0 flex items-center justify-end bg-red-soft px-4 text-red">
          <Icon name="superin_ic_delete" />
        </div>
        <motion.div
          ref={row}
          style={{ x }}
          drag={online ? "x" : false}
          dragDirectionLock
          dragConstraints={SWIPE_LIMIT}
          dragElastic={0.1}
          onDirectionLock={(axis) => {
            if (axis === "x") dragged.current = true;
          }}
          // `dragged` clears a frame after the release, so after the click a mouse drag ends in. A committed
          // swipe settles off the row's end and the row leaves from there (SwipeToDismissBox's Dismissed);
          // anything else, and a delete the controller drops (a write on the row in flight), springs back.
          onDragEnd={(_, info) => {
            requestAnimationFrame(() => {
              dragged.current = false;
            });
            const gone = info.offset.x < SWIPE_DELETES_AT && onDelete();
            void animate(x, gone ? -(row.current?.offsetWidth ?? 0) : 0, medium);
          }}
          // Opaque, so the delete strip shows only where the row has slid away from it.
          className="relative flex items-center gap-1 bg-card pe-2"
        >
          {/* Its own target, named by the item: the row's tap opens the editor. */}
          <button
            type="button"
            role="checkbox"
            aria-checked={item.checked}
            aria-label={item.name}
            disabled={!online}
            onClick={tap(onToggle)}
            className="grid size-12 shrink-0 place-items-center"
          >
            <ItemCheckbox checked={item.checked} disabled={!online} />
          </button>
          <button type="button" onClick={tap(onOpen)} className="flex min-h-12 min-w-0 flex-1 items-center gap-1 py-3 text-start">
            <span
              id={nameId}
              className={`line-clamp-2 min-w-0 flex-1 text-body-large break-words transition-colors duration-200 ${
                item.checked ? "text-label2 line-through" : "text-label"
              }`}
            >
              {item.name}
            </span>
            {item.quantity && <span className="max-w-[45%] text-end text-body-medium text-label2">{item.quantity}</span>}
          </button>
        </motion.div>
        {/* Described by the name, so a rotor of Delete buttons says which item each removes. */}
        <div className="absolute inset-y-0 end-0 flex items-center focus-within:bg-card focus-within:pe-2">
          <button
            type="button"
            aria-describedby={nameId}
            disabled={!online}
            onClick={onDelete}
            className="sr-only rounded-full text-label-large text-red focus:not-sr-only"
          >
            <span className="flex min-h-12 items-center px-4">{t("shopping_delete")}</span>
          </button>
        </div>
      </div>
    </div>
  );
}

/**
 * Material's checkbox: an outlined square that fills with the tint and shows a check. Decorative: the button
 * around it is the checkbox. Shared with the chat card, which greys it while its PATCH is in flight.
 */
export function ItemCheckbox({ checked, disabled = false }: { checked: boolean; disabled?: boolean }) {
  return (
    <span
      aria-hidden
      className={`grid size-4.5 place-items-center rounded-[2px] border-2 text-grouped transition-[background-color,border-color,opacity] duration-200 ${
        checked ? "border-tint bg-tint" : "border-outline bg-transparent"
      } ${disabled ? "opacity-38" : ""}`}
    >
      <AnimatePresence initial={false}>
        {checked && (
          <motion.span
            key="check"
            initial={{ opacity: 0, scale: 0.5 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.5 }}
            transition={fast}
            className="grid"
          >
            <Wing size={14} />
          </motion.span>
        )}
      </AnimatePresence>
    </span>
  );
}
