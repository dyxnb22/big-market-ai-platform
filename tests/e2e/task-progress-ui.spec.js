const {test, expect} = require("@playwright/test");
const {prepareConsole, responses} = require("./fixtures/console-fixture");

// Mocked API contracts: these tests do not prove MySQL/RPC/MQ delivery.
test("server progress refresh never submits a reward claim automatically", async ({page}) => {
  let achieved = false, claims = 0;
  const errors = await prepareConsole(page, async (route, path) => {
    if (path === "/rewards/first-draw/claim") claims++;
    if (path !== "/rewards/first-draw") return false;
    const task = achieved ? responses[path] : {...responses[path], state: "incomplete", canClaim: false,
      progressCount: 0, progressState: "incomplete", message: "完成一次活动抽奖后可申请领取。"};
    await route.fulfill({json: {code: "0000", data: task}});
    return true;
  });
  await page.goto("/index.html#activities");
  const tasks = page.locator("#rewardTaskList");
  await expect(tasks.locator(".reward-task-progress")).toHaveText("任务进度 0 / 1 · 待完成");
  await expect(tasks.getByRole("button", {name: "申请领取"})).toHaveCount(0);
  achieved = true;
  await tasks.getByRole("button", {name: "刷新任务"}).click();
  await expect(tasks.locator(".reward-task-progress")).toHaveText("任务进度 1 / 1 · 已达成");
  await expect(tasks.getByRole("button", {name: "申请领取"})).toBeEnabled();
  expect(claims).toBe(0);
  expect(errors).toEqual([]);
  await tasks.screenshot({path: "target/task-progress-desktop.png"});
});

test("manual claim keeps achieved progress and the original pending operation across navigation", async ({page}) => {
  let claimed = false, claims = 0, release;
  const ready = new Promise(resolve => { release = resolve; });
  const pending = {...responses["/rewards/first-draw"], state: "dispatching", canClaim: true, canRetry: false,
    claimId: "original-claim", operationId: "original-claim:1", message: "原操作结果待确认，请稍后刷新。"};
  const errors = await prepareConsole(page, async (route, path) => {
    if (path === "/rewards/first-draw/claim") {
      claims++;
      expect(route.request().postDataJSON()).toEqual({});
      await ready;
      claimed = true;
      await route.fulfill({json: {code: "0000", data: pending}});
      return true;
    }
    if (path === "/rewards/first-draw" && claimed) {
      await route.fulfill({json: {code: "0000", data: pending}});
      return true;
    }
    return false;
  });
  await page.goto("/index.html#activities");
  const tasks = page.locator("#rewardTaskList");
  await tasks.getByRole("button", {name: "申请领取"}).click();
  await expect.poll(() => claims).toBe(1);
  await expect(tasks.getByRole("button", {name: "刷新任务"})).toBeDisabled();
  await page.locator("#walletNavBtn").click();
  await page.locator("#activitiesNavBtn").click();
  await expect(tasks.getByRole("button", {name: "申请领取"})).toBeDisabled();
  expect(claims).toBe(1);
  release();
  await expect(tasks).toContainText("派发待确认");
  await expect(tasks.locator(".reward-task-progress")).toHaveText("任务进度 1 / 1 · 已达成");
  await expect(tasks).not.toContainText("已到账");
  await expect(tasks.getByRole("button", {name: "继续确认原操作"})).toBeEnabled();
  await tasks.getByRole("button", {name: "刷新任务"}).click();
  await expect(tasks).toContainText(pending.message);
  expect(claims).toBe(1);
  expect(errors).toEqual([]);
});

test("narrow task card uses server counts and hides unverified progress", async ({page}) => {
  let invalid = false;
  await prepareConsole(page, async (route, path) => {
    if (path !== "/rewards/first-draw" || !invalid) return false;
    await route.fulfill({json: {code: "0000", data: {...responses[path], progressCount: null, progressTarget: null,
      canClaim: false, state: "paused", message: "进度暂时无法核验，请稍后刷新。"}}});
    return true;
  });
  await page.setViewportSize({width: 320, height: 740});
  await page.goto("/index.html#activities");
  const tasks = page.locator("#rewardTaskList");
  await expect(tasks.locator(".reward-task-progress")).toHaveText("任务进度 1 / 1 · 已达成");
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await tasks.screenshot({path: "target/task-progress-mobile.png"});
  invalid = true;
  await tasks.getByRole("button", {name: "刷新任务"}).click();
  await expect(tasks).toContainText("进度暂时无法核验");
  await expect(tasks.locator(".reward-task-progress")).toHaveCount(0);
  await expect(tasks.getByRole("button", {name: "申请领取"})).toHaveCount(0);
});
