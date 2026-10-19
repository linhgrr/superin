"use client";
import { useCallback, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { AnimatePresence, MotionConfig, motion } from "motion/react";
import { toUserMessage } from "@/platform/errors";
import { routeOf } from "@/platform/routes";
import { I18nProvider, makeTranslator, pickLocale } from "@/platform/i18n";
import { useAppearance, type Appearance } from "@/platform/theme";
import { fast } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SnackbarHost, SnackbarProvider } from "@/platform/ui/Snackbar";
import { useVisualViewport } from "@/platform/ui/visualViewport";
import type { UserMessage } from "@/platform/userMessage";
import { consumeGoogleRedirect, startGoogleSignIn } from "./auth/google";
import { loadIdentity, saveIdentity } from "./auth/identity";
import { IntroScreen } from "./auth/IntroScreen";
import { SignInScreen } from "./auth/SignInScreen";
import { ActivityRoute } from "./activity/ActivityScreen";
import type { ActivityTarget } from "./activity/activityPresentation";
import { BUNDLED_BY_ID } from "./bundled";
import { CapsuleTabBar, type TabRoute } from "./CapsuleTabBar";
import { ChatRoute } from "./chat/ChatScreen";
import { DetailChrome } from "./DetailChrome";
import { litTab, screenOf } from "./navigation";
import { ProfileScreen } from "./profile/ProfileScreen";
import { back, navigate, useRoute } from "./router";
import { getServices, type Services } from "./services";
import { AppsRoute } from "./store/AppsScreen";
import { StoreRoute } from "./store/StoreScreen";

const INTRO_KEY = "superin.introSeen";

type Boot = { services: Services; error: UserMessage | null } | { services: null; error: UserMessage };

/**
 * Consumes a Google redirect once, then opens the services. The redirect needs no services, so the
 * id_token leaves the URL even if IndexedDB fails. Memoised so a StrictMode double effect cannot
 * consume the single-use saved state twice and turn a good sign-in into a failure.
 */
let booting: Promise<Boot> | null = null;
function boot(): Promise<Boot> {
  booting ??= (async () => {
    const redirect = consumeGoogleRedirect(location.hash);
    // The id_token leaves the URL and history on every path, success or not.
    if (redirect) navigate("chat", { replace: true });
    let services: Services;
    try {
      services = await getServices();
    } catch {
      return { services: null, error: { key: "superin_error_network" } };
    }
    if (!redirect) return { services, error: null };
    if ("error" in redirect) {
      return { services, error: redirect.error === "failed" ? { key: "sign_in_google_failed" } : null };
    }
    try {
      await services.auth.signInWithGoogle(redirect.idToken);
      const { name, email, given_name } = redirect.claims;
      saveIdentity({ displayName: name, email, givenName: given_name });
      return { services, error: null };
    } catch (e) {
      return { services, error: toUserMessage(e) };
    }
  })();
  return booting;
}

const readIntroSeen = () => {
  try {
    return localStorage.getItem(INTRO_KEY) !== null;
  } catch {
    return true;
  }
};

function Fade({ children }: { children: ReactNode }) {
  return (
    <motion.div
      initial={{ opacity: 0 }}
      animate={{ opacity: 1 }}
      exit={{ opacity: 0 }}
      transition={fast}
      className="h-full"
    >
      {children}
    </motion.div>
  );
}

const TAB_SCROLL =
  "flex h-full flex-col overflow-y-auto pt-[max(16px,env(safe-area-inset-top))] pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]";

/** Placeholders until each screen's task lands: the titled loading state. */
function Pending({ title }: { title?: string }) {
  return (
    <ScreenContent state={{ kind: "loading" }} onRetry={() => {}} title={title}>
      {() => null}
    </ScreenContent>
  );
}

