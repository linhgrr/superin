import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

type S = components["schemas"];
export type StoreAppOut = S["StoreAppOut"];
export type NotificationPrefsOut = S["NotificationPrefsOut"];

/** StoreApi.kt. Install and uninstall answer 204 with no body. */
export interface StoreApi {
  listApps(): Promise<StoreAppOut[]>;
  install(appId: string): Promise<void>;
  uninstall(appId: string): Promise<void>;
}

export function createStoreApi(http: Http): StoreApi {
  const path = (appId: string) => ({ params: { path: { app_id: appId } } });
  return {
    listApps: () => must(http.api.GET("/v1/store/apps")),
    install: async (appId) => {
      await http.api.POST("/v1/store/apps/{app_id}/install", path(appId));
    },
    uninstall: async (appId) => {
      await http.api.DELETE("/v1/store/apps/{app_id}/install", path(appId));
    },
  };
}

/** NotificationApi.kt. */
export interface NotificationApi {
  prefs(): Promise<NotificationPrefsOut>;
  setPref(appId: string, enabled: boolean): Promise<void>;
}

export function createNotificationApi(http: Http): NotificationApi {
  return {
    prefs: () => must(http.api.GET("/v1/notifications/prefs")),
    setPref: async (appId, enabled) => {
      await http.api.PUT("/v1/notifications/prefs/{app_id}", { params: { path: { app_id: appId } }, body: { enabled } });
    },
  };
}
