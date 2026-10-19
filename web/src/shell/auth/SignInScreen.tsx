"use client";
import { AnimatePresence, motion } from "motion/react";
import type { IconName } from "@/generated/icons";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { Mascot } from "@/platform/ui/Mascot";
import { fast } from "@/platform/ui/motion";
import { resolve, type UserMessage } from "@/platform/userMessage";

const FEATURES: { icon: IconName; label: string }[] = [
  { icon: "superin_ic_auto_awesome", label: "sign_in_feature_answers" },
  { icon: "superin_ic_extension", label: "sign_in_feature_apps" },
];

function GoogleG() {
  return (
    <svg viewBox="0 0 48 48" width={20} height={20} aria-hidden>
      <path fill="#EA4335" d="M24 9.5c3.5 0 6.6 1.2 9.1 3.6l6.8-6.8C35.9 2.4 30.4 0 24 0 14.6 0 6.5 5.4 2.6 13.2l7.9 6.1C12.4 13.6 17.7 9.5 24 9.5z" />
      <path fill="#4285F4" d="M46.5 24.5c0-1.6-.1-3.1-.4-4.5H24v9h12.7c-.6 3-2.3 5.5-4.8 7.2l7.5 5.8c4.4-4.1 7.1-10.1 7.1-17.5z" />
      <path fill="#FBBC05" d="M10.5 28.7A14.5 14.5 0 0 1 9.5 24c0-1.6.3-3.2.8-4.7l-7.9-6.1A24 24 0 0 0 0 24c0 3.9.9 7.5 2.6 10.8l7.9-6.1z" />
      <path fill="#34A853" d="M24 48c6.5 0 11.9-2.1 15.9-5.8l-7.5-5.8c-2.1 1.4-4.9 2.3-8.4 2.3-6.3 0-11.6-4.1-13.5-9.8l-7.9 6.1C6.5 42.6 14.6 48 24 48z" />
    </svg>
  );
}

/** "By continuing, you agree to the {terms} and the {privacy}", each name a link (ConsentLine). */
function ConsentLine() {
  const { t } = useT();
  const terms = t("sign_in_consent_terms");
  const privacy = t("sign_in_consent_privacy");
  const href = (page: string) => `${process.env.NEXT_PUBLIC_API_BASE_URL}/legal/${page}#${t("legal_lang")}`;
  const links: Record<string, string> = { [terms]: href("terms"), [privacy]: href("privacy") };
  const escape = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const parts = t("sign_in_consent", terms, privacy).split(new RegExp(`(${escape(terms)}|${escape(privacy)})`));
  return (
    <p className="mt-3 text-center text-body-small text-label2">
      {parts.map((part, i) =>
        links[part] ? (
          <a key={i} href={links[part]} target="_blank" rel="noreferrer" className="text-tint underline">
            {part}
          </a>
        ) : (
          part
        ),
      )}
    </p>
  );
}

/** Sign-in as Android draws it: brand, two value props, Google button, consent line. */
export function SignInScreen({ error, onSignIn }: { error: UserMessage | null; onSignIn: () => void }) {
  const tr = useT();
  const { t } = tr;
  return (
    <div className="mx-auto flex h-full w-full max-w-[480px] flex-col items-center justify-center overflow-y-auto px-4 pt-[max(16px,env(safe-area-inset-top))] pb-[max(16px,env(safe-area-inset-bottom))]">
      <Mascot pose="idle" size={112} />
      <h1 className="mt-4 text-headline-large text-label">{t("app_name")}</h1>
      <p className="mt-1 text-center text-body-medium text-label2">{t("sign_in_tagline")}</p>
      <ul className="mt-8 w-full overflow-hidden rounded-md bg-card">
        {FEATURES.map((f, i) => (
          <li key={f.label} className={`flex items-center gap-3 p-4 ${i > 0 ? "border-t border-hairline" : ""}`}>
            <span className="grid size-9 place-items-center rounded-md bg-tint-soft text-tint">
              <Icon name={f.icon} size={20} />
            </span>
            <span className="text-body-large text-label">{t(f.label)}</span>
          </li>
        ))}
      </ul>
      <div className="mt-8 w-full">
        <AnimatePresence initial={false}>
          {error && (
            <motion.p
              key="error"
              role="alert"
              initial={{ opacity: 0, height: 0 }}
              animate={{ opacity: 1, height: "auto" }}
              exit={{ opacity: 0, height: 0 }}
              transition={fast}
              className="mb-3 overflow-hidden text-center text-body-medium text-red"
            >
              {t("sign_in_error", resolve(tr, error))}
            </motion.p>
          )}
        </AnimatePresence>
        <button
          type="button"
          onClick={onSignIn}
          className="flex h-[52px] w-full items-center justify-center gap-2 rounded-full border border-outline bg-card text-title-small text-label"
        >
          <GoogleG />
          {t("sign_in_google_button")}
        </button>
        <ConsentLine />
      </div>
    </div>
  );
}
