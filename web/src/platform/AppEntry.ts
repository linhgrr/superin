import type { ComponentType } from "react";
import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";
import type { Http } from "./http";
import type { Locale } from "./strings";

export type Accent = "iris" | "teal" | "green" | "violet" | "sky" | "orange" | "pink" | "indigo";

/** The process-wide services a plugin may use (AppEntry.kt PlatformContext): the one Http, never a second. */
export type PlatformContext = { readonly http: Http };

export type ChatCardProps = { card: components["schemas"]["ChatCard"]; platform: PlatformContext; onOpen: (() => void) | null };

/**
 * One argument of a push's title or body (AppEntry.kt NotificationArg): text as it is, or one of the plugin's own string
 * keys (a default category's label, say), which only the client can put in the user's language.
 */
export type NotificationArg = string | { key: string };

/** A push resolved into this plugin's strings and its own route params (AppEntry.kt AppNotification); the shell builds the route. */
export type AppNotification = {
  titleKey: string;
  titleArgs?: NotificationArg[];
  bodyKey: string;
  bodyArgs: NotificationArg[];
  params: Record<string, string>;
};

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
  /** `locale` is the language the shell shows the push in, for formatting amounts. */
  notification?(data: Readonly<Record<string, string>>, locale: Locale): AppNotification | null;
  ChatCard?: ComponentType<ChatCardProps>;
  Content: ComponentType<{ platform: PlatformContext; params: Record<string, string> }>;
}

export type Bundled = Readonly<Record<string, AppEntry>>;
