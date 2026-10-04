const { test, expect } = require('@playwright/test');
const { execFileSync } = require('node:child_process');
const { randomBytes, randomUUID } = require('node:crypto');

// Real browser/HTTP/RPC/MQ/account closure; no API interception or balance writes.
if (process.env.E2E_REWARDS_ENABLED === 'true') {
  test.use({ trace: 'off' });

  async function unwrap(response) {
    const value = await response.json();
    expect(response.status()).toBe(200);
    expect(value.code).toBe('0000');
    return value.data;
  }

  function requireIsolated() {
    execFileSync('python3', ['-c',
      "import importlib.util\ns=importlib.util.spec_from_file_location('i','scripts/isolated-acceptance.py');i=importlib.util.module_from_spec(s);s.loader.exec_module(i)\nstate=i.load();i.require_active_isolated(state)\nassert state.get('features_enabled') and state['env'].get('E2E_REWARDS_ENABLED')=='true'\n"],
    { cwd: process.cwd(), encoding: 'utf8', timeout: 15000 });
  }

  async function session(page, loginName, password) {
    const value = await unwrap(await page.request.post('/api/v1/auth/login', {
      data: { userId: loginName, password }
    }));
    await page.addInitScript(auth => sessionStorage.setItem('lucky-draw-auth', JSON.stringify(auth)),
      { userId: value.userId, token: value.token });
    return value;
  }

  test('operator publishes a real limited pool and its browser participant receives one original award', async ({ page, context }) => {
    test.setTimeout(150000);
    requireIsolated();
    const loginName = 'pool_ui_' + randomUUID().replaceAll('-', '').slice(0, 16);
    const password = 'Runtime-' + randomUUID();
    const profile = await unwrap(await page.request.post('/api/v1/auth/register', { data: { loginName, password } }));
    const user = await session(page, loginName, password);
    expect(profile.userId).toHaveLength(32);
    const headers = { Authorization: 'Bearer ' + user.token };
    const get = path => page.request.get('/api/v1' + path, { headers }).then(unwrap);
    const post = (path, data = {}) => page.request.post('/api/v1' + path, { headers, data }).then(unwrap);
    const signed = await unwrap(await page.request.post('/api/v1/raffle/activity/calendar_sign_rebate_by_token', {
      headers, data: {}
    }));
    await expect.poll(async () => (await get('/rewards/sign-in')).rewardState, { timeout: 60000 }).toBe('delivered');
    const before = Number(await post('/raffle/activity/query_user_credit_account_by_token'));
    expect(before).toBe(Number(signed.rewardCredit));

    const operator = await context.newPage();
    const admin = await session(operator, process.env.DEMO_ADMIN_USER_ID, process.env.DEMO_ADMIN_PASSWORD);
    const adminHeaders = { Authorization: 'Bearer ' + admin.token };
    const base = 900000000 + randomBytes(4).readUInt32BE() % 80000000;
    const now = Date.now();
    const draft = {
      activityId: base, strategyId: base + 1, sku: base + 2, version: 1,
      title: '浏览器有限奖池 ' + base, description: '真实运营发布与原奖品到账验收',
      budgetId: 'limited_pool_demo_v1',
      displayFrom: new Date(now - 1000).toISOString(), displayUntil: new Date(now + 1200000).toISOString(),
      opensAt: new Date(now + 30000).toISOString(), closesAt: new Date(now + 900000).toISOString(),
      perUserLimit: 1, perDayLimit: 1, fallbackAwardId: base + 3, entryCredit: 1,
      prizes: [{ awardId: base + 3, title: '原奖品 7 P', stock: 2, minimumCredit: 7, maximumCredit: 7, probability: 1 }]
    };
    let failed = false;
    try {
      await operator.goto('/admin.html#pools');
      await operator.locator('#poolDraftJson').fill(JSON.stringify(draft));
      await operator.getByRole('button', { name: '保存不可变草稿', exact: true }).click();
      await expect(operator.locator('#poolDraftStatus')).toContainText('草稿 ' + base + ' 已保存');
      const card = operator.locator('.pool-admin-card').filter({ hasText: draft.title });
      await expect(card).toContainText('DRAFT');
      await card.getByRole('button', { name: '预留预算并发布', exact: true }).click();
      await expect(card).toContainText('PUBLISHED');
      await expect(card).toContainText('预留 14 P');

      await page.goto('/index.html');
      await page.locator('#activitiesNavBtn').click();
      const pool = page.locator('#activityPoolList .activity-pool-items .activity-pool-card').filter({ hasText: draft.title });
      await expect(pool).toBeVisible();
      await expect.poll(() => Date.now() >= now + 30000, { timeout: 35000 }).toBe(true);
      await page.locator('#activityPoolList').getByRole('button', { name: '刷新活动与参与记录', exact: true }).click();
      await expect(pool.getByRole('button', { name: '兑换本活动 1 次机会', exact: true })).toBeEnabled();
      const purchaseResponse = page.waitForResponse(r => r.url().includes('credit_pay_exchange_sku_by_token') && r.request().method() === 'POST');
      await pool.getByRole('button', { name: '兑换本活动 1 次机会', exact: true }).click();
      expect((await (await purchaseResponse).json()).code).toBe('0000');
      await expect.poll(async () => {
        const value = await post('/raffle/activity/query_user_activity_account_by_token', { activityId: base });
        return value.totalCountSurplus;
      }, { timeout: 60000 }).toBe(1);
      await expect(pool.getByRole('button', { name: '参与限时抽奖', exact: true })).toBeEnabled();
      const drawResponse = page.waitForResponse(r => r.url().includes('draw_by_token') && r.request().method() === 'POST');
      await pool.getByRole('button', { name: '参与限时抽奖', exact: true }).click();
      const original = await (await drawResponse).json();
      expect(original.code).toBe('0000');
      expect(original.data.rewardCredit).toBe(7);
      const history = () => get('/rewards/activities/history');
      await expect.poll(async () => (await history()).find(row => row.activityId === base)?.state,
        { timeout: 60000 }).toBe('DELIVERED');
      const receipt = (await history()).find(row => row.activityId === base);
      expect(receipt.orderId).toBe(original.data.orderId);
      expect(receipt.creditOrderId).toBeTruthy();
      expect(Number(await post('/raffle/activity/query_user_credit_account_by_token'))).toBe(before - 1 + 7);
      await page.reload();
      await expect(page.locator('#activitiesPage')).toBeVisible();
      const record = page.locator('#activityPoolList .activity-pool-history .activity-pool-card').filter({ hasText: draft.title });
      await expect(record).toContainText('到账流水 ' + receipt.creditOrderId);
      await page.locator('#activityPoolList').getByRole('button', { name: '刷新活动与参与记录', exact: true }).click();
      expect((await history()).filter(row => row.activityId === base)).toHaveLength(1);
      expect(Number(await post('/raffle/activity/query_user_credit_account_by_token'))).toBe(before + 6);

      await operator.locator('#poolAdminRefresh').click();
      await card.getByRole('button', { name: '暂停新参与', exact: true }).click();
      await expect(card).toContainText('PAUSED');
      await card.getByRole('button', { name: '确认无在途后关闭', exact: true }).click();
      await expect(card).toContainText('CLOSED');
      await expect(card).toContainText('预留 0 P');
      await expect(card).toContainText('已发 7 P');
      await page.setViewportSize({ width: 390, height: 844 });
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      await operator.screenshot({ path: 'target/fresh-secure-artifacts/activity-pool-admin-live.png', fullPage: true });
      await page.screenshot({ path: 'target/fresh-secure-artifacts/activity-pool-user-live.png', fullPage: true });
    } catch (error) {
      failed = true;
      throw error;
    } finally {
      // The Owner may refuse closure of an unsettled prize. Preserve that record for recovery.
      try {
        const pools = await unwrap(await operator.request.get('/api/v1/raffle/erp/activity-pools', { headers: adminHeaders }));
        const current = pools.find(value => value.activityId === base);
        const owned = current && current.title === draft.title && Number(current.strategyId) === draft.strategyId
          && Number(current.sku) === draft.sku && new Date(current.opensAt).getTime() === new Date(draft.opensAt).getTime();
        if (owned && current.state !== 'CLOSED') {
          const response = await operator.request.post('/api/v1/raffle/erp/activity-pools/' + base + '/close', { headers: adminHeaders, data: {} });
          const result = await response.json();
          if (result.code !== '0000') console.error('Original pool preserved for Owner recovery:', base, result.code);
        }
      } catch (error) {
        if (!failed) throw error;
        console.error('Original pool cleanup requires Owner recovery:', base, error.name);
      }
      await operator.close();
    }
  });
}
