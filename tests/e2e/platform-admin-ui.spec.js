const {test,expect}=require('@playwright/test');

// Mock API assertions are UI evidence; the isolated runtime suite checks review transactions.
async function prepare(page,handler,roles=['ADMIN']) {
  await page.addInitScript(()=>{window.API_BASE_OVERRIDE='/api/v1';sessionStorage.setItem('lucky-draw-auth',JSON.stringify({token:'operator-ui-fixture',userId:'operator-ui'}));});
  await page.route('**/api/v1/**',async route=>{
    const url=new URL(route.request().url()),path=url.pathname.replace('/api/v1','');
    if(handler&&await handler(route,path,url))return;
    const data=path==='/auth/me'?{loginName:'运营验收',roles}:[];
    await route.fulfill({json:{code:'0000',data}});
  });
}
const contribution={contribution_id:'review-original',user_id:'contributor-ui',title:'有界成果',version:3,evidence:{goal:'验收目标',steps:'固定步骤',sample:'公开样例',result:'独立输出',artifactUrl:'https://example.com/artifact'}};

test('ordinary current user cannot access operator controls or review queue',async({page})=>{
  let queries=0;await prepare(page,async(route,path)=>{if(path.endsWith('/review'))queries++;return false;},['USER']);
  await page.goto('/platform-admin.html');await expect(page.locator('#operatorStatus')).toContainText('没有平台审核或运营角色');
  await expect(page.locator('#reviewForm button[type=submit]')).toBeDisabled();await expect(page.locator('#publicationForm button[type=submit]')).toBeDisabled();expect(queries).toBe(0);
});

test('reviewer can review contributions while financial publication and resource approval stay disabled',async({page})=>{
  const paths=[];await prepare(page,async(route,path)=>{paths.push(path);if(path==='/platform/contributions/review'){await route.fulfill({json:{code:'0000',data:[contribution]}});return true;}return false;},['REVIEWER']);
  await page.goto('/platform-admin.html');await expect(page.locator('#reviewQueue')).toContainText(contribution.title);
  await expect(page.locator('#reviewForm button[type=submit]')).toBeEnabled();await expect(page.locator('#publicationForm button[type=submit]')).toBeDisabled();
  await expect(page.locator('#reviewKind option[value=resource]')).toHaveJSProperty('disabled',true);await expect(page.locator('#reviewKind option[value=support]')).toHaveJSProperty('disabled',true);
  await expect(page.locator('#metricsForm button[type=submit]')).toBeDisabled();await expect(page.locator('#resolutionForm button[type=submit]')).toBeDisabled();
  expect(paths.some(path=>path==='/platform/resources/review'||path==='/platform/support/review')).toBe(false);
});

test('independent review submits the selected immutable ID and optimistic version once',async({page})=>{
  let reviewed=false,posts=0;await prepare(page,async(route,path)=>{
    if(path==='/platform/contributions/review'){await route.fulfill({json:{code:'0000',data:reviewed?[]:[contribution]}});return true;}
    if(path==='/platform/contributions/review-original/review'){
      posts++;expect(route.request().postDataJSON()).toEqual({evidence:'独立核对样例与实际结果',expectedVersion:3,decision:'ACCEPTED'});reviewed=true;
      await route.fulfill({json:{code:'0000',data:{...contribution,state:'ACCEPTED',version:4}}});return true;
    }return false;
  });await page.goto('/platform-admin.html');await page.locator('#reviewQueue button').click();await expect(page.locator('#reviewId')).toHaveValue('review-original');await expect(page.locator('#reviewVersion')).toHaveValue('3');await expect(page.locator('#reviewEvidence')).toContainText('公开样例');
  await page.locator('#reviewPayload').fill(JSON.stringify({evidence:'独立核对样例与实际结果'}));await page.locator('#reviewForm button[type=submit]').click();await expect(page.locator('#operatorStatus')).toContainText('审核事实已保存');await expect(page.locator('#reviewQueue')).toContainText('暂无待审核');expect(posts).toBe(1);
});

test('review version conflict preserves evidence and never silently resubmits',async({page})=>{
  let posts=0;await prepare(page,async(route,path)=>{
    if(path==='/platform/contributions/review'){await route.fulfill({json:{code:'0000',data:[contribution]}});return true;}
    if(path==='/platform/contributions/review-original/review'){posts++;await route.fulfill({status:409,json:{code:'STATE_CONFLICT',info:'审核版本已变化，请重新读取原记录'}});return true;}return false;
  });await page.goto('/platform-admin.html');await page.locator('#reviewQueue button').click();const payload=JSON.stringify({evidence:'保留本次独立核实依据'});await page.locator('#reviewPayload').fill(payload);await page.locator('#reviewForm button[type=submit]').click();await expect(page.locator('#operatorStatus')).toContainText('审核版本已变化');await expect(page.locator('#reviewVersion')).toHaveValue('3');await expect(page.locator('#reviewPayload')).toHaveValue(payload);await expect(page.locator('#reviewForm button[type=submit]')).toBeEnabled();expect(posts).toBe(1);
});

test('operator metrics use explicit site-time boundaries and fit a narrow screen',async({page})=>{
  let observed;await prepare(page,async(route,path,url)=>{
    if(path==='/platform/reports/operations'){observed=url.searchParams;await route.fulfill({json:{code:'0000',data:{state:'INSUFFICIENT_SAMPLES',samples:0}}});return true;}return false;
  });await page.setViewportSize({width:390,height:844});await page.goto('/platform-admin.html#metrics');await page.locator('#metricsFrom').fill('2026-09-01T00:00');await page.locator('#metricsUntil').fill('2026-10-01T00:00');await page.locator('#metricsForm button[type=submit]').click();await expect(page.locator('#metricsResult')).toContainText('INSUFFICIENT_SAMPLES');expect(observed.get('from')).toBe(String(Date.parse('2026-09-01T00:00:00+08:00')));expect(observed.get('until')).toBe(String(Date.parse('2026-10-01T00:00:00+08:00')));
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);await page.screenshot({path:'target/platform-operator-mobile.png',fullPage:true});
});
