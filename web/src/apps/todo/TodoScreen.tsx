"use client";
import { useEffect, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, formatDateTimeAbbrev, instantOf } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { useOnline } from "@/platform/online";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { CircleButton } from "@/platform/ui/CircleButton";
import { FormDialog } from "@/platform/ui/Dialog";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, LoadMoreRow, RaisedCard, Separator } from "@/platform/ui/InsetGroup";
import { Mascot } from "@/platform/ui/Mascot";
import { Wing } from "@/platform/ui/Brand";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, itemMotion, medium } from "@/platform/ui/motion";
import { AccessoryField, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useRevealOnce } from "@/platform/ui/scroll";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { createTodoApi, type TodoTask } from "./todoApi";
import { TodoController, type TodoContent } from "./TodoController";
import { deadlineFieldValue, visibleTasks, type TodoFilter } from "./todoLogic";

/** A pasted multi-line title becomes one line: a task title is a single line everywhere it shows (TodoScreen.kt). */
const flatten = (text: string) => text.replace(/\s*\n\s*/g, " ").trim();

/** The task the deadline dialog is open for, and its field's `datetime-local` value. */
type Deadline = { task: TodoTask; value: string };

/**
 * Todo's integration half (TodoScreen.kt TodoRoute, TodoAppEntry.kt Content): the controller's state in,
 * its methods out as callbacks, so TodoScreen stays a pure function of its props. `params.taskId` is
 * Todo's own key, set by the todo.add tool's card; the platform never reads it.
 */
export function TodoRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new TodoController(createTodoApi(platform.http)));
  const state = useControllerState(c);
  const online = useOnline();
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
      online={online}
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
  state, refreshing, highlightedTaskId, now, timeZone, filter, draft, online, deadline,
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
  /** False while the browser is offline: the "+" rests; Return still reaches the controller, which refuses it. */
  online: boolean;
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
            <CircleButton label={t("todo_cd_add")} disabled={!canAdd || !online} onClick={onAdd}>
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
              online={online}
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
  online, content, highlightedTaskId, now, timeZone, filter, onFilter, onToggle, onDelete, onLoadMore, onEditDeadline, onClearDeadline,
}: {
  online: boolean;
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
  const scrollOnce = useRevealOnce("center");
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...itemMotion}>
          <LargeTitle companion="todo">{t("todo_title")}</LargeTitle>
        </motion.div>
        {tasks.length === 0 && (
          // Centred in the spare height, as the shell's empty states are; the pull still reaches it.
          <motion.div key="empty" {...itemMotion} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="todo" title={t("todo_empty")} body={t("todo_empty_body")} />
          </motion.div>
        )}
        {tasks.length > 0 && (
          <motion.div key="progress" {...itemMotion} className="mx-4">
            <TodoProgressCard done={done} total={tasks.length} />
          </motion.div>
        )}
        {tasks.length > 0 && (
          // Counts stay (spec §4): on a task list they are information, not noise.
          <motion.div key="filter" {...itemMotion} className="mx-4 my-2">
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
          <motion.div key="tasks" {...itemMotion}>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {visible.map((task, i) => {
                  // Against the visible rows: a filter that hides the task neither tints nor scrolls to it.
                  const highlighted = task.id === highlightedTaskId;
                  return (
                    <motion.div key={task.id} {...itemMotion}>
                      <TodoTaskRow
                        online={online}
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
          <motion.div key="more" {...itemMotion}>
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
  const fraction = total > 0 ? done / total : 0;
  return (
    <RaisedCard className="p-4">
      <div role="img" aria-label={plural("todo_progress_cd", total, done, total)} className="flex flex-col gap-2">
        <span className="flex items-center justify-between text-title-medium text-label">
          {t("todo_progress", done, total)}
          {fraction === 1 && <Mascot pose="happy" size={40} />}
        </span>
        <div className="h-1 overflow-hidden rounded-full bg-gray-fill">
          {/* A check-off moves the bar rather than snapping it; a transform, so reduced motion snaps it. */}
          <motion.div
            initial={false}
            animate={{ scaleX: fraction }}
            style={{ originX: 0 }}
            transition={medium}
            className="h-full w-full rounded-full bg-tint"
          />
        </div>
      </div>
    </RaisedCard>
  );
}

/** Where a task's text starts: the row's 4px, then the ring's 48px box. Separators line up on it. */
const TEXT_INDENT = 52;

/** The deadline sits under its task on phones and next to the title on wider screens. */
function TodoTaskRow({
  online, task, separator, highlighted, scrollRef, now, timeZone, onToggle, onDelete, onEditDeadline, onClearDeadline,
}: {
  online: boolean;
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
      className={`relative grid grid-cols-[3rem_minmax(0,1fr)_auto] items-center px-1 transition-colors duration-200 sm:grid-cols-[minmax(0,1fr)_auto_auto] sm:py-1 ${
        highlighted ? "bg-tint-soft" : "bg-transparent"
      }`}
    >
      {separator && (
        <Separator indent={TEXT_INDENT} />
      )}
      {/* The ring and the title are one checkbox (Android's toggleable row); delete and the deadline sit outside it. */}
      <button
        type="button"
        role="checkbox"
        aria-checked={task.done}
        aria-label={task.title}
        disabled={!online}
        onClick={onToggle}
        className="col-span-2 flex min-h-12 min-w-0 items-center rounded-xs text-start hover:bg-hairline sm:col-[1/2] sm:row-start-1"
      >
        <span className="grid size-12 shrink-0 place-items-center">
          <CheckRing checked={task.done} />
        </span>
        <span
          className={`min-w-0 py-3 text-body-large font-medium break-words transition-colors duration-200 ${
            task.done ? "text-label2 line-through" : "text-label"
          }`}
        >
          {task.title}
        </span>
      </button>
      <button
        type="button"
        aria-label={t("todo_cd_delete", task.title)}
        disabled={!online}
        onClick={onDelete}
        className="col-start-3 row-start-1 grid size-12 place-items-center rounded-md text-label2 enabled:hover:bg-red-soft enabled:hover:text-red disabled:opacity-50"
      >
        <Icon name="superin_ic_delete" />
      </button>
      {/* Align the deadline text with the title without narrowing the touch target. */}
      <div className="col-[2/4] -ms-3 flex items-center justify-between gap-2 sm:col-[2/3] sm:row-start-1 sm:ms-2">
        <button
          type="button"
          disabled={!online}
          onClick={onEditDeadline}
          className={`min-h-11 rounded-xs px-3 pb-2 text-start disabled:opacity-50 text-label-medium tracking-normal transition-colors hover:bg-hairline sm:pb-0 ${
            overdue ? "text-red" : dated ? "text-label" : "text-tint"
          }`}
        >
          {dated ? t("todo_due_at", formatDateTimeAbbrev(dueMs, now, locale, timeZone)) : t("todo_set_deadline")}
        </button>
        {task.due_at && (
          <button type="button" disabled={!online} onClick={onClearDeadline} className="min-h-11 shrink-0 rounded-xs px-3 pb-2 text-label-medium text-label2 hover:text-red sm:pb-0">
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
      className={`grid size-6 shrink-0 place-items-center rounded-xs border-2 text-grouped transition-colors duration-200 ${
        checked ? "border-tint bg-tint" : "border-outline bg-transparent"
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
            <Wing size={16} />
          </motion.span>
        )}
      </AnimatePresence>
    </span>
  );
}
