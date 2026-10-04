import { ApiError, apiBase, auth, captureSource, element, message, money, post, request, requestId } from './api';
import { mountCommunity } from './platform-community';
interface Model { model: string; version: string; maximumOutputTokens: number; maximumInputBytes: number; supportsStream: boolean }
interface Quote { model: string; priceVersion: string; maximumCredit: string | number }
export interface Bill { invocationId: string; requestId: string; model: string; state: string; maximumCredit: string | number; chargedCredit: string | number | null; chargedEntitlement?: string | number | null; simulated?: boolean; answer: string | null; error: string | null; settledAt: number }
interface Key { keyId: string; prefix: string; label: string; state: string; models: string[]; singleLimit: string | number; dailyLimit: string | number; totalLimit: string | number; expiresAt: number }
interface Invoke { requestId: string; model: string; messages: { role: string; content: string }[]; maximumOutputTokens: number; stream: boolean; priceVersion: string; useEntitlements: boolean; allowCreditFallback: boolean }
interface Pending { request: Invoke; invocationId?: string; sequence: number; answer: string }
const status = element('platformStatus'), identity = element('platformIdentity');
let userId = '', models: Model[] = [], quote: Quote | null = null, pending: Pending | null = null, busy = false, quoteGeneration = 0;
let stream: AbortController | null = null, recovering = false;
const form = element<HTMLFormElement>('modelForm'), select = element<HTMLSelectElement>('modelSelect');
const prompt = element<HTMLTextAreaElement>('modelPrompt'), output = element<HTMLInputElement>('modelOutput');
const streaming = element<HTMLInputElement>('modelStream'), submit = element<HTMLButtonElement>('modelSubmit');
const done = new Set(['SETTLED', 'REJECTED', 'WAIVED']);
captureSource();
export function announce(text: string): void { status.textContent = text; }
export function rows(target: HTMLElement, headers: string[], data: string[][]): void {
  target.replaceChildren(); if (data.length === 0) { target.textContent = '暂无记录'; return; }
  const table = document.createElement('table'), head = table.createTHead().insertRow();
  for (const title of headers) { const th = document.createElement('th'); th.scope = 'col'; th.textContent = title; head.append(th); }
  const body = table.createTBody(); for (const row of data) { const tr = body.insertRow(); for (const value of row) tr.insertCell().textContent = value; }
  target.append(table);
}
function save(): void { if (userId) { if (pending) sessionStorage.setItem('ai-pending:' + userId, JSON.stringify(pending)); else sessionStorage.removeItem('ai-pending:' + userId); } }
function showBill(bill: Bill): void {
  if (!pending || pending.request.requestId !== bill.requestId) return;
  element('modelBill').textContent = `账单 ${bill.invocationId}　${bill.state}${bill.simulated ? ' · 受控模拟' : ''}　预留上限 ${money(bill.maximumCredit)} 计价额度　确认消费 ${money(bill.chargedCredit)} P${bill.chargedEntitlement != null ? '，权益 ' + money(bill.chargedEntitlement) : pending?.request.useEntitlements ? '，权益待确认' : ''}`;
  if (bill.answer != null) element('modelAnswer').textContent = bill.answer;
  if (pending) { pending.invocationId = bill.invocationId; if (bill.answer) pending.answer = bill.answer; save(); }
  if (done.has(bill.state)) { busy = false; submit.disabled = false; pending = null; save(); }
  else { busy = true; submit.disabled = true; }
  if (bill.state === 'UNKNOWN' || bill.state === 'USAGE_PENDING') announce('执行或用量待确认。请保留原编号，稍后查询账单。');
}
async function updateQuote(): Promise<void> {
  const generation = ++quoteGeneration; quote = null; submit.disabled = true;
  const model = models.find(m => m.model === select.value); if (!model) { element('modelQuote').textContent = '模型尚未开放'; return; }
  output.max = String(model.maximumOutputTokens); streaming.disabled = !model.supportsStream; if (!model.supportsStream) streaming.checked = false;
  if (Number(output.value) > model.maximumOutputTokens) output.value = String(model.maximumOutputTokens);
  try {
    const current = await request<Quote>('/ai/quote?model=' + encodeURIComponent(model.model) + '&output=' + output.value);
    if (generation !== quoteGeneration) return; quote = current;
    element('modelQuote').textContent = `价格版本 ${current.priceVersion}，最多预留 ${money(current.maximumCredit)} P。确认用量后释放未消费部分。`;
    submit.disabled = busy;
  } catch (reason) { if (generation === quoteGeneration) element('modelQuote').textContent = message(reason); }
}
select.addEventListener('change', () => { void updateQuote(); guide(); }); output.addEventListener('change', () => { void updateQuote(); });
const scenarios: Record<string, string> = {
  explain: '请解释下面这段代码的目标、执行过程和可能的边界问题。用一个简短的输入输出例子说明。\n\n[粘贴你的代码]',
  rewrite: '请改写下面这段文字，使意思清楚、句子简洁，保留事实。先给改写结果，再解释三处修改。\n\n[粘贴你的文字]',
  study: '我想学习[主题]，当前基础是[基础]，每周可以投入[小时]。请安排四周学习计划，每周包含一个可以验收的小成果。',
};
document.querySelectorAll<HTMLButtonElement>('[data-scenario]').forEach(button => button.addEventListener('click', () => {
  if (busy) { announce('先查询在途调用，完成后再开始下一次。'); return; } prompt.value = scenarios[button.dataset.scenario ?? ''] ?? ''; prompt.focus();
}));
form.addEventListener('submit', async event => {
  event.preventDefault(); if (busy || !quote || !form.reportValidity()) return;
  if (!prompt.value.trim()) { announce('请填写任务内容，空白文字不能提交。'); prompt.focus(); return; }
  pending = { request: { requestId: requestId(), model: select.value, messages: [{ role: 'user', content: prompt.value }], maximumOutputTokens: Number(output.value), stream: streaming.checked, priceVersion: quote.priceVersion, useEntitlements: element<HTMLInputElement>('modelUseEntitlements').checked, allowCreditFallback: element<HTMLInputElement>('modelCreditFallback').checked }, sequence: 0, answer: '' };
  save(); busy = true; submit.disabled = true; element('modelAnswer').textContent = ''; announce('正在接受请求…');
  const originalId = pending.request.requestId;
  try { await submitPending(); } catch (reason) { invocationError(reason, originalId); }
});
function invocationError(reason: unknown, originalId: string): void {
  if (pending?.request.requestId !== originalId) return;
  if (reason instanceof ApiError && ['AI_NOT_ACCEPTED', 'AI_RATE_LIMIT'].includes(reason.code)) {
    // These responses fence this original ID in SQL, including a late concurrent submission.
    pending = null; busy = false; save(); submit.disabled = !quote;
    announce(message(reason) + ' 请求尚未接受，可以调整内容或稍后重新提交。');
  } else announce(message(reason) + ' 原请求编号：' + (pending?.request.requestId ?? ''));
}
async function displayBill(bill: Bill): Promise<void> {
  if (pending?.request.requestId !== bill.requestId) return;
  showBill(bill);
  if (pending?.request.stream && !done.has(bill.state) && bill.answer == null) await readStream(bill.invocationId);
}
async function submitPending(): Promise<void> {
  const original = pending;
  if (original) await displayBill(await post<Bill>('/ai/web/invocations', original.request));
}
async function recover(): Promise<void> {
  if (!pending) { announce('没有待恢复的调用。'); return; }
  if (recovering) return; recovering = true;
  const original = pending;
  try {
    let bill: Bill;
    try { bill = await request<Bill>(original.invocationId ? '/ai/invocations/' + original.invocationId : '/ai/requests/' + original.request.requestId); }
    catch (reason) {
      if (reason instanceof ApiError && reason.code === 'AI_REQUEST_NOT_FOUND' && !original.invocationId && pending === original) { await submitPending(); return; }
      throw reason;
    }
    await displayBill(bill);
  } catch (reason) { invocationError(reason, original.request.requestId); }
  finally { recovering = false; }
}
element('recoverInvocation').addEventListener('click', () => { void recover(); });
async function readStream(id: string): Promise<void> {
  if (!pending || pending.invocationId !== id) return;
  const original = pending;
  stream?.abort(); const controller = new AbortController(); stream = controller;
  try {
    const response = await fetch(apiBase() + '/ai/invocations/' + id + '/events', { headers: { Authorization: auth().token ?? '', 'Last-Event-ID': String(pending?.sequence ?? 0) }, signal: controller.signal });
    if (!response.ok || !response.body) throw new Error('流式连接暂不可用，请按原编号查询。');
    const reader = response.body.getReader(), decoder = new TextDecoder(); let buffer = '';
    while (true) {
      const chunk = await reader.read(); if (chunk.done) break; buffer += decoder.decode(chunk.value, { stream: true }).replaceAll('\r\n', '\n');
      if (pending !== original) { await reader.cancel(); return; }
      if (buffer.length > 524288) throw new Error('流式响应超过显示上限，请查询完整账单。');
      let boundary: number;
      while ((boundary = buffer.indexOf('\n\n')) >= 0) {
        const event = buffer.slice(0, boundary); buffer = buffer.slice(boundary + 2);
        const lines = event.split('\n'), kind = lines.find(line => line.startsWith('event:'))?.slice(6).trim();
        const data = lines.filter(line => line.startsWith('data:')).map(line => line.slice(5).replace(/^ /, '')).join('\n');
        if (kind === 'chunk' && pending === original) {
          const sequence = Number(lines.find(line => line.startsWith('id:'))?.slice(3));
          if (sequence > pending.sequence) { pending.sequence = sequence; pending.answer += data; element('modelAnswer').textContent = pending.answer; save(); }
        } else if (kind === 'status') { showBill(JSON.parse(data) as Bill); }
      }
    }
  } catch (reason) { if (!controller.signal.aborted && pending === original) announce(message(reason)); }
}
async function bills(): Promise<void> {
  try { const list = await request<Bill[]>('/ai/invocations'); rows(element('sharedBills'), ['账单', '模型', '状态', '消费 P / 权益'], list.map(b => [b.invocationId, b.model, b.state + (b.simulated ? ' · 受控模拟' : ''), money(b.chargedCredit) + ' / ' + money(b.chargedEntitlement)])); }
  catch (reason) { element('sharedBills').textContent = message(reason); }
}
element('refreshBills').addEventListener('click', () => { void bills(); });
async function keys(): Promise<void> {
  const target = element('keyList');
  try {
    const list = await request<Key[]>('/auth/keys'); rows(target, ['名称', '摘要前缀', '状态', '单次 / 每日 / 累计 P', '有效期'], list.map(k => [k.label, k.prefix, k.state, [k.singleLimit, k.dailyLimit, k.totalLimit].map(money).join(' / '), new Date(k.expiresAt).toLocaleDateString()]));
    for (const key of list.filter(k => k.state === 'ACTIVE')) {
      const usage = document.createElement('button'); usage.type = 'button'; usage.textContent = '查询限额余量 · ' + key.label;
      usage.addEventListener('click', async () => { try { const windows = await request<{ window: string; remaining: string | number; used: string | number; held: string | number }[]>('/ai/keys/' + key.keyId + '/usage'); const details = document.createElement('p'); details.textContent = windows.length === 0 ? '尚无消费窗口；上限见 Key 当前规则。' : windows.map(w => `${w.window}：已用 ${money(w.used)}，在途 ${money(w.held)}，剩余 ${money(w.remaining)} P`).join('；'); usage.after(details); usage.disabled = true; } catch (reason) { announce(message(reason)); } }); target.append(usage);
      const button = document.createElement('button'); button.type = 'button'; button.textContent = '撤销 ' + key.label;
      button.addEventListener('click', async () => { button.disabled = true; try { await request('/auth/keys/' + key.keyId, { method: 'DELETE' }); await keys(); } catch (reason) { announce(message(reason)); button.disabled = false; } }); target.append(button);
    }
  } catch (reason) { target.textContent = message(reason); }
}
element<HTMLFormElement>('keyForm').addEventListener('submit', async event => {
  event.preventDefault(); const form = event.currentTarget as HTMLFormElement; const button = form.querySelector<HTMLButtonElement>('button[type=submit]'); if (!button || button.disabled || !form.reportValidity()) return;
  button.disabled = true; const values = new FormData(form); const savedKey = 'api-key-create:' + userId;
  let creation: Record<string, unknown> | null = null;
  try { creation = JSON.parse(sessionStorage.getItem(savedKey) ?? 'null') as Record<string, unknown> | null; } catch { creation = null; }
  creation ??= { requestId: requestId(), label: element<HTMLInputElement>('keyLabel').value, permissions: ['ai:invoke', 'ai:read'], models: Array.from(element<HTMLSelectElement>('keyModels').selectedOptions, o => o.value), singleLimit: values.get('singleLimit'), dailyLimit: values.get('dailyLimit'), totalLimit: values.get('totalLimit'), expiresAt: Date.now() + Number(element<HTMLInputElement>('keyDays').value) * 86400000 };
  sessionStorage.setItem(savedKey, JSON.stringify(creation));
  try {
    const created = await post<{ plaintext: string | null; key: Key }>('/auth/keys', creation); sessionStorage.removeItem(savedKey);
    element('keyPlaintext').textContent = created.plaintext ?? ''; element('keyOnce').hidden = !created.plaintext;
    announce(created.plaintext ? 'Key 已创建，请立即保存原文。' : '该 Key 已创建过，原文无法再次读取。'); await keys();
  } catch (reason) {
    const notAccepted = reason instanceof ApiError && reason.code === 'KEY_NOT_ACCEPTED';
    if (notAccepted) sessionStorage.removeItem(savedKey);
    announce(message(reason) + (notAccepted ? ' 本次未创建 Key，修正表单后可以重新提交。' : ' 已保留原创建请求，再次提交将查询原结果；也可检查列表，撤销无法确认原文的 Key。'));
    await keys();
  }
  finally { button.disabled = false; }
});
element('copyKey').addEventListener('click', () => { const plaintext = element('keyPlaintext').textContent; if (plaintext) void navigator.clipboard.writeText(plaintext).then(() => announce('已复制 Key')).catch(() => announce('复制未完成，请手动保存。')); });
function hideKey(): void { element('keyPlaintext').textContent = ''; element('keyOnce').hidden = true; }
element('hideKey').addEventListener('click', hideKey); window.addEventListener('pagehide', hideKey);
function guide(): void {
  const model = models.find(m => m.model === select.value) ?? models[0]; if (!model) { element('apiGuide').textContent = '模型开放后会显示接入示例。'; return; }
  const base = new URL(apiBase(), location.href).href.replace(/\/$/, ''), endpoint = base + '/ai/invocations';
  const body = JSON.stringify({ requestId: 'keep-this-original-request-id', model: model.model, priceVersion: model.version, messages: [{ role: 'user', content: '请解释什么是幂等请求' }], maximumOutputTokens: Math.min(512, model.maximumOutputTokens), stream: false }, null, 2);
  const examples: Record<string, string> = {
    curl: `curl '${endpoint}' \\\n  -H "Authorization: Bearer $BIG_MARKET_KEY" \\\n  -H 'Content-Type: application/json' \\\n  --data '${body}'\n\n# 按返回的 invocationId 查询\ncurl '${base}/ai/invocations/INVOCATION_ID' -H "Authorization: Bearer $BIG_MARKET_KEY"`,
    java: `var client = java.net.http.HttpClient.newHttpClient();\nvar request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("${endpoint}"))\n  .header("Authorization", "Bearer " + System.getenv("BIG_MARKET_KEY"))\n  .header("Content-Type", "application/json")\n  .POST(java.net.http.HttpRequest.BodyPublishers.ofString("""\n${body}\n""")).build();\nSystem.out.println(client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()).body());`,
    python: `import os, json, urllib.request\npayload = json.loads('''${body}''')\nreq = urllib.request.Request('${endpoint}', data=json.dumps(payload).encode(), headers={\n  'Authorization': 'Bearer ' + os.environ['BIG_MARKET_KEY'], 'Content-Type': 'application/json'})\nwith urllib.request.urlopen(req, timeout=90) as response:\n    print(response.read().decode())`,
  };
  element('apiGuide').textContent = examples[element<HTMLSelectElement>('guideLanguage').value] ?? examples.curl;
}
element('guideLanguage').addEventListener('change', guide);
function navigate(): void {
  const key = location.hash.slice(1) || 'model'; const allowed = ['model', 'keys', 'game', 'contributions', 'support', 'report'];
  const current = allowed.includes(key) ? key : 'model';
  document.querySelectorAll<HTMLElement>('main>section').forEach(section => { section.hidden = section.id !== current; });
  document.querySelectorAll<HTMLAnchorElement>('.platform-layout>nav a').forEach(link => { if (link.hash === '#' + current) link.setAttribute('aria-current', 'page'); else link.removeAttribute('aria-current'); });
  if (current !== 'keys') hideKey();
}
window.addEventListener('hashchange', navigate); navigate();
window.addEventListener('auth-session-expired', () => { stream?.abort(); announce('会话已失效，请重新登录。'); submit.disabled = true; });
async function boot(): Promise<void> {
  if (!auth().token) { location.replace('./login.html'); return; }
  try {
    const me = await request<{ userId: string; loginName: string; roles: string[] }>('/auth/me'); userId = me.userId; identity.textContent = me.loginName; element('platformOperatorLink').hidden = !me.roles.some(role => ['REVIEWER', 'OPERATOR', 'ADMIN'].includes(role));
    try { pending = JSON.parse(sessionStorage.getItem('ai-pending:' + userId) ?? 'null') as Pending | null; } catch { pending = null; }
    if (pending) { busy = true; prompt.value = pending.request.messages[0]?.content ?? ''; element('modelAnswer').textContent = pending.answer; announce('有一笔在途调用，请按原编号查询。'); }
    mountCommunity(userId, announce, rows);
    try {
      models = await request<Model[]>('/ai/models'); select.replaceChildren(); element('keyModels').replaceChildren();
      for (const model of models) { select.add(new Option(model.model, model.model)); element<HTMLSelectElement>('keyModels').add(new Option(model.model, model.model)); }
      if (models.length === 0) select.add(new Option('模型尚未开放', '')); await updateQuote(); guide();
    } catch (reason) { element('modelQuote').textContent = message(reason); select.replaceChildren(new Option('模型入口尚未开放', '')); }
    void keys(); void bills();
  } catch (reason) { announce(message(reason)); identity.textContent = '请重新登录'; }
}
void boot();
