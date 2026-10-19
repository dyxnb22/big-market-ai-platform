const {test, expect} = require("@playwright/test");
const {prepareConsole, responses} = require("./fixtures/console-fixture");

async function expectReadableText(page, pairs) {
  const contrasts = await page.evaluate(pairs => {
    function luminance(color) {
      const channels = color.match(/[\d.]+/g).slice(0, 3).map(Number).map(v => {
        const channel = v / 255;
        return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
      });
      return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722;
    }
    return pairs.map(([text, surface]) => {
      const foreground = luminance(getComputedStyle(document.querySelector(text)).color);
      const background = luminance(getComputedStyle(document.querySelector(surface)).backgroundColor);
      return {text, ratio: (Math.max(foreground, background) + 0.05) / (Math.min(foreground, background) + 0.05)};
    });
  }, pairs);
  for (const {text, ratio} of contrasts) expect(ratio, text).toBeGreaterThanOrEqual(4.5);
}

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
  await expect(page.locator("#messageList .typing")).toHaveCount(0);
  await expect(page.locator("#messageList .welcome-message")).toBeVisible();
  await page.locator("#messageInput").fill("第二个会话的问题");
  await page.locator("#messageInput").press("Enter");
  expect(requests).toHaveLength(1);
  release();
  await expect(page.locator("#sendBtn")).toBeEnabled();
  await expect(page.locator("#messageList .typing")).toHaveCount(0);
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

test("command palette opens with shortcut or button, filters, navigates with keyboard and executes", async ({page}) => {
  await prepareConsole(page);
  await page.goto("/index.html#overview");
  await expect(page.locator("#commandPalette")).not.toBeVisible();

  // 1. Click trigger button or press Meta+k
  await page.locator("#cmdPaletteBtn").click();
  await expect(page.locator("#commandPalette")).toBeVisible();
  await expect(page.locator("#paletteInput")).toBeFocused();
  await expect(page.locator(".palette-item")).toHaveCount(16);

  // 2. Filter commands
  await page.locator("#paletteInput").fill("轮盘");
  await expect(page.locator(".palette-item")).toHaveCount(1);
  await expect(page.locator(".palette-item-title")).toHaveText("启动幸运轮盘抽奖");

  // Screenshot command palette in action!
  await page.screenshot({path: "target/console-command-palette.png"});

  // 3. Press Enter to execute command
  await page.keyboard.press("Enter");
  await expect(page.locator("#commandPalette")).not.toBeVisible();
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);

  // 4. Press Escape to close drawer
  await page.keyboard.press("Escape");
  await expect(page.locator("#lotteryDrawer")).not.toHaveClass(/open/);

  // 5. Open via keyboard shortcut Control+K / Meta+K
  await page.keyboard.press("Control+k");
  await expect(page.locator("#commandPalette")).toBeVisible();
  await expect(page.locator("#paletteInput")).toBeFocused();

  // 6. Navigate with arrow keys and Enter to switch page
  await page.locator("#paletteInput").fill("chat");
  await expect(page.locator(".palette-item")).toHaveCount(2);
  await page.keyboard.press("Enter");
  await expect(page.locator("#commandPalette")).not.toBeVisible();
  await expect(page).toHaveURL(/#chat$/);

  // 7. Open and close with Escape
  await page.keyboard.press("Control+k");
  await expect(page.locator("#commandPalette")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.locator("#commandPalette")).not.toBeVisible();
});

test("ai chat expands textarea, formats code blocks with language badge and copy action", async ({page}) => {
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  await prepareConsole(page, async (route, path) => {
    if (path !== "/chatbot/ask") return false;
    await route.fulfill({
      json: {
        code: "0000",
        data: {
          success: true,
          answer: "这是为你生成的测试抽奖脚本：\n```python\ndef draw_award():\n    return {'tier': 'FIRST_PRIZE', 'credit': 100}\n```\n祝你好运！",
          creditDeducted: 7,
          creditBalance: 121
        }
      }
    });
    return true;
  });

  await page.goto("/index.html#chat");
  const textarea = page.locator("#messageInput");
  await expect(textarea).toBeVisible();

  // 1. Textarea auto-expansion check
  const initialBox = await textarea.boundingBox();
  await textarea.fill("第一行问题\n第二行更多补充说明\n第三行参数设置\n第四行要求返回 Python 代码");
  const expandedBox = await textarea.boundingBox();
  expect(expandedBox.height).toBeGreaterThan(initialBox.height);

  // 2. Submit chat message
  await page.locator("#sendBtn").click();

  // 3. Verify assistant reply renders code block wrapper, language tag and copy button
  await expect(page.locator(".code-block-wrapper")).toBeVisible();
  await expect(page.locator(".code-block-lang")).toHaveText("PYTHON");
  const copyBtn = page.locator(".code-copy-btn");
  await expect(copyBtn).toBeVisible();
  await expect(copyBtn).toContainText("复制");

  // Screenshot code block rendering
  await page.screenshot({path: "target/console-chat-code.png"});

  // 4. Test copy interaction feedback
  await copyBtn.click();
  await expect(copyBtn).toHaveClass(/copied/);
  await expect(copyBtn).toContainText("已复制");
});

