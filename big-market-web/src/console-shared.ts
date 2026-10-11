/**
 * 控制台页共享纯函数（app.js 渐进 TS 化的第一步）。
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

declare global {
  interface Window {
    ConsoleShared: {
      AWARD_STATE_LABEL: Record<string, string>;
      formatTime: typeof formatTime;
      isRandomCreditAward: typeof isRandomCreditAward;
    };
  }
}

window.ConsoleShared = { AWARD_STATE_LABEL, formatTime, isRandomCreditAward };
