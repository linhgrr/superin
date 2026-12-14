import type { ReactNode } from "react";
import { Mascot, type AppPose } from "./Mascot";

/** In an empty app the larger illustration below replaces the small companion. */
export function LargeTitle({ children, companion }: { children: ReactNode; companion?: AppPose }) {
  return (
    <h1 className="page-title mx-4 my-4 flex min-h-11 items-center gap-3 text-label">
      {companion && <Mascot pose={companion} size={64} />}
      <span>{children}</span>
    </h1>
  );
}