test("测试 15: 黑曜石深色模式与主题切换器 (Obsidian Dark Theme & Theme Controller)", async ({ page }) => {
  await prepareConsole(page);
  await page.goto("/index.html#settings");

  // 1. 验证设置页内的主题切换控件
  const darkBtn = page.locator('button[data-theme-btn="dark"]');
  const lightBtn = page.locator('button[data-theme-btn="light"]');
  const systemBtn = page.locator('button[data-theme-btn="system"]');
  await expect(darkBtn).toBeVisible();
  await expect(lightBtn).toBeVisible();
  await expect(systemBtn).toBeVisible();

  // 2. 点击切换为黑曜石深色
  await darkBtn.click();
  await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
  await expect(page.locator("body")).toHaveAttribute("data-theme", "dark");
  const storedTheme = await page.evaluate(() => localStorage.getItem("bigmarket_color_theme"));
  expect(storedTheme).toBe("dark");

  // 截图深色模式设置页
  await page.screenshot({ path: "target/console-dark-settings.png" });

  // 切到概览页并截图黑曜石白金卡效果
  await page.goto("/index.html#overview");
  await expect(page.locator(".ceramic-card")).toBeVisible();
  await page.screenshot({ path: "target/console-dark-overview.png" });

  // 3. 通过 Command Palette 切换回浅色模式
  await page.keyboard.press("Meta+k");
  const palette = page.locator("#commandPalette");
  await expect(palette).toBeVisible();
  await page.locator("#paletteInput").fill("浅色");
  const lightCommand = page.locator(".palette-item", { hasText: "陶瓷白浅色模式" });
  await expect(lightCommand).toBeVisible();
  await page.keyboard.press("Enter");

  await expect(palette).not.toBeVisible();
  await expect(page.locator("html")).toHaveAttribute("data-theme", "light");
  const updatedTheme = await page.evaluate(() => localStorage.getItem("bigmarket_color_theme"));
  expect(updatedTheme).toBe("light");
});

test("测试 16: 网络离线与恢复微胶囊指示器 (Network Resilience Status Pill)", async ({ page }) => {
  await prepareConsole(page);
  await page.goto("/index.html#overview");

  const pill = page.locator("#networkStatusPill");
  await expect(pill).toHaveClass(/hidden/);

  // 1. 模拟网络离线事件
  await page.evaluate(() => {
    window.dispatchEvent(new Event("offline"));
  });
  await expect(pill).toBeVisible();
  await expect(pill).toHaveClass(/offline/);
  await expect(pill).toContainText("网络连接已断开");

  // 截图离线微胶囊
  await page.screenshot({ path: "target/console-network-offline.png" });

  // 2. 模拟网络恢复事件
  await page.evaluate(() => {
    window.dispatchEvent(new Event("online"));
  });
  await expect(pill).toHaveClass(/online/);
  await expect(pill).toContainText("网络连接已恢复");
});

test("测试 17: AI 对话输入草稿跨会话防丢失 (Chat Drafts Auto-save & Restore)", async ({ page }) => {
  await prepareConsole(page);
  await page.goto("/index.html#chat");

  const textarea = page.locator("#messageInput");
  await expect(textarea).toBeVisible();

  // 1. 在当前会话输入草稿
  const draftContent = "这是用户辛辛苦苦编辑的长提示词，切会话不应丢失。";
  await textarea.fill(draftContent);

  // 2. 新建一个对话
  await page.locator("#newChatBtn").click();
  // 新对话的输入框应为空
  await expect(textarea).toHaveValue("");

  // 3. 点击切回刚才有草稿的对话项（列表第二项）
  const convItems = page.locator(".conversation-item .conv-content");
  await expect(convItems).toHaveCount(2);
  await convItems.nth(1).click();

  // 4. 断言旧会话草稿被完整无损恢复
  await expect(textarea).toHaveValue(draftContent);
});

