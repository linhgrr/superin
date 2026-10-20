import type { AppEntry } from "@/platform/AppEntry";
import { ShoppingChatCard } from "./ShoppingChatCard";
import { SHOPPING_ACCENT, shoppingToolLabel } from "./shoppingLogic";
import { ShoppingRoute } from "./ShoppingScreen";

/** ShoppingAppEntry.kt. No push builder: Android's Shopping has none. */
export const shoppingEntry: AppEntry = {
  appId: "shopping", titleKey: "shopping_title", descriptionKey: "shopping_store_description", icon: "shopping_ic_app", accent: SHOPPING_ACCENT,
  abilities: ["shopping_ability_add", "shopping_ability_aisles", "shopping_ability_check"],
  prompts: [{ textKey: "shopping_prompt_add", sendNow: true }, { textKey: "shopping_prompt_more", sendNow: false }],
  dataUse: ["shopping_data_items"],
  toolLabel: shoppingToolLabel, ChatCard: ShoppingChatCard, Content: ShoppingRoute,
};
