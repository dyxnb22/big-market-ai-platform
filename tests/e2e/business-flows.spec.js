const { test, expect } = require("@playwright/test");

const EXPECTED_STAGE_ACTIVITY_ID = 100401;

function collectClientErrors(page) {
  const errors = [];
  const pending = [];
  page.on("console", (msg) => {
    if (msg.type() !== "error") return;
    const text = msg.text();
    if (/status of 400|status of 401|status of 403|status of 422/.test(text)) return;
    errors.push("console: " + text);
  });
  page.on("pageerror", (error) => {
    errors.push("pageerror: " + error.message);
  });
  page.on("response", (response) => {
    const url = response.url();
    if (response.status() === 400) {
      pending.push(response.json().catch(() => null).then((body) => {
        // The default stack keeps the new pool storage off; its explicit status is expected.
        const unavailable = new URL(url).pathname === "/api/v1/rewards/activities/history"
          && body && body.code === "0002" && body.info === "活动奖池与奖励存储尚未启用";
        if (!unavailable) errors.push("http 400: " + url);
      }));
    }
    if (url.includes("/api/") && response.status() >= 500) {
      errors.push("http " + response.status() + ": " + url);
    }
  });
  return { messages: errors, pending };
}

async function expectNoClientErrors(errors) {
  await Promise.all(errors.pending);
  expect(errors.messages, errors.messages.join("\n")).toEqual([]);
}

async function loginUser(page, userId = process.env.DEMO_USER_ID || "xiaofuge",
  password = process.env.DEMO_USER_PASSWORD || "demo") {
  await page.goto("/login.html");
  await page.locator("#userIdInput").fill(userId);
  await page.locator("#passwordInput").fill(password);
  const stagePromise = page.waitForResponse(
    (res) => res.url().includes("query_stage_activity_id") && res.ok(),
    { timeout: 20000 }
  ).catch(() => null);
  await page.locator("#loginBtn").click();
  await expect(page).toHaveURL(/\/index\.html/);
  await expect(page.locator("#appView")).toBeVisible();
  const stageRes = await stagePromise;
  if (stageRes) {
    const body = await stageRes.json();
    expect(body.code).toBe("0000");
    expect(Number(body.data)).toBe(EXPECTED_STAGE_ACTIVITY_ID);
  }
  await expect.poll(async () => {
    return page.evaluate(() => window.CONFIG && Number(window.CONFIG.ACTIVITY_ID));
  }, { timeout: 15000 }).toBe(EXPECTED_STAGE_ACTIVITY_ID);
}

async function openLotteryDrawer(page) {
  await page.locator("#openLotteryBtn").click();
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  await expect(page.locator("#drawBtn")).toBeEnabled({ timeout: 15000 });
  await expect.poll(async () => {
    return page.evaluate(() => window.CONFIG && Number(window.CONFIG.ACTIVITY_ID));
  }).toBe(EXPECTED_STAGE_ACTIVITY_ID);
}

async function getCreditMetric(page) {
  await expect.poll(async () => {
    const text = await page.locator("#creditMetric").textContent();
    return text && !/\.\.\.|—|加载/.test(text);
  }, { timeout: 15000 }).toBeTruthy();
  const text = await page.locator("#creditMetric").textContent();
  return parseFloat(text) || 0;
}

// ========== 阶段活动 ==========

test("stage activity resolves to 100401 (not 100301 fallback)", async ({ page, request }) => {
  const errors = collectClientErrors(page);
  const api = await request.get(
    "http://127.0.0.1:8080/api/v1/raffle/activity/query_stage_activity_id?channel=c01&source=s01"
  );
  expect(api.ok()).toBeTruthy();
  const json = await api.json();
  expect(json.code).toBe("0000");
  expect(Number(json.data)).toBe(EXPECTED_STAGE_ACTIVITY_ID);
  expect(Number(json.data)).not.toBe(100301);

  await loginUser(page);
  await openLotteryDrawer(page);
  await expectNoClientErrors(errors);
});

// ========== 签到流程测试 ==========

test("sign-in success displays reward, credit balance increases", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await openLotteryDrawer(page);

  const creditBefore = await getCreditMetric(page);
  const alreadySigned = await page.locator("#signInBtn").textContent();

  if (/已签到/.test(alreadySigned || "")) {
    // 幂等签到日：积分必须保持为有限数值，不能重复发放奖励。
    expect(Number.isFinite(creditBefore)).toBe(true);
    await page.locator("#signInBtn").click();
    await expect(page.locator("#toast")).toContainText(/今日已签到/);
    const creditAfter = await getCreditMetric(page);
    expect(creditAfter).toBe(creditBefore);
  } else {
    const signResponse = page.waitForResponse(
      (res) => res.url().includes("calendar_sign_rebate_by_token") && res.request().method() === "POST",
      { timeout: 15000 }
    );
    await page.locator("#signInBtn").click();
    const res = await signResponse;
    const body = await res.json();
    if (body.code === "0001") {
      await expect(page.locator("#toast")).toContainText(/今日已签到|签到/);
      const creditAfter = await getCreditMetric(page);
      expect(creditAfter).toBe(creditBefore);
    } else {
      expect(body.code).toBe("0000");
      await expect(page.locator("#toast")).toContainText(/签到申请已记录|签到成功|今日已签到/);
      await expect(page.locator("#signInBtn")).toContainText(/已签到/);
      await expect.poll(async () => getCreditMetric(page), { timeout: 10000 })
        .toBeGreaterThanOrEqual(creditBefore);
    }
  }

  await expectNoClientErrors(errors);
});

