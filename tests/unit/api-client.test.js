import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, it, expect, beforeAll, beforeEach, vi } from 'vitest';

// api-client.js / config.js 是无模块系统的页面脚本：用间接 eval 装载到全局，
// 与浏览器 <script> 的执行语义一致。config.js 里的 `const CONFIG` 是全局词法
// 绑定，重复 eval 会重复声明，因此整个文件只装载一次。
// （vitest 从仓库根目录运行，import.meta.url 在其转换层下非 file 协议，故用 cwd。）
const WEB_DIR = resolve(process.cwd(), 'big-market-web');
beforeAll(() => {
  (0, eval)(readFileSync(resolve(WEB_DIR, 'config.js'), 'utf8'));
  (0, eval)(readFileSync(resolve(WEB_DIR, 'api-client.js'), 'utf8'));
});

describe('auth 会话存储（api-client.js）', () => {
  beforeEach(() => {
    sessionStorage.clear();
    localStorage.clear();
  });

  it('saveAuth 只写 sessionStorage；readAuth 读取时清除历史 localStorage 副本', () => {
    localStorage.setItem('lucky-draw-auth', '{"token":"legacy","userId":"old"}');

    globalThis.saveAuth('token-1', 'user-1');

    expect(JSON.parse(sessionStorage.getItem('lucky-draw-auth')))
      .toEqual({ token: 'token-1', userId: 'user-1' });
    // 旧版本曾把 token 持久化到 localStorage；readAuth 负责删除副本而非静默迁移。
    const auth = globalThis.readAuth();
    expect(auth).toEqual({ token: 'token-1', userId: 'user-1' });
    expect(localStorage.getItem('lucky-draw-auth')).toBeNull();
  });

  it('readAuth 无会话时返回空凭证而不是报错', () => {
    expect(globalThis.readAuth()).toEqual({ token: '', userId: '' });
  });

  it('clearAuth 同时清除两类存储', () => {
    globalThis.saveAuth('token-2', 'user-2');
    globalThis.clearAuth();
    expect(sessionStorage.getItem('lucky-draw-auth')).toBeNull();
    expect(localStorage.getItem('lucky-draw-auth')).toBeNull();
  });
});

describe('createChatRequestId（api-client.js）', () => {

  it('14 字节随机数的 URL-safe base64：19 位、无填充、字符集受限', () => {
    const id = globalThis.createChatRequestId();
    expect(id).toMatch(/^[A-Za-z0-9_-]{19}$/);
  });

  it('连续生成互不相同', () => {
    const ids = new Set(Array.from({ length: 50 }, () => globalThis.createChatRequestId()));
    expect(ids.size).toBe(50);
  });
});

describe('apiRequest 业务码处理（api-client.js）', () => {
  beforeEach(() => {
    sessionStorage.clear();
    globalThis.saveAuth('token-x', 'user-x');
  });

  it('业务码 0000 时透传响应体', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({
      ok: true,
      json: async () => ({ code: '0000', info: '成功', data: { value: 1 } }),
    })));
    await expect(globalThis.apiRequest('/demo', {}, {})).resolves.toEqual({
      code: '0000', info: '成功', data: { value: 1 },
    });
    vi.unstubAllGlobals();
  });

  it('业务码非 0000 时抛出带 code 的错误', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({
      ok: true,
      json: async () => ({ code: '0001', info: '余额不足' }),
    })));
    await expect(globalThis.apiRequest('/demo', {}, {})).rejects.toMatchObject({
      code: '0001', message: '余额不足',
    });
    vi.unstubAllGlobals();
  });

  it('HTTP 非 2xx 且响应含业务码时优先透出服务端提示', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({
      ok: false, status: 401, statusText: 'Unauthorized',
      json: async () => ({ code: '0009', info: '登录已失效' }),
    })));
    await expect(globalThis.apiRequest('/demo', {}, {})).rejects.toMatchObject({
      code: '0009', status: 401,
    });
    vi.unstubAllGlobals();
  });
});
