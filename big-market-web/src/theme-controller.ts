import { eventBus } from "./event-bus";

export type ThemeMode = "system" | "light" | "dark";

const STORAGE_KEY = "bigmarket_color_theme";

/**
 * 苹果/Linear 级黑曜石深色模式与主题自适应控制器
 * 严格支持 'system' (跟随操作系统)、'light' (陶瓷浅色)、'dark' (黑曜石深色)
 */
export class ThemeController {
  private currentMode: ThemeMode = "system";
  private mediaQuery: MediaQueryList | null = null;

  constructor() {
    this.init();
  }

  private init(): void {
    if (typeof window === "undefined") return;

    this.mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
    const saved = localStorage.getItem(STORAGE_KEY) as ThemeMode | null;
    if (saved === "light" || saved === "dark" || saved === "system") {
      this.currentMode = saved;
    }

    this.applyTheme();

    if (this.mediaQuery) {
      this.mediaQuery.addEventListener("change", () => {
        if (this.currentMode === "system") {
          this.applyTheme();
        }
      });
    }

    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", () => this.bindControls());
    } else {
      this.bindControls();
    }
  }

  public getResolvedTheme(): "dark" | "light" {
    if (this.currentMode === "system") {
      return this.mediaQuery && this.mediaQuery.matches ? "dark" : "light";
    }
    return this.currentMode;
  }

  public getMode(): ThemeMode {
    return this.currentMode;
  }

  public setMode(mode: ThemeMode): void {
    this.currentMode = mode;
    try {
      localStorage.setItem(STORAGE_KEY, mode);
    } catch {
      // 容错处理私有浏览模式
    }
    this.applyTheme();
    this.updateControlsUI();
    eventBus.emit("theme:changed" as any, { mode, resolved: this.getResolvedTheme() });
  }

  private applyTheme(): void {
    const resolved = this.getResolvedTheme();
    const root = document.documentElement;
    const body = document.body;

    root.setAttribute("data-theme", resolved);
    if (body) {
      body.setAttribute("data-theme", resolved);
      body.style.colorScheme = resolved;
    }
    root.style.colorScheme = resolved;
  }

  public updateControlsUI(): void {
    const buttons = document.querySelectorAll<HTMLButtonElement>("[data-theme-btn]");
    buttons.forEach((btn) => {
      const targetMode = btn.dataset.themeBtn;
      const isSelected = targetMode === this.currentMode;
      btn.classList.toggle("active", isSelected);
      btn.setAttribute("aria-pressed", isSelected ? "true" : "false");
    });
  }

  public bindControls(): void {
    const buttons = document.querySelectorAll<HTMLButtonElement>("[data-theme-btn]");
    buttons.forEach((btn) => {
      btn.onclick = () => {
        const mode = btn.dataset.themeBtn as ThemeMode;
        if (mode === "system" || mode === "light" || mode === "dark") {
          this.setMode(mode);
        }
      };
    });
    this.updateControlsUI();
  }
}

export const themeController = new ThemeController();

declare global {
  interface Window {
    ThemeControllerInstance: ThemeController;
  }
}

if (typeof window !== "undefined") {
  window.ThemeControllerInstance = themeController;
}
