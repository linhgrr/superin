import { expect, test } from "vitest";
import { consumeGoogleRedirect, decodeClaims, googleAuthUrl } from "./google";

const memStorage = (): Storage => {
  const m = new Map<string, string>();
  return {
    get length() { return m.size; },
    clear: () => m.clear(),
    getItem: (k) => m.get(k) ?? null,
    key: (i) => [...m.keys()][i] ?? null,
    removeItem: (k) => void m.delete(k),
    setItem: (k, v) => void m.set(k, v),
  };
};
const b64url = (o: object) => Buffer.from(JSON.stringify(o)).toString("base64url");
const token = (claims: object) => `${b64url({ alg: "RS256" })}.${b64url(claims)}.sig`;

test("the auth URL asks for an id_token with state and nonce", () => {
  const url = new URL(googleAuthUrl({ clientId: "cid", redirectUri: "https://x.test/", state: "s", nonce: "n" }));
  expect(url.origin + url.pathname).toBe("https://accounts.google.com/o/oauth2/v2/auth");
  expect(url.searchParams.get("response_type")).toBe("id_token");
  expect(url.searchParams.get("scope")).toBe("openid email profile");
  expect(url.searchParams.get("nonce")).toBe("n");
});

test("a matching redirect yields the token and its claims, once", () => {
  const s = memStorage();
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  const idToken = token({ nonce: "n", email: "a@b.c", name: "A B", given_name: "A" });
  const got = consumeGoogleRedirect(`#state=s&id_token=${idToken}`, s);
  expect(got).toEqual({ idToken, claims: expect.objectContaining({ email: "a@b.c", given_name: "A" }) });
  expect(s.getItem("superin.oauth")).toBeNull();
});

test("wrong state or nonce fails; a cancelled consent is not an error", () => {
  const s = memStorage();
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  expect(consumeGoogleRedirect(`#state=evil&id_token=${token({ nonce: "n" })}`, s)).toEqual({ error: "failed" });
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  expect(consumeGoogleRedirect(`#state=s&id_token=${token({ nonce: "x" })}`, s)).toEqual({ error: "failed" });
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  expect(consumeGoogleRedirect("#state=s&error=access_denied", s)).toEqual({ error: "cancelled" });
});

test("an ordinary route hash is not a redirect", () => {
  expect(consumeGoogleRedirect("#/chat", memStorage())).toBeNull();
});

test("corrupt saved state fails instead of throwing", () => {
  const s = memStorage();
  s.setItem("superin.oauth", "{not json");
  expect(consumeGoogleRedirect(`#state=s&id_token=${token({ nonce: "n" })}`, s)).toEqual({ error: "failed" });
});

test("an app route carrying error= but no state is not a redirect", () => {
  expect(consumeGoogleRedirect("#/x?error=y", memStorage())).toBeNull();
});

test("claims decode UTF-8 names", () => {
  expect(decodeClaims(token({ name: "Nguyễn Linh" })).name).toBe("Nguyễn Linh");
});