test("deleting the current conversation restores the remaining draft and clears the final draft", async ({page}) => {
  await prepareConsole(page);
  page.on("dialog", dialog => dialog.accept());
  await page.goto("/index.html#chat");
  const input = page.locator("#messageInput");
  await expect(input).toBeEnabled();
  await input.fill("甲会话草稿");
  await page.locator("#newChatBtn").click();
  await input.fill("乙会话草稿");
  await page.locator(".conversation-item .conv-content").nth(1).click();
  await expect(input).toHaveValue("甲会话草稿");
  await page.locator(".conversation-item.active .conv-menu-btn").click();
  await page.locator('#contextMenu [data-action="delete"]').click();
  await expect(page.locator(".conversation-item")).toHaveCount(1);
  await expect(input).toHaveValue("乙会话草稿");
  await page.reload();
  await expect(input).toHaveValue("乙会话草稿");
  await page.locator(".conversation-item.active .conv-menu-btn").click();
  await page.locator('#contextMenu [data-action="delete"]').click();
  await expect(input).toHaveValue("");
  await page.reload();
  await expect(input).toHaveValue("");
});

test("overview awards follow the current activity response without invented prizes or odds", async ({page}) => {
  let awards = [{awardId: 101, awardTitle: "5积分"}];
  const activities = [];
  await prepareConsole(page, async (route, path) => {
    if (path !== "/raffle/strategy/query_raffle_award_list_by_token") return false;
    activities.push(route.request().postDataJSON().activityId);
    await route.fulfill({json: {code: "0000", data: awards}});
    return true;
  });
  await page.goto("/index.html#overview");
  const preview = page.locator("#overviewAwardList");
  await expect(preview.locator(".prize-item-row")).toHaveText(["5积分"]);
  await expect(page.locator(".stage-card")).not.toContainText(/100 积分|15~50|中奖率|每次必得|极高爆率/);
  awards = [{awardId: 102, awardTitle: "<img src=x onerror=alert(1)>"}, {awardId: 103, awardTitle: "纪念奖"}];
  await page.locator("#refreshOverviewBtn").click();
  await expect(preview.locator(".prize-item-row")).toHaveText(awards.map(a => a.awardTitle));
  await expect(preview.locator("img")).toHaveCount(0);
  expect(activities.every(id => id === 100402)).toBe(true);
});

for (const unavailable of [false, true]) {
  test(`overview clears stale awards when the next response is ${unavailable ? "unavailable" : "empty"}`, async ({page}) => {
    let refresh = false;
    await prepareConsole(page, async (route, path) => {
      if (path !== "/raffle/strategy/query_raffle_award_list_by_token" || !refresh) return false;
      await route.fulfill({json: unavailable ? {code: "0001", info: "查询失败"} : {code: "0000", data: []}});
      return true;
    });
    await page.goto("/index.html#overview");
    await expect(page.locator("#overviewAwardList .prize-item-row")).toHaveCount(4);
    refresh = true;
    await page.locator("#refreshOverviewBtn").click();
    await expect(page.locator("#overviewAwardList")).toContainText(unavailable ? "暂时无法查询" : "暂无可展示奖品");
    await expect(page.locator("#overviewAwardList .prize-item-row")).toHaveCount(0);
    await expect(page.locator("#wheel .wheel-label")).toHaveCount(0);
    await expect(page.locator("#drawBtn")).toBeDisabled();
  });
}

test("command refresh queries the active workspace without submitting business operations", async ({page}) => {
  const queried = [];
  await prepareConsole(page, async (_route, path) => { queried.push(path); return false; });
  await page.goto("/index.html#overview");
  await expect(page.locator("#overviewAwardList .prize-item-row")).toHaveCount(4);
  const cases = {
    overview: "/admin/config/public/display",
    wallet: "/raffle/activity/query_user_credit_order_by_token",
    usage: "/chatbot/usage-bills",
    activities: "/rewards/first-draw",
    settings: "/auth/me",
    chat: "/chatbot/pricing"
  };
  for (const [workspace, endpoint] of Object.entries(cases)) {
    await test.step(workspace, async () => {
      await page.evaluate(key => { location.hash = key; }, workspace);
      await expect(page.locator(`[data-workspace-view="${workspace}"]`)).toBeVisible();
      await page.locator("#cmdPaletteBtn").click();
      await page.locator("#paletteInput").fill("刷新当前数据");
      // Start recording after navigation and filtering, immediately before the command runs.
      queried.length = 0;
      await page.keyboard.press("Enter");
      await expect.poll(() => queried.includes(endpoint)).toBe(true);
      await expect(page).toHaveURL(new RegExp(`#${workspace}$`));
      expect(queried.some(path => /\/chatbot\/ask|draw_by_token|credit_pay_exchange|\/claim$/.test(path))).toBe(false);
      if (workspace === "usage") expect(queried).not.toContain("/raffle/activity/query_user_activity_account_by_token");
    });
  }
});

