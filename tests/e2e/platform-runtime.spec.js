const {test,expect}=require('@playwright/test');
const {execFileSync}=require('node:child_process');
const {randomUUID}=require('node:crypto');

// No API interception. Only the runner's explicitly enabled isolated secure stack is allowed.
if(process.env.E2E_PLATFORM_ENABLED==='true') {
 test.use({trace:'off'});
 const id=()=>randomUUID().replaceAll('-','');
 async function unwrap(response) {const result=await response.json();expect(response.status()).toBe(200);expect(result.code).toBe('0000');return result.data;}
 async function register(page) {
  const loginName='platform_ui_'+id().slice(0,16),password='Test-'+id();
  const profile=await unwrap(await page.request.post('/api/v1/auth/register',{data:{loginName,password}}));
  const session=await unwrap(await page.request.post('/api/v1/auth/login',{data:{userId:loginName,password}}));
  expect(profile.userId).toHaveLength(32);
  const account={id:profile.userId,token:session.token};
  await page.addInitScript(value=>sessionStorage.setItem('lucky-draw-auth',JSON.stringify({userId:value.id,token:value.token})),account);
  return account;
 }
 async function get(page,path,account) {return unwrap(await page.request.get('/api/v1'+path,{headers:{Authorization:'Bearer '+account.token}}));}
 function runtime(code,uid='') {
  return execFileSync('python3',['-c',"import importlib.util,sys\ns=importlib.util.spec_from_file_location('p','tests/test-platform-runtime.py');p=importlib.util.module_from_spec(s);s.loader.exec_module(p)\nassert p.STATE.get('platform_enabled') and not p.STATE.get('restored')\n"+code,uid],{cwd:process.cwd(),encoding:'utf8',timeout:120000});
 }

 test('real model UI, key creation and revocation share one account ledger',async({page})=>{
  test.setTimeout(150000);const account=await register(page);
  runtime("p.fund({'id':sys.argv[1]})",account.id);
  await page.goto('/platform.html');await page.locator('#modelSelect').selectOption('controlled-success');await page.locator('#modelPrompt').fill('真实链路中的受控协议验收');
  await expect(page.locator('#modelSubmit')).toBeEnabled();await page.locator('#modelSubmit').click();await expect(page.locator('#modelBill')).toContainText('SETTLED');await expect(page.locator('#modelBill')).toContainText('0.100001 P');await expect(page.locator('#modelBill')).toContainText('受控模拟');expect(Number((await get(page,'/ai/balance',account)).availableCredit)).toBeCloseTo(99.899999,6);
  await page.locator('nav a[href="#keys"]').click();await page.locator('#keyLabel').fill('真实浏览器验收 Key');await page.locator('#keyModels').selectOption('controlled-success');await page.locator('#keyForm button[type=submit]').click();await expect(page.locator('#keyPlaintext')).toHaveText(/^bmk_/);
  const plaintext=await page.locator('#keyPlaintext').textContent();const key=(await get(page,'/auth/keys',account)).find(k=>k.label==='真实浏览器验收 Key');expect(key).toBeTruthy();expect(JSON.stringify(key)).not.toContain(plaintext);
  const body={requestId:id(),model:'controlled-success',priceVersion:'verify_v1',messages:[{role:'user',content:'使用受限 Key 验收'}],maximumOutputTokens:128,stream:false};
  const invoked=await unwrap(await page.request.post('/api/v1/ai/invocations',{headers:{Authorization:'Bearer '+plaintext},data:body}));expect(invoked.state).toBe('SETTLED');expect(invoked.simulated).toBe(true);expect(invoked.chargedCredit).toBeCloseTo(.100001,6);
  await page.getByRole('button',{name:'撤销 真实浏览器验收 Key',exact:true}).click();await expect(page.locator('#keyList')).toContainText('REVOKED');const denied=await page.request.get('/api/v1/ai/invocations/'+invoked.invocationId,{headers:{Authorization:'Bearer '+plaintext}});expect(denied.status()).toBeGreaterThanOrEqual(400);
  await page.locator('nav a[href="#model"]').click();await page.locator('#refreshBills').click();await expect(page.locator('#sharedBills')).toContainText(invoked.invocationId);expect(Number((await get(page,'/ai/balance',account)).availableCredit)).toBeCloseTo(99.799998,6);
  expect(await page.evaluate(()=>sessionStorage.getItem('ai-pending:'+JSON.parse(sessionStorage.getItem('lucky-draw-auth')).userId))).toBeNull();await page.screenshot({path:'target/fresh-secure-artifacts/platform-model-live.png',fullPage:true});
 });

 test('real game board restores after reload and finishes through actual recovery and MQ',async({page})=>{
  test.setTimeout(180000);const account=await register(page);await page.goto('/platform.html#game');await page.locator('#gameSign').click();await expect(page.locator('#gameWallet')).toContainText('可用 G 40');await page.locator('#gameStart').click();await expect(page.locator('#gameState')).toContainText('RUNNING');await expect(page.locator('#gameWallet')).toContainText('在途 G 20');await page.reload();await expect(page.locator('#gameState')).toContainText('RUNNING');
  for(let pair=0;pair<18;pair++) {await page.locator('#gameBoard button').nth(2*pair).click();await page.locator('#gameBoard button').nth(2*pair+1).click();await expect(page.locator('#gameState')).toContainText((pair+1)+'/18');}
  await expect(page.locator('#gameState')).toContainText('RESULT_PENDING');runtime('p.recover_platform()');await page.locator('#gameResume').click();await expect(page.locator('#gameState')).toContainText('SETTLED');await expect.poll(async()=>Number((await get(page,'/ai/balance',account)).availableCredit),{timeout:60000}).toBeGreaterThan(0);await page.locator('#gameResume').click();await expect(page.locator('#gameState')).toContainText('奖励已到账');await expect(page.locator('#gameWallet')).toContainText('可用 G 20');await expect(page.locator('#gameWallet')).toContainText('在途 G 0');
  await page.locator('#claimFirstGame').click();await expect(page.locator('#firstGameState')).toContainText('领取');await page.setViewportSize({width:390,height:844});expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);await page.screenshot({path:'target/fresh-secure-artifacts/platform-game-live.png',fullPage:true});
 });

 test('real contribution UI reaches independent operator review and one MQ reward',async({page,context})=>{
  test.setTimeout(150000);const account=await register(page),title='独立浏览器成果 '+id();await page.goto('/platform.html#contributions');
  for(const [name,value] of Object.entries({title,goal:'验收完整记录',steps:'执行固定输入与输出核对',sample:'公开可复现样例',result:'独立确认结果',artifactUrl:'https://example.com/'+id()}))await page.locator('#contributionForm [name='+name+']').fill(value);
  await page.locator('#contributionForm button[type=submit]').click();await expect(page.locator('#myContributions')).toContainText(title);const fact=(await get(page,'/platform/contributions',account)).submissions.find(x=>x.title===title);expect(fact.state).toBe('PENDING');
  const operator=await context.newPage();const login=await unwrap(await operator.request.post('/api/v1/auth/login',{data:{userId:process.env.DEMO_ADMIN_USER_ID,password:process.env.DEMO_ADMIN_PASSWORD}}));await operator.addInitScript(value=>sessionStorage.setItem('lucky-draw-auth',JSON.stringify(value)),{userId:process.env.DEMO_ADMIN_USER_ID,token:login.token});await operator.goto('/platform-admin.html');await operator.locator('#reviewQueue').getByRole('button',{name:new RegExp(title)}).click();await expect(operator.locator('#reviewId')).toHaveValue(fact.contribution_id);await operator.locator('#reviewPayload').fill(JSON.stringify({evidence:'独立核对浏览器提交的样例、固定步骤与实际结果'}));await operator.locator('#reviewForm button[type=submit]').click();await expect(operator.locator('#operatorStatus')).toContainText('审核事实已保存');runtime('p.recover_platform()');
  await expect.poll(async()=>Number((await get(page,'/ai/balance',account)).availableCredit),{timeout:60000}).toBe(10);await page.reload();await expect(page.locator('#myContributions')).toContainText('ACCEPTED');await expect(page.locator('#contributionReputation')).toContainText('信誉 1');await operator.screenshot({path:'target/fresh-secure-artifacts/platform-review-live.png',fullPage:true});await operator.close();
 });
}
