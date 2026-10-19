"use client";
import { useCallback, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { AnimatePresence, MotionConfig, motion } from "motion/react";
import { toUserMessage } from "@/platform/errors";
import { I18nProvider, makeTranslator, pickLocale } from "@/platform/i18n";
import { useAppearance, type Appearance } from "@/platform/theme";
import { fast } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useVisualViewport } from "@/platform/ui/visualViewport";
import type { UserMessage } from "@/platform/userMessage";
import { consumeGoogleRedirect, startGoogleSignIn } from "./auth/google";
import { loadIdentity, saveIdentity } from "./auth/identity";
import { IntroScreen } from "./auth/IntroScreen";
import { SignInScreen } from "./auth/SignInScreen";
import { CapsuleTabBar, TABS, type TabRoute } from "./CapsuleTabBar";
import { ChatRoute } from "./chat/ChatScreen";
import { ProfileScreen } from "./profile/ProfileScreen";
import { navigate, useRoute } from "./router";
import { getServices, type Services } from "./services";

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
  const [identity] = useState(loadIdentity);
  // Here, beside the tab bar it hides; unmounting on sign-out clears the attribute and variables.
  useVisualViewport();
  // An unknown route renders the Chat tab.
  const tab: TabRoute = TABS.find((t) => t.route === route)?.route ?? "chat";
  // Identity and chat are cleared by the session-end subscription in services.ts.
  const signOut = () => services.auth.logout();
  return (
    <div className="relative h-full">
      <AnimatePresence mode="wait" initial={false}>
        <motion.div
          key={tab}
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={fast}
          // Chat scrolls its transcript itself and clears the bars the same way; other tabs share this scroll.
          className={
            tab === "chat"
              ? "h-full"
              : "flex h-full flex-col overflow-y-auto pt-[max(16px,env(safe-area-inset-top))] pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]"
          }
        >
          {tab === "profile" ? (
            <ProfileScreen identity={identity} appearance={appearance} onAppearance={onAppearance} onSignOut={signOut} />
          ) : (
            <ChatRoute controller={services.chat} givenName={identity?.givenName ?? null} />
          )}
        </motion.div>
      </AnimatePresence>
      {/* Behind an iOS keyboard (data-keyboard, useVisualViewport) the bar would ride into the visible part. */}
      <div className="absolute inset-x-0 bottom-0 px-4 pt-2 pb-[max(8px,calc(env(safe-area-inset-bottom)-16px))] [[data-keyboard]_&]:hidden">
        <CapsuleTabBar selected={tab} onSelect={(r) => navigate(r, { replace: true })} />
      </div>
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
          <SignedIn services={services} appearance={appearance} onAppearance={onAppearance} />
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
