import { afterEach, expect, test } from "vitest";
import { cardControllerFor, clearCardControllers } from "@/platform/PluginController";
import { envelope, fakeHttp, flush, json, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import { createShoppingApi } from "./shoppingApi";
import { ShoppingCardController } from "./ShoppingCardController";
import { shoppingCardKey, shoppingCardOf } from "./shoppingLogic";

// ShoppingChatCardTest.kt

const EGGS = "0123456789abcdef01234567";
const MILK = "0123456789abcdef01234568";
const ITEMS = "/v1/apps/shopping/items";

/** What PATCH /items/{id} answers: the row with the `checked` the request asked for. */
const row = (id: string, checked: boolean) =>
  json(200, { id, name: "Eggs", quantity: null, aisle: "dairy_eggs", checked, created_at: "2026-10-05T09:00:00Z" });
/** The `checked` a PATCH body asks for. */
const asksChecked = async (req: Request) => (await req.clone().json()).checked === true;
const empty = { checked: new Set(), pending: new Set(), error: null };

afterEach(() => clearCardControllers());

test("ticking a row PATCHes only checked on that item, and ticking it again unticks it", async () => {
  const requests: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const body = await req.clone().text();
    requests.push(`${req.method} ${new URL(req.url).pathname} ${body}`);
    return row(EGGS, await asksChecked(req));
  });
  const c = new ShoppingCardController(createShoppingApi(http));

  c.toggle(EGGS);
  expect(c.getState().checked).toEqual(new Set([EGGS]));
  await flush();
  c.toggle(EGGS);
  await flush();

  expect(requests).toEqual([`PATCH ${ITEMS}/${EGGS} {"checked":true}`, `PATCH ${ITEMS}/${EGGS} {"checked":false}`]);
  expect(c.getState()).toEqual(empty);
});

test("a failed tick puts the row back and says why", async () => {
  const { http } = await fakeHttp(() => envelope("shopping_not_found", 404));
  const c = new ShoppingCardController(createShoppingApi(http));

  c.toggle(EGGS);
  await flush();

  expect(c.getState()).toEqual({ ...empty, error: { key: "shopping_not_found" } });
});

test("a row tapped while its PATCH is in flight sends nothing more and is disabled, while another row still goes", async () => {
  const requests: string[] = [];
  const gate = Promise.withResolvers<void>();
  const { http } = await fakeHttp(async (req) => {
    requests.push(new URL(req.url).pathname.split("/").pop()!);
    const asked = await asksChecked(req);
    await gate.promise;
    return row(EGGS, asked);
  });
  const c = new ShoppingCardController(createShoppingApi(http));

  c.toggle(EGGS);
  c.toggle(EGGS);
  c.toggle(MILK);
  await flush();

  // The row's disabled state is `pending` (ShoppingChatCard.kt `enabled = itemId !in pending`).
  expect(c.getState().pending.has(EGGS)).toBe(true);
  gate.resolve();
  await flush();
  expect(requests).toEqual([EGGS, MILK]);
  expect(c.getState().checked).toEqual(new Set([EGGS, MILK]));
});

test("a tick is the server's answer, not the request - a row the server leaves unticked ends unticked", async () => {
  const { http } = await fakeHttp(() => row(EGGS, false));
  const c = new ShoppingCardController(createShoppingApi(http));

  c.toggle(EGGS);
  expect(c.getState().checked).toEqual(new Set([EGGS]));
  await flush();

  expect(c.getState()).toEqual(empty);
});

// The Compose test renders two ShoppingChatCardRoutes; here, the key each one asks the card cache with.
test("two cards listing the same first item keep their own ticks", async () => {
  const { http } = await fakeHttp(async (req) => row(EGGS, await asksChecked(req)));
  const params = { event: "added", count: "1", i0: `${EGGS}:Eggs` };
  const card = (id: string | null) =>
    shoppingCardOf({ app_id: "shopping", title: "Eggs", params, ...(id === null ? {} : { id }) })!;
  const controllerOf = (key: string) => cardControllerFor(key, () => new ShoppingCardController(createShoppingApi(http)));
  const first = controllerOf(shoppingCardKey(card("card-1")));
  const second = controllerOf(shoppingCardKey(card("card-2")));

  first.toggle(EGGS);
  await flush();

  expect(first.getState().checked.has(EGGS)).toBe(true);
  expect(second.getState().checked.has(EGGS)).toBe(false);
  // Cards stored before ids existed fall back to their first item, so two such cards share state.
  expect(shoppingCardKey(card(null))).toBe(`shopping-card:${EGGS}:added`);
});

test("offline, a tick sends nothing, keeps the row unticked, and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const c = new ShoppingCardController(createShoppingApi(http));
  setOnline(false);
  c.toggle("i1");
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ checked: new Set(), pending: new Set(), error: OFFLINE_WRITE });
});
