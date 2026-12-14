import { useT } from "../i18n";
import { Mascot } from "./Mascot";

/** The short fold and long tip of the courier's wing. */
export function Wing({ size = 20 }: { size?: number }) {
  return (
    <svg aria-hidden viewBox="0 0 24 24" width={size} height={size} className="wing shrink-0" fill="currentColor">
      <path d="M1 12 5.8 8.2 10 12.1 22.8 2.8Q21.6 10 10.5 21Z" />
      <path opacity=".22" fill="var(--c-grouped)" d="M1 12 5.8 8.2 10 12.1 10.5 21Z" />
    </svg>
  );
}

export function Wordmark() {
  const { t } = useT();
  return (
    <span className="inline-flex items-center gap-2 text-[22px] font-semibold tracking-tight">
      <Mascot pose="avatar" size={36} />
      {t("app_name")}
    </span>
  );
}