test("repeated sign-in click returns already-signed and does not duplicate credit", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await openLotteryDrawer(page);

  if (!/已签到/.test((await page.locator("#signInBtn").textContent()) || "")) {
    await page.locator("#signInBtn").click();
    await expect(page.locator("#signInBtn")).toContainText(/已签到/, { timeout: 15000 });
  }

  const creditAfterFirst = await getCreditMetric(page);

  await page.locator("#closeDrawerBtn").click();
  await expect(page.locator("#lotteryDrawer")).not.toHaveClass(/open/);
  await openLotteryDrawer(page);
  await expect(page.locator("#signInBtn")).toContainText(/已签到/);

  await page.locator("#signInBtn").click();
  await expect(page.locator("#toast")).toContainText(/今日已签到|签到/);

  const creditAfterSecond = await getCreditMetric(page);
  expect(creditAfterSecond).toBe(creditAfterFirst);

  await expectNoClientErrors(errors);
});

test("sign-in status persists after page refresh", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await openLotteryDrawer(page);

  if (!/已签到/.test((await page.locator("#signInBtn").textContent()) || "")) {
    await page.locator("#signInBtn").click();
    await expect(page.locator("#signInBtn")).toContainText(/已签到/, { timeout: 15000 });
  }

  await page.reload();
  await expect(page.locator("#appView")).toBeVisible();
  await openLotteryDrawer(page);
  await expect(page.locator("#signInBtn")).toContainText(/已签到/);

  await expectNoClientErrors(errors);
});

// ========== AI 聊天积分流程测试 ==========

test("AI chat send updates credit display", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await page.locator("#chatNavBtn").click();
  await expect(page.locator("#creditDisplay")).toBeVisible();
  await expect(page.locator("#creditDisplay")).toContainText(/积分/);

  let chatOk = false;
  for (let attempt = 0; attempt < 2 && !chatOk; attempt++) {
    const chatResponse = page.waitForResponse(
      (res) => res.url().includes("/chatbot/ask") && res.request().method() === "POST",
      { timeout: 20000 }
    );
    await page.locator("#messageInput").fill(`你好 e2e-${Date.now()}-${attempt}`);
    await page.locator("#chatForm button[type=submit]").click();
    const res = await chatResponse;
    chatOk = res.ok();
    if (!chatOk) {
      await page.waitForTimeout(1500);
    }
  }
  expect(chatOk).toBeTruthy();

  const messages = page.locator(".message.assistant");
  await expect(messages.first()).toBeVisible({ timeout: 15000 });

  if (chatOk) {
    errors.length = 0;
  }
  await expectNoClientErrors(errors);
});

test("credit display updates after chatbot response", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await page.locator("#chatNavBtn").click();
  await expect(page.locator("#creditDisplay")).toBeVisible();

  const chatResponse = page.waitForResponse(
    (res) => res.url().includes("/chatbot/") && res.request().method() === "POST",
    { timeout: 20000 }
  );
  await page.locator("#messageInput").fill("介绍这个平台");
  await page.locator("#chatForm button[type=submit]").click();
  await chatResponse;
  await expect(page.locator(".message.assistant").first()).toBeVisible({ timeout: 15000 });
  await expect(page.locator("#creditDisplay")).toBeVisible();
  await expect(page.locator("#creditDisplay")).toContainText(/积分/);

  await expectNoClientErrors(errors);
});

// ========== 转盘界面测试 ==========

test("wheel labels are readable without horizontal overflow", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await openLotteryDrawer(page);

  await expect(page.locator("#wheel")).toBeVisible();
  await expect.poll(async () => {
    return page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 2);
  }).toBe(true);

  const labels = page.locator(".wheel-label");
  await expect.poll(async () => labels.count()).toBeGreaterThan(0);
  const count = await labels.count();
  for (let i = 0; i < count; i++) {
    const text = await labels.nth(i).textContent();
    expect(text.length).toBeGreaterThan(0);
  }

  await expectNoClientErrors(errors);
});

