"use client";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, formatDateTimeAbbrev, instantOf } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { CircleButton } from "@/platform/ui/CircleButton";
import { FormDialog } from "@/platform/ui/Dialog";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, LoadMoreRow, RaisedCard } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, medium, rowMotion } from "@/platform/ui/motion";
import { AccessoryField, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { createTodoApi, type TodoTask } from "./todoApi";
import { TodoController, type TodoContent } from "./TodoController";
import { deadlineFieldValue, visibleTasks, type TodoFilter } from "./todoLogic";

/** A pasted multi-line title becomes one line: a task title is a single line everywhere it shows (TodoScreen.kt). */
const flatten = (text: string) => text.replace(/\s*\n\s*/g, " ").trim();

/** The task the deadline dialog is open for, and its field's `datetime-local` value. */
type Deadline = { task: TodoTask; value: string };

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

/**
 * Todo's integration half (TodoScreen.kt TodoRoute, TodoAppEntry.kt Content): the controller's state in,
 * its methods out as callbacks, so TodoScreen stays a pure function of its props. `params.taskId` is
 * Todo's own key, set by the todo.add tool's card; the platform never reads it.
 */
export function TodoRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new TodoController(createTodoApi(platform.http)));
  const state = useControllerState(c);
  const [filter, setFilter] = useState<TodoFilter>("all");
  const [draft, setDraft] = useState("");
  const [deadline, setDeadline] = useState<Deadline | null>(null);
  const [timeZone] = useState(deviceTimeZone);
  // What "overdue" is measured against, re-read on every state change: Android reads the clock on each
  // recomposition, so a toggle, a refresh or a page re-evaluates it.
  const [now, setNow] = useState(Date.now);
  useEffect(() => c.subscribe(() => setNow(Date.now())), [c]);
  useEffect(() => c.refreshIfUnloaded(), [c]);
  const data = state.kind === "data" ? state : null;
  useErrorSnackbar({
    error: data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });
  // Not before the first load has landed: the controller's update is a no-op until then, so the task
  // would be created and never shown. The draft clears only once the create succeeded.
  const add = () => {
    const text = flatten(draft);
    if (state.kind === "data" && text !== "") c.add(text, () => setDraft(""));
  };
  const saveDeadline = () => {
    if (!deadline) return;
    const [day, time] = deadline.value.split("T");
    c.setDueAt(deadline.task, new Date(instantOf(day, time, timeZone)).toISOString());
    setDeadline(null);
  };
  return (
    <TodoScreen
      state={state}
      refreshing={data?.refreshing === true}
      highlightedTaskId={params.taskId ?? null}
      now={now}
      timeZone={timeZone}
      filter={filter}
      draft={draft}
      deadline={deadline}
      onRefresh={() => c.refresh()}
      onFilter={setFilter}
      onDraft={setDraft}
      onAdd={add}
      onToggle={(task) => c.toggle(task)}
      onDelete={(task) => c.remove(task)}
      onLoadMore={() => c.loadMore()}
      onEditDeadline={(task) => setDeadline({ task, value: deadlineFieldValue(task.due_at ?? null, Date.now(), timeZone) })}
      onClearDeadline={(task) => c.setDueAt(task, null)}
      onDeadlineValue={(value) => setDeadline((d) => d && { ...d, value })}
      onSaveDeadline={saveDeadline}
      onDismissDeadline={() => setDeadline(null)}
    />
  );
}

/**
 * Todo (TodoScreen.kt): a large title, then the empty state, or the progress card, the filter and the
 * tasks in one inset group, under the bottom add field.
 *
 * @param highlightedTaskId the task a tapped chat card was about: that row is tinted and scrolled into
 *   view once, if the loaded page holds it and the filter shows it.
 * @param now what a deadline is overdue against.
 * @param deadline the task the deadline dialog is open for, with its field's value; null when closed.
 */
