import { eventBus } from "./event-bus";

/**
 * 全站网络韧性监控与微胶囊指示器
 * 监听浏览器的 online/offline 状态，提供离线琥珀色警示与上线青翠恢复反馈。
 */
export class NetworkResilience {
  private pillEl: HTMLElement | null = null;
  private hideTimer: number | null = null;

  constructor() {
    this.init();
  }

  private init(): void {
    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", () => this.setup());
    } else {
      this.setup();
    }
  }

  private setup(): void {
    let el = document.getElementById("networkStatusPill");
    if (!el) {
      el = document.createElement("div");
      el.id = "networkStatusPill";
      el.className = "network-status-pill hidden";
      el.setAttribute("role", "status");
      el.setAttribute("aria-live", "assertive");
      document.body.appendChild(el);
    }
    this.pillEl = el;

    window.addEventListener("online", () => this.handleOnline());
    window.addEventListener("offline", () => this.handleOffline());

    if (!navigator.onLine) {
      this.handleOffline();
    }
  }

  public handleOffline(): void {
    if (this.hideTimer) {
      clearTimeout(this.hideTimer);
      this.hideTimer = null;
    }
    if (!this.pillEl) return;
    this.pillEl.className = "network-status-pill offline";
    this.pillEl.innerHTML = '<span class="pill-indicator-dot"></span><span>网络连接已断开，请检查网络</span>';
    this.pillEl.removeAttribute("hidden");
    this.pillEl.classList.remove("hidden");
    eventBus.emit("network:change", { online: false });
  }

  public handleOnline(): void {
    if (this.hideTimer) {
      clearTimeout(this.hideTimer);
      this.hideTimer = null;
    }
    if (!this.pillEl) return;
    this.pillEl.className = "network-status-pill online";
    this.pillEl.innerHTML = '<span class="pill-indicator-dot"></span><span>网络连接已恢复</span>';
    eventBus.emit("network:change", { online: true });

    this.hideTimer = window.setTimeout(() => {
      if (this.pillEl) {
        this.pillEl.classList.add("hidden");
      }
    }, 2500);
  }

  public isOnline(): boolean {
    return typeof navigator !== "undefined" ? navigator.onLine : true;
  }
}

export const networkResilience = new NetworkResilience();

declare global {
  interface Window {
    NetworkResilienceInstance: NetworkResilience;
  }
}

if (typeof window !== "undefined") {
  window.NetworkResilienceInstance = networkResilience;
}
