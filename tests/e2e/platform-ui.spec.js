const {test,expect}=require('@playwright/test');

// Browser fixtures verify UI behavior; tests/test-platform-runtime.py verifies real ledgers.
const model={model:'controlled-success',version:'ui_v1',maximumOutputTokens:128,maximumInputBytes:8192,supportsStream:true,toolEligible:true};
const report={state:'INSUFFICIENT_SAMPLES',samples:0,minimumSamples:10,from:Date.now()-3600000,until:Date.now(),updatedAt:Date.now(),supplierCosts:[],support:{confirmedGrants:0,acceptedContributions:0}};
const responses={
 '/auth/me':{userId:'platform-ui-user',loginName:'界面验收',roles:['USER']},'/ai/models':[model],'/auth/keys':[], '/ai/invocations':[],
 '/platform/game/balance':{availableCredit:100,reservedCredit:0,availableGameCredit:40,reservedGameCredit:0},
 '/rewards/model-first-use':{eligible:false,claim:null},'/platform/game/first-use':{eligible:false,claim:null},
 '/platform/contributions':{reputation:0,submissions:[]},'/platform/contributions/showcase':[], '/platform/contributions/themes':[], '/platform/contributions/reuse':[],
 '/platform/growth/codes':[],'/platform/growth/invitations':[],'/platform/resources':[],
 '/platform/support/products':[],'/platform/support/entitlements':[],'/platform/support':{applications:[],exchanges:[]},'/platform/reports/public':report,
 '/platform/game/games':[],'/ai/tools':[]
};
async function prepare(page,handler) {
 const errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.addInitScript(()=>{window.API_BASE_OVERRIDE='/api/v1';sessionStorage.setItem('lucky-draw-auth',JSON.stringify({token:'ui-fixture-token',userId:'platform-ui-user'}));});
 await page.route('**/api/v1/**',async route=>{
  const url=new URL(route.request().url()),path=url.pathname.replace('/api/v1','');
  if(handler && await handler(route,path,url))return;
  let data=responses[path];if(path==='/ai/quote')data={model:model.model,priceVersion:'ui_v1',maximumCredit:'0.100001'};
  if(data===undefined)return route.fulfill({status:404,json:{code:'0002',info:'UI fixture has no operation'}});
  await route.fulfill({json:{code:'0000',data}});
 });return errors;
}
const bill=(state='SETTLED')=>({invocationId:'ai-ui-original',requestId:'ui-original',model:model.model,state,maximumCredit:'0.100001',chargedCredit:state==='SETTLED'?'0.100001':null,chargedEntitlement:state==='SETTLED'?0:null,simulated:true,answer:state==='SETTLED'?'[受控模拟] 已确认回答':null,error:null,settledAt:state==='SETTLED'?Date.now():0});

test('community controls wait for identity and work while the model catalog is still loading',async({page})=>{
 let confirmIdentity,loadModels,signs=0;
 const identityReady=new Promise(resolve=>confirmIdentity=resolve),modelsReady=new Promise(resolve=>loadModels=resolve);
 await prepare(page,async(route,path)=>{
  if(path==='/auth/me'){await identityReady;await route.fulfill({json:{code:'0000',data:responses[path]}});return true;}
  if(path==='/ai/models'){await modelsReady;await route.fulfill({json:{code:'0000',data:[model]}});return true;}
  if(path==='/platform/game/sign'){signs++;await route.fulfill({json:{code:'0000',data:{state:'SUCCESS',amount:40}}});return true;}
 });
 try {
  await page.goto('/platform.html#game');await expect(page.locator('#gameSign')).toBeDisabled();
  await page.locator('nav a[href="#contributions"]').click();await expect(page.locator('#contributionForm button[type=submit]')).toBeDisabled();
  confirmIdentity();await page.locator('nav a[href="#game"]').click();await expect(page.locator('#gameSign')).toBeEnabled();
  await page.locator('#gameSign').click();await expect(page.locator('#platformStatus')).toContainText('游戏签到 SUCCESS');expect(signs).toBe(1);
 } finally {confirmIdentity();loadModels();}
});

