import type { ReactNode } from "react";

/** The first item of every tab and detail screen (FloatingChrome.kt LargeTitle). */
export function LargeTitle({ children }: { children: ReactNode }) {
  return <h1 className="mx-4 my-2 text-display-small text-label">{children}</h1>;
}
