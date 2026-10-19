import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type EntitlementOut = components["schemas"]["EntitlementOut"];

/** BillingApi.kt, the plan read only: the web never sells anything. */
export interface BillingApi {
  entitlement(): Promise<EntitlementOut>;
}

export function createBillingApi(http: Http): BillingApi {
  return { entitlement: () => must(http.api.GET("/v1/billing/entitlement")) };
}
