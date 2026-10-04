const {test, expect} = require("@playwright/test");
const {responses} = require("./fixtures/console-fixture");

// Interface fixtures prove UI and request contracts, not real DB/JWT authorization.
const account = {userId: "canonical-user-01", loginName: "alice.01", status: "active", roles: ["USER"], sessionVersion: 3};
const admin = {userId: "canonical-admin-01", loginName: "admin.login", status: "active", roles: ["USER", "ADMIN"], sessionVersion: 7};
async function prepareIdentity(page, {identity, registration = false, handler} = {}) {
  const errors = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.addInitScript(({identity}) => {
    window.API_BASE_OVERRIDE = "/api/v1";
    if (identity && !sessionStorage.getItem("identity-fixture-initialized")) {
      sessionStorage.setItem("lucky-draw-auth", JSON.stringify({token: "identity-fixture-token", userId: identity.userId}));
      sessionStorage.setItem("identity-fixture-initialized", "true");
    }
  }, {identity});
  await page.route("**/cdn.jsdelivr.net/**", route => route.abort());
  await page.route("**/actuator/health", route => route.fulfill({json: {status: "UP"}}));
  await page.route("**/api/v1/**", async route => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace("/api/v1", "");
    if (handler && await handler(route, path, url)) return;
    let data;
    if (path === "/auth/registration") data = {enabled: registration};
    else if (path === "/auth/me") data = identity || account;
    else if (path === "/auth/verify") data = {userId: (identity || account).userId};
    else if (Object.prototype.hasOwnProperty.call(responses, path)) data = responses[path];
    else { await route.fulfill({status: 404, json: {code: "0002", info: "fixture unsupported operation"}}); return; }
    await route.fulfill({json: {code: "0000", data}});
  });
  return errors;
}

test("closed registration offers existing account login without sending a registration", async ({page}) => {
  let registrations = 0;
  await prepareIdentity(page, {handler: async (route, path) => { if (path === "/auth/register") registrations++; return false; }});
  await page.goto("/register.html");
  await expect(page.locator("#registrationStatus")).toContainText("注册暂未开放");
  await expect(page.locator("#registerForm")).not.toBeVisible();
  await page.getByRole("link", {name: "返回登录"}).click();
  await expect(page.locator("#registerLink")).not.toBeVisible();
  await expect(page.locator("#registrationAvailability")).toContainText("注册暂未开放");
  expect(registrations).toBe(0);
});

test("registration validates password and confirmation, sends no roles, then returns to login", async ({page}) => {
  const registrations = [];
  let logins = 0;
  const errors = await prepareIdentity(page, {registration: true, handler: async (route, path) => {
    if (path === "/auth/login") logins++;
    if (path !== "/auth/register") return false;
    registrations.push(route.request().postDataJSON());
    await route.fulfill({json: {code: "0000", data: account}}); return true;
  }});
  await page.goto("/register.html");
  await expect(page.locator("#registerForm")).toBeVisible();
  await page.locator("#registerLoginName").fill("alice.01");
  await page.screenshot({path: "target/identity-registration.png", fullPage: true});
  await page.locator("#registerPassword").fill("short");
  await page.locator("#registerBtn").click();
  await expect(page.locator("#registrationError")).toContainText("8–128");
  await page.locator("#registerPassword").fill("password-123");
  await page.locator("#registerConfirmPassword").fill("different-password");
  await page.locator("#registerBtn").click();
  await expect(page.locator("#registrationError")).toContainText("不一致");
  expect(registrations).toHaveLength(0);
  await page.locator("#registerConfirmPassword").fill("password-123");
  await page.locator("#registerBtn").click();
  await expect(page).toHaveURL(/login\.html\?registered=1&loginName=alice\.01/);
  await expect(page.locator("#registrationSuccess")).toContainText("注册成功");
  await expect(page.locator("#userIdInput")).toHaveValue("alice.01");
  expect(registrations).toEqual([{loginName: "alice.01", password: "password-123"}]);
  expect(logins).toBe(0);
  expect(await page.evaluate(() => sessionStorage.getItem("lucky-draw-auth"))).toBeNull();
  expect(await page.evaluate(() => JSON.stringify({...sessionStorage, ...localStorage}))).not.toContain("password-123");
  expect(errors).toEqual([]);
});

test("registration reports server rejection without pretending account creation succeeded", async ({page}) => {
  await prepareIdentity(page, {registration: true, handler: async (route, path) => {
    if (path !== "/auth/register") return false;
    await route.fulfill({json: {code: "0003", info: "登录名已被使用"}}); return true;
  }});
  await page.goto("/register.html");
  await page.locator("#registerLoginName").fill("alice.01");
  await page.locator("#registerPassword").fill("password-123");
  await page.locator("#registerConfirmPassword").fill("password-123");
  await page.locator("#registerBtn").click();
  await expect(page.locator("#registrationError")).toContainText("登录名已被使用");
  await expect(page.locator("#registerBtn")).toBeEnabled();
  await expect(page).toHaveURL(/register\.html$/);
});