function SignedIn({
  services,
  appearance,
  onAppearance,
}: {
  services: Services;
  appearance: Appearance;
  onAppearance: (a: Appearance) => void;
}) {
  const route = useRoute();
  const screen = screenOf(route);
  const [identity] = useState(loadIdentity);
  // The tab a detail or plugin was opened from: adjusted while rendering, so the pill never lags a frame.
  const [lastTab, setLastTab] = useState<TabRoute>("chat");
  if (screen.kind === "tab" && screen.tab !== lastTab) setLastTab(screen.tab);
  // The app whose detail sheet is up, or null: Task 15's install banner reads it.
  const [, setSheetFor] = useState<string | null>(null);
  // Here, beside the tab bar it hides; unmounting on sign-out clears the attribute and variables.
  useVisualViewport();
  // MainActivity's deep-link rule: a plugin this build does not bundle lands on the Store.
  const strayPlugin = screen.kind === "plugin" && !Object.hasOwn(BUNDLED_BY_ID, screen.appId) ? screen.appId : null;
  useEffect(() => {
    if (strayPlugin) navigate("store", { replace: true });
  }, [strayPlugin]);
  // The catalogue's one entry point, and what repopulates it after a sign-out cleared it (LaunchedEffect(Unit)).
  useEffect(() => services.storeApps.refreshIfUnloaded(), [services]);
  // An Install refused with premium_required opens the paywall.
  useEffect(() => services.storeApps.onOpenBilling(() => navigate("billing")), [services]);
  // Android's reconcile() on ON_START: every return to the foreground re-reads the plan.
  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState === "visible") services.entitlement.refresh();
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, [services]);
  // Identity and chat are cleared by the session-end subscription in services.ts.
  const signOut = () => services.auth.logout();
  const onOpenApp = (appId: string) => navigate(routeOf(appId));
  const onPrompt = (text: string, sendNow: boolean) => {
    navigate("chat", { replace: true });
    services.chat.requestPrompt(text, sendNow);
  };
  const onOpenActivity = (target: ActivityTarget) => {
    if (target.kind === "route") {
      navigate(target.route);
      return;
    }
    navigate("chat", { replace: true });
    services.chat.loadConversation(target.id);
  };
  const key =
    screen.kind === "tab" ? `tab:${screen.tab}` : screen.kind === "detail" ? `detail:${screen.name}` : `plugin:${screen.appId}`;
  return (
    <div className="relative h-full">
      <AnimatePresence mode="wait" initial={false}>
        <motion.div
          key={key}
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={fast}
          // Chat scrolls its transcript itself and a detail inside its chrome; the other tabs share this scroll.
          className={screen.kind === "tab" && screen.tab !== "chat" ? TAB_SCROLL : "h-full"}
        >
          {screen.kind === "tab" ? (
            screen.tab === "profile" ? (
              <ProfileScreen identity={identity} appearance={appearance} onAppearance={onAppearance} onSignOut={signOut} />
            ) : screen.tab === "store" ? (
              <StoreRoute
                store={services.storeApps}
                notifications={services.notifications}
                onOpenApp={onOpenApp}
                onPrompt={onPrompt}
                onSheetShown={setSheetFor}
              />
            ) : screen.tab === "apps" ? (
              <AppsRoute
                store={services.storeApps}
                notifications={services.notifications}
                activity={services.activity}
                onOpenApp={onOpenApp}
                onOpenActivity={() => navigate("activity")}
                onBrowseStore={() => navigate("store", { replace: true })}
                onPrompt={onPrompt}
                onSheetShown={setSheetFor}
              />
            ) : (
              <ChatRoute controller={services.chat} givenName={identity?.givenName ?? null} />
            )
          ) : screen.kind === "detail" ? (
            <DetailChrome onBack={back} closeIcon={screen.name === "billing"}>
              {screen.name === "activity" ? (
                <ActivityRoute activity={services.activity} storeApps={services.storeApps} onOpen={onOpenActivity} />
              ) : (
                <Pending />
              )}
            </DetailChrome>
          ) : null /* Plan 3 renders bundled plugins; an unbundled one is leaving for the Store. */}
        </motion.div>
      </AnimatePresence>
      {/* Behind an iOS keyboard (data-keyboard, useVisualViewport) the bar would ride into the visible part. */}
      <div className="absolute inset-x-0 bottom-0 px-4 pt-2 pb-[max(8px,calc(env(safe-area-inset-bottom)-16px))] [[data-keyboard]_&]:hidden">
        <CapsuleTabBar selected={litTab(screen, lastTab)} onSelect={(r) => navigate(r, { replace: true })} />
      </div>
      {/* Above the bar, not behind it: lifted by the bar's height, its gap and its bottom offset. */}
      <SnackbarHost className="absolute inset-x-4 bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]" />
    </div>
  );
}

function Gates({
  boot: { services, error },
  appearance,
  onAppearance,
}: {
  boot: Boot;
  appearance: Appearance;
  onAppearance: (a: Appearance) => void;
}) {
  const store = services?.store ?? null;
  const subscribe = useCallback((fn: () => void) => store?.subscribe(fn) ?? (() => {}), [store]);
  const signedIn = useSyncExternalStore(subscribe, () => store?.isSignedIn() ?? false, () => false);
  const [introSeen, setIntroSeen] = useState(readIntroSeen);
  const finishIntro = () => {
    try {
      localStorage.setItem(INTRO_KEY, "1");
    } catch {}
    setIntroSeen(true);
  };
  if (!services) {
    return (
      <div className="flex h-full flex-col">
        <ScreenContent state={{ kind: "error", message: error }} onRetry={() => location.reload()}>
          {() => null}
        </ScreenContent>
      </div>
    );
  }
  const screen = signedIn ? "shell" : introSeen ? "signin" : "intro";
  return (
    <AnimatePresence mode="wait" initial={false}>
      <Fade key={screen}>
        {screen === "shell" ? (
          <SnackbarProvider>
            <SignedIn services={services} appearance={appearance} onAppearance={onAppearance} />
          </SnackbarProvider>
        ) : screen === "signin" ? (
          <SignInScreen error={error} onSignIn={() => startGoogleSignIn(process.env.NEXT_PUBLIC_GOOGLE_CLIENT_ID!)} />
        ) : (
          <IntroScreen onFinish={finishIntro} />
        )}
      </Fade>
    </AnimatePresence>
  );
}

export default function Shell() {
  const [state, setState] = useState<Boot | null>(null);
  const translator = useMemo(() => makeTranslator(pickLocale(navigator.languages)), []);
  // Mounted once here: it themes the signed-out screens too, and Profile's selector shares it.
  const [appearance, setAppearance] = useAppearance();
  useEffect(() => {
    void boot().then(setState);
  }, []);
  return (
    <I18nProvider value={translator}>
      <MotionConfig reducedMotion="user">
        <div className="fixed inset-0 bg-grouped">
          {state && <Gates boot={state} appearance={appearance} onAppearance={setAppearance} />}
        </div>
      </MotionConfig>
    </I18nProvider>
  );
}
