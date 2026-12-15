// Run from the repo root, with Playwright installed outside the product.
// Serve a disposable static export built with NEXT_PUBLIC_API_BASE_URL=http://localhost:4189.
const { chromium, webkit } = require("playwright");
const assert = require("node:assert/strict");
const { mkdtempSync } = require("node:fs");
const { tmpdir } = require("node:os");
const { join } = require("node:path");
const base = "http://localhost:4189";
const dir = mkdtempSync(join(tmpdir(), "pwa-check-"));
const baseline = process.argv.includes("--baseline");

// Exercise the exact list edges that overlapped the fixed add field at 390 x 844.
async function checkTargets(page) {
  const sizes = [[320, 568], [375, 667], [430, 932], [768, 1024], [844, 390], [1440, 900], [390, 844]];
  await page.addScriptTag({ path: join("web", "node_modules", "axe-core", "axe.min.js") });
  for (const [app, label, index] of [["todo", "Set deadline", 4], ["shopping", "Clear bought items", 0]]) {
    await page.goto(base + "/#/apps/" + app);
    const target = page.getByRole("button", { name: label, exact: true }).nth(index);
    await target.waitFor();
    const scroll = page.locator(".detail-scroll");
    await page.waitForTimeout(650);
    for (const [width, height] of sizes) {
      await page.setViewportSize({ width, height });
      await scroll.evaluate(el => { el.scrollTop = 0; });
      await page.waitForTimeout(200);
      const frame = await scroll.boundingBox();
      const input = page.locator(".app-accessory input");
      const field = await input.boundingBox();
      assert.ok(field.y - (frame.y + frame.height) >= 24, app + " needs space above the input");
      // The dock extends down behind the tabs. Neither the field nor navigation may lose its hit area.
      await input.click({ trial: true });
      await page.getByRole("button", { name: "My apps", exact: true }).click({ trial: true });
      const violations = await page.evaluate(async () => {
        const result = await window.axe.run({ runOnly: ["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"] });
        return result.violations.map(v => [v.id, v.nodes.map(n => n.failureSummary)]);
      });
      assert.deepEqual(violations, [], app + " " + width + " " + JSON.stringify(violations));
    }

    await target.focus();
    await page.waitForTimeout(350);
    const frame = await scroll.boundingBox();
    const rect = await target.boundingBox();
    assert.ok(rect.height >= 44 && rect.width >= 44);
    assert.ok(rect.y >= frame.y && rect.y + rect.height <= frame.y + frame.height);
    await target.click();
    await page.getByRole("dialog").waitFor();
    await page.getByRole("button", { name: "Cancel", exact: true }).click();
    await page.getByRole("dialog").waitFor({ state: "hidden" });
    console.log(app, sizes.length, "axe scans passed", rect);
  }
}

// One failure before the commit, then one after it. The latter must need no further POST.
async function checkExpenseUndo(page, month) {
  const endpoint = base + "/v1/apps/expenses/expenses/1";
  const button = name => page.getByRole("button", { name, exact: true });
  const coffee = page.getByText("Coffee", { exact: true });
  const row = month.items[0];
  const { title, amount, currency, spent_on, category, fund } = row;
  for (const committed of [false, true]) {
    const writes = [];
    const handler = async route => {
      const req = route.request();
      if (req.method() === "DELETE" && req.url() === endpoint) {
        month.items = month.items.filter(item => item.id !== row.id);
        return route.fulfill({ json: row });
      }
      if (req.method() !== "POST" || req.url() !== endpoint + "/restore") return route.abort();
      writes.push(req.postDataJSON());
      if (committed || writes.length > 1) month.items.unshift(row);
      if (writes.length === 1) {
        return route.fulfill({ status: 500, json: { error: { code: "internal_error", params: {}, request_id: "fixture" } } });
      }
      return route.fulfill({ json: row });
    };
    await page.route(endpoint + "**", handler);
    await coffee.click();
    await button("Delete").click();
    await button("Undo").click();
    await button("Try again").waitFor();
    await coffee.waitFor({ state: "hidden" });
    await button("Try again").click();
    await coffee.waitFor();
    assert.equal(writes.length, committed ? 1 : 2);
    for (const body of writes) assert.deepEqual(body, { title, amount, currency, spent_on, category, fund });
    assert.equal(month.items.filter(item => item.id === row.id).length, 1);
    await page.unroute(endpoint + "**", handler);
    console.log("expense undo", { committed, attempts: writes.length });
  }
}