test("login name displays separately while canonical identity stays in the session and wallet", async ({page}) => {
  const logins = [];
  const errors = await prepareIdentity(page, {handler: async (route, path) => {
    if (path !== "/auth/login") return false;
    logins.push(route.request().postDataJSON());
    await route.fulfill({json: {code: "0000", data: {token: "canonical-token", userId: account.userId}}}); return true;
  }});
  await page.goto("/login.html");
  await page.locator("#userIdInput").fill(account.loginName);
  await page.locator("#passwordInput").fill("password-123");
  await page.locator("#loginBtn").click();
  await expect(page.locator("#userNameBadge")).toHaveText(account.loginName);
  await page.locator("#userMenuBtn").click();
  await expect(page.locator("#accountLoginName")).toHaveText(account.loginName);
  await expect(page.locator("#accountUserId")).toHaveText(account.userId);
  await expect(page.locator("#accountRoles")).toHaveText("用户");
  await expect(page.locator("#accountStatus")).toHaveText("正常");
  await expect(page.locator("#accountAdminPanel")).not.toBeVisible();
  expect(logins).toEqual([{userId: account.loginName, password: "password-123"}]);
  expect(await page.evaluate(() => JSON.parse(sessionStorage.getItem("lucky-draw-auth")).userId)).toBe(account.userId);
  await page.locator("#walletNavBtn").click();
  await expect(page.locator("#ucCredit")).toHaveText("128");
  expect(errors).toEqual([]);
});

test("admin access changes use the queried version and a conflict forces another query", async ({page}) => {
  let queries = 0;
  const writes = [];
  const errors = await prepareIdentity(page, {identity: admin, handler: async (route, path, url) => {
    if (path === "/auth/users") {
      expect(url.searchParams.get("userId")).toBe(account.userId);
      queries++;
      await route.fulfill({json: {code: "0000", data: {...account, sessionVersion: queries === 1 ? 3 : 4}}}); return true;
    }
    if (path !== "/auth/users/" + account.userId + "/access") return false;
    expect(route.request().method()).toBe("PUT");
    writes.push(route.request().postDataJSON());
    await route.fulfill({status: writes.length === 1 ? 409 : 200, json: writes.length === 1 ? {code: "0003", info: "账户版本已变化"} : {code: "0000", data: {...account, roles: ["USER", "REVIEWER"], status: "disabled", sessionVersion: 5}}}); return true;
  }});
  await page.goto("/index.html#settings");
  await expect(page.locator("#accountAdminPanel")).toBeVisible();
  await page.locator("#accountLookupId").fill(account.userId);
  await page.locator("#accountLookupBtn").click();
  await expect(page.locator("#managedVersion")).toHaveText("3");
  await page.locator("#accountAdminPanel").screenshot({path: "target/identity-admin.png"});
  await page.locator('#accountAccessFields [value="REVIEWER"]').check();
  await page.locator("#managedStatus").selectOption("disabled");
  await page.locator("#saveAccountAccessBtn").click();
  await expect(page.locator("#accountAdminMessage")).toContainText("重新查询");
  await expect(page.locator("#saveAccountAccessBtn")).toBeDisabled();
  await page.locator("#accountLookupBtn").click();
  await expect(page.locator("#managedVersion")).toHaveText("4");
  await page.locator('#accountAccessFields [value="REVIEWER"]').check();
  await page.locator("#managedStatus").selectOption("disabled");
  await page.locator("#saveAccountAccessBtn").click();
  await expect(page.locator("#managedVersion")).toHaveText("5");
  expect(writes).toEqual([{status: "disabled", roles: ["USER", "REVIEWER"], expectedVersion: 3}, {status: "disabled", roles: ["USER", "REVIEWER"], expectedVersion: 4}]);
  expect(await page.evaluate(() => JSON.parse(sessionStorage.getItem("lucky-draw-auth")).userId)).toBe(admin.userId);
  expect(errors).toEqual([]);
});

test("expired or changed identity sessions explicitly require login on business API errors", async ({page}) => {
  let expire = false;
  await prepareIdentity(page, {identity: account, handler: async (route, path) => {
    if (!expire || path !== "/raffle/activity/query_user_credit_account_by_token") return false;
    await route.fulfill({status: 401, json: {code: "0009", info: "账户版本已变化，请重新登录"}}); return true;
  }});
  await page.goto("/index.html#wallet");
  await expect(page.locator("#ucCredit")).toHaveText("128");
  expire = true;
  await page.locator("#refreshWalletBtn").click();
  await expect(page.getByRole("dialog", {name: "请重新登录"})).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.getItem("lucky-draw-auth"))).toBeNull();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog", {name: "请重新登录"})).toBeVisible();
  await page.locator("#identityReloginLink").click();
  await expect(page).toHaveURL(/login\.html\?redirect=/);
});

