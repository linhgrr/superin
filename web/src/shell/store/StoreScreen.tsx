"use client";
import { useEffect, useRef, useState, type RefObject } from "react";
import { flushSync } from "react-dom";
import { AnimatePresence, motion } from "motion/react";
import type { Bundled } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { CircleButton } from "@/platform/ui/CircleButton";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, rowMotion } from "@/platform/ui/motion";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SearchField } from "@/platform/ui/SearchField";
import { SectionTitle } from "@/platform/ui/SectionTitle";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { BUNDLED_BY_ID } from "../bundled";
import { AppDetailSheetHost, useDetailSheet } from "./AppDetailSheet";
import type { NotificationsController } from "./NotificationsController";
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
  onOpenBilling,
  bundled = BUNDLED_BY_ID,
}: {
  store: StoreController;
  notifications: NotificationsController;
  onOpenApp: (appId: string) => void;
  onPrompt: (text: string, sendNow: boolean) => void;
  onSheetShown: (appId: string | null) => void;
  onOpenBilling: () => void;
  /** The plugins this build ships (StoreRoute.kt's `bundled`); previews pass their own. */
  bundled?: Bundled;
}) {
  const state = useStoreState(store);
  useEffect(() => {
    notifications.refreshIfUnloaded();
  }, [notifications]);
  // The app whose tile pops: the last one installed, kept until its pop ends so a re-render with the
  // same key does not replay.
  const [popping, setPopping] = useState<string | null>(null);
  useEffect(() => store.onInstalled(setPopping), [store]);
  const detail = useDetailSheet({ store, notifications, bundled, onOpenApp, onPrompt, onSheetShown, onOpenBilling });
  return (
    <>
      <StoreScreen
        state={state}
        bundled={bundled}
        sheetOpen={detail.sheetOpen}
        onRefresh={() => store.refresh()}
        onInstall={(id) => store.install(id)}
        onErrorShown={() => store.errorShown()}
        onOpenApp={onOpenApp}
        onOpenDetails={detail.open}
        popping={popping}
        onPopped={() => setPopping(null)}
      />
      <AppDetailSheetHost {...detail.hostProps} popping={popping} onPopped={() => setPopping(null)} />
    </>
  );
}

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
  popping,
  onPopped,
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
  /** The app just installed: its row's tile pops, then onPopped clears it. */
  popping: string | null;
  onPopped: () => void;
}) {
  const { t } = useT();
  // The Screen's own state, not the controller's (spec §3).
  const [searching, setSearching] = useState(false);
  const [query, setQuery] = useState("");
  const [segment, setSegment] = useState<StoreSegment>("all");
  const field = useRef<HTMLInputElement>(null);
  const data = state.kind === "data" ? state : null;

  useErrorSnackbar({
    error: sheetOpen ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: onRefresh,
    onErrorShown,
  });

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
        <CircleButton label={t(searching ? "store_search_close" : "store_search")} onClick={toggleSearch}>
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
        </CircleButton>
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
            popping={popping}
            onPopped={onPopped}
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
  popping,
  onPopped,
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
  popping: string | null;
  onPopped: () => void;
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
              <SearchField value={search} onChange={onQueryChange} placeholder={t("store_search")} inputRef={field} />
              {/* Mounted with the field, so each new count is announced. */}
              <p aria-live="polite" className="text-body-small text-label2">
                {count && <span className="block ps-4 pt-1">{count}</span>}
              </p>
            </motion.div>
          )}
          <motion.div key="segments" {...ITEM} className="mx-4 my-2">
            <CapsuleSegmentedControl
              options={SEGMENTS.map((s) => ({ value: s.value, label: t(s.labelKey) }))}
              selected={segment}
              onSelect={onSegment}
            />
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
                        popKey={popping === app.id ? popping : null}
                        onPopped={onPopped}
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
