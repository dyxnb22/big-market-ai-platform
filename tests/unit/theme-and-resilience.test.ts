import { describe, it, expect, beforeEach, vi } from "vitest";
import { ThemeController } from "../../big-market-web/src/theme-controller";
import { NetworkResilience } from "../../big-market-web/src/network-resilience";
import { eventBus } from "../../big-market-web/src/event-bus";

describe("主题控制器 (ThemeController)", () => {
  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute("data-theme");
  });

  it("应默认支持设置模式并持久化至 localStorage", () => {
    const controller = new ThemeController();
    controller.setMode("dark");
    expect(localStorage.getItem("bigmarket_color_theme")).toBe("dark");
    expect(document.documentElement.getAttribute("data-theme")).toBe("dark");
    expect(controller.getMode()).toBe("dark");

    controller.setMode("light");
    expect(localStorage.getItem("bigmarket_color_theme")).toBe("light");
    expect(document.documentElement.getAttribute("data-theme")).toBe("light");
    expect(controller.getMode()).toBe("light");
  });

  it("切换模式时应触发 theme:changed 事件", () => {
    const controller = new ThemeController();
    const fn = vi.fn();
    eventBus.on("theme:changed" as any, fn);

    controller.setMode("dark");
    expect(fn).toHaveBeenCalledWith(expect.objectContaining({ mode: "dark", resolved: "dark" }));
  });
});

describe("网络韧性指示器 (NetworkResilience)", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  it("触发离线时应切换为离线态并派发 network:change 事件", () => {
    const resilience = new NetworkResilience();
    const fn = vi.fn();
    eventBus.on("network:change" as any, fn);

    resilience.handleOffline();
    const pill = document.getElementById("networkStatusPill");
    expect(pill).not.toBeNull();
    expect(pill?.classList.contains("offline")).toBe(true);
    expect(pill?.classList.contains("hidden")).toBe(false);
    expect(pill?.textContent).toContain("网络连接已断开");
    expect(fn).toHaveBeenCalledWith({ online: false });
  });

  it("触发网络恢复时应切换为上线态并在 2.5 秒后自动淡出", () => {
    const resilience = new NetworkResilience();
    const fn = vi.fn();
    eventBus.on("network:change" as any, fn);

    resilience.handleOnline();
    const pill = document.getElementById("networkStatusPill");
    expect(pill?.classList.contains("online")).toBe(true);
    expect(pill?.textContent).toContain("网络连接已恢复");
    expect(fn).toHaveBeenCalledWith({ online: true });

    vi.advanceTimersByTime(2500);
    expect(pill?.classList.contains("hidden")).toBe(true);
  });
});