test('lost acceptance response retains original request across reload and queries without repost',async({page})=>{
 let requestBody,posts=0,queries=0;const errors=await prepare(page,async(route,path)=>{
  if(path==='/ai/web/invocations'){posts++;requestBody=route.request().postDataJSON();await route.abort('failed');return true;}
  if(path.startsWith('/ai/requests/')){queries++;expect(path).toBe('/ai/requests/'+requestBody.requestId);await route.fulfill({json:{code:'0000',data:{...bill(),requestId:requestBody.requestId}}});return true;}
 });
 await page.goto('/platform.html');await expect(page.locator('#modelOutput')).toHaveValue('128');
 await page.locator('#modelPrompt').fill('核对一笔原调用');await page.locator('#modelSubmit').click();await expect(page.locator('#platformStatus')).toContainText('原请求编号');
 await expect(page.locator('#modelSubmit')).toBeDisabled();await page.reload();await expect(page.locator('#platformStatus')).toContainText('在途调用');
 await page.locator('#recoverInvocation').click();await expect(page.locator('#modelAnswer')).toContainText('已确认回答');await expect(page.locator('#modelSubmit')).toBeEnabled();
 expect(posts).toBe(1);expect(queries).toBe(1);expect(await page.evaluate(()=>sessionStorage.getItem('ai-pending:platform-ui-user'))).toBeNull();expect(errors).toEqual([]);
});

test('request absent after transport loss resubmits only its original ID and content',async({page})=>{
 let original,posts=0;await prepare(page,async(route,path)=>{
  if(path==='/ai/web/invocations') {posts++;const body=route.request().postDataJSON();if(posts===1){original=body;await route.abort('failed');}else{expect(body).toEqual(original);await route.fulfill({json:{code:'0000',data:{...bill(),requestId:original.requestId}}});}return true;}
  if(path.startsWith('/ai/requests/')){expect(path).toBe('/ai/requests/'+original.requestId);await route.fulfill({status:404,json:{code:'AI_REQUEST_NOT_FOUND',info:'原请求尚未到达服务端'}});return true;}
 });await page.goto('/platform.html');await page.locator('#modelPrompt').fill('沿原内容恢复');await page.locator('#modelSubmit').click();await expect(page.locator('#platformStatus')).toContainText('原请求编号');await page.reload();await expect(page.locator('#platformStatus')).toContainText('在途调用');await page.locator('#recoverInvocation').click();await expect(page.locator('#modelAnswer')).toContainText('已确认回答');await expect(page.locator('#modelSubmit')).toBeEnabled();expect(posts).toBe(2);
});

test('definite invalid Key limits permit corrected creation with a new ID',async({page})=>{
 const creations=[];await prepare(page,async(route,path)=>{
  if(path==='/auth/keys'&&route.request().method()==='POST'){const body=route.request().postDataJSON();creations.push(body);if(creations.length===1)await route.fulfill({status:400,json:{code:'KEY_NOT_ACCEPTED',info:'单次额度不能大于日额度'}});else await route.fulfill({json:{code:'0000',data:{plaintext:'bmk_corrected_ui_fixture',key:{keyId:'corrected',prefix:'bmk_summary',label:body.label,state:'ACTIVE',models:[model.model],singleLimit:1,dailyLimit:10,totalLimit:100,expiresAt:Date.now()+86400000}}}});return true;}
 });await page.goto('/platform.html#keys');await page.locator('#keyLabel').fill('修正额度');await page.locator('#keyModels').selectOption(model.model);await page.locator('#keyForm button[type=submit]').click();await expect(page.locator('#platformStatus')).toContainText('本次未创建 Key');await expect(page.locator('#keyForm button[type=submit]')).toBeEnabled();await expect.poll(()=>page.evaluate(()=>sessionStorage.getItem('api-key-create:platform-ui-user'))).toBeNull();await page.locator('#keyLabel').fill('修正后的额度');await page.locator('#keyForm button[type=submit]').click();await expect(page.locator('#keyPlaintext')).toHaveText('bmk_corrected_ui_fixture');expect(creations).toHaveLength(2);expect(creations[1].requestId).not.toBe(creations[0].requestId);expect(creations[1].label).toBe('修正后的额度');
});

