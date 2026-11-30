import test from "node:test";
import assert from "node:assert/strict";

test("refresh requests from separate tabs use the cookie in sequence", async () => {
  const originalNavigator = Object.getOwnPropertyDescriptor(globalThis, "navigator");
  const originalFetch = globalThis.fetch;
  const originalConsoleInfo = console.info;
  let lockQueue = Promise.resolve();
  let cookie = "refresh-1";
  let requests = 0;

  Object.defineProperty(globalThis, "navigator", {
    configurable: true,
    value: {
      locks: {
        request(name, options, callback) {
          assert.equal(name, "elms-refresh-token");
          const result = lockQueue.then(callback);
          lockQueue = result.catch(() => {});
          return result;
        },
      },
    },
  });
  globalThis.fetch = async () => {
    const presentedCookie = cookie;
    await new Promise((resolve) => setTimeout(resolve, 5));
    if (presentedCookie !== cookie) {
      return { ok: false, status: 401, json: async () => ({}) };
    }
    requests += 1;
    cookie = `refresh-${requests + 1}`;
    return {
      ok: true,
      status: 200,
      json: async () => ({ accessToken: `access-${requests}` }),
    };
  };
  console.info = () => {};

  try {
    const firstTab = await import("../src/services/auth-service.js?tab=1");
    const secondTab = await import("../src/services/auth-service.js?tab=2");

    const tokens = await Promise.all([
      firstTab.refreshAccessToken(),
      secondTab.refreshAccessToken(),
    ]);

    assert.deepEqual(tokens, ["access-1", "access-2"]);
    assert.equal(cookie, "refresh-3");
    assert.equal(requests, 2);
  } finally {
    if (originalNavigator) {
      Object.defineProperty(globalThis, "navigator", originalNavigator);
    } else {
      delete globalThis.navigator;
    }
    globalThis.fetch = originalFetch;
    console.info = originalConsoleInfo;
  }
});
