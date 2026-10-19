"use client";
import { useEffect, useEffectEvent, useRef, useState, type RefObject } from "react";
import { flushSync } from "react-dom";
import { AnimatePresence, motion } from "motion/react";
import type { Bundled } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, medium, rowMotion } from "@/platform/ui/motion";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionTitle } from "@/platform/ui/SectionTitle";
import { useSnackbar } from "@/platform/ui/Snackbar";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { BUNDLED_BY_ID } from "../bundled";
import { AppDetailSheetHost } from "./AppDetailSheet";
import { shownDetail } from "./detail";
import { useNotificationPrefs, type NotificationsController } from "./NotificationsController";
import { useStoreState, type StoreController } from "./StoreController";
import { StoreAppRow } from "./StoreAppRow";
import { StoreFeatured } from "./StoreFeatured";
import type { StoreContent } from "./storeLogic";
import { featuredApp, storeEmptyText, visibleStoreApps, type StoreSegment } from "./storeView";

/**
 * The Store tab's integration half (StoreScreen.kt StoreRoute): the controllers' state read here, their
 * methods handed on as callbacks, so StoreScreen stays a pure function of its props. It also hosts the
 * detail sheet, holding which app it is open for.
 */
export function StoreRoute({
  store,
  notifications,
  onOpenApp,
  onPrompt,
  onSheetShown,
  bundled = BUNDLED_BY_ID,
}: {
  store: StoreController;
  notifications: NotificationsController;
  onOpenApp: (appId: string) => void;
  onPrompt: (text: string, sendNow: boolean) => void;
  onSheetShown: (appId: string | null) => void;
  /** The plugins this build ships (StoreRoute.kt's `bundled`); previews pass their own. */
  bundled?: Bundled;
}) {
  const state = useStoreState(store);
  const prefs = useNotificationPrefs(notifications);
  useEffect(() => notifications.refreshIfUnloaded(), [notifications]);
  const [detailsFor, setDetailsFor] = useState<string | null>(null);
  const data = state.kind === "data" ? state : null;
  const apps = data?.value.apps ?? [];
  const sheetOpen = shownDetail(detailsFor, apps, bundled) !== null;
  const reloadFailed = data?.reloadFailed === true;
  return (
    <>
      <StoreScreen
        state={state}
        bundled={bundled}
        sheetOpen={sheetOpen}
        onRefresh={() => store.refresh()}
        onInstall={(id) => store.install(id)}
        onErrorShown={() => store.errorShown()}
        onOpenApp={onOpenApp}
        onOpenDetails={setDetailsFor}
      />
      <AppDetailSheetHost
        detailsFor={detailsFor}
        apps={apps}
        pending={data?.value.pending ?? NONE}
        bundled={bundled}
        prefs={prefs}
        onOpenApp={onOpenApp}
        onInstall={(id) => store.install(id)}
        onUninstall={(id) => store.uninstall(id)}
        onToggleNotifications={(id, enabled) => notifications.setEnabled(id, enabled)}
        onPrompt={onPrompt}
        onSheetShown={onSheetShown}
        // A failed reload is not a failed tap: it keeps the screen's snackbar, Retry and all.
        error={sheetOpen && !reloadFailed ? data?.error : undefined}
        reloadFailed={reloadFailed}
        onErrorShown={() => store.errorShown()}
        onDismiss={() => setDetailsFor(null)}
      />
    </>
  );
}

const NONE: ReadonlySet<string> = new Set();

/** A floating circle level with the large title (the Store's search, My apps' "+"). */
export const CIRCLE =
  "pointer-events-auto grid size-11 place-items-center rounded-full border border-hairline bg-frosted text-label backdrop-blur-xl";

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

const SEGMENTS: { value: StoreSegment; labelKey: string }[] = [
  { value: "all", labelKey: "store_filter_all" },
  { value: "installed", labelKey: "store_filter_installed" },
];

/**
 * @param bundled app id to that plugin's AppEntry, for the plugins this build ships. An app absent
 *   from it is one the server offers and this build has no code for: no description, and nothing to
 *   install or open. Told to update rather than hidden, so a user who heard of it learns why it is missing.
 */
