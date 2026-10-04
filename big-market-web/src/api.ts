interface Envelope<T> { code: string; info: string; data: T }
interface Auth { token?: string; userId?: string; openid?: string }
declare global { interface Window { CONFIG?: { API_BASE: string; AUTH_KEY: string }; API_BASE_OVERRIDE?: string } }
export class ApiError extends Error { constructor(message: string, readonly status: number, readonly code: string) { super(message); } }
export function auth(): Auth {
  try { const key = window.CONFIG?.AUTH_KEY ?? 'lucky-draw-auth'; localStorage.removeItem(key); return JSON.parse(sessionStorage.getItem(key) ?? '{}') as Auth; } catch { return {}; }
}
export function apiBase(): string { return window.API_BASE_OVERRIDE ?? window.CONFIG?.API_BASE ?? '/api/v1'; }
export async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers); headers.set('Content-Type', 'application/json');
  const token = auth().token; if (token) headers.set('Authorization', token);
  const response = await fetch(apiBase() + path, { ...options, headers, cache: 'no-store' });
  let body: Envelope<T>;
  try { body = await response.json() as Envelope<T>; } catch { throw new ApiError('响应暂时无法确认，请按原编号查询。', response.status, 'PARSE_ERR'); }
  if (!response.ok || body.code !== '0000') {
    if (response.status === 401 || body.code === '0009') window.dispatchEvent(new CustomEvent('auth-session-expired'));
    throw new ApiError(body.info || '请求暂时无法完成', response.status, body.code);
  }
  return body.data;
}
export function post<T>(path: string, body: unknown): Promise<T> { return request<T>(path, { method: 'POST', body: JSON.stringify(body) }); }
export function element<T extends HTMLElement>(id: string): T { const el = document.getElementById(id); if (!el) throw new Error('Missing page element: ' + id); return el as T; }
export function message(error: unknown): string { return error instanceof Error ? error.message : '结果暂时无法确认，请按原编号查询。'; }
export function requestId(): string { return crypto.randomUUID().replaceAll('-', ''); }
export function money(value: string | number | null | undefined): string { return value == null ? '待确认' : String(value); }
export function captureSource(): void {
  if (sessionStorage.getItem('first-attribution')) return;
  const query = new URLSearchParams(location.search), channelId = query.get('channel'), campaignId = query.get('campaign'), version = Number(query.get('version'));
  if (channelId && campaignId && /^[A-Za-z0-9:_-]{1,64}$/.test(channelId) && /^[A-Za-z0-9:_-]{1,64}$/.test(campaignId) && Number.isInteger(version) && version > 0) sessionStorage.setItem('first-attribution', JSON.stringify({ channelId, campaignId, version }));
}
