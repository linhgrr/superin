import type { ComponentType } from "react";
import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";

export type Accent = "iris" | "teal" | "green" | "violet" | "sky" | "orange" | "pink" | "indigo";

export type ChatCardProps = { card: components["schemas"]["ChatCard"]; onOpen: (() => void) | null };

export interface AppEntry {
  appId: string;
  titleKey: string;
  icon: IconName;
  accent: Accent;
  toolLabel?(tool: string): string | null;
  notification?(data: Record<string, string>): { titleKey: string; bodyKey: string; bodyArgs: string[]; route: string } | null;
  ChatCard?: ComponentType<ChatCardProps>;
  Content: ComponentType<{ params: Record<string, string> }>;
}

export const BUNDLED: readonly AppEntry[] = [];

/** BUNDLED by app id: the shape stepLabel and a card's lookup take. */
export const BUNDLED_BY_ID: Readonly<Record<string, AppEntry>> = Object.fromEntries(BUNDLED.map((e) => [e.appId, e]));
