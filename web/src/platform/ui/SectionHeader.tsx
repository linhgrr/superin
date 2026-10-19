import type { ReactNode } from "react";

/** A group's heading above a list or inset group (StoreSectionTitle / SectionHeader geometry). */
export function SectionHeader({ children }: { children: ReactNode }) {
  return <h2 className="mx-5 mt-5 mb-2 text-title-medium text-label">{children}</h2>;
}
