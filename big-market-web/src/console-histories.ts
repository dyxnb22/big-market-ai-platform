/**
 * 控制台页历史记录模块（app.js 渐进 TS 化）。
 *
 * 抽奖记录与积分流水的渲染：服务端分片数据经 gateway 查询，代数计数器
 * 防止慢响应覆盖新请求的结果（先发后至保护）。
 */
export interface HistoriesDeps {
  drawHistoryList: HTMLElement;
  creditLedgerList: HTMLElement;
  /** app.js 的统一请求封装（带鉴权与业务码错误处理）。 */
  postJson: (path: string, extra?: unknown) => Promise<{ data?: unknown[] }>;
  esc: (value: unknown) => string;
}

export function mountHistories(deps: HistoriesDeps): {
  renderDrawHistory: () => void;
  renderCreditLedger: () => void;
} {
  const { drawHistoryList, creditLedgerList, postJson, esc } = deps;
  const shared = () => window.ConsoleShared;
  let drawGeneration = 0;
  let ledgerGeneration = 0;

  function renderDrawHistory(): void {
    if (!drawHistoryList) return;
    const generation = ++drawGeneration;
    drawHistoryList.innerHTML = '<p class="history-empty">正在查询抽奖记录…</p>';
    postJson("/raffle/activity/query_user_award_record_by_token").then((r) => {
      if (generation !== drawGeneration) return;
      const list = (r.data || []) as Record<string, unknown>[];
      drawHistoryList.innerHTML = list.length
        ? list.map((item) => {
            const stateKey = String(item.awardState || "").toLowerCase();
            const stateLabel = shared().AWARD_STATE_LABEL[stateKey] || "状态待确认";
            const stateClass = stateKey === "fail" ? "state-fail" : "state-pending";
            return '<div class="history-item"><strong>' + esc(item.awardTitle || "奖品") +
              (stateLabel ? ' <span class="history-state ' + stateClass + '">' + esc(stateLabel) + '</span>' : '') +
              '</strong><span>' + esc(shared().formatTime(item.awardTime as number | null)) + '</span></div>';
          }).join("")
        : '<p class="history-empty">暂无记录</p>';
    }).catch(() => {
      if (generation !== drawGeneration) return;
      drawHistoryList.innerHTML = '<p class="history-empty">加载失败，请稍后重试</p>';
    });
  }

  function renderCreditLedger(): void {
    if (!creditLedgerList) return;
    const generation = ++ledgerGeneration;
    creditLedgerList.innerHTML = '<p class="history-empty">正在查询账户流水…</p>';
    postJson("/raffle/activity/query_user_credit_order_by_token").then((r) => {
      if (generation !== ledgerGeneration) return;
      const list = (r.data || []) as Record<string, unknown>[];
      const rows = list.map((item) => {
        const reverse = item.tradeType === "reverse";
        const knownDirection = reverse || item.tradeType === "forward";
        const knownAmount = item.tradeAmount !== null && item.tradeAmount !== undefined && Number.isFinite(Number(item.tradeAmount));
        const amount = knownDirection && knownAmount ? (reverse ? "-" : "+") + Math.abs(Number(item.tradeAmount)) + " 积分" : "待确认";
        return '<tr class="history-item"><td><span class="table-primary">' + esc(item.tradeName || "积分变动") +
          '</span><span class="table-secondary">' + esc(item.orderId || "订单号待确认") + '</span></td><td>' +
          (knownDirection ? (reverse ? "支出" : "收入") : "方向待确认") + '</td><td class="numeric ' +
          (knownDirection && knownAmount ? (reverse ? "ledger-out" : "ledger-in") : "") + '">' + esc(amount) +
          '</td><td>' + esc(shared().formatTime(item.createTime as number | null)) + '</td></tr>';
      }).join("");
      creditLedgerList.innerHTML = '<div class="data-table-wrap" role="region" aria-label="积分流水表，可横向滚动" tabindex="0"><table class="data-table ledger-table"><thead><tr><th scope="col">交易与订单</th><th scope="col">方向</th><th scope="col">积分变动</th><th scope="col">时间</th></tr></thead><tbody>' +
        (rows || '<tr><td colspan="4" class="table-empty">暂无积分流水，参与活动后可在这里查看记录。</td></tr>') + '</tbody></table></div>';
    }).catch(() => {
      if (generation !== ledgerGeneration) return;
      creditLedgerList.innerHTML = '<p class="history-empty">加载失败，请稍后重试</p>';
    });
  }

  return { renderDrawHistory, renderCreditLedger };
}

declare global {
  interface Window {
    ConsoleHistories: {
      mountHistories: typeof mountHistories;
    };
  }
}

window.ConsoleHistories = { mountHistories };
