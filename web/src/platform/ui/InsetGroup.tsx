import type { ReactNode } from "react";
import { useT } from "../i18n";
import { Icon } from "./Icon";

/** A card around its rows (FloatingChrome.kt InsetGroup); rows draw their own separators. */
export function InsetGroup({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={`mx-4 overflow-hidden paper-card rounded-lg bg-card ${className ?? ""}`}>{children}</div>;
}

/**
 * The hairline over a row of an inset group, from `indent` px off the start edge to the end; the row must be
 * `relative`. A span, so it is valid inside a button row; inert, so it never takes the row's taps.
 */
export function Separator({ indent = 16 }: { indent?: number }) {
  return <span aria-hidden className="pointer-events-none absolute end-0 top-0 h-px bg-hairline" style={{ insetInlineStart: indent }} />;
}

const TONES = { default: "text-label", red: "text-red", tint: "text-tint" } as const;

/**
 * One line of an inset group: at least 48px, a button when it has `onClick`, a link opening a new tab
 * when it has `href` (an anchor, not `window.open`: the robust one in an iOS Home Screen app, and read
 * as a link).
 */
export function InsetRow({
  title, subtitle, leading, trailing, chevron, tone = "default", onClick, href, label, separator, indent = 16, disabled,
}: {
  title: ReactNode;
  subtitle?: ReactNode;
  leading?: ReactNode;
  trailing?: ReactNode;
  chevron?: boolean;
  tone?: "default" | "red" | "tint";
  onClick?: () => void;
  /** An external page; wins over `onClick`. */
  href?: string;
  label?: string;
  separator?: boolean;
  indent?: number;
  /** Only applies to a clickable row (one with `onClick`). */
  disabled?: boolean;
}) {
  const body = (
    <>
      {leading}
      <span className="flex min-w-0 flex-1 flex-col">
        <span className={`text-body-large ${TONES[tone]}`}>{title}</span>
        {subtitle && <span className="text-body-medium text-label2">{subtitle}</span>}
      </span>
      {trailing}
      {chevron && <Icon name="superin_ic_chevron_right" size={20} className="shrink-0 text-label2" />}
    </>
  );
  const cls = "flex min-h-12 w-full items-center gap-2 px-4 py-3 text-start";
  return (
    <div className="relative">
      {separator && <Separator indent={indent} />}
      {href ? (
        <a href={href} target="_blank" rel="noopener noreferrer" aria-label={label} className={`${cls} hover:bg-hairline`}>
          {body}
        </a>
      ) : onClick ? (
        <button type="button" onClick={onClick} disabled={disabled} aria-label={label} className={`${cls} transition-colors enabled:hover:bg-hairline disabled:opacity-50`}>
          {body}
        </button>
      ) : (
        <div className={cls}>{body}</div>
      )}
    </div>
  );
}

/** A plain card (Components.kt RaisedCard): the card fill and the large corner, a subtle border. */
export function RaisedCard({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={`paper-card rounded-lg bg-card ${className ?? ""}`}>{children}</div>;
}

/** The centred "Load more" text button under a paged list (ScreenChrome.kt SuperinLoadMoreRow). */
export function LoadMoreRow({ onClick }: { onClick(): void }) {
  const { t } = useT();
  return (
    <div className="flex justify-center">
      <button type="button" onClick={onClick} className="min-h-12 rounded-full px-3 text-label-large text-tint">
        {t("superin_action_load_more")}
      </button>
    </div>
  );
}
