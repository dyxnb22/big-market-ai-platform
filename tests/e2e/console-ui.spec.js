const {test, expect} = require("@playwright/test");
const {prepareConsole, responses} = require("./fixtures/console-fixture");

// API fixtures validate the interface contracts, not real MySQL/RPC/MQ settlement.
test("initial data loading preserves an opened mobile lottery panel", async ({page}) => {
  let stageRoute;
  let stageReleased = false;
  await prepareConsole(page, async (route, path) => {
    if (path === "/raffle/activity/query_stage_activity_id") {
      stageRoute = route;
      return true;
    }
    if (stageReleased && path === "/raffle/activity/query_user_credit_account_by_token") {
      await route.fulfill({json: {code: "0000", data: 256}});
      return true;
    }
    return false;
  });
  await page.setViewportSize({width: 390, height: 844});
  await page.goto("/index.html#overview");
  await expect(page.locator("#appView")).toBeVisible();
  await expect.poll(() => Boolean(stageRoute)).toBe(true);
  await page.locator("#mOpenLotteryBtn").click();
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  await expect(page.locator("#overviewPage [data-credit-balance]")).toHaveText("128");
  stageReleased = true;
  await stageRoute.fulfill({json: {code: "0000", data: 100402}});
  await expect(page.locator("#overviewPage [data-credit-balance]")).toHaveText("256");
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  await page.evaluate(() => { location.hash = "wallet"; });
  await expect(page.locator("#walletPage")).toBeVisible();
  await expect(page.locator("#lotteryDrawer")).not.toHaveClass(/open/);
});

