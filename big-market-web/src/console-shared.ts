/**
 * 控制台页共享纯函数（app.js 渐进 TS 化）。
 *
 * app.js 是无模块系统的页面控制器；这里以 window.ConsoleShared 桥接，
 * 使纯函数可被 TypeScript 检查并单测，后续区块按此模式逐步迁入。
 */
export const AWARD_STATE_LABEL: Record<string, string> = {
  create: "发放中",
  completed: "发放已接管",
  complete: "发放已接管",
  fail: "发放失败",
};

export function formatTime(ts: number | string | null | undefined): string {
  if (ts == null) return "时间待确认";
  const date = new Date(ts);
  return isNaN(date.getTime()) ? "时间待确认" : date.toLocaleString();
}

export function isRandomCreditAward(title: string | null | undefined): boolean {
  return !!title && String(title).indexOf("随机积分") >= 0;
}

/** 指标位是否仍是占位文案（"--"、空、"加载中"），决定是否可无痕覆写。 */
export function isMetricPlaceholder(text: string | null | undefined): boolean {
  if (text == null) return true;
  const t = String(text).trim();
  return t === "" || t === "-" || t === "—" || t === "加载中" || t === "加载中...";
}

/** 将同一文案镜像到页面所有匹配选择器的元素（响应式布局的多副本节点）。 */
export function mirror(selector: string, value: string): void {
  document.querySelectorAll(selector).forEach((el) => { (el as HTMLElement).textContent = value; });
}

export function readJson<T>(key: string, fallback: T): T {
  try {
    const v = localStorage.getItem(key);
    return v ? (JSON.parse(v) as T) : fallback;
  } catch {
    return fallback;
  }
}

export function chatKeyFor(userId: string | null | undefined): string {
  return "lucky-draw-chats-" + (userId || "anon");
}

export interface ChatConversation {
  id: string;
  title: string;
  messages: unknown[];
}

export interface ChatState {
  activeId: string;
  conversations: ChatConversation[];
}

export function defaultChats(): ChatState {
  const id = crypto.randomUUID();
  return { activeId: id, conversations: [{ id, title: "新的对话", messages: [] }] };
}

declare global {
  interface Window {
    ConsoleShared: {
      AWARD_STATE_LABEL: Record<string, string>;
      formatTime: typeof formatTime;
      isRandomCreditAward: typeof isRandomCreditAward;
      isMetricPlaceholder: typeof isMetricPlaceholder;
      mirror: typeof mirror;
      readJson: typeof readJson;
      chatKeyFor: typeof chatKeyFor;
      defaultChats: typeof defaultChats;
    };
  }
}

window.ConsoleShared = {
  AWARD_STATE_LABEL, formatTime, isRandomCreditAward,
  isMetricPlaceholder, mirror, readJson, chatKeyFor, defaultChats,
};