test("saving own access revokes the displayed session only when the version changes", async ({page}) => {
  let changed = false;
  await prepareIdentity(page, {identity: admin, handler: async (route, path) => {
    if (path === "/auth/users") { await route.fulfill({json: {code: "0000", data: admin}}); return true; }
    if (path !== "/auth/users/" + admin.userId + "/access") return false;
    await route.fulfill({json: {code: "0000", data: changed ? {...admin, roles: ["USER"], sessionVersion: 8} : admin}}); return true;
  }});
  await page.goto("/index.html#settings");
  await expect(page.locator("#accountAdminPanel")).toBeVisible();
  await page.locator("#accountLookupId").fill(admin.userId);
  await page.locator("#accountLookupBtn").click();
  await expect(page.locator("#managedVersion")).toHaveText("7");
  await page.locator("#saveAccountAccessBtn").click();
  await expect(page.locator("#accountAdminMessage")).toContainText("未变化");
  await expect(page.getByRole("dialog", {name: "请重新登录"})).not.toBeVisible();
  changed = true;
  await page.locator('#accountAccessFields [value="ADMIN"]').uncheck();
  await page.locator("#saveAccountAccessBtn").click();
  await expect(page.getByRole("dialog", {name: "请重新登录"})).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.getItem("lucky-draw-auth"))).toBeNull();
});

test("pending access save survives navigation and blocks duplicate writes on a narrow screen", async ({page}) => {
  let releaseSave;
  const saveGate = new Promise(resolve => { releaseSave = resolve; });
  let writes = 0;
  const errors = await prepareIdentity(page, {identity: admin, handler: async (route, path) => {
    if (path === "/auth/users") { await route.fulfill({json: {code: "0000", data: admin}}); return true; }
    if (path !== "/auth/users/" + admin.userId + "/access") return false;
    writes++;
    await saveGate;
    await route.fulfill({json: {code: "0000", data: {...admin, roles: ["USER"], sessionVersion: 8}}}); return true;
  }});
  await page.setViewportSize({width: 320, height: 740});
  await page.goto("/index.html#settings");
  await expect(page.locator("#accountAdminPanel")).toBeVisible();
  await page.locator("#accountLookupId").fill(admin.userId);
  await page.locator("#accountLookupBtn").click();
  await expect(page.locator("#managedVersion")).toHaveText("7");
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.locator("#accountAdminPanel").screenshot({path: "target/identity-admin-mobile.png"});
  await page.locator('#accountAccessFields [value="ADMIN"]').uncheck();
  await page.locator("#saveAccountAccessBtn").click();
  await expect(page.locator("#saveAccountAccessBtn")).toBeDisabled();
  await expect(page.locator("#refreshIdentityBtn")).toBeDisabled();
  await expect(page.locator("#accountLookupBtn")).toBeDisabled();
  await page.evaluate(() => { location.hash = "#wallet"; });
  await expect(page.locator("#walletPage")).toBeVisible();
  await page.evaluate(() => { location.hash = "#settings"; });
  await expect(page.locator("#accountAdminPanel")).toBeVisible();
  await expect(page.locator("#saveAccountAccessBtn")).toBeDisabled();
  await page.locator("#accountAccessForm").evaluate(form => form.requestSubmit());
  releaseSave();
  await expect(page.getByRole("dialog", {name: "请重新登录"})).toBeVisible();
  expect(writes).toBe(1);
  expect(await page.evaluate(() => sessionStorage.getItem("lucky-draw-auth"))).toBeNull();
  expect(errors).toEqual([]);
});

test("identity forms stay within a narrow viewport and normal users never see access editing", async ({page}) => {
  await prepareIdentity(page, {registration: true});
  await page.setViewportSize({width: 320, height: 740});
  await page.goto("/register.html");
  await expect(page.locator("#registerForm")).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.goto("/login.html");
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.evaluate(identity => sessionStorage.setItem("lucky-draw-auth", JSON.stringify({token: "fixture", userId: identity.userId})), account);
  await page.goto("/index.html#settings");
  await expect(page.locator("#accountLoginName")).toHaveText(account.loginName);
  await expect(page.locator("#accountAdminPanel")).not.toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({path: "target/identity-mobile.png", fullPage: true});
  await page.setViewportSize({width: 1440, height: 1000});
  await page.screenshot({path: "target/identity-settings.png", fullPage: true});
});
