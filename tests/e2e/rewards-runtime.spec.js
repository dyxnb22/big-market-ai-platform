const { test, expect } = require("@playwright/test");

// Explicitly enabled only by the isolated stack runner after real feature activation.
if (process.env.E2E_REWARDS_ENABLED === "true") {
  test("enabled rewards complete real registration, random sign and manual first-draw claim", async ({ page }) => {
    test.setTimeout(90000);
    const name = "e2e_" + Date.now() + "_" + Math.random().toString(36).slice(2, 7);
    const password = "Runtime-" + Math.random().toString(36).slice(2) + "-12345";
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    page.on("response", response => {
      if (response.url().includes("/api/") && response.status() >= 500) errors.push("HTTP " + response.status());
    });
    await page.goto("/register.html");
    await expect(page.locator("#registerForm")).toBeVisible();
    await page.locator("#registerLoginName").fill(name);
    await page.locator("#registerPassword").fill(password);
    await page.locator("#registerConfirmPassword").fill(password);
    await page.locator("#registerBtn").click();
    await expect(page).toHaveURL(/login\.html/);
    await page.locator("#userIdInput").fill(name);
    await page.locator("#passwordInput").fill(password);
    await page.locator("#loginBtn").click();
    await expect(page.locator("#appView")).toBeVisible();
    const session = await page.evaluate(() => JSON.parse(sessionStorage.getItem("lucky-draw-auth")));
    expect(session.userId).toHaveLength(32);
    const headers = { Authorization: "Bearer " + session.token };
    const get = async path => (await page.request.get("/api/v1" + path, { headers })).json();
    const post = async (path, data) => (await page.request.post("/api/v1" + path, { headers, data })).json();
    await page.locator("#activitiesNavBtn").click();
    const signButton = page.locator("#ucSignInBtn");
    await expect(signButton).toBeVisible();
    await expect(signButton).toBeEnabled();
    const [accepted] = await Promise.all([
      page.waitForResponse(response => response.url().includes("calendar_sign_rebate_by_token")
        && response.request().method() === "POST"),
      signButton.click()
    ]);
    const sign = await accepted.json();
    expect(sign.code).toBe("0000");
    expect(sign.data.rewardCredit).toBeGreaterThanOrEqual(15);
    expect(sign.data.rewardCredit).toBeLessThanOrEqual(25);
    await expect.poll(async () => (await get("/rewards/sign-in")).data.rewardState,
      { timeout: 60000 }).toBe("delivered");
    const signAgain = await post("/raffle/activity/calendar_sign_rebate_by_token", {});
    expect(signAgain.data.operationId).toBe(sign.data.operationId);
    expect(signAgain.data.rewardCredit).toBe(sign.data.rewardCredit);
    const products = await post("/raffle/activity/query_sku_product_list_by_activity_id?activityId=100401", {});
    const sku = products.data.find(item => Number(item.productAmount) === 5).sku;
    expect((await post("/raffle/activity/credit_pay_exchange_sku_by_token",
      { sku, requestId: "e2e-buy-" + Date.now() })).code).toBe("0000");
    expect((await post("/raffle/activity/draw_by_token", { activityId: 100401 })).code).toBe("0000");
    await page.locator("#activitiesNavBtn").click();
    const tasks = page.locator("#rewardTaskList");
    await tasks.getByRole("button", { name: "刷新任务" }).click();
    await expect(tasks.locator(".reward-task-progress")).toHaveText("任务进度 1 / 1 · 已达成");
    let claims = 0;
    page.on("request", request => {
      if (request.url().endsWith("/rewards/first-draw/claim") && request.method() === "POST") claims++;
    });
    const claiming = page.waitForResponse(response => response.url().endsWith("/rewards/first-draw/claim"));
    await tasks.getByRole("button", { name: "申请领取", exact: true }).click();
    const claim = await (await claiming).json();
    expect(claim.code).toBe("0000");
    await expect.poll(async () => (await get("/rewards/first-draw")).data.state,
      { timeout: 60000 }).toBe("delivered");
    await page.reload();
    await expect(tasks).toContainText("已到账");
    expect((await get("/rewards/first-draw")).data.operationId).toBe(claim.data.operationId);
    expect(claims).toBe(1);
    await page.setViewportSize({ width: 390, height: 844 });
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    expect(errors).toEqual([]);
    await page.screenshot({ path: "target/fresh-secure-artifacts/enabled-rewards-mobile.png", fullPage: true });
  });
}
