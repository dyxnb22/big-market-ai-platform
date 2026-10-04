/** 奖励任务：参与事实、领取状态和积分数额均由服务端确定。 */
window.RewardTasks = (function() {
  var STATES = {
    unavailable: "尚未开放", paused: "领取暂停", incomplete: "待完成",
    available: "可领取", prepared: "已申请", dispatching: "派发待确认",
    delivered: "已到账", declined: "本次未发放"
  };

  function node(tag, className, value) {
    var el = document.createElement(tag);
    el.className = className || "";
    if (value !== undefined) el.textContent = value;
    return el;
  }

  function mount(container, options) {
    if (!container) return { refresh: function() {} };
    options = options || {};
    var generation = 0;
    var submitting = false;
    var timer = null;
    var lastDelivered = null;
    var list = node("div", "reward-task-items");
    var refreshBtn = node("button", "action-btn", "刷新任务");
    refreshBtn.type = "button";
    container.replaceChildren(list, refreshBtn);

    function render(task) {
      var card = node("div", "history-item reward-task-card");
      var title = node("strong", "", task.title || "首次参与抽奖");
      var state = node("span", "history-state", STATES[task.state] || "待确认");
      state.classList.add(task.state === "delivered" ? "state-done" : "state-pending");
      title.appendChild(state);
      card.appendChild(title);
      if (task.rewardCredit !== null && task.rewardCredit !== undefined)
        card.appendChild(node("div", "reward-task-amount", "+" + task.rewardCredit + " 积分 · 每人一次"));
      if (Number.isSafeInteger(task.progressCount) && Number.isSafeInteger(task.progressTarget)
          && task.progressCount >= 0 && task.progressTarget > 0 && task.progressCount <= task.progressTarget) {
        card.appendChild(node("p", "reward-task-progress", "任务进度 " + task.progressCount + " / " + task.progressTarget
          + (task.progressState === "achieved" ? " · 已达成" : " · 待完成")));
      }
      card.appendChild(node("p", "reward-task-message", task.message || "请稍后刷新查询领取状态"));
      if (task.canClaim || task.canRetry) {
        var label = task.state === "available" ? "申请领取"
          : task.canRetry ? "重新申请" : "继续确认原操作";
        var claimBtn = node("button", "action-btn primary", label);
        claimBtn.type = "button";
        claimBtn.disabled = submitting;
        claimBtn.onclick = claim;
        card.appendChild(claimBtn);
      }
      if (task.state === "delivered" && task.claimId !== lastDelivered) {
        lastDelivered = task.claimId;
        if (options.onDelivered) options.onDelivered();
      }
      list.replaceChildren(card);
    }

    function load(pollsLeft) {
      clearTimeout(timer);
      var current = ++generation;
      refreshBtn.disabled = true;
      return apiRequest("/rewards/first-draw").then(function(r) {
        if (current !== generation) return;
        var task = r.data || {};
        render(task);
        if (task.state === "dispatching" && pollsLeft > 0 && (!options.isVisible || options.isVisible())) {
          timer = setTimeout(function() { load(pollsLeft - 1); }, 2000);
        }
      }).catch(function(e) {
        if (current === generation) list.replaceChildren(node("p", "history-empty", e.message || "任务暂时无法查询"));
      }).finally(function() { if (current === generation) refreshBtn.disabled = false; });
    }

    function claim() {
      if (submitting) return;
      clearTimeout(timer);
      generation++;
      submitting = true;
      refreshBtn.disabled = true;
      list.querySelectorAll("button").forEach(function(btn) { btn.disabled = true; });
      apiRequest("/rewards/first-draw/claim", { method: "POST", body: "{}" })
        .then(function(r) {
          render(r.data || {});
          toast((r.data && r.data.message) || "领取申请已保存，请稍后查看到账状态");
        }).catch(function(e) {
          toast(e.message || "领取结果待确认，请刷新查询");
        }).finally(function() {
          submitting = false;
          load(12);
        });
    }

    refreshBtn.onclick = function() { if (!submitting) load(0); };
    return { refresh: function() { if (!submitting) load(0); } };
  }

  return { mount: mount };
})();