test('unknown bill remains pending and original-source entitlement charge is displayed separately',async({page})=>{
 let state='UNKNOWN',originalId;await prepare(page,async(route,path)=>{
  if(path==='/ai/web/invocations'||path==='/ai/invocations/ai-ui-original'){if(route.request().method()==='POST')originalId=route.request().postDataJSON().requestId;await route.fulfill({json:{code:'0000',data:{...(state==='UNKNOWN'?bill('UNKNOWN'):{...bill(),chargedCredit:0,chargedEntitlement:'0.100001'}),requestId:originalId}}});return true;}
 });await page.goto('/platform.html');await page.locator('#modelPrompt').fill('按权益核对');await page.locator('#modelUseEntitlements').check();await page.locator('#modelSubmit').click();
 await expect(page.locator('#modelBill')).toContainText('待确认');await expect(page.locator('#modelBill')).toContainText('受控模拟');await expect(page.locator('#modelSubmit')).toBeDisabled();
 state='SETTLED';await page.locator('#recoverInvocation').click();await expect(page.locator('#modelBill')).toContainText('确认消费 0 P，权益 0.100001');await expect(page.locator('#modelSubmit')).toBeEnabled();
});

test('key plaintext stays transient and navigation hides it while usage includes holds',async({page})=>{
 let keys=[];await prepare(page,async(route,path)=>{
  if(path==='/auth/keys'){
   if(route.request().method()==='POST'){keys=[{keyId:'key-ui',prefix:'bmk_summary',label:'验收 Key',state:'ACTIVE',models:[model.model],singleLimit:5,dailyLimit:10,totalLimit:100,expiresAt:Date.now()+86400000}];await route.fulfill({json:{code:'0000',data:{plaintext:'bmk_private_fixture_secret',key:keys[0]}}});}
   else await route.fulfill({json:{code:'0000',data:keys}});return true;
  }
  if(path==='/ai/keys/key-ui/usage'){await route.fulfill({json:{code:'0000',data:[{window:'lifetime',used:1,held:2,remaining:97}]}});return true;}
 });await page.goto('/platform.html#keys');await page.locator('#keyLabel').fill('验收 Key');await page.locator('#keyModels').selectOption(model.model);await page.locator('#keyForm button[type=submit]').click();
 await expect(page.locator('#keyPlaintext')).toHaveText('bmk_private_fixture_secret');expect(await page.evaluate(()=>JSON.stringify([Object.values(sessionStorage),Object.values(localStorage)]))).not.toContain('bmk_private_fixture_secret');
 await page.getByRole('button',{name:'查询限额余量 · 验收 Key'}).click();await expect(page.locator('#keyList')).toContainText('在途 2');
 await page.locator('nav a[href="#game"]').click();await expect(page.locator('#keyOnce')).toBeHidden();await page.locator('nav a[href="#keys"]').click();await expect(page.locator('#keyPlaintext')).toBeEmpty();
});

test('resource secrets never enter browser storage when submission outcome is unknown',async({page})=>{
 await prepare(page,async(route,path)=>{if(path==='/platform/resources'&&route.request().method()==='POST'){await route.abort('failed');return true;}});
 await page.goto('/platform.html#contributions');await page.locator('#resourceForm [name=label]').fill('本地凭证');await page.locator('#resourceForm [name=physicalId]').fill('test-physical');await page.locator('#resourceForm [name=secret]').fill('private-resource-fixture');await page.locator('#resourceForm [name=authorization]').fill('授权验收说明');await page.locator('#resourceForm button[type=submit]').click();
 await expect(page.locator('#platformStatus')).toContainText('查询已提交资源');expect(await page.evaluate(()=>JSON.stringify([Object.values(sessionStorage),Object.values(localStorage)]))).not.toContain('private-resource-fixture');
});

test('mobile navigation respects deep links and reports insufficient samples without page overflow',async({page})=>{
 const errors=await prepare(page);await page.setViewportSize({width:390,height:844});await page.goto('/platform.html#report');await expect(page.locator('#report')).toBeVisible();await expect(page.locator('#model')).toBeHidden();await expect(page.locator('#publicReport')).toContainText('样本不足');
 expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);await page.locator('nav a[href="#keys"]').click();await page.reload();await expect(page.locator('#keys')).toBeVisible();expect(errors).toEqual([]);
 await page.screenshot({path:'target/platform-mobile-keys.png',fullPage:true});
});

