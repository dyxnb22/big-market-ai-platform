/**
 * 控制台页健康检查模块（app.js 渐进 TS 化）。
 *
 * 职责：经 gateway 轮询 actuator/health，维护连接状态圆点。
 * 优先级规则：只有当前文本仍是默认状态（已连接/未连接/连接中）时才更新——
 * loadCampaign 写入的业务错误提示（如"加载积分失败"）优先级更高，不允许被覆盖。
 *
 * app.js 通过 window.ConsoleOps 桥接调用。
 */
export interface HealthCheckDeps {
  apiBase: string;
  statusDot: HTMLElement;
  statusText: HTMLElement;
}

const DEFAULT_STATUSES = ["已连接", "未连接", "连接中"];

export function mountHealthCheck(deps: HealthCheckDeps): { run: () => void } {
  const { apiBase, statusDot, statusText } = deps;

  function apply(up: boolean): void {
    const cur = statusText.textContent || "";
    if (DEFAULT_STATUSES.indexOf(cur) < 0) return;
    statusDot.className = "status-dot" + (up ? " online" : "");
    statusText.textContent = up ? "已连接" : "未连接";
  }

  function run(): void {
    fetch(apiBase.replace(/\/api\/v1\/?$/, "") + "/actuator/health")
      .then((r) => r.json())
      .then((data) => apply(data.status === "UP"))
      .catch(() => apply(false));
  }

  return { run };
}

declare global {
  interface Window {
    ConsoleOps: {
      mountHealthCheck: typeof mountHealthCheck;
    };
  }
}

window.ConsoleOps = { mountHealthCheck };
