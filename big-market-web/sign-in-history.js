/** 随机签到领取记录；跨日继续时只接续已接受的原操作。 */
window.SignInHistory = (function() {
  var STATES = { prepared: "等待预算", dispatching: "派发待确认", delivered: "已到账", declined: "未授予" };
  function node(tag, className, value) {
    var el = document.createElement(tag);
    el.className = className || "";
    if (value !== undefined) el.textContent = value;
    return el;
  }
  function mount(container, onChanged) {
    if (!container) return { refresh: function() {} };
    var list = node("div", "sign-history-items");
    var controls = node("div", "usage-bill-controls");
    var refreshBtn = node("button", "action-btn", "刷新签到记录");
    var moreBtn = node("button", "action-btn", "更早记录");
    refreshBtn.type = moreBtn.type = "button";
    moreBtn.hidden = true;
    controls.append(refreshBtn, moreBtn);
    container.replaceChildren(list, controls);
    var cursor = null;
    var generation = 0;
    var loading = false;
    function item(record) {
      var card = node("div", "history-item");
      var day = String(record.signDate || "");
      var title = node("strong", "", day.length === 8 ? day.slice(0, 4) + "-" + day.slice(4, 6) + "-" + day.slice(6) : day);
      var state = node("span", "history-state", STATES[record.rewardState] || "待确认");
      state.classList.add(record.rewardState === "delivered" ? "state-done" : "state-pending");
      title.appendChild(state);
      card.appendChild(title);
      card.appendChild(node("p", "reward-task-message", "本日确定 " + record.rewardCredit + " 积分 · " +
        (record.grantedCredit === null || record.grantedCredit === undefined ? "到账待确认" : "确认到账 " + record.grantedCredit + " 积分")));
      if (record.canClaim) {
        var btn = node("button", "action-btn", "继续确认原操作");
        btn.type = "button";
        btn.onclick = function() {
          btn.disabled = true;
          apiRequest("/rewards/sign-in/" + encodeURIComponent(day) + "/continue", { method: "POST", body: "{}" })
            .then(function(r) {
              toast((r.data && r.data.message) || "原操作已接续，请稍后查询");
              if (onChanged) onChanged();
              load(true);
            }).catch(function(e) { toast(e.message || "原操作结果尚未确认"); })
            .finally(function() { btn.disabled = false; });
        };
        card.appendChild(btn);
      }
      return card;
    }
    function load(reset) {
      if (loading && !reset) return;
      var current = ++generation;
      loading = true;
      refreshBtn.disabled = moreBtn.disabled = true;
      if (reset) { cursor = null; list.replaceChildren(node("p", "history-empty", "正在查询签到记录…")); }
      return apiRequest("/rewards/sign-in/history" + (cursor ? "?beforeDay=" + encodeURIComponent(cursor) : ""))
        .then(function(r) {
          if (current !== generation) return;
          var page = r.data || {};
          if (reset) list.replaceChildren();
          (page.items || []).forEach(function(record) { list.appendChild(item(record)); });
          if (reset && !(page.items || []).length) list.appendChild(node("p", "history-empty", "暂无随机积分签到记录"));
          cursor = page.nextDay;
          moreBtn.hidden = !cursor;
        }).catch(function(e) {
          if (current !== generation) return;
          if (reset) list.replaceChildren(node("p", "history-empty", e.message || "签到记录暂时无法查询"));
          else toast(e.message || "记录暂时无法查询");
        }).finally(function() {
          if (current !== generation) return;
          loading = false;
          refreshBtn.disabled = moreBtn.disabled = false;
        });
    }
    refreshBtn.onclick = function() { load(true); };
    moreBtn.onclick = function() { load(false); };
    return { refresh: function() { load(true); } };
  }
  return { mount: mount };
})();
