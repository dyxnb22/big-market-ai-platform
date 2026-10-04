import { auth, element, message, post, request, requestId } from './api';
interface Pending { contribution_id?: string; reuse_id?: string; resource_id?: string; application_id?: string; version: number; user_id?: string; contributor?: string; title?: string; label?: string }
const status = element('operatorStatus');
let roles: string[] = [];
const announce = (text: string): void => { status.textContent = text; };
const operationRoles = (): boolean => roles.some(role => ['OPERATOR', 'ADMIN'].includes(role));
function permitted(formId: string): boolean { return operationRoles() || formId === 'reviewForm' && roles.includes('REVIEWER') && ['contribution', 'reuse'].includes(element<HTMLSelectElement>('reviewKind').value); }
function roleControls(): void {
  for (const section of ['publication', 'metrics']) element(section).querySelectorAll<HTMLInputElement | HTMLButtonElement | HTMLTextAreaElement | HTMLSelectElement>('input,button,textarea,select').forEach(control => { control.disabled = !operationRoles(); });
  for (const option of element<HTMLSelectElement>('reviewKind').options) option.disabled = ['resource', 'support'].includes(option.value) && !operationRoles();
  const submit = element('reviewForm').querySelector<HTMLButtonElement>('button[type=submit]'); if (submit) submit.disabled = !permitted('reviewForm');
}
const now = Date.now(), day = 86400000;
const templateModel = { model: 'controlled-success', version: 'controlled-v1', provider: 'controlled', baseUrl: 'https://controlled.invalid', secretRef: 'CONTROLLED_ONLY', resourceId: 'controlled-physical-1', billingMode: 'FIXED', fixedCredit: '1.000000', inputCredit: '0.000000', outputCredit: '0.000000', cacheReadCredit: '0.000000', cacheWriteCredit: '0.000000', currency: 'USD', inputCost: '0.000000', outputCost: '0.000000', cacheReadCost: '0.000000', cacheWriteCost: '0.000000', maximumInputBytes: 8192, maximumInputTokens: 14000, maximumOutputTokens: 512, supportsUsage: true, supportsStream: true, protocolVersion: 'controlled@1', missingUsagePolicy: 'EVIDENCE_THEN_PLATFORM_WAIVER_AFTER_24H' };
const publications: Record<string, { path: string; value: unknown }> = {
  budget: { path: '/platform/operations/budgets', value: { budgetId: 'pilot_budget_v1', totalCredit: '100.000000', state: 'PAUSED', evidence: '填写这份预算的批准依据' } },
  rule: { path: '/platform/operations/rules', value: { taskId: 'game_prize', version: 1, title: '连连看成绩奖励上限', budgetId: 'pilot_budget_v1', amount: '12.000000', state: 'PAUSED' } },
  channel: { path: '/platform/operations/channels', value: { channelId: 'learning', campaignId: 'course_v1', version: 1, startsAt: now, endsAt: now + 7 * day, state: 'PAUSED' } },
  campaign: { path: '/platform/operations/campaigns', value: { campaignId: 'course_v1', startsAt: now, endsAt: now + 7 * day, maximumRedemptions: 10, state: 'PAUSED', channelId: 'learning' } },
  code: { path: '/platform/operations/codes', value: { campaignId: 'course_v1', code: '设置需要发布的活动码', mode: 'ONCE' } },
  theme: { path: '/platform/operations/themes', value: { themeId: 'learning_outcomes', version: 1, title: '一份可复现的学习成果', requirements: '写清目标、步骤、输入样例、实际结果和成果链接', startsAt: now, endsAt: now + 30 * day, maximumAccepted: 10, state: 'PAUSED' } },
  product: { path: '/platform/operations/products', value: { productId: 'learning_pack', version: 1, title: '限定模型学习包', model: '填写已发布真实模型', physicalId: '填写原物理供给编号', units: '10.000000', priceCredit: '5.000000', durationDays: 7, maximumGrants: 10, estimatedCostPerGrant: '0.100000', currency: 'USD', estimatedSupplyBudget: '1.000000', state: 'PAUSED' } },
  capacity: { path: '/ai/operations/capacities', value: { resourceId: 'controlled-physical-1', currency: 'USD', maximumSlots: 2, costBudget: '0.000000' } },
  'feedback-limit': { path: '/platform/resources/limits', value: { scopeType: 'RESOURCE', scopeId: '填写审核记录中的 physical_id；贡献者限额改为 CONTRIBUTOR 与 user_id', totalCredit: '10.000000', dailyCredit: '1.000000', expectedVersion: 0, evidence: '填写累计、单日回馈限额的批准依据；两种范围须分别发布' } },
  model: { path: '/ai/operations/models', value: templateModel },
  offer: { path: '/ai/offers/operations', value: { offerId: 'model_day_v1', snapshot: { ...templateModel, version: 'controlled-offer-v1', fixedCredit: '0.000000' }, startsAt: now, endsAt: now + day, maximumAcceptances: 10, maximumPerUser: 1 } },
};
function reviewTemplate(): void {
  const kind = element<HTMLSelectElement>('reviewKind').value;
  const common = { evidence: '填写独立核实的证据与结论' };
  const value = kind === 'resource' ? { ...common, currency: 'USD', maximumSlots: 1, costBudget: '1.000000', startsAt: Date.now(), endsAt: Date.now() + 7 * day, feedbackPerMillion: '1.000000' } : kind === 'support' ? { ...common, productId: 'learning_pack', productVersion: 1 } : common;
  element<HTMLTextAreaElement>('reviewPayload').value = JSON.stringify(value, null, 2);
}
async function reviews(): Promise<void> {
  const kind = element<HTMLSelectElement>('reviewKind').value;
  if (['resource', 'support'].includes(kind) && !operationRoles()) throw new Error('资源与支持审核需要当前运营或管理员角色。');
  const path = kind === 'resource' ? '/platform/resources/review' : kind === 'support' ? '/platform/support/review' : kind === 'reuse' ? '/platform/contributions/reuse/review' : '/platform/contributions/review';
  const records = await request<Pending[]>(path), target = element('reviewQueue'); target.replaceChildren();
  for (const row of records) { const button = document.createElement('button'); button.type = 'button'; const id = row.reuse_id ?? row.contribution_id ?? row.resource_id ?? row.application_id ?? ''; button.textContent = `${row.title ?? row.label ?? id} · ${row.user_id ?? row.contributor ?? '待核实身份'} · 版本 ${row.version}`;
    button.addEventListener('click', () => { element<HTMLInputElement>('reviewId').value = id; element<HTMLInputElement>('reviewVersion').value = String(row.version); element('reviewEvidence').textContent = JSON.stringify(row, null, 2); }); target.append(button); }
  if (records.length === 0) target.textContent = '暂无待审核记录。';
}
element('refreshReviews').addEventListener('click', () => { void reviews().catch(reason => announce(message(reason))); });
element('reviewKind').addEventListener('change', () => { reviewTemplate(); roleControls(); void reviews().catch(reason => announce(message(reason))); });
function form(id: string, action: (data: FormData) => Promise<void>): void {
  const node = element<HTMLFormElement>(id); node.addEventListener('submit', async event => { event.preventDefault(); const button = node.querySelector<HTMLButtonElement>('button[type=submit]'); if (!button || button.disabled || !permitted(id) || !node.reportValidity()) return; button.disabled = true; try { await action(new FormData(node)); } catch (reason) { announce(message(reason)); } finally { button.disabled = !permitted(id); } });
}
form('reviewForm', async () => {
  const kind = element<HTMLSelectElement>('reviewKind').value, id = element<HTMLInputElement>('reviewId').value;
  const payload = JSON.parse(element<HTMLTextAreaElement>('reviewPayload').value) as Record<string, unknown>;
  payload.expectedVersion = Number(element<HTMLInputElement>('reviewVersion').value); const accepted = element<HTMLSelectElement>('reviewDecision').value === 'accept';
  payload.decision = accepted ? kind === 'resource' ? 'ACTIVE' : kind === 'support' ? 'APPROVED' : 'ACCEPTED' : 'REJECTED';
  const path = kind === 'resource' ? '/platform/resources/' : kind === 'support' ? '/platform/support/applications/' : kind === 'reuse' ? '/platform/contributions/reuse/' : '/platform/contributions/';
  await post(path + encodeURIComponent(id) + '/review', payload); announce('审核事实已保存，奖励或权益履约状态继续以原凭据为准。'); await reviews();
});
function publicationTemplate(): void { element<HTMLTextAreaElement>('publicationPayload').value = JSON.stringify(publications[element<HTMLSelectElement>('publicationKind').value]?.value ?? {}, null, 2); }
element('publicationKind').addEventListener('change', publicationTemplate); publicationTemplate(); reviewTemplate();
form('publicationForm', async () => { if (!operationRoles()) throw new Error('需要当前运营或管理员角色。'); const chosen = publications[element<HTMLSelectElement>('publicationKind').value]; if (!chosen) return; const payload: unknown = JSON.parse(element<HTMLTextAreaElement>('publicationPayload').value); await post(chosen.path, payload); announce('发布内容已保存；开关、预算和供给状态仍决定是否接受新请求。'); });
form('capacityStateForm', async data => { await post('/ai/operations/capacities/' + encodeURIComponent(String(data.get('resourceId'))) + '/state?state=' + encodeURIComponent(String(data.get('state'))), {}); announce('物理供给状态已保存。'); });
form('supplierIdentityForm', async data => { await post('/ai/operations/models/' + encodeURIComponent(String(data.get('modelId'))) + '/identity', { evidence: String(data.get('evidence')) }); announce('已沿原模型核对并归一物理身份；继续核对其余旧绑定后再开放新接受。'); });
element('refreshPublications').addEventListener('click', () => { void Promise.all([request('/platform/operations'), request('/platform/operations/audit'), request('/ai/offers'), request('/ai/operations'), request('/platform/resources/limits')]).then(data => { element('publicationRecords').textContent = JSON.stringify({ publications: data[0], audit: data[1], modelOffers: data[2], modelCapacities: data[3], feedbackLimits: data[4] }, null, 2); }).catch(reason => announce(message(reason))); });
const siteInput = (epoch: number): string => new Date(epoch + 8 * 3600000).toISOString().slice(0, 16);
element<HTMLInputElement>('metricsFrom').value = siteInput(now - 30 * day); element<HTMLInputElement>('metricsUntil').value = siteInput(now);
form('metricsForm', async data => { const params = new URLSearchParams({ from: String(new Date(element<HTMLInputElement>('metricsFrom').value + ':00+08:00').getTime()), until: String(new Date(element<HTMLInputElement>('metricsUntil').value + ':00+08:00').getTime()) }); const channel = String(data.get('channel') ?? ''), campaign = String(data.get('campaign') ?? ''); if (channel) { params.set('channel', channel); params.set('campaign', campaign); } element('metricsResult').textContent = JSON.stringify(await request('/platform/reports/operations?' + params), null, 2); });
function resolutionTemplate(): void {
  const kind = element<HTMLSelectElement>('resolutionKind').value;
  let payload: unknown = { userId: '原用户编号', invocationId: '原调用编号', resolutionId: requestId(), evidence: '填写供应商查询证据或争议处理依据', evidenceHash: '原证据 SHA-256', confirmedResult: null };
  if (kind === 'tool' || kind === 'tool-waive') payload = { userId: '原用户编号', taskId: '原工具任务编号', step: 1, evidence: '填写原步骤的核实或争议事实', evidenceHash: '原证据 SHA-256', confirmedResult: null };
  if (kind === 'resume-ai') payload = { userId: '原用户编号', invocationId: '原调用编号', requestId: requestId(), evidence: '填写已确认结算可继续履约的依据' };
  if (kind === 'resume-tool') payload = { userId: '原用户编号', taskId: '原任务编号', requestId: requestId(), evidence: '填写已核实步骤和恢复履约的依据' };
  if (kind === 'resume-owner') payload = { owner: 'GAME', userId: '原用户编号，中央 Owner 可省略', objectId: '原业务对象编号', evidence: '填写恢复原凭据履约的依据；Owner 可选 GAME/CODE/INVITE/CONTRIBUTION/FEEDBACK/EXCHANGE' };
  element<HTMLTextAreaElement>('resolutionPayload').value = JSON.stringify(payload, null, 2);
}
element('resolutionKind').addEventListener('change', resolutionTemplate); resolutionTemplate();
form('resolutionForm', async () => { const kind = element<HTMLSelectElement>('resolutionKind').value; const paths: Record<string, string> = { result: '/ai/operations/invocations/resolve', waive: '/ai/operations/invocations/waive', tool: '/ai/tools/operations/resolve', 'tool-waive': '/ai/tools/operations/waive-step', 'resume-ai': '/ai/operations/invocations/resume', 'resume-tool': '/ai/tools/operations/resume', 'resume-owner': '/platform/operations/recovery/resume' }; const path = paths[kind]; if (!path) return; const payload: unknown = JSON.parse(element<HTMLTextAreaElement>('resolutionPayload').value); const result = await post(path, payload); announce('核验事实已记录；请查询原结算凭据。'); element('manualQueue').textContent = JSON.stringify(result, null, 2); });
element('refreshManual').addEventListener('click', () => { void Promise.all([request('/ai/operations/invocations/pending'), request('/platform/operations/recovery'), request('/ai/tools/operations/pending')]).then(data => { element('manualQueue').textContent = JSON.stringify({ ai: data[0], owners: data[1], tools: data[2] }, null, 2); }).catch(reason => announce(message(reason))); });
roleControls();
async function boot(): Promise<void> { if (!auth().token) { location.replace('./login.html'); return; } const me = await request<{ loginName: string; roles: string[] }>('/auth/me'); roles = me.roles; roleControls(); element('operatorIdentity').textContent = me.loginName + ' · ' + roles.join(' / '); if (!roles.some(role => ['REVIEWER', 'OPERATOR', 'ADMIN'].includes(role))) { announce('当前账号没有平台审核或运营角色。'); document.querySelectorAll<HTMLButtonElement>('button').forEach(button => { button.disabled = true; }); return; } await reviews(); }
void boot().catch(reason => announce(message(reason)));
