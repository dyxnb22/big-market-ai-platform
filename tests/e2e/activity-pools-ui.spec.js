const { test, expect } = require("@playwright/test");

// These UI contract tests intercept APIs; they do not claim real RPC/MQ/account closure.
function pool() {
  return { activityId: 900000001, sku: 900000001, title: "限时积分抽奖", description: "有限奖池",
    state: "PUBLISHED", opensAt: new Date(Date.now() - 60000).toISOString(), closesAt: new Date(Date.now() + 3600000).toISOString(),
    perUserLimit: 3, perDayLimit: 3, entryCredit: 10, maximumCredit: 900, heldCredit: 900, usedCredit: 0,
    prizes: [{title: "随机积分", stock: 20, allocated: 0, minimumCredit: 15, maximumCredit: 25, probability: 0.3}]
  };
}
async function prepare(page, handler) {
  await page.addInitScript(() => {
    window.API_BASE_OVERRIDE = "/api/v1";
    sessionStorage.setItem("lucky-draw-auth", JSON.stringify({token: "fixture", userId: "admin"}));
  });
  await page.route("**/cdn.jsdelivr.net/**", route => route.abort());
  await page.route("**/api/v1/**", async route => {
    const path = new URL(route.request().url()).pathname;
    if (await handler(route, path)) return;
    let data = {};
    if (/query.*list|query_user_award_record|query_user_credit_order/.test(path)) data = [];
    if (/query_stage_activity/.test(path)) data = {activityId: 100401};
    if (/query_user_activity_account/.test(path)) data = {totalCountSurplus: 5, dayCountSurplus: 5};
    if (/query_user_credit_account/.test(path)) data = 100;
    if (/public\/display/.test(path)) data = {title: "演示抽奖", state: "active"};
    if (/first-draw/.test(path)) data = {state: "unavailable", title: "首次参与抽奖"};
    if (/bills/.test(path)) data = {items: []};
    if (/rewards\/sign-in/.test(path)) data = path.endsWith("history") ? {items: []}
      : {signedToday: false, rewardState: "available", canClaim: true};
    if (/config\/list/.test(path)) data = [];
    await route.fulfill({json: {code: "0000", data}});
  });
}

test("limited draw preserves its request across a lost response and reload", async ({page}) => {
  const requests = []; let accepted = false;
  await prepare(page, async (route, path) => {
    if (path === "/api/v1/rewards/activities") { await route.fulfill({json: {code: "0000", data: [pool()]}}); return true; }
    if (path === "/api/v1/rewards/activities/history") {
      await route.fulfill({json: {code: "0000", data: accepted ? [{activityId: 900000001, orderId: "order0000001", requestId: requests[1].requestId,
        title: "限时积分抽奖", state: "STORED", awardTitle: "随机积分", rewardCredit: 17, message: "中奖金额已确定，积分正在发放或等待确认"}] : []}}); return true;
    }
    if (path.endsWith("/draw_by_token")) {
      requests.push(route.request().postDataJSON());
      if (requests.length === 1) await route.abort("failed");
      else { accepted = true; await route.fulfill({json: {code: "0000", data: {orderId: "order0000001", awardTitle: "随机积分", rewardCredit: 17}}}); }
      return true;
    }
    return false;
  });
  await page.goto("/index.html"); await page.locator("#activitiesNavBtn").click();
  const panel = page.locator("#activityPoolList");
  await panel.getByRole("button", {name: "参与限时抽奖", exact: true}).click();
  await expect(panel.getByRole("button", {name: "继续原抽奖请求", exact: true})).toBeEnabled();
  await page.reload(); await expect(page.locator("#activitiesPage")).toBeVisible();
  await panel.getByRole("button", {name: "继续原抽奖请求", exact: true}).click();
  await expect(panel).toContainText("17 积分");
  await expect(panel).toContainText("正在发放或等待确认");
  expect(requests).toHaveLength(2); expect(requests[0]).toEqual(requests[1]);
  expect(requests[0].requestId).toMatch(/^[A-Za-z0-9_-]{19}$/);
  await page.screenshot({path: "target/activity-pools-user.png", fullPage: true});
});

test("paused activities retain an explicit continuation for accepted orders", async ({page}) => {
  let continued = false;
  await prepare(page, async (route, path) => {
    if (path === "/api/v1/rewards/activities") { await route.fulfill({json: {code: "0000", data: [{...pool(), state: "PAUSED"}]}}); return true; }
    if (path === "/api/v1/rewards/activities/history") {
      await route.fulfill({json: {code: "0000", data: [{activityId: 900000001, orderId: "order0000001", title: "限时积分抽奖", state: "CREATING", message: "参与次数结果待确认"}]}}); return true;
    }
    if (path.endsWith("/orders/order0000001/continue")) { continued = true; await route.fulfill({json: {code: "0000", data: {message: "原结果继续确认"}}}); return true; }
    return false;
  });
  await page.goto("/index.html"); await page.locator("#activitiesNavBtn").click();
  const panel = page.locator("#activityPoolList");
  await expect(panel.getByRole("button", {name: "参与限时抽奖", exact: true})).toBeDisabled();
  await expect(panel.getByRole("button", {name: "兑换本活动 1 次机会", exact: true})).toBeDisabled();
  await panel.getByRole("button", {name: "继续确认原订单", exact: true}).click();
  await expect.poll(() => continued).toBe(true);
});

test("operator saves a concrete immutable draft before publishing its original ID", async ({page}) => {
  let draft = null; let published = false;
  await prepare(page, async (route, path) => {
    if (path === "/api/v1/raffle/erp/activity-pools") {
      if (route.request().method() === "POST") draft = route.request().postDataJSON();
      await route.fulfill({json: {code: "0000", data: route.request().method() === "POST" ? {...pool(), state: "DRAFT"}
        : draft ? [{...pool(), state: published ? "PUBLISHED" : "DRAFT"}] : []}}); return true;
    }
    if (path.endsWith("/activity-pools/900000001/publish")) {
      published = true; await route.fulfill({json: {code: "0000", data: {...pool(), state: "PUBLISHED"}}}); return true;
    }
    return false;
  });
  await page.goto("/admin.html#pools");
  await page.locator("#poolDraftExample").click();
  await page.getByRole("button", {name: "保存不可变草稿", exact: true}).click();
  await expect(page.locator("#poolDraftStatus")).toContainText("900 P");
  expect(draft.activityId).toBe(900000001); expect(draft.fallbackAwardId).toBe(900000002);
  await page.getByRole("button", {name: "预留预算并发布", exact: true}).click();
  await expect(page.locator("#poolAdminList")).toContainText("PUBLISHED");
  await expect(page.locator(".admin-sidebar a[href='#pools']")).toHaveClass(/active/);
  expect(published).toBe(true);
  await page.screenshot({path: "target/activity-pools-admin.png", fullPage: true});
});
