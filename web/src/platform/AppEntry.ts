import type { ComponentType } from "react";
import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";

export type Accent = "iris" | "teal" | "green" | "violet" | "sky" | "orange" | "pink" | "indigo";

export type ChatCardProps = { card: components["schemas"]["ChatCard"]; onOpen: (() => void) | null };

export type AppPrompt = { textKey: string; sendNow: boolean };

export interface AppEntry {
  appId: string;
  titleKey: string;
  descriptionKey: string;
  icon: IconName;
  accent: Accent;
  abilities: readonly string[]; // string keys, >= 2 for a real plugin
  prompts: readonly AppPrompt[]; // >= 2 for a real plugin
  dataUse: readonly string[]; // string keys, >= 1
  toolLabel?(tool: string): string | null;
  notification?(data: Record<string, string>): { titleKey: string; bodyKey: string; bodyArgs: string[]; route: string } | null;
  ChatCard?: ComponentType<ChatCardProps>;
  Content: ComponentType<{ params: Record<string, string> }>;
}

export type Bundled = Readonly<Record<string, AppEntry>>;