test("console navigation preserves deep links and stage data across reload and back", async ({page}) => {
  const accounts = [];
  const errors = await prepareConsole(page, async (route, path) => {
    if (path === "/raffle/activity/query_user_activity_account_by_token") accounts.push(route.request().postDataJSON());
    return false;
  });
  await page.goto("/index.html");
  await expect(page.locator("#overviewPage")).toBeVisible();
  await expect(page.locator("#overviewPage [data-credit-balance]")).toHaveText("128");
  await expect(page.locator("#ucSurplus")).toHaveText("8");
  await page.locator("#walletNavBtn").click();
  await expect(page).toHaveURL(/#wallet$/);
  await expect(page.locator("#creditLedgerList tbody tr")).toHaveCount(3);
  await expect(page.locator("#walletNavBtn")).toHaveAttribute("aria-current", "page");
  await page.reload();
  await expect(page.locator("#walletPage")).toBeVisible();
  await expect(page.locator("#creditLedgerList")).toContainText("credit-demo-01");
  await page.locator("#usageNavBtn").click();
  await expect(page.locator(".usage-bill-item")).toHaveCount(2);
  await page.goBack();
  await expect(page.locator("#walletPage")).toBeVisible();
  expect(accounts.length).toBeGreaterThan(0);
  expect(accounts.every(body => body.activityId === 100402)).toBe(true);
  expect(errors).toEqual([]);
  await page.screenshot({path: "target/console-wallet.png", fullPage: true});
});

test("overview shows actual configured quote and local replies become free", async ({page}) => {
  let local = false;
  await prepareConsole(page, async (route, path) => {
    if (path === "/chatbot/pricing" && local) {
      await route.fulfill({json: {code: "0000", data: {available: true, replyMode: "local", model: "local", quotedCredit: 0}}}); return true;
    }
    return false;
  });
  await page.goto("/index.html#overview");
  await expect(page.locator("#overviewPage [data-pricing-copy]")).toContainText("7 积分 / 次");
  await page.screenshot({path: "target/console-overview.png", fullPage: true});
  local = true;
  await page.locator("#chatNavBtn").click();
  await expect(page.locator(".composer-hint")).toContainText("本地演示回复免费");
  await expect(page.locator(".composer-hint")).not.toContainText("1 积分");
  await expect(page.locator("#messageInput")).toBeEnabled();
});

test("unknown balance and quote remain explicit and block an unverified exchange", async ({page}) => {
  let zeroBalance = false, exchangeRequests = 0;
  await prepareConsole(page, async (route, path) => {
    if (path === "/raffle/activity/query_user_credit_account_by_token") {
      await route.fulfill({json: zeroBalance ? {code: "0000", data: 0} : {code: "0001", info: "账户结果未知"}}); return true;
    }
    if (path === "/chatbot/pricing") { await route.abort(); return true; }
    if (path.includes("credit_pay_exchange")) exchangeRequests++;
    return false;
  });
  await page.goto("/index.html#wallet");
  await expect(page.locator("#ucCredit")).toHaveText("—");
  await expect(page.locator("#walletPage [data-balance-status]")).toContainText("无法确认");
  await expect(page.locator("#ucExchangeBtn")).toBeDisabled();
  await expect(page.locator("#apiStatusText")).toContainText("加载积分失败");
  await page.locator("#chatNavBtn").click();
  await expect(page.locator(".composer-hint")).toContainText("报价暂时无法查询");
  await expect(page.locator(".composer-hint")).not.toContainText("免费");
  zeroBalance = true;
  await page.locator("#walletNavBtn").click();
  await expect(page.locator("#ucCredit")).toHaveText("0");
  await expect(page.locator("#ucExchangeBtn")).toBeDisabled();
  await expect(page.locator("#ucExchangeBtn")).toContainText("积分不足");
  expect(exchangeRequests).toBe(0);
});

test("bill detail and pending refresh use the original invocation without another ask", async ({page}) => {
  let askRequests = 0;
  const queried = [];
  const pending = responses["/chatbot/usage-bills"].items[1];
  const errors = await prepareConsole(page, async (route, path, url) => {
    if (path === "/chatbot/ask") askRequests++;
    if (path === "/chatbot/usage-bills/invocation-demo-02") {
      queried.push(path); await route.fulfill({json: {code: "0000", data: pending}}); return true;
    }
    if (path === "/chatbot/usage-bills/invocation-demo-01/result") {
      queried.push(path); await route.fulfill({json: {code: "0000", data: {answer: "这是原调用保存的回答。"}}}); return true;
    }
    if (path === "/chatbot/usage-bills" && url.searchParams.get("beforeId") === "19") {
      queried.push(url.search); await route.fulfill({json: {code: "0000", data: {items: [{...pending, invocationId: "invocation-demo-03", billingState: "refunded", netCredit: 0}], nextCursor: null}}}); return true;
    }
    return false;
  });
  await page.goto("/index.html#usage");
  const row = page.locator(".usage-bill-item").nth(1);
  await expect(row.locator("td").nth(3)).toHaveText("待确认");
  await row.getByRole("button", {name: "查看详情"}).click();
  const dialog = page.getByRole("dialog", {name: "账单详情"});
  await expect(dialog).toContainText("request-demo-02");
  await expect(dialog).toContainText("实际消费待确认");
  await expect(dialog.getByRole("button", {name: "查看本次回答"})).toHaveCount(0);
  await dialog.getByRole("button", {name: "刷新原账单"}).click();
  await expect.poll(() => queried).toContain("/chatbot/usage-bills/invocation-demo-02");
  await page.keyboard.press("Escape");
  await expect(dialog).not.toBeVisible();
  await page.locator(".usage-bill-item").first().getByRole("button", {name: "查看详情"}).click();
  await dialog.getByRole("button", {name: "查看本次回答"}).click();
  await expect(dialog).toContainText("这是原调用保存的回答。");
  await dialog.getByRole("button", {name: "关闭账单详情"}).click();
  await page.getByRole("button", {name: "更早账单"}).click();
  await expect(page.locator(".usage-bill-item")).toHaveCount(3);
  await expect(page.getByRole("button", {name: "更早账单"})).not.toBeVisible();
  expect(askRequests).toBe(0);
  expect(errors).toEqual([]);
  await page.screenshot({path: "target/console-usage.png", fullPage: true});
});

test("activity page keeps reward confirmation separate from dispatch takeover", async ({page}) => {
  await prepareConsole(page);
  await page.goto("/index.html#activities");
  await expect(page.locator("#activityPoolList")).toContainText("正在发放或等待确认");
  await expect(page.locator("#rewardTaskList")).toContainText("申请领取");
  await expect(page.locator("#drawHistoryList")).toContainText("发放已接管");
  await expect(page.locator("#drawHistoryList")).not.toContainText("已到账");
  await expect(page.locator("#signHistoryList")).toContainText("到账待确认");
  await page.screenshot({path: "target/console-activities.png", fullPage: true});
});

test("mobile navigation traps focus, closes with Escape and keeps each page within viewport", async ({page}) => {
  const errors = await prepareConsole(page);
  await page.setViewportSize({width: 390, height: 844});
  await page.goto("/index.html");
  await expect(page.locator("#overviewPage [data-credit-balance]")).toHaveText("128");
  await page.locator("#navToggleBtn").click();
  await expect(page.locator("#navToggleBtn")).toHaveAttribute("aria-expanded", "true");
  await expect(page.locator("#navCloseBtn")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.locator(".console-nav-link").first()).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(page.locator("#navToggleBtn")).toBeFocused();
  await page.setViewportSize({width: 320, height: 740});
  await page.locator("#navToggleBtn").click();
  await page.locator("#walletNavBtn").click();
  await expect(page.locator("#walletPage")).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.locator("#mOpenLotteryBtn").click();
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  const wheel = await page.locator("#wheel").boundingBox();
  expect(Math.abs(wheel.width - wheel.height)).toBeLessThan(1);
  await page.keyboard.press("Escape");
  await page.setViewportSize({width: 390, height: 844});
  for (const key of ["activities", "wallet", "usage", "chat", "settings", "overview"]) {
    await page.locator("#navToggleBtn").click();
    await page.locator('.console-nav-link[data-nav-page="' + key + '"]').click();
    await expect(page.locator('[data-workspace-view="' + key + '"]')).toBeVisible();
    await expect(page.locator("#navToggleBtn")).toHaveAttribute("aria-expanded", "false");
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  }
  await page.screenshot({path: "target/console-mobile.png", fullPage: true});
  await page.locator("#mOpenLotteryBtn").click();
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  await page.keyboard.press("Escape");
  await expect(page.locator("#lotteryDrawer")).not.toHaveClass(/open/);
  await expect(page.locator("#mOpenLotteryBtn")).toBeFocused();
  await page.locator("#navToggleBtn").click();
  await page.locator("#openLotteryBtn").click();
  await expect(page.locator("#navToggleBtn")).toHaveAttribute("aria-expanded", "false");
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  await page.setViewportSize({width: 1100, height: 844});
  await expect(page.locator("#consoleMain")).toHaveAttribute("inert", "");
  await expect(page.locator("#consoleSidebar")).toHaveAttribute("inert", "");
  await page.setViewportSize({width: 390, height: 844});
  await page.keyboard.press("Escape");
  await expect(page.locator("#navToggleBtn")).toBeFocused();
  expect(errors).toEqual([]);
});

test("pending chat survives navigation without a duplicate ask or moving its answer", async ({page}) => {
  const requests = [];
  let release;
  const responseReady = new Promise(resolve => { release = resolve; });
  await prepareConsole(page, async (route, path) => {
    if (path !== "/chatbot/ask") return false;
    requests.push(route.request().postDataJSON());
    await responseReady;
    await route.fulfill({json: {code: "0000", data: {success: true, answer: "原会话的回答", creditDeducted: 7, creditBalance: 121}}});
    return true;
  });
  await page.goto("/index.html#chat");
  await expect(page.locator("#creditDisplay")).toContainText("128");
  await page.locator("#messageInput").fill("原会话的问题");
  await page.locator("#sendBtn").click();
  await expect.poll(() => requests.length).toBe(1);
  await page.locator(".console-brand").click();
  await page.locator("#chatNavBtn").click();
  await expect(page.locator(".composer-hint")).toContainText("7 积分 / 次");
  await expect(page.locator("#sendBtn")).toBeDisabled();
  await page.locator("#newChatBtn").click();
  await page.locator("#messageInput").fill("第二个会话的问题");
  await page.locator("#messageInput").press("Enter");
  expect(requests).toHaveLength(1);
  release();
  await expect(page.locator("#sendBtn")).toBeEnabled();
  await expect(page.locator("#messageList")).not.toContainText("原会话的回答");
  await page.locator("#conversationList .conv-content").filter({hasText: "原会话的问题"}).click();
  await expect(page.locator("#messageList")).toContainText("原会话的回答");
  await expect(page.locator("#creditDisplay")).toContainText("121");
  expect(requests).toHaveLength(1);
});

test("an older ledger response cannot replace a newer confirmed entry", async ({page}) => {
  let requests = 0, release;
  const oldReady = new Promise(resolve => { release = resolve; });
  await prepareConsole(page, async (route, path) => {
    if (path !== "/raffle/activity/query_user_credit_order_by_token") return false;
    if (++requests === 1) {
      await oldReady;
      await route.fulfill({headers: {"x-fixture-old": "true"}, json: {code: "0000", data: []}});
    } else {
      await route.fulfill({json: {code: "0000", data: [{orderId: "new-confirmed-order", tradeName: "新确认奖励", tradeAmount: 18, tradeType: "forward", createTime: "2026-10-03T00:30:00Z"}]}});
    }
    return true;
  });
  await page.goto("/index.html#wallet");
  await expect.poll(() => requests).toBe(1);
  await page.locator("#refreshWalletBtn").click();
  await expect(page.locator("#creditLedgerList")).toContainText("new-confirmed-order");
  const oldResponse = page.waitForResponse(response => response.headers()["x-fixture-old"] === "true");
  release();
  await oldResponse;
  await expect(page.locator("#creditLedgerList")).toContainText("new-confirmed-order");
});

test("refreshing wallet data cannot enable a second exchange while the first is pending", async ({page}) => {
  let requests = 0, release;
  const ready = new Promise(resolve => { release = resolve; });
  await prepareConsole(page, async (route, path) => {
    if (!path.includes("credit_pay_exchange")) return false;
    requests++;
    await ready;
    await route.fulfill({json: {code: "0000", data: null}});
    return true;
  });
  await page.goto("/index.html#wallet");
  await expect(page.locator("#ucExchangeBtn")).toBeEnabled();
  await page.locator("#ucExchangeBtn").click();
  await expect.poll(() => requests).toBe(1);
  const refreshed = page.waitForResponse(response => response.url().includes("query_sku_product_list"));
  await page.locator("#refreshWalletBtn").click();
  await refreshed;
  await expect(page.locator("#ucExchangeBtn")).toBeDisabled();
  await expect(page.locator("#ucExchangeBtn")).toContainText("兑换中");
  release();
  await expect(page.locator("#ucExchangeBtn")).toBeEnabled();
  expect(requests).toBe(1);
});

test("logout revokes the session before clearing the local auth", async ({page}) => {
  let revoked = false;
  await prepareConsole(page, async (route, path) => {
    if (path === "/auth/logout") {
      expect(await page.evaluate(() => Boolean(sessionStorage.getItem("lucky-draw-auth")))).toBe(true);
      await page.evaluate(() => sessionStorage.setItem("fixture-logged-out", "true"));
      revoked = true; await route.fulfill({json: {code: "0000", data: null}}); return true;
    }
    return false;
  });
  await page.goto("/index.html#settings");
  await expect(page.locator("#settingsPage")).toBeVisible();
  await page.locator("#logoutBtn").click();
  await expect(page.locator("#landingView")).toBeVisible();
  expect(revoked).toBe(true);
  expect(await page.evaluate(() => sessionStorage.getItem("lucky-draw-auth"))).toBeNull();
});

test("mobile conversation selection and rename leave navigation and keep modal focus", async ({page}) => {
  await prepareConsole(page);
  await page.setViewportSize({width: 390, height: 844});
  await page.goto("/index.html#chat");
  await page.locator("#navToggleBtn").click();
  await page.locator("#conversationList .conv-content").first().click();
  await expect(page.locator("#navToggleBtn")).toHaveAttribute("aria-expanded", "false");
  await expect(page.locator("#chatHeading")).toBeFocused();
  await page.locator("#navToggleBtn").click();
  await page.locator(".conv-menu-btn").first().click();
  await page.locator("#contextMenu [data-action=rename]").click();
  await expect(page.locator("#navToggleBtn")).toHaveAttribute("aria-expanded", "false");
  await expect(page.getByRole("dialog", {name: "重命名对话"})).toBeVisible();
  await expect(page.locator("#renameInput")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.locator("#renameCancel")).toBeFocused();
  await page.locator("#renameInput").fill("我的新对话名称");
  await page.locator("#renameConfirm").click();
  await expect(page.locator("#activeConversationTitle")).toHaveText("我的新对话名称");
  await expect(page.locator("#navToggleBtn")).toBeFocused();
});
