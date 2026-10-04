const responses = require("./console-responses.json");

async function prepareConsole(page, handler) {
  const errors = [];
  page.on("pageerror", e => errors.push(e.message));
  await page.addInitScript(() => {
    window.API_BASE_OVERRIDE = "/api/v1";
    if (!sessionStorage.getItem("fixture-logged-out")) {
      sessionStorage.setItem("lucky-draw-auth", JSON.stringify({token: "console-preview-fixture", userId: "demo-user"}));
    }
  });
  await page.route("**/cdn.jsdelivr.net/**", route => route.abort());
  await page.route("**/actuator/health", route => route.fulfill({json: {status: "UP"}}));
  await page.route("**/api/v1/**", async route => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace("/api/v1", "");
    if (handler && await handler(route, path, url)) return;
    if (Object.prototype.hasOwnProperty.call(responses, path)) {
      await route.fulfill({json: {code: "0000", data: responses[path]}});
    } else {
      await route.fulfill({status: 404, json: {code: "0002", info: "fixture does not support this operation"}});
    }
  });
  return errors;
}

module.exports = {prepareConsole, responses};