export function StoreScreen({
  state,
  bundled,
  sheetOpen,
  onRefresh,
  onInstall,
  onErrorShown,
  onOpenApp,
  onOpenDetails,
}: {
  state: ScreenState<StoreContent>;
  bundled: Bundled;
  /** The detail sheet is up and shows the error inline, so the snackbar would only run out unseen under it. */
  sheetOpen: boolean;
  onRefresh: () => void;
  onInstall: (appId: string) => void;
  onErrorShown: () => void;
  onOpenApp: (appId: string) => void;
  onOpenDetails: (appId: string) => void;
}) {
  const translator = useT();
  const { t } = translator;
  const snackbar = useSnackbar();
  // The Screen's own state, not the controller's (spec §3).
  const [searching, setSearching] = useState(false);
  const [query, setQuery] = useState("");
  const [segment, setSegment] = useState<StoreSegment>("all");
  const field = useRef<HTMLInputElement>(null);
  const data = state.kind === "data" ? state : null;

  // Shown once per error, then reported shown as it goes; Retry only for a failed reload.
  const showError = useEffectEvent((message: UserMessage) =>
    snackbar.show({
      text: resolve(translator, message),
      action: data?.reloadFailed ? { label: t("superin_action_retry"), onClick: onRefresh } : undefined,
      onDismiss: onErrorShown,
    }),
  );
  const error = sheetOpen ? undefined : data?.error;
  useEffect(() => {
    if (error) showError(error);
  }, [error]);

  const toggleSearch = () => {
    if (searching) {
      setSearching(false);
      setQuery("");
      return;
    }
    // Inside the tap: iOS raises the keyboard only for a focus() the gesture itself makes. Opened over
    // Loading or Error there is no field, so nothing is focused, then or when data arrives.
    flushSync(() => setSearching(true));
    field.current?.focus();
  };

  return (
    <div className="flex flex-1 flex-col">
      {/* The floating search circle, level with the large title, staying as the list scrolls under it.
          Outside ScreenContent so it does not blink through a load or an error. */}
      <div className="pointer-events-none sticky top-[max(16px,env(safe-area-inset-top))] z-20 flex h-0 justify-end px-4">
        <button
          type="button"
          aria-label={t(searching ? "store_search_close" : "store_search")}
          onClick={toggleSearch}
          className={CIRCLE}
        >
          <AnimatePresence initial={false}>
            <motion.span
              key={searching ? "close" : "search"}
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={fast}
              className="col-start-1 row-start-1"
            >
              <Icon name={searching ? "superin_ic_close" : "superin_ic_search"} />
            </motion.span>
          </AnimatePresence>
        </button>
      </div>
      <ScreenContent state={state} onRetry={onRefresh} title={t("store_title")} inlineError={false}>
        {(content) => (
          <StoreList
            content={content}
            refreshing={data?.refreshing === true}
            bundled={bundled}
            search={searching ? query : null}
            onQueryChange={setQuery}
            field={field}
            segment={segment}
            onSegment={setSegment}
            onRefresh={onRefresh}
            onInstall={onInstall}
            onOpenApp={onOpenApp}
            onOpenDetails={onOpenDetails}
          />
        )}
      </ScreenContent>
    </div>
  );
}