async function run(browser, width, height) {
  const context = await browser.newContext({
    viewport: { width, height }, locale: "en-US", timezoneId: "Asia/Tokyo",
    colorScheme: "light", serviceWorkers: "block",
  });
  const db = structuredClone(require("./fixtures.json"));
  db["apps/shopping/items"] = {
    items: "Milk Eggs Butter Cheese Yogurt Cream Mango Rice Chicken Apples Soup Tea".split(" ").map((name, i) => ({
      id: String(i + 1), name, quantity: "2", checked: i > 8,
      aisle: i < 6 ? "dairy_eggs" : "other", created_at: "2026-12-14T03:00:00Z",
    })),
  };
  let sends = 0;
  let edited = false;
  await context.route("**/*", async route => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== base) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const path = url.pathname.slice(4);
    if (path === "chat") {
      sends++;
      return route.fulfill({
        contentType: "text/event-stream",
        body: db.chat.map(event => "data: " + JSON.stringify(event) + "\n\n").join(""),
      });
    }
    if (request.method() === "PATCH" && path === "apps/expenses/expenses/1") {
      const coffee = db["apps/expenses/expenses"].items[0];
      Object.assign(coffee, request.postDataJSON());
      edited = coffee.amount === "45000";
      return route.fulfill({ json: coffee });
    }
    return Object.hasOwn(db, path) && request.method() === "GET"
      ? route.fulfill({ json: db[path] }) : route.abort();
  });

  const page = await context.newPage();
  page.setDefaultTimeout(6000);
  await page.clock.setFixedTime(new Date("2026-12-14T04:00:00Z"));
  await page.goto(base + "/manifest.webmanifest");
  await page.evaluate(() => new Promise((resolve, reject) => {
    const db = indexedDB.open("keyval-store", 1);
    db.onupgradeneeded = () => db.result.createObjectStore("keyval");
    db.onerror = reject;
    db.onsuccess = () => {
      const tx = db.result.transaction("keyval", "readwrite");
      tx.objectStore("keyval").put({ access_token: "fixture", refresh_token: "sample" }, "superin.tokens");
      tx.oncomplete = () => resolve(true);
    };
  }));
  const shot = async name => {
    await page.waitForTimeout(650);
    await page.screenshot({ path: join(dir, width + "-" + name + ".png") });
  };

  await page.goto(base + "/#/chat");
  const input = page.locator("textarea").first();
  await input.waitFor();
  await shot("empty");
  await input.fill("Buy milk\nand check the delivery schedule");
  await page.locator("button[type=submit]").click();
  const open = page.getByText("Open", { exact: true }).first();
  await open.waitFor();
  await shot("sent");
  assert.equal(sends, 1);
  await input.fill("Draft 2");
  await open.click();
  await page.getByText("Set deadline").first().waitFor();
  await shot("todo");
  await page.goBack();
  await input.waitFor();
  await shot("return");
  const restored = await input.inputValue();
  console.log(width, { restored });
  if (!baseline) {
    assert.equal(restored, "Draft 2");
    assert.ok(await page.locator("[data-result] button:focus").count());
  }
  await page.goForward();
  await page.getByText("Set deadline").first().waitFor();
  await page.evaluate(() => { location.hash = "/apps/expenses"; });
  const coffee = page.getByText("Coffee", { exact: true });
  await coffee.waitFor();
  await shot("expenses");
  await coffee.click();
  const amount = page.locator("input[inputmode=decimal]").first();
  await amount.focus();
  await page.waitForTimeout(300);
  await amount.fill("0");
  await shot("zero");
  const save = page.getByRole("button", { name: "Save", exact: true });
  assert.ok(await save.isDisabled());
  if (!baseline) assert.equal(await amount.getAttribute("aria-invalid"), "true");
  await amount.fill("45000");
  await save.click();
  await page.getByText("₫45,000", { exact: true }).waitFor();
  assert.ok(edited);
  if (!baseline) await checkExpenseUndo(page, db["apps/expenses/expenses"]);
  if (width === 390 && !baseline) await checkTargets(page);
  await context.close();
}

(async () => {
  console.log(dir);
  const browser = await (process.argv.includes("--webkit") ? webkit : chromium).launch();
  try {
    await run(browser, 390, 844);
    await run(browser, 1440, 900);
  } finally {
    await browser.close();
  }
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
