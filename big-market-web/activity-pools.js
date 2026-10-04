/** Limited activities use server prize snapshots and retain request IDs after uncertain replies. */
window.ActivityPools = (function() {
  function node(tag, cls, text) {
    var el = document.createElement(tag); el.className = cls || "";
    if (text !== undefined) el.textContent = text;
    return el;
  }
  function mount(container, options) {
    if (!container) return { refresh: function() {} };
    options = options || {};
    var list = node("div", "activity-pool-items"), history = node("div", "activity-pool-history");
    var refresh = node("button", "action-btn", "刷新活动与参与记录"); refresh.type = "button";
    container.replaceChildren(list, history, refresh);
    var loading = false, generation = 0;
    function key(pool, kind) { return "pool:" + readAuth().userId + ":" + pool.activityId + ":" + kind; }
    function requestId(pool, kind) {
      var value = sessionStorage.getItem(key(pool, kind));
      if (!value) { value = createChatRequestId(); sessionStorage.setItem(key(pool, kind), value); }
      return value;
    }
    function button(label, run, parent, disabled) {
      var b = node("button", "action-btn", label); b.type = "button"; b.disabled = !!disabled;
      b.onclick = function() {
        if (loading) return;
        loading = true; b.disabled = true; refresh.disabled = true;
        Promise.resolve().then(run).catch(function(e) { toast(e.message || "原操作结果待确认，请刷新查询"); })
          .finally(function() { loading = false; load(); if (options.onChange) options.onChange(); });
      };
      parent.appendChild(b);
    }
    function renderPools(pools) {
      list.replaceChildren();
      if (!pools.length) list.appendChild(node("p", "history-empty", "当前暂无开放的限时活动"));
      pools.forEach(function(pool) {
        var card = node("div", "history-item activity-pool-card");
        card.appendChild(node("strong", "", pool.title));
        card.appendChild(node("p", "reward-task-message", pool.description));
        var opened = pool.state === "PUBLISHED" && Date.now() >= new Date(pool.opensAt).getTime() && Date.now() < new Date(pool.closesAt).getTime();
        card.appendChild(node("p", "reward-task-message", pool.state === "PAUSED" ? "新参与已暂停，原订单仍可确认"
          : new Date(pool.opensAt).toLocaleString("zh-CN") + " — " + new Date(pool.closesAt).toLocaleString("zh-CN")));
        card.appendChild(node("p", "reward-task-message", "每人最多 " + pool.perUserLimit + " 次，每日最多 " + pool.perDayLimit + " 次"));
        var prizes = node("ul", "pool-prizes");
        (pool.prizes || []).forEach(function(p) {
          prizes.appendChild(node("li", "", p.title + " · " + p.minimumCredit + "–" + p.maximumCredit + " 积分 · "
            + (Number(p.probability) * 100).toFixed(2) + "% · 剩余名额 " + Math.max(0, p.stock - p.allocated)));
        });
        card.appendChild(prizes);
        card.appendChild(node("p", "drawer-hint", "使用本活动的抽奖次数；兑换消耗 " + pool.entryCredit + " 积分。请在参与窗口内使用，结束后未用次数不可参与。"));
        button("兑换本活动 1 次机会", function() {
          var id = requestId(pool, "exchange");
          return apiRequest("/raffle/activity/credit_pay_exchange_sku_by_token", { method: "POST", body: JSON.stringify({sku: pool.sku, requestId: id}) })
            .then(function() { sessionStorage.removeItem(key(pool, "exchange")); toast("兑换已确认，可参加本活动"); });
        }, card, !opened);
        button(sessionStorage.getItem(key(pool, "draw")) ? "继续原抽奖请求" : "参与限时抽奖", function() {
          return apiRequest("/raffle/activity/draw_by_token", { method: "POST", body: JSON.stringify({activityId: pool.activityId, requestId: requestId(pool, "draw")}) })
            .then(function(r) {
              sessionStorage.removeItem(key(pool, "draw"));
              toast((r.data.awardTitle || "已中奖") + "，确定 " + r.data.rewardCredit + " 积分；请查询到账状态");
            });
        }, card, !opened && !sessionStorage.getItem(key(pool, "draw")));
        list.appendChild(card);
      });
    }
    function renderHistory(items) {
      history.replaceChildren(node("h4", "", "我的活动参与"));
      if (!items.length) history.appendChild(node("p", "history-empty", "暂无参与记录"));
      items.forEach(function(item) {
        if (item.rewardCredit != null || item.state === "FAILED" || item.state === "DECLINED") {
          var pendingKey = key(item, "draw");
          if (sessionStorage.getItem(pendingKey) === item.requestId) sessionStorage.removeItem(pendingKey);
        }
        var row = node("div", "history-item activity-pool-card");
        row.appendChild(node("strong", "", item.title));
        row.appendChild(node("p", "reward-task-message", item.message));
        if (item.rewardCredit != null) row.appendChild(node("p", "", (item.awardTitle || "中奖积分") + " · " + item.rewardCredit + " 积分"));
        if (item.creditOrderId) row.appendChild(node("small", "", "到账流水 " + item.creditOrderId));
        if (!["DELIVERED", "DECLINED", "FAILED"].includes(item.state)) {
          button("继续确认原订单", function() {
            return apiRequest("/rewards/activities/orders/" + encodeURIComponent(item.orderId) + "/continue", {method: "POST", body: "{}"})
              .then(function(r) { toast(r.data.message); });
          }, row, false);
        }
        history.appendChild(row);
      });
    }
    function load() {
      if (loading) return;
      loading = true; refresh.disabled = true;
      var current = ++generation;
      return Promise.all([apiRequest("/rewards/activities"), apiRequest("/rewards/activities/history").catch(function(e) {
        if (e.code === "0002" && e.message === "活动奖池与奖励存储尚未启用") return { unavailable: e.message };
        throw e;
      })]).then(function(results) {
        if (current !== generation) return;
        renderPools(results[0].data || []);
        if (results[1].unavailable) {
          history.replaceChildren(node("h4", "", "我的活动参与"), node("p", "history-empty", results[1].unavailable));
        } else renderHistory(results[1].data || []);
      }).catch(function(e) { if (current === generation) list.replaceChildren(node("p", "history-empty", e.message)); })
        .finally(function() { if (current === generation) { loading = false; refresh.disabled = false; } });
    }
    refresh.onclick = load;
    return {refresh: load};
  }
  return {mount: mount};
})();
