"use client";
import { useCallback, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { toUserMessage } from "@/platform/errors";
import { I18nProvider, makeTranslator, pickLocale } from "@/platform/i18n";
import { useAppearance, type Appearance } from "@/platform/theme";
import { fast } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import type { UserMessage } from "@/platform/userMessage";
import { consumeGoogleRedirect, startGoogleSignIn } from "./auth/google";
import { clearIdentity, saveIdentity } from "./auth/identity";
import { IntroScreen } from "./auth/IntroScreen";
import { SignInScreen } from "./auth/SignInScreen";
import { CapsuleTabBar, TABS, type TabRoute } from "./CapsuleTabBar";
import { ProfileScreen } from "./profile/ProfileScreen";
import { navigate, useRoute } from "./router";
import { getServices, type Services } from "./services";

const INTRO_KEY = "superin.introSeen";

type Boot = { services: Services; error: UserMessage | null };

/**
 * Opens the services, then consumes a Google redirect once. Memoised so a StrictMode double effect
 * cannot consume the single-use saved state twice and turn a good sign-in into a failure.
 */
let booting: Promise<Boot> | null = null;
function boot(): Promise<Boot> {
  booting ??= (async () => {
    const services = await getServices();
    const redirect = consumeGoogleRedirect(location.hash);
    if (!redirect) return { services, error: null };
    // The id_token leaves the URL and history on every path, success or not.
    navigate("chat", { replace: true });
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
  // An unknown route renders the Chat tab.
  const tab: TabRoute = TABS.find((t) => t.route === route)?.route ?? "chat";
  const signOut = async () => {
    await services.auth.logout();
    clearIdentity();
  };
  return (
    <div className="relative h-full">
      <div className="h-full overflow-y-auto pb-[calc(62px+16px+max(16px,env(safe-area-inset-bottom)))]">
        <AnimatePresence mode="wait" initial={false}>
          <motion.div
            key={tab}
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={fast}
            className="flex min-h-full flex-col"
          >
            {tab === "profile" ? (
              <ProfileScreen appearance={appearance} onAppearance={onAppearance} onSignOut={signOut} />
            ) : (
              // Until the chat screen lands, the tab shows its loading state.
              <ScreenContent state={{ kind: "loading" }} onRetry={() => {}}>
                {() => null}
              </ScreenContent>
            )}
          </motion.div>
        </AnimatePresence>
      </div>
      <div className="absolute inset-x-0 bottom-0 px-4 pt-2 pb-[max(16px,env(safe-area-inset-bottom))]">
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
  const { store } = services;
  const subscribe = useCallback((fn: () => void) => store.subscribe(fn), [store]);
  const signedIn = useSyncExternalStore(subscribe, store.isSignedIn, () => false);
  const [introSeen, setIntroSeen] = useState(readIntroSeen);
  const finishIntro = () => {
    try {
      localStorage.setItem(INTRO_KEY, "1");
    } catch {}
    setIntroSeen(true);
  };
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
      <div className="fixed inset-0 bg-grouped">
        {state && <Gates boot={state} appearance={appearance} onAppearance={setAppearance} />}
      </div>
    </I18nProvider>
  );
}