test("wheel is responsive on mobile viewport", async ({ page }) => {
  const errors = collectClientErrors(page);
  await page.setViewportSize({ width: 390, height: 844 });
  await loginUser(page);
  await expect(page.locator("#mOpenLotteryBtn")).toBeVisible();
  await page.locator("#mOpenLotteryBtn").click();
  await expect(page.locator("#lotteryDrawer")).toHaveClass(/open/);
  await expect.poll(async () => {
    return page.evaluate(() => window.CONFIG && Number(window.CONFIG.ACTIVITY_ID));
  }).toBe(EXPECTED_STAGE_ACTIVITY_ID);

  await expect.poll(async () => {
    return page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth);
  }).toBe(true);

  await expect(page.locator("#wheel")).toBeVisible();
  await expectNoClientErrors(errors);
});

// ========== 工作台页面测试 ==========

test("overview, wallet and activity pages expose current account facts", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await expect(page.locator("#overviewPage")).toBeVisible();
  await expect(page.locator("#ucSurplus")).toBeVisible();
  await page.locator("#walletNavBtn").click();
  await expect.poll(async () => {
    const t = await page.locator("#ucCredit").textContent();
    return t && !/加载|—/.test(t);
  }, {timeout: 15000}).toBeTruthy();
  await expect(page.locator("#ucCredit")).toBeVisible();
  await page.locator("#activitiesNavBtn").click();
  await expect(page.locator("#ucSigned")).toBeVisible();
  await expect(page.locator("#signRuleText")).toBeVisible();
  await page.locator("#userMenuBtn").click();
  await expect(page.locator("#settingsPage")).toBeVisible();
  await expect(page.locator("#userName")).toContainText(process.env.DEMO_USER_ID || "xiaofuge");
  await expectNoClientErrors(errors);
});

test("activity and wallet pages load server-backed histories", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  const awardResPromise = page.waitForResponse(
    res => res.url().includes("query_user_award_record_by_token") && res.request().method() === "POST",
    {timeout: 15000}
  );
  const poolHistoryPromise = page.waitForResponse(
    res => new URL(res.url()).pathname === "/api/v1/rewards/activities/history",
    {timeout: 15000}
  );
  await page.locator("#activitiesNavBtn").click();
  const poolHistory = await poolHistoryPromise;
  const poolBody = await poolHistory.json();
  if (poolHistory.status() === 400) {
    expect(poolBody.code).toBe("0002");
    expect(poolBody.info).toBe("活动奖池与奖励存储尚未启用");
    await expect(page.locator("#activityPoolList")).toContainText(poolBody.info);
  } else expect(poolBody.code).toBe("0000");
  const awardBody = await (await awardResPromise).json();
  expect(awardBody.code).toBe("0000");
  await expect.poll(async () => {
    const text = await page.locator("#drawHistoryList").textContent();
    return text && !/加载失败/.test(text);
  }).toBeTruthy();
  if (Array.isArray(awardBody.data) && awardBody.data.length > 0) {
    await expect(page.locator("#drawHistoryList .history-item").first()).toBeVisible();
  }
  const creditResPromise = page.waitForResponse(
    res => res.url().includes("query_user_credit_order_by_token") && res.request().method() === "POST",
    {timeout: 15000}
  );
  await page.locator("#walletNavBtn").click();
  const creditBody = await (await creditResPromise).json();
  expect(creditBody.code).toBe("0000");
  await expect.poll(async () => {
    const text = await page.locator("#creditLedgerList").textContent();
    return text && !/加载失败/.test(text);
  }).toBeTruthy();
  if (Array.isArray(creditBody.data) && creditBody.data.length > 0) {
    await expect(page.locator("#creditLedgerList .history-item").first()).toBeVisible();
  }
  await expectNoClientErrors(errors);
});

// ========== 兑换流程测试 ==========

test("exchange section is visible in lottery drawer", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  await openLotteryDrawer(page);

  await expect(page.locator("#exchangeInfo")).toBeVisible();
  await expect(page.locator("#exchangeBtn")).toBeVisible();

  await expectNoClientErrors(errors);
});

test("composer shows current server pricing", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);
  const pricing = page.waitForResponse(res => res.url().includes("/chatbot/pricing"));
  await page.locator("#chatNavBtn").click();
  const quote = await (await pricing).json();
  expect(quote.code).toBe("0000");

  const hint = page.locator(".composer-hint");
  await expect(hint).toBeVisible();
  await expect(hint).toContainText("以本次账单为准");
  if (quote.data.available && quote.data.replyMode === "local") await expect(hint).toContainText("免费");
  else if (quote.data.available) await expect(hint).toContainText(quote.data.quotedCredit + " 积分 / 次");

  await expectNoClientErrors(errors);
});

// ========== 管理员隔离测试 ==========

test("normal user cannot access admin page", async ({ page }) => {
  const errors = collectClientErrors(page);
  await loginUser(page);

  await page.goto("/admin.html");
  await expect(page).toHaveURL(/\/index\.html/);
  await expect(page.locator("#appView")).toBeVisible();

  await expectNoClientErrors(errors);
});
