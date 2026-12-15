"use client";
import { useCallback, useEffect, useEffectEvent, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { AnimatePresence, MotionConfig, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { appNameOf } from "@/platform/appIdentity";
import { toUserMessage } from "@/platform/errors";
import { clearCardControllers } from "@/platform/PluginController";
import { routeOf } from "@/platform/routes";
import { onReconnect } from "@/platform/online";
import { idbKv } from "@/platform/session";
import { pruneSnapshots } from "@/platform/snapshots";
import { I18nProvider, makeTranslator, pickLocale, useT } from "@/platform/i18n";
import { useAppearance, type Appearance } from "@/platform/theme";
import { Mascot } from "@/platform/ui/Mascot";
import { fast } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SnackbarHost, SnackbarProvider, useSnackbar } from "@/platform/ui/Snackbar";
import { useVisualViewport } from "@/platform/ui/visualViewport";
import type { UserMessage } from "@/platform/userMessage";
import { consumeGoogleRedirect, startGoogleSignIn } from "./auth/google";
import { loadIdentity, saveIdentity } from "./auth/identity";
import { IntroScreen } from "./auth/IntroScreen";
import { SignInScreen } from "./auth/SignInScreen";
import { ActivityRoute } from "./activity/ActivityScreen";
import type { ActivityTarget } from "./activity/activityPresentation";
import { BillingRoute } from "./billing/BillingScreen";
import { useEntitlement } from "./billing/EntitlementController";
import { BUNDLED_BY_ID } from "./bundled";
import { CapsuleTabBar, type TabRoute } from "./CapsuleTabBar";
import { ChatRoute } from "./chat/ChatScreen";
import { DetailChrome } from "./DetailChrome";
import { litTab, reopensInPlace, screenOf } from "./navigation";
import { OfflineNote } from "./OfflineNote";
import { loadLanguage, localesFor, saveLanguage, type Language } from "./profile/language";
import { ProfileRoute } from "./profile/ProfileScreen";
import { registerServiceWorker } from "./push/fcm";
import { onNotificationOpen } from "./push/push";
import { PUSH_LOCALE_KEY } from "./push/swHandlers";
import { back, navigate, parseRoute, useRoute } from "./router";
import { getServices, type Services } from "./services";
import { AppsRoute } from "./store/AppsScreen";
import { FirstAppsGate } from "./store/FirstAppsScreen";
import { useStoreState } from "./store/StoreController";
import { catalogueApps } from "./store/storeLogic";
import { StoreRoute } from "./store/StoreScreen";

const INTRO_KEY = "superin.introSeen";

/** `freshSignIn`: this page load consumed a Google redirect and signed in, so the first-apps gate is offered. */
type Boot =
  | { services: Services; error: UserMessage | null; freshSignIn?: boolean }
  | { services: null; error: UserMessage; freshSignIn?: never };

/**
 * Consumes a Google redirect once, then opens the services. The redirect needs no services, so the
 * id_token leaves the URL even if IndexedDB fails. Memoised so a StrictMode double effect cannot
 * consume the single-use saved state twice and turn a good sign-in into a failure.
 */
let booting: Promise<Boot> | null = null;
function boot(): Promise<Boot> {
  booting ??= (async () => {
    // Once per page load: the offline copies past their 7 days go (they would never be shown).
    void pruneSnapshots();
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
      return { services, error: null, freshSignIn: true };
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
  "tab-scroll flex flex-col overflow-y-auto pt-[max(16px,env(safe-area-inset-top))] pb-3";

/** The root's two settings, which Profile shows and changes. */
type Settings = {
  appearance: Appearance;
  onAppearance: (a: Appearance) => void;
  language: Language;
  onLanguage: (l: Language) => void;
};

function SignedIn({ services, settings }: { services: Services; settings: Settings }) {
  const route = useRoute();
  // One params object per route (PluginDestinations.kt remember(raw)): a plugin's effects keyed on it stay put.
  const screen = useMemo(() => screenOf(route), [route]);
  const [identity] = useState(loadIdentity);
  // The tab a detail or plugin was opened from: adjusted while rendering, so the pill never lags a frame.
  const [lastTab, setLastTab] = useState<TabRoute>("chat");
  if (screen.kind === "tab" && screen.tab !== lastTab) setLastTab(screen.tab);
  // The app whose detail sheet is up, or null. The sheet already offers its own Try saying chips, and a
  // banner would sit under its scrim and time out unseen.
  const [sheetFor, setSheetFor] = useState<string | null>(null);
  const { t } = useT();
  const snackbar = useSnackbar();
  const onChatTab = litTab(screen, lastTab) === "chat";
  const platform = useMemo<PlatformContext>(() => ({ http: services.http }), [services]);
  // Session end unmounts this: a second account must never see the first one's card state.
  useEffect(() => clearCardControllers, []);
  // Here, beside the tab bar it hides; unmounting on sign-out clears the attribute and variables.
  useVisualViewport();
  const Entry = screen.kind === "plugin" && Object.hasOwn(BUNDLED_BY_ID, screen.appId) ? BUNDLED_BY_ID[screen.appId] : null;
  // MainActivity's deep-link rule: a plugin this build does not bundle lands on the Store.
  const strayPlugin = screen.kind === "plugin" && !Entry ? screen.appId : null;
  useEffect(() => {
    if (strayPlugin) navigate("store", { replace: true });
  }, [strayPlugin]);
  // The catalogue's one entry point, and what repopulates it after a sign-out cleared it (LaunchedEffect(Unit)).
  useEffect(() => {
    services.storeApps.refreshIfUnloaded();
  }, [services]);
  // An Install refused with premium_required opens the paywall. From inside a detail sheet the Store or My
  // apps Route opens it instead, once the sheet has slid away.
  const onOpenBilling = useEffectEvent(() => {
    if (sheetFor === null) navigate("billing");
  });
  useEffect(() => services.storeApps.onOpenBilling(onOpenBilling), [services]);
  // An app the agent installed from chat lands in the catalogue as the Store's own install would, so My apps,
  // card routing and entitledAppIds update at once.
  useEffect(() => services.chat.onAppInstalled((id) => services.storeApps.installedByAgent(id)), [services]);
  // A notification tapped while the app is open (the worker's openRoute). A tab replaces; anything else pushes, so
  // Back returns where the user was. The plugin already on screen opens afresh instead (a new visit remounts it,
  // its saved copy painted first), so what the notification is about is read again.
  const [visit, setVisit] = useState(0);
  useEffect(
    () =>
      onNotificationOpen((r) => {
        if (reopensInPlace(r, parseRoute(location.hash))) setVisit((v) => v + 1);
        else navigate(r, { replace: screenOf(r).kind === "tab" });
      }),
    [],
  );
  const openBilling = useCallback(() => navigate("billing"), []);
  // Android's reconcile() on ON_START: every return to the foreground re-reads the plan.
  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState === "visible") services.entitlement.refresh();
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, [services]);
  // Back online: what showed from the offline copy reads the server again. A plugin screen re-reads its own
  // (usePluginController); Chat re-reads a transcript it showed from the copy.
  useEffect(
    () =>
      onReconnect(() => {
        services.storeApps.refresh();
        services.notifications.refresh();
        services.activity.refresh();
        services.entitlement.refresh();
        services.chat.refreshIfFromCopy();
      }),
    [services],
  );
  // The catalogue and the plan Chat is handed, as MainActivity hands them to ChatRoute.
  const storeState = useStoreState(services.storeApps);
  const entitlement = useEntitlement(services.entitlement);
  // Identity and chat are cleared by the session-end subscription in services.ts.
  const signOut = () => services.auth.logout();
  const onOpenApp = (appId: string) => navigate(routeOf(appId));
  const onPrompt = (text: string, sendNow: boolean) => {
    navigate("chat", { replace: true });
    services.chat.requestPrompt(text, sendNow);
  };
  // A plugin's avatar circle: Chat, with the composer focused.
  const askSuperin = () => {
    navigate("chat", { replace: true });
    services.chat.requestComposerFocus();
  };
  // "Superin can now use X" (MainActivity's install banner): the install lands as an ability, its first
  // example one tap from Chat. Skipped on Chat itself, whose own card already says it; read at fire time,
  // so the words are in the current language.
  const onInstalled = useEffectEvent((id: string) => {
    const app = catalogueApps(storeState).find((a) => a.id === id);
    if (!app || !Object.hasOwn(BUNDLED_BY_ID, id) || onChatTab || sheetFor === id) return;
    const prompt = BUNDLED_BY_ID[id].prompts[0];
    if (!prompt) return;
    const text = t(prompt.textKey);
    snackbar.show({
      text: t("store_installed_banner", appNameOf(id, BUNDLED_BY_ID, app.name, t), text),
      action: { label: t("store_installed_try"), onClick: () => onPrompt(text, prompt.sendNow) },
      long: true,
    });
  });
  useEffect(() => services.storeApps.onInstalled(onInstalled), [services]);
  // Arriving on Chat takes a banner still up with it: the user went where it would have sent them.
  useEffect(() => {
    if (onChatTab) snackbar.dismiss();
  }, [onChatTab, snackbar]);
  const onOpenActivity = (target: ActivityTarget) => {
    if (target.kind === "route") {
      navigate(target.route);
      return;
    }
    navigate("chat", { replace: true });
    services.chat.loadConversation(target.id);
  };
  // A plugin keys on its whole route, params too, and on its visit: a card opening another item of the same app, or a
  // notification for the one on screen, mounts a fresh screen.
  const key =
    screen.kind === "tab" ? `tab:${screen.tab}` : screen.kind === "detail" ? `detail:${screen.name}` : `plugin:${route}:${visit}`;
  return (
    <div className="workspace">
      <AnimatePresence mode="wait" initial={false}>
        <motion.main
          key={key}
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={fast}
          // Chat scrolls its transcript itself and a detail inside its chrome; the other tabs share this scroll.
          // Isolated, so a z-indexed control in a screen (a row's Install, z-10) never paints or takes taps
          // over the tab bar and snackbar below, which, as on Android, always draw above the content.
          className={`workspace-panel isolate ${screen.kind === "tab" && screen.tab !== "chat" ? TAB_SCROLL : "h-full"}`}
        >
          {screen.kind === "tab" ? (
            screen.tab === "profile" ? (
              <ProfileRoute
                profile={services.profile}
                entitlement={services.entitlement}
                identity={identity}
                {...settings}
                onSignOut={signOut}
                onUpgrade={() => navigate("billing")}
                push={services.push}
              />
            ) : screen.tab === "store" ? (
              <StoreRoute
                store={services.storeApps}
                notifications={services.notifications}
                push={services.push}
                onOpenApp={onOpenApp}
                onPrompt={onPrompt}
                onSheetShown={setSheetFor}
                onOpenBilling={openBilling}
              />
            ) : screen.tab === "apps" ? (
              <AppsRoute
                store={services.storeApps}
                notifications={services.notifications}
                push={services.push}
                activity={services.activity}
                onOpenApp={onOpenApp}
                onOpenActivity={() => navigate("activity")}
                onBrowseStore={() => navigate("store", { replace: true })}
                onPrompt={onPrompt}
                onSheetShown={setSheetFor}
                onOpenBilling={openBilling}
              />
            ) : (
              <ChatRoute
                controller={services.chat}
                platform={platform}
                givenName={identity?.givenName ?? null}
                storeState={storeState}
                entitledAppIds={services.storeApps.entitledAppIds()}
                entitlement={entitlement}
                onInstall={(appId) => services.storeApps.install(appId)}
                onUninstall={(appId) => services.storeApps.uninstall(appId)}
                onBrowseStore={() => navigate("store", { replace: true })}
                onUpgrade={() => navigate("billing")}
              />
            )
          ) : screen.kind === "detail" ? (
            <DetailChrome onBack={back} closeIcon={screen.name === "billing"}>
              {screen.name === "activity" ? (
                <ActivityRoute activity={services.activity} storeApps={services.storeApps} onOpen={onOpenActivity} />
              ) : (
                <BillingRoute entitlement={services.entitlement} />
              )}
            </DetailChrome>
          ) : Entry ? (
            <DetailChrome onBack={back} onAskSuperin={askSuperin}>
              <Entry.Content platform={platform} params={screen.params} />
            </DetailChrome>
          ) : null /* an unbundled plugin is leaving for the Store */}
        </motion.main>
      </AnimatePresence>
      {/* Behind an iOS keyboard (data-keyboard, useVisualViewport) the bar would ride into the visible part. */}
      <div className="workspace-nav [[data-keyboard]_&]:hidden">
        <OfflineNote />
        <CapsuleTabBar
          selected={litTab(screen, lastTab)}
          onSelect={(r) => navigate(r, { replace: true })}
          shortcuts={catalogueApps(storeState)
            .filter((app) => app.installed && app.entitled && Object.hasOwn(BUNDLED_BY_ID, app.id))
            .map((app) => BUNDLED_BY_ID[app.id])}
          current={screen.kind === "plugin" ? screen.appId : undefined}
          onOpen={onOpenApp}
        />
      </div>
      {/* Above the bar, not behind it: lifted by the bar's height, its gap and its bottom offset. With an
          iOS keyboard up the bar is hidden and the layout viewport does not shrink, so it sits 8px above
          the visible part's bottom edge instead (useVisualViewport's variables, as Chat sizes itself).
          Under a plugin's accessory (data-accessory, PluginScaffold) it sits one control higher, above the
          accessory, not over it; the both-at-once rule is the more specific, so it wins either order.
          While offline it also clears the offline note (`--offline-note`, OfflineNote). */}
      <SnackbarHost className="app-accessory absolute bottom-[var(--dock)] [[data-keyboard]_&]:bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px)] [[data-accessory]_&]:bottom-[calc(var(--dock)+var(--accessory-space,72px))] [[data-accessory][data-keyboard]_&]:bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px+var(--accessory-space,72px))]" />
    </div>
  );
}

function Gates({ boot: { services, error, freshSignIn }, settings }: { boot: Boot; settings: Settings }) {
  const store = services?.store ?? null;
  const subscribe = useCallback((fn: () => void) => store?.subscribe(fn) ?? (() => {}), [store]);
  const signedIn = useSyncExternalStore(subscribe, () => store?.isSignedIn() ?? false, () => false);
  const [introSeen, setIntroSeen] = useState(readIntroSeen);
  // Android's false-to-true edge: on the web a sign-in reloads the page, so a reload or a stored session never offers it.
  const [offerFirstApps, setOfferFirstApps] = useState(freshSignIn === true);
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
  const screen = signedIn ? (offerFirstApps ? "firstApps" : "shell") : introSeen ? "signin" : "intro";
  return (
    <AnimatePresence mode="wait" initial={false}>
      <Fade key={screen}>
        {screen === "shell" ? (
          <SnackbarProvider>
            <SignedIn services={services} settings={settings} />
          </SnackbarProvider>
        ) : screen === "firstApps" ? (
          <FirstAppsGate store={services.storeApps} onDone={() => setOfferFirstApps(false)} />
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
  // Profile's language override, applied in place: the whole tree re-renders with the new translator.
  const [language, setLanguage] = useState(loadLanguage);
  const translator = useMemo(() => makeTranslator(pickLocale(localesFor(language, navigator.languages))), [language]);
  useEffect(() => {
    document.documentElement.lang = translator.locale;
    // The service worker words pushes in this language, and it cannot read localStorage.
    idbKv.set(PUSH_LOCALE_KEY, translator.locale).catch(() => {});
  }, [translator]);
  // Mounted once here: it themes the signed-out screens too, and Profile's selector shares it.
  const [appearance, setAppearance] = useAppearance();
  const settings: Settings = {
    appearance,
    onAppearance: setAppearance,
    language,
    onLanguage: (l) => {
      saveLanguage(l);
      setLanguage(l);
    },
  };
  useEffect(() => {
    void boot().then(setState);
    // The offline app shell (Plan 5): once per page load, push or not.
    registerServiceWorker();
  }, []);
  return (
    <I18nProvider value={translator}>
      <MotionConfig reducedMotion="user">
        <div className="fixed inset-0 bg-grouped">
          {state ? (
            <Gates boot={state} settings={settings} />
          ) : (
            <div role="status" className="grid h-full place-items-center">
              <span className="sr-only">{translator.t("superin_cd_loading")}</span>
              <Mascot pose="avatar" size={72} />
            </div>
          )}
        </div>
      </MotionConfig>
    </I18nProvider>
  );
}
