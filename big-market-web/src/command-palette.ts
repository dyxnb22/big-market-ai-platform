import { themeController } from "./theme-controller";

/**
 * 全局极客指令面板 (Command Palette - Cmd+K / Ctrl+K)
 *
 * 聚合全站页面路由、高频动作与快捷键无障碍穿梭。
 */

export interface PaletteCommand {
  id: string;
  category: "页面导航" | "快捷操作" | "系统与工具" | "外观与主题";
  title: string;
  subtitle: string;
  icon: string;
  keywords: string[];
  shortcut?: string;
  action: () => void;
}

declare global {
  function toast(msg: string): void;
}

export function initCommandPalette(): {
  open: () => void;
  close: () => void;
  toggle: () => void;
} {
  const dialog = document.getElementById("commandPalette") as HTMLDialogElement | null;
  const input = document.getElementById("paletteInput") as HTMLInputElement | null;
  const resultsContainer = document.getElementById("paletteResults");
  const triggerBtn = document.getElementById("cmdPaletteBtn");
  const closeKbd = document.getElementById("paletteCloseKbd");

  if (!dialog || !input || !resultsContainer) {
    return {
      open: () => {},
      close: () => {},
      toggle: () => {},
    };
  }

  let selectedIndex = 0;
  let currentFiltered: PaletteCommand[] = [];
  let previousActiveElement: HTMLElement | null = null;

  const commands: PaletteCommand[] = [
    // 页面导航
    {
      id: "nav-overview",
      category: "页面导航",
      title: "账户概览",
      subtitle: "查看可用额度、今日签到与活动看板",
      icon: "#icon-grid",
      keywords: ["概览", "主页", "home", "overview", "dashboard", "gailan"],
      shortcut: "G O",
      action: () => { location.hash = "overview"; },
    },
    {
      id: "nav-chat",
      category: "页面导航",
      title: "AI 智能对话",
      subtitle: "进入大模型对话工作岛并开始提问",
      icon: "#icon-chat",
      keywords: ["聊天", "对话", "ai", "chat", "ask", "gpt", "deepseek", "duihua"],
      shortcut: "G C",
      action: () => {
        location.hash = "chat";
        setTimeout(() => { document.getElementById("messageInput")?.focus(); }, 100);
      },
    },
    {
      id: "nav-activities",
      category: "页面导航",
      title: "活动与奖励",
      subtitle: "查看秋日积分活动与每日任务记录",
      icon: "#icon-gift",
      keywords: ["活动", "奖励", "签到", "task", "activity", "gift", "huodong"],
      shortcut: "G A",
      action: () => { location.hash = "activities"; },
    },
    {
      id: "nav-wallet",
      category: "页面导航",
      title: "钱包与流水",
      subtitle: "查看积分账户变动明细与抽奖次数兑换",
      icon: "#icon-wallet",
      keywords: ["钱包", "积分", "流水", "明细", "wallet", "credit", "qianbao"],
      shortcut: "G W",
      action: () => { location.hash = "wallet"; },
    },
    {
      id: "nav-usage",
      category: "页面导航",
      title: "使用账单",
      subtitle: "查看模型实际调用时间与扣费结算明细",
      icon: "#icon-bill",
      keywords: ["账单", "扣费", "消费", "bill", "usage", "zhangdan"],
      shortcut: "G U",
      action: () => { location.hash = "usage"; },
    },
    {
      id: "nav-settings",
      category: "页面导航",
      title: "账户设置",
      subtitle: "个人资料、登录状态与角色权限",
      icon: "#icon-user",
      keywords: ["设置", "账户", "资料", "settings", "user", "profile", "shezhi"],
      shortcut: "G S",
      action: () => { location.hash = "settings"; },
    },
    {
      id: "nav-platform",
      category: "页面导航",
      title: "模型、API 与社区",
      subtitle: "跳转至模型服务与独立审核管理后台",
      icon: "#icon-layers",
      keywords: ["平台", "模型", "社区", "api", "platform", "admin", "model"],
      action: () => { window.location.href = "./platform.html"; },
    },

    // 快捷操作
    {
      id: "action-lottery",
      category: "快捷操作",
      title: "启动幸运轮盘抽奖",
      subtitle: "呼出右侧轮盘抽屉，消耗机会抽取大奖",
      icon: "#icon-wheel",
      keywords: ["抽奖", "轮盘", "幸运", "draw", "wheel", "lottery", "choujiang"],
      shortcut: "⌘L",
      action: () => {
        const mBtn = document.getElementById("mOpenLotteryBtn");
        if (mBtn) mBtn.click();
      },
    },
    {
      id: "action-sign-in",
      category: "快捷操作",
      title: "一键每日签到",
      subtitle: "查询今日签到奖励并申请领取",
      icon: "#icon-sparkles",
      keywords: ["签到", "领积分", "sign", "signin", "checkin", "qiandao"],
      action: () => {
        const signBtn = (document.getElementById("ucSignInBtn") || document.getElementById("signInBtn")) as HTMLButtonElement | null;
        if (signBtn && !signBtn.disabled) {
          signBtn.click();
        } else {
          location.hash = "activities";
        }
      },
    },
    {
      id: "action-new-chat",
      category: "快捷操作",
      title: "新建 AI 对话",
      subtitle: "清空输入框并聚焦准备新一轮问答",
      icon: "#icon-send",
      keywords: ["新对话", "清空", "new", "chat", "clear", "xinduihua"],
      action: () => {
        location.hash = "chat";
        const newBtn = document.getElementById("newChatBtn");
        if (newBtn) newBtn.click();
        setTimeout(() => { document.getElementById("messageInput")?.focus(); }, 80);
      },
    },
    {
      id: "action-copy-id",
      category: "快捷操作",
      title: "复制用户 ID",
      subtitle: "快速复制当前用户的唯一标识至剪贴板",
      icon: "#icon-user",
      keywords: ["复制", "userid", "copy", "id", "fuzhi"],
      action: () => {
        const idEl = document.getElementById("accountUserId") || document.getElementById("userNameBadge");
        const text = idEl?.textContent?.trim() || "";
        if (text && navigator.clipboard) {
          navigator.clipboard.writeText(text).then(() => {
            if (typeof toast === "function") toast("已复制用户 ID: " + text);
          }).catch(() => {
            if (typeof toast === "function") toast("复制失败，请手动复制");
          });
        }
      },
    },

    // 系统与工具
    {
      id: "action-refresh",
      category: "系统与工具",
      title: "刷新当前数据",
      subtitle: "重新拉取当前视角的账户余额与活动状态",
      icon: "#icon-refresh",
      keywords: ["刷新", "重新加载", "reload", "refresh", "shuaxin"],
      shortcut: "⌘R",
      action: () => {
        document.dispatchEvent(new Event("console:refresh"));
      },
    },
    {
      id: "action-docs",
      category: "系统与工具",
      title: "查看模型文档与规范",
      subtitle: "查阅平台架构规范与服务拓扑说明",
      icon: "#icon-info",
      keywords: ["帮助", "文档", "docs", "help", "wendang"],
      action: () => { window.open("./platform.html#catalog", "_blank"); },
    },

    // 外观与主题
    {
      id: "theme-dark",
      category: "外观与主题",
      title: "外观：切换至黑曜石深色模式",
      subtitle: "切换高对比度 Obsidian 暗黑质感，夜间工作更沉浸",
      icon: "#icon-sparkles",
      keywords: ["深色", "暗色", "黑夜", "夜间", "dark", "heian", "shense"],
      action: () => {
        themeController.setMode("dark");
        if (typeof toast === "function") toast("已切换至黑曜石深色模式");
      },
    },
    {
      id: "theme-light",
      category: "外观与主题",
      title: "外观：切换至陶瓷白浅色模式",
      subtitle: "切换优雅清爽 Studio 浅白质感",
      icon: "#icon-sparkles",
      keywords: ["浅色", "白色", "亮色", "白天", "light", "baise", "qianse"],
      action: () => {
        themeController.setMode("light");
        if (typeof toast === "function") toast("已切换至陶瓷白浅色模式");
      },
    },
    {
      id: "theme-system",
      category: "外观与主题",
      title: "外观：跟随系统主题偏好",
      subtitle: "根据操作系统深浅色设置自动无缝同步切换",
      icon: "#icon-grid",
      keywords: ["系统", "跟随", "自动", "自适应", "system", "auto", "gensui"],
      action: () => {
        themeController.setMode("system");
        if (typeof toast === "function") toast("已设为跟随操作系统外观");
      },
    },
  ];

  function open(): void {
    if (dialog?.open) return;
    previousActiveElement = document.activeElement as HTMLElement | null;
    dialog?.showModal();
    if (input) {
      input.value = "";
      render("");
      input.focus();
    }
  }

  function close(): void {
    if (!dialog?.open) return;
    dialog.close();
    if (previousActiveElement && typeof previousActiveElement.focus === "function") {
      previousActiveElement.focus();
    }
  }

  function toggle(): void {
    if (dialog?.open) close();
    else open();
  }

  function filterCommands(query: string): PaletteCommand[] {
    const q = query.trim().toLowerCase();
    if (!q) return commands;
    return commands.filter((cmd) => {
      if (cmd.title.toLowerCase().includes(q)) return true;
      if (cmd.subtitle.toLowerCase().includes(q)) return true;
      if (cmd.category.toLowerCase().includes(q)) return true;
      return cmd.keywords.some((k) => k.toLowerCase().includes(q));
    });
  }

  function render(query: string): void {
    currentFiltered = filterCommands(query);
    selectedIndex = Math.min(selectedIndex, Math.max(0, currentFiltered.length - 1));

    if (!resultsContainer) return;
    resultsContainer.replaceChildren();

    if (currentFiltered.length === 0) {
      const emptyBox = document.createElement("div");
      emptyBox.className = "palette-empty";
      emptyBox.textContent = "未找到匹配的命令或页面，换个关键词试试";
      resultsContainer.appendChild(emptyBox);
      return;
    }

    let lastCategory = "";
    currentFiltered.forEach((cmd, idx) => {
      if (cmd.category !== lastCategory) {
        lastCategory = cmd.category;
        const catHeader = document.createElement("div");
        catHeader.className = "palette-group-label";
        catHeader.textContent = lastCategory;
        resultsContainer.appendChild(catHeader);
      }

      const item = document.createElement("div");
      item.className = "palette-item" + (idx === selectedIndex ? " selected" : "");
      item.setAttribute("role", "option");
      item.setAttribute("aria-selected", String(idx === selectedIndex));
      item.id = "palette-item-" + cmd.id;

      const left = document.createElement("div");
      left.className = "palette-item-left";

      const iconBox = document.createElement("div");
      iconBox.className = "palette-item-icon";
      iconBox.innerHTML = '<svg class="ui-icon" aria-hidden="true"><use href="' + cmd.icon + '"/></svg>';

      const textWrap = document.createElement("div");
      textWrap.className = "palette-item-text";

      const title = document.createElement("div");
      title.className = "palette-item-title";
      title.textContent = cmd.title;

      const sub = document.createElement("div");
      sub.className = "palette-item-sub";
      sub.textContent = cmd.subtitle;

      textWrap.append(title, sub);
      left.append(iconBox, textWrap);
      item.appendChild(left);

      if (cmd.shortcut) {
        const shortcut = document.createElement("kbd");
        shortcut.className = "palette-item-shortcut";
        shortcut.textContent = cmd.shortcut;
        item.appendChild(shortcut);
      }

      item.onclick = () => {
        execute(idx);
      };

      item.onmouseenter = () => {
        selectedIndex = idx;
        updateSelection();
      };

      resultsContainer.appendChild(item);
    });

    scrollSelectedIntoView();
  }

  function updateSelection(): void {
    if (!resultsContainer) return;
    const items = resultsContainer.querySelectorAll(".palette-item");
    items.forEach((el, idx) => {
      if (idx === selectedIndex) {
        el.classList.add("selected");
        el.setAttribute("aria-selected", "true");
      } else {
        el.classList.remove("selected");
        el.setAttribute("aria-selected", "false");
      }
    });
  }

  function scrollSelectedIntoView(): void {
    if (!resultsContainer) return;
    const selected = resultsContainer.querySelector(".palette-item.selected") as HTMLElement | null;
    if (selected) {
      selected.scrollIntoView({ block: "nearest" });
    }
  }

  function execute(idx: number): void {
    const cmd = currentFiltered[idx];
    if (cmd) {
      close();
      cmd.action();
    }
  }

  // 事件监听
  input.addEventListener("input", () => {
    selectedIndex = 0;
    render(input.value);
  });

  input.addEventListener("keydown", (e: KeyboardEvent) => {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      if (currentFiltered.length > 0) {
        selectedIndex = (selectedIndex + 1) % currentFiltered.length;
        updateSelection();
        scrollSelectedIntoView();
      }
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      if (currentFiltered.length > 0) {
        selectedIndex = (selectedIndex - 1 + currentFiltered.length) % currentFiltered.length;
        updateSelection();
        scrollSelectedIntoView();
      }
    } else if (e.key === "Enter") {
      e.preventDefault();
      execute(selectedIndex);
    } else if (e.key === "Escape") {
      e.preventDefault();
      close();
    }
  });

  // 全局快捷键 Cmd+K / Ctrl+K
  window.addEventListener("keydown", (e: KeyboardEvent) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
      e.preventDefault();
      toggle();
    }
  });

  // 点击外部关闭
  dialog.addEventListener("click", (e: MouseEvent) => {
    if (e.target === dialog) {
      const rect = dialog.getBoundingClientRect();
      if (
        e.clientX < rect.left ||
        e.clientX > rect.right ||
        e.clientY < rect.top ||
        e.clientY > rect.bottom
      ) {
        close();
      }
    }
  });

  triggerBtn?.addEventListener("click", () => { open(); });
  closeKbd?.addEventListener("click", () => { close(); });

  return { open, close, toggle };
}

// 自动挂载
if (typeof document !== "undefined") {
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => { initCommandPalette(); });
  } else {
    initCommandPalette();
  }
}
