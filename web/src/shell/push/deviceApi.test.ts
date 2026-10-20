import { expect, test, vi } from "vitest";
import { fakeHttp, noContent } from "@/platform/fakeHttp";
import { createDeviceApi } from "./deviceApi";

async function make(locale = "en-US") {
  const { http, seen } = await fakeHttp(() => noContent());
  return { api: createDeviceApi(http, () => locale), seen };
}

// DeviceApiTest.kt
test("register posts the web token", async () => {
  const { api, seen } = await make();
  await api.register("fcm-token");
  expect(seen[0].method).toBe("POST");
  expect(new URL(seen[0].url).pathname).toBe("/v1/devices");
  const body = await seen[0].json();
  expect(body.fcm_token).toBe("fcm-token");
  // Android leaves platform out because the server defaults to "android"; the web must name itself.
  expect(body.platform).toBe("web");
});

test("register sends the device locale and timezone", async () => {
  vi.spyOn(Intl.DateTimeFormat.prototype, "resolvedOptions").mockReturnValue({
    ...new Intl.DateTimeFormat().resolvedOptions(),
    timeZone: "Asia/Ho_Chi_Minh",
  });
  try {
    const { api, seen } = await make("vi-VN");
    await api.register("fcm-token");
    const body = await seen[0].json();
    expect(body.locale).toBe("vi-VN");
    expect(body.timezone).toBe("Asia/Ho_Chi_Minh");
  } finally {
    vi.restoreAllMocks();
  }
});

test("unregister posts the token", async () => {
  const { api, seen } = await make();
  await api.unregister("old-token");
  expect(seen[0].method).toBe("POST");
  expect(new URL(seen[0].url).pathname).toBe("/v1/devices/unregister");
  expect((await seen[0].json()).fcm_token).toBe("old-token");
});