export function TodoScreen({
  state, refreshing, highlightedTaskId, now, timeZone, filter, draft, deadline,
  onRefresh, onFilter, onDraft, onAdd, onToggle, onDelete, onLoadMore,
  onEditDeadline, onClearDeadline, onDeadlineValue, onSaveDeadline, onDismissDeadline,
}: {
  state: ScreenState<TodoContent>;
  refreshing: boolean;
  highlightedTaskId: string | null;
  now: number;
  timeZone: string;
  filter: TodoFilter;
  draft: string;
  deadline: Deadline | null;
  onRefresh(): void;
  onFilter(f: TodoFilter): void;
  onDraft(v: string): void;
  onAdd(): void;
  onToggle(task: TodoTask): void;
  onDelete(task: TodoTask): void;
  onLoadMore(): void;
  onEditDeadline(task: TodoTask): void;
  onClearDeadline(task: TodoTask): void;
  onDeadlineValue(v: string): void;
  onSaveDeadline(): void;
  onDismissDeadline(): void;
}) {
  const { t } = useT();
  const canAdd = state.kind === "data" && flatten(draft) !== "";
  return (
    <PluginScaffold
      accessory={
        <AccessoryField
          value={draft}
          onChange={onDraft}
          placeholder={t("todo_input_placeholder")}
          onSubmit={onAdd}
          leading={
            <CircleButton label={t("todo_cd_add")} disabled={!canAdd} onClick={onAdd}>
              <Icon name="superin_ic_add" />
            </CircleButton>
          }
        />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("todo_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <TodoList
              content={content}
              highlightedTaskId={highlightedTaskId}
              now={now}
              timeZone={timeZone}
              filter={filter}
              onFilter={onFilter}
              onToggle={onToggle}
              onDelete={onDelete}
              onLoadMore={onLoadMore}
              onEditDeadline={onEditDeadline}
              onClearDeadline={onClearDeadline}
            />
          </PullToRefresh>
        )}
      </ScreenContent>
      {/* Android's date step then time step, as one native field: the iOS wheel picks both. */}
      <FormDialog
        open={deadline !== null}
        title={t("todo_set_deadline")}
        confirmLabel={t("todo_action_save")}
        cancelLabel={t("todo_action_cancel")}
        confirmDisabled={deadline?.value === ""}
        onConfirm={onSaveDeadline}
        onCancel={onDismissDeadline}
      >
        <input
          type="datetime-local"
          aria-label={t("todo_set_deadline")}
          value={deadline?.value ?? ""}
          onChange={(e) => onDeadlineValue(e.target.value)}
          className="min-h-12 w-full rounded-md bg-gray-fill px-3 text-base text-label outline-none"
        />
      </FormDialog>
    </PluginScaffold>
  );
}

