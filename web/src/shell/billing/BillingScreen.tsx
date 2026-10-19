"use client";
import { useEffect } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { Mascot } from "@/platform/ui/Mascot";
import { fast } from "@/platform/ui/motion";
import { PremiumPill } from "@/platform/ui/StatusPill";
import type { EntitlementOut } from "./billingApi";
import { useEntitlement, type EntitlementController } from "./EntitlementController";
import { activeUntilText, MANAGE_SUBSCRIPTION_URL } from "./plan";

/**
 * The paywall's integration half, status only: the web sells nothing. Opening it re-reads the plan,
 * so a subscription bought in the Android app shows up here.
 */
export function BillingRoute({ entitlement }: { entitlement: EntitlementController }) {
  const plan = useEntitlement(entitlement);
  useEffect(() => {
    entitlement.refresh();
  }, [entitlement]);
  return (
    <BillingScreen
      entitlement={plan}
      onManage={() => void window.open(MANAGE_SUBSCRIPTION_URL, "_blank", "noopener")}
      onRetry={() => entitlement.refresh()}
    />
  );
}

/**
 * BillingScreen.kt's Active and Unavailable views. Android's Loading is its Play catalogue loading,
 * which the web has none of, so an unknown plan (not read yet, or the read failed) is Unavailable:
 * Try again re-reads it.
 */
export function BillingScreen({ entitlement, onManage, onRetry }: {
  entitlement: EntitlementOut | null;
  onManage: () => void;
  onRetry: () => void;
}) {
  const { t, locale } = useT();
  const active = entitlement?.premium_active === true;
  const until = active ? activeUntilText(entitlement.premium_until, t, locale) : null;
  const button = "mt-6 rounded-full border border-outline px-6 py-3 text-label-large text-tint";
  return (
    <AnimatePresence mode="wait" initial={false}>
      <motion.div
        key={active ? "active" : "unavailable"}
        initial={{ opacity: 0 }}
        animate={{ opacity: 1 }}
        exit={{ opacity: 0 }}
        transition={fast}
        className="flex h-full flex-col items-center justify-center p-4 text-center"
      >
        {active ? (
          <>
            <Mascot pose="happy" size={96} />
            <div className="mt-3">
              <PremiumPill />
            </div>
            <h2 className="mt-3 text-headline-small text-label">{t("billing_active_title")}</h2>
            {until && <p className="mt-2 text-body-medium text-label2">{until}</p>}
            <button type="button" onClick={onManage} className={button}>
              {t("billing_manage")}
            </button>
          </>
        ) : (
          <>
            <Mascot pose="oops" size={96} />
            <p className="mt-4 text-body-medium text-label2">{t("billing_unavailable")}</p>
            <button type="button" onClick={onRetry} className={button}>
              {t("superin_action_retry")}
            </button>
          </>
        )}
      </motion.div>
    </AnimatePresence>
  );
}