test('tool quote is invalidated when the confirmed problem or funding choice changes',async({page})=>{
 let starts=0;await prepare(page,async(route,path)=>{
  if(path==='/ai/tools/quote'){await route.fulfill({json:{code:'0000',data:{model:model.model,priceVersion:'ui_v1',maximumCredit:'0.300003',maximumOutputPerStep:128,steps:3}}});return true;}
  if(path==='/ai/tools'&&route.request().method()==='POST'){starts++;await route.fulfill({json:{code:'0000',data:{task_id:'tool-ui',state:'UNKNOWN',charged_credit:null,charged_entitlement:null,simulated:true,result:null,steps:[{step_no:1,state:'UNKNOWN',attempt_no:1}]}}});return true;}
 });await page.goto('/platform.html#support');await page.locator('#toolForm [name=question]').fill('三步核对问题');await page.locator('#toolForm button[type=submit]').click();await expect(page.locator('#toolConfirm')).toBeEnabled();
 await page.locator('#toolForm [name=allowCreditFallback]').check();await expect(page.locator('#toolConfirm')).toBeDisabled();expect(starts).toBe(0);
 await page.locator('#toolForm button[type=submit]').click();await page.locator('#toolConfirm').click();await expect(page.locator('#toolState')).toContainText('UNKNOWN');await expect(page.locator('#toolState')).toContainText('待确认');await expect(page.locator('#toolState')).toContainText('受控模拟');expect(starts).toBe(1);
});

for(const status of [429,503]) {
 test('confirmed admission denial '+status+' leaves no phantom model or tool request',async({page})=>{
  await prepare(page,async(route,path)=>{
   if(path==='/ai/web/invocations'||path==='/ai/tools'&&route.request().method()==='POST'){
    await route.fulfill({status,json:{code:'AI_RATE_LIMIT',info:'共享入口暂不接受新请求'}});return true;
   }
   if(path==='/ai/tools/quote'){await route.fulfill({json:{code:'0000',data:{model:model.model,priceVersion:'ui_v1',maximumCredit:'0.300003',maximumOutputPerStep:128,steps:3}}});return true;}
  });
  await page.goto('/platform.html');await page.locator('#modelPrompt').fill('验证明确拒绝');await page.locator('#modelSubmit').click();
  await expect(page.locator('#platformStatus')).toContainText('请求尚未接受');await expect(page.locator('#modelSubmit')).toBeEnabled();
  await expect.poll(()=>page.evaluate(()=>sessionStorage.getItem('ai-pending:platform-ui-user'))).toBeNull();
  await page.locator('nav a[href="#support"]').click();await page.locator('#toolForm [name=question]').fill('验证拒绝前没有任务');await page.locator('#toolForm button[type=submit]').click();
  await expect(page.locator('#toolConfirm')).toBeEnabled();await page.locator('#toolConfirm').click();
  await expect.poll(()=>page.evaluate(()=>sessionStorage.getItem('platform:tool:platform-ui-user'))).toBeNull();
  await expect(page.locator('#platformStatus')).toContainText('共享入口暂不接受');
  await page.locator('#toolForm button[type=submit]').click();await expect(page.locator('#toolConfirm')).toBeEnabled();
 });
}

for(const acceptedBeforeLoss of [false,true]) {
 test('lost game move recovers the original sequence when server acceptance is '+acceptedBeforeLoss,async({page})=>{
  let moves=0,state={game_id:'game-original',request_id:'game-request',state:'RUNNING',board:Array.from({length:36},(_,i)=>Math.floor(i/2)+1),move_sequence:0,deadline:Date.now()+300000,pairs_cleared:0,entryG:20,entryP:0,result:null,result_credit:null,rewardDelivered:false,rewardClaim:null,entrySettled:false};
  const original={sequence:1,first:0,second:1};
  const accept=()=>{state={...state,board:[0,0,...state.board.slice(2)],move_sequence:1,pairs_cleared:1};};
  await prepare(page,async(route,path)=>{
   if(path==='/platform/game/games') {await route.fulfill({json:{code:'0000',data:route.request().method()==='POST'?state:[state]}});return true;}
   if(path==='/platform/game/games/game-original'){await route.fulfill({json:{code:'0000',data:state}});return true;}
   if(path==='/platform/game/games/game-original/moves'){moves++;expect(route.request().postDataJSON()).toEqual(original);if(moves===1){if(acceptedBeforeLoss)accept();await route.abort('failed');}else{accept();await route.fulfill({json:{code:'0000',data:state}});}return true;}
  });await page.goto('/platform.html#game');await page.locator('#gameStart').click();await expect(page.locator('#gameBoard button')).toHaveCount(36);await page.locator('#gameBoard button').nth(0).click();await page.locator('#gameBoard button').nth(1).click();await expect(page.locator('#platformStatus')).toContainText('动作编号已保留');await page.reload();await expect(page.locator('#gameState')).toContainText('1/18');await expect(page.locator('#gameBoard button').nth(2)).toBeEnabled();expect(moves).toBe(acceptedBeforeLoss?1:2);
 });
}