function TodoList({
  content, highlightedTaskId, now, timeZone, filter, onFilter, onToggle, onDelete, onLoadMore, onEditDeadline, onClearDeadline,
}: {
  content: TodoContent;
  highlightedTaskId: string | null;
  now: number;
  timeZone: string;
  filter: TodoFilter;
  onFilter(f: TodoFilter): void;
  onToggle(task: TodoTask): void;
  onDelete(task: TodoTask): void;
  onLoadMore(): void;
  onEditDeadline(task: TodoTask): void;
  onClearDeadline(task: TodoTask): void;
}) {
  const { t } = useT();
  const { tasks } = content;
  const done = tasks.filter((task) => task.done).length;
  const visible = visibleTasks(tasks, filter);
  // Once per screen: a row that remounts (a filter round trip) does not pull the list back to it.
  const scrolled = useRef(false);
  const scrollOnce = (el: HTMLElement | null) => {
    if (!el || scrolled.current) return;
    scrolled.current = true;
    // Animated so the move is legible (animateScrollToItem), unless the user asked for less motion.
    const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
    el.scrollIntoView({ block: "center", behavior: reduce ? "auto" : "smooth" });
  };
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...ITEM}>
          <LargeTitle>{t("todo_title")}</LargeTitle>
        </motion.div>
        {tasks.length === 0 && (
          // Centred in the spare height, as the shell's empty states are; the pull still reaches it.
          <motion.div key="empty" {...ITEM} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="rest" title={t("todo_empty")} body={t("todo_empty_body")} />
          </motion.div>
        )}
        {tasks.length > 0 && (
          <motion.div key="progress" {...ITEM} className="mx-4">
            <TodoProgressCard done={done} total={tasks.length} />
          </motion.div>
        )}
        {tasks.length > 0 && (
          // Counts stay (spec §4): on a task list they are information, not noise.
          <motion.div key="filter" {...ITEM} className="mx-4 my-2">
            <CapsuleSegmentedControl
              role="tab"
              options={[
                { value: "all", label: t("todo_filter_all", tasks.length) },
                { value: "open", label: t("todo_filter_open", tasks.length - done) },
                { value: "done", label: t("todo_filter_done", done) },
              ]}
              selected={filter}
              onSelect={onFilter}
            />
          </motion.div>
        )}
        {tasks.length > 0 && (
          <motion.div key="tasks" {...ITEM}>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {visible.map((task, i) => {
                  // Against the visible rows: a filter that hides the task neither tints nor scrolls to it.
                  const highlighted = task.id === highlightedTaskId;
                  return (
                    <motion.div key={task.id} {...ITEM}>
                      <TodoTaskRow
                        task={task}
                        separator={i > 0}
                        highlighted={highlighted}
                        scrollRef={highlighted ? scrollOnce : undefined}
                        now={now}
                        timeZone={timeZone}
                        onToggle={() => onToggle(task)}
                        onDelete={() => onDelete(task)}
                        onEditDeadline={() => onEditDeadline(task)}
                        onClearDeadline={() => onClearDeadline(task)}
                      />
                    </motion.div>
                  );
                })}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        )}
        {tasks.length > 0 && content.hasMore && (
          <motion.div key="more" {...ITEM}>
            <LoadMoreRow onClick={onLoadMore} />
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/** "2 / 5 done" over a bar (the approved mock, option A). The card's accessible name says it all. */
function TodoProgressCard({ done, total }: { done: number; total: number }) {
  const { t, plural } = useT();
  const pct = total > 0 ? (done / total) * 100 : 0;
  return (
    <RaisedCard className="p-4">
      <div role="img" aria-label={plural("todo_progress_cd", total, done, total)} className="flex flex-col gap-2">
        <span className="text-title-medium text-label">{t("todo_progress", done, total)}</span>
        <div className="h-1 overflow-hidden rounded-full bg-gray-fill">
          {/* A check-off moves the bar rather than snapping it. */}
          <motion.div initial={false} animate={{ width: `${pct}%` }} transition={medium} className="h-full rounded-full bg-accent-green" />
        </div>
      </div>
    </RaisedCard>
  );
}

/** Where a task's text starts: the row's 4px, then the ring's 48px box. Separators line up on it. */
const TEXT_INDENT = 52;

/** One task: its ring and title (one checkbox) and delete, then its deadline line under the title. */
function TodoTaskRow({
  task, separator, highlighted, scrollRef, now, timeZone, onToggle, onDelete, onEditDeadline, onClearDeadline,
}: {
  task: TodoTask;
  separator: boolean;
  highlighted: boolean;
  scrollRef?: (el: HTMLElement | null) => void;
  now: number;
  timeZone: string;
  onToggle(): void;
  onDelete(): void;
  onEditDeadline(): void;
  onClearDeadline(): void;
}) {
  const { t, locale } = useT();
  const dueMs = task.due_at ? Date.parse(task.due_at) : NaN;
  const dated = !Number.isNaN(dueMs);
  const overdue = !task.done && dated && dueMs < now;
  return (
    <div
      ref={scrollRef}
      className={`relative grid grid-cols-[3rem_1fr_auto] items-center px-1 pb-1 transition-colors duration-200 ${
        highlighted ? "bg-tint-soft" : "bg-transparent"
      }`}
    >
      {separator && (
        <div aria-hidden className="pointer-events-none absolute end-0 top-0 h-px bg-hairline" style={{ insetInlineStart: TEXT_INDENT }} />
      )}
      {/* The ring and the title are one checkbox (Android's toggleable row); delete and the deadline sit outside it. */}
      <button
        type="button"
        role="checkbox"
        aria-checked={task.done}
        aria-label={task.title}
        onClick={onToggle}
        className="col-span-2 flex min-h-12 min-w-0 items-center text-start"
      >
        <span className="grid size-12 shrink-0 place-items-center">
          <CheckRing checked={task.done} />
        </span>
        <span
          className={`min-w-0 py-3 text-title-medium break-words transition-colors duration-200 ${
            task.done ? "text-label2 line-through" : "text-label"
          }`}
        >
          {task.title}
        </span>
      </button>
      <button
        type="button"
        aria-label={t("todo_cd_delete", task.title)}
        onClick={onDelete}
        className="grid size-12 place-items-center rounded-full text-label2"
      >
        <Icon name="superin_ic_delete" />
      </button>
      {/* Under the title, the button's own padding pulled back so its text lines up with it. */}
      <div className="col-span-2 col-start-2 -ms-3 flex items-center justify-between gap-2">
        <button
          type="button"
          onClick={onEditDeadline}
          className={`min-h-12 rounded-full px-3 text-start text-label-large transition-colors duration-200 ${
            overdue ? "text-red" : "text-tint"
          }`}
        >
          {dated ? t("todo_due_at", formatDateTimeAbbrev(dueMs, now, locale, timeZone)) : t("todo_set_deadline")}
        </button>
        {task.due_at && (
          <button type="button" onClick={onClearDeadline} className="min-h-12 shrink-0 rounded-full px-3 text-label-large text-tint">
            {t("todo_clear_deadline")}
          </button>
        )}
      </div>
    </div>
  );
}

/**
 * The check ring (spec §4 Todo): an outline ring that fills with Todo's green and shows a white check
 * when done, as AppTile's glyph sits on its accent. Decorative: the button around it is the checkbox.
 * Shared with Todo's chat card.
 */
export function CheckRing({ checked }: { checked: boolean }) {
  return (
    <span
      aria-hidden
      className={`grid size-6 shrink-0 place-items-center rounded-full border-2 text-white transition-colors duration-200 ${
        checked ? "border-accent-green bg-accent-green" : "border-outline bg-transparent"
      }`}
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
            <Icon name="superin_ic_check" size={16} />
          </motion.span>
        )}
      </AnimatePresence>
    </span>
  );
}
