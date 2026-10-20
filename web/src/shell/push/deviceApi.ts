import { deviceTimeZone } from "@/platform/dates";
import type { Http } from "@/platform/http";

/** DeviceApi.kt: this install's FCM token, filed under the signed-in account so the server can push to it. */
export interface DeviceApi {
  register(fcmToken: string): Promise<void>;
  unregister(fcmToken: string): Promise<void>;
}

/** `locale` is the app language's tag: the server writes its composed pushes in it. */
export function createDeviceApi(http: Http, locale: () => string): DeviceApi {
  return {
    register: async (fcmToken) => {
      // Sent, never defaulted: the server's default platform is "android", and only "web" gets Web Push headers.
      await http.api.POST("/v1/devices", {
        body: { fcm_token: fcmToken, platform: "web", locale: locale(), timezone: deviceTimeZone() },
      });
    },
    unregister: async (fcmToken) => {
      await http.api.POST("/v1/devices/unregister", { body: { fcm_token: fcmToken } });
    },
  };
}