test("dark desktop headings, command input and options maintain readable contrast", async ({page}) => {
  await prepareConsole(page);
  await page.setViewportSize({width: 1440, height: 1000});
  await page.goto("/index.html#settings");
  await page.locator('[data-theme-btn="dark"]').click();
  await page.locator('.console-nav-link[data-nav-page="overview"]').click();
  await expect(page.locator("#overviewHeading")).toBeVisible();
  await page.locator("#cmdPaletteBtn").click();
  await page.locator("#paletteInput").fill("账户概览");
  await expectReadableText(page, [
    ["#overviewHeading", ".console-main"],
    [".palette-input", ".palette-search-box"],
    [".palette-item-title", ".palette-modal"],
    [".palette-item-sub", ".palette-modal"]
  ]);
  await page.screenshot({path: "target/console-dark-palette.png"});
  await page.keyboard.press("Escape");
  await page.locator("#chatNavBtn").click();
  for (const selector of [".chat-main", ".chat-header", ".composer-inner"]) {
    await expect(page.locator(selector)).not.toHaveCSS("background-color", "rgb(255, 255, 255)");
  }
});

test("dark bill answers and account administration fields remain readable", async ({page}) => {
  await prepareConsole(page, async (route, path) => {
    let data;
    if (path === "/auth/me" || path === "/auth/users") data = {...responses["/auth/me"], roles: ["USER", "ADMIN"]};
    else if (path === "/chatbot/usage-bills/invocation-demo-01") data = responses["/chatbot/usage-bills"].items[0];
    else if (path === "/chatbot/usage-bills/invocation-demo-01/result") data = {answer: "原调用保存的回答"};
    else return false;
    await route.fulfill({json: {code: "0000", data}});
    return true;
  });
  await page.goto("/index.html#settings");
  await page.locator('[data-theme-btn="dark"]').click();
  await page.locator("#accountLookupId").fill("demo-user");
  await page.locator("#accountLookupBtn").click();
  await expect(page.locator("#managedStatus")).toBeVisible();
  await expectReadableText(page, [["#accountLookupId", "#accountLookupId"], ["#managedStatus", "#managedStatus"]]);
  await page.locator("#usageNavBtn").click();
  await page.locator(".usage-bill-item").first().getByRole("button", {name: "查看详情"}).click();
  const dialog = page.getByRole("dialog", {name: "账单详情"});
  await dialog.getByRole("button", {name: "查看本次回答"}).click();
  await expect(dialog.locator(".usage-answer")).toHaveText("原调用保存的回答");
  await expectReadableText(page, [[".usage-answer", ".usage-answer"]]);
});

test("failed reply stays in its original conversation without leaving another conversation waiting", async ({page}) => {
  let release;
  const ready = new Promise(resolve => { release = resolve; });
  let requested = false;
  await prepareConsole(page, async (route, path) => {
    if (path !== "/chatbot/ask") return false;
    requested = true;
    await ready;
    await route.fulfill({json: {code: "0001", info: "服务暂时不可用"}});
    return true;
  });
  await page.goto("/index.html#chat");
  await expect(page.locator("#creditDisplay")).toContainText("128");
  await page.locator("#messageInput").fill("稍后失败的问题");
  await page.locator("#sendBtn").click();
  await expect.poll(() => requested).toBe(true);
  await page.locator("#newChatBtn").click();
  await expect(page.locator("#messageList .typing")).toHaveCount(0);
  release();
  await expect(page.locator("#sendBtn")).toBeEnabled();
  await expect(page.locator("#messageList .welcome-message")).toBeVisible();
  await page.locator("#conversationList .conv-content").filter({hasText: "稍后失败的问题"}).click();
  await expect(page.locator("#messageList")).toContainText("服务暂时不可用");
  await expect(page.locator("#messageList .typing")).toHaveCount(0);
});
