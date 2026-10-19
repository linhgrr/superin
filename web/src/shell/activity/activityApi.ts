import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

type S = components["schemas"];
export type ActivityOut = S["ActivityOut"];
export type ActivityPage = S["ActivityPage"];

/** ActivityApi.kt. */
export interface ActivityApi {
  activity(cursor?: string | null): Promise<ActivityPage>;
}

export function createActivityApi(http: Http): ActivityApi {
  return {
    activity: (cursor) => must(http.api.GET("/v1/activity", { params: { query: { cursor: cursor ?? undefined } } })),
  };
}