function StoreList({
  content,
  refreshing,
  bundled,
  search,
  onQueryChange,
  field,
  segment,
  onSegment,
  onRefresh,
  onInstall,
  onOpenApp,
  onOpenDetails,
}: {
  content: StoreContent;
  refreshing: boolean;
  bundled: Bundled;
  /** The query while search is open, null while it is closed. */
  search: string | null;
  onQueryChange: (query: string) => void;
  field: RefObject<HTMLInputElement | null>;
  segment: StoreSegment;
  onSegment: (segment: StoreSegment) => void;
  onRefresh: () => void;
  onInstall: (appId: string) => void;
  onOpenApp: (appId: string) => void;
  onOpenDetails: (appId: string) => void;
}) {
  const { t, plural } = useT();
  const query = search ?? "";
  const visible = visibleStoreApps(content.apps, segment, query, bundled, t);
  // Neither under Installed nor while searching: both would feature an app the list excludes.
  const browsing = segment === "all" && search === null;
  const featured = browsing ? featuredApp(content.apps, bundled) : null;
  const emptyKey = storeEmptyText(segment, query, visible.length);
  const count = query.trim() !== "" && visible.length > 0 ? plural("store_search_results", visible.length, visible.length) : null;
  return (
    <PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>
      <div className="relative flex flex-col">
        <AnimatePresence initial={false} mode="popLayout">
          <motion.div key="title" {...ITEM}>
            <LargeTitle>{t("store_title")}</LargeTitle>
          </motion.div>
          {search !== null && (
            <motion.div key="search" {...ITEM} className="px-4 py-1">
              <label className="flex min-h-12 items-center gap-2 rounded-full bg-gray-fill px-3">
                <Icon name="superin_ic_search" size={20} className="shrink-0 text-label2" />
                <input
                  ref={field}
                  type="search"
                  enterKeyHint="search"
                  value={search}
                  onChange={(e) => onQueryChange(e.target.value)}
                  // Results update as the user types, so Search only puts the keyboard away; an Enter that
                  // commits an IME composition (Telex) is the keyboard's, not a search.
                  onKeyDown={(e) => e.key === "Enter" && !e.nativeEvent.isComposing && e.currentTarget.blur()}
                  placeholder={t("store_search")}
                  aria-label={t("store_search")}
                  className="min-w-0 flex-1 bg-transparent text-base text-label outline-none placeholder:text-label2 [&::-webkit-search-cancel-button]:hidden"
                />
              </label>
              {/* Mounted with the field, so each new count is announced. */}
              <p aria-live="polite" className="text-body-small text-label2">
                {count && <span className="block ps-4 pt-1">{count}</span>}
              </p>
            </motion.div>
          )}
          <motion.div key="segments" {...ITEM} role="tablist" className="relative mx-4 my-2 flex min-h-12">
            {/* The 36px track and its sliding thumb, drawn inside the 48px touch row. */}
            <span aria-hidden className="absolute inset-x-0 inset-y-1.5 rounded-full bg-gray-fill" />
            <motion.span
              aria-hidden
              initial={false}
              animate={{ x: segment === "all" ? "0%" : "100%" }}
              transition={medium}
              className="absolute inset-y-1.5 start-0 w-1/2 p-0.5"
            >
              <span className="block h-full rounded-full border border-hairline bg-segment-thumb" />
            </motion.span>
            {SEGMENTS.map((s) => (
              <button
                key={s.value}
                type="button"
                role="tab"
                aria-selected={segment === s.value}
                onClick={() => onSegment(s.value)}
                className="relative flex-1 text-label-large text-label"
              >
                {t(s.labelKey)}
              </button>
            ))}
          </motion.div>
          {featured && (
            <motion.div key="featured" {...ITEM}>
              <StoreFeatured
                app={featured}
                entry={bundled[featured.id]}
                bundled={bundled}
                busy={content.pending.has(featured.id)}
                onOpenDetails={() => onOpenDetails(featured.id)}
                onInstall={() => onInstall(featured.id)}
              />
            </motion.div>
          )}
          {browsing && (
            <motion.div key="all-apps" {...ITEM}>
              <SectionTitle>{t("store_all_apps")}</SectionTitle>
            </motion.div>
          )}
          {/* Always mounted, so "no match" and "nothing installed" are announced, politely. */}
          <motion.div key="empty" layout="position" transition={fast} aria-live="polite">
            {/* wait: one empty text swapped for the other never overlaps it. */}
            <AnimatePresence initial={false} mode="wait">
              {emptyKey && (
                <motion.p
                  key={emptyKey}
                  initial={{ opacity: 0 }}
                  animate={{ opacity: 1 }}
                  exit={{ opacity: 0 }}
                  transition={fast}
                  className="p-8 text-center text-body-large text-label2"
                >
                  {t(emptyKey)}
                </motion.p>
              )}
            </AnimatePresence>
          </motion.div>
          {visible.length > 0 && (
            <motion.div key="rows" {...ITEM}>
              <InsetGroup className="relative">
                <AnimatePresence initial={false} mode="popLayout">
                  {visible.map((app, i) => (
                    <motion.div key={app.id} {...rowMotion}>
                      <StoreAppRow
                        app={app}
                        bundled={bundled}
                        separator={i > 0}
                        busy={content.pending.has(app.id)}
                        onOpenDetails={() => onOpenDetails(app.id)}
                        onAction={(action) => (action === "open" ? onOpenApp(app.id) : onInstall(app.id))}
                      />
                    </motion.div>
                  ))}
                </AnimatePresence>
              </InsetGroup>
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    </PullToRefresh>
  );
}
