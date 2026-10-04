/** Owner publication contract, protected by the existing operations authentication. */
(function() {
  var list = document.getElementById("poolAdminList");
  var form = document.getElementById("poolDraftForm");
  if (!list || !form) return;
  var editor = document.getElementById("poolDraftJson");
  var status = document.getElementById("poolDraftStatus");
  var busy = false;
  function load() {
    return safeRequest("/raffle/erp/activity-pools").then(function(r) {
      list.replaceChildren();
      if (!r.data || !r.data.length) list.textContent = "暂无奖池草稿或已发布活动";
      (r.data || []).forEach(function(pool) {
        var card = document.createElement("div"); card.className = "pool-admin-card";
        var title = document.createElement("strong"); title.textContent = pool.title + " · " + pool.activityId + " · " + pool.state; card.appendChild(title);
        var summary = document.createElement("p"); summary.textContent = "最坏发行 " + pool.maximumCredit + " P · 预留 " + pool.heldCredit + " P · 已发 " + pool.usedCredit + " P"; card.appendChild(summary);
        var detail = document.createElement("details");
        var caption = document.createElement("summary"); caption.textContent = "查看不可变活动与奖品规则"; detail.appendChild(caption);
        var body = document.createElement("pre"); body.textContent = JSON.stringify(pool, null, 2); detail.appendChild(body); card.appendChild(detail);
        var actions = pool.state === "DRAFT" || pool.state === "ARMING" ? [["publish", "预留预算并发布"]]
          : pool.state === "PUBLISHED" ? [["pause", "暂停新参与"]] : pool.state === "PAUSED" ? [["resume", "恢复参与"]] : [];
        if (pool.state !== "CLOSED") actions.push(["close", "确认无在途后关闭"]);
        actions.forEach(function(action) {
          var button = document.createElement("button"); button.type = "button"; button.className = "outline-button"; button.textContent = action[1];
          button.onclick = function() {
            if (busy) return;
            busy = true; button.disabled = true;
            safeRequest("/raffle/erp/activity-pools/" + pool.activityId + "/" + action[0], {method: "POST", body: "{}"})
              .then(function() { toast("活动状态已确认"); }).catch(function(e) { toast(e.message); })
              .finally(function() { busy = false; load().catch(function() {}); });
          }; card.appendChild(button);
        });
        list.appendChild(card);
      });
    });
  }
  document.getElementById("poolDraftExample").onclick = function() {
    var now = Date.now();
    editor.value = JSON.stringify({activityId: 900000001, strategyId: 900000001, sku: 900000001, version: 1,
      title: "限时积分抽奖", description: "有限奖品，中奖金额确定后按原订单发放", budgetId: "limited_pool_demo_v1",
      displayFrom: new Date(now).toISOString(), displayUntil: new Date(now + 86400000).toISOString(),
      opensAt: new Date(now + 600000).toISOString(), closesAt: new Date(now + 43200000).toISOString(),
      perUserLimit: 3, perDayLimit: 3, fallbackAwardId: 900000002, entryCredit: 10,
      prizes: [{awardId: 900000001, title: "随机积分", stock: 20, minimumCredit: 15, maximumCredit: 25, probability: 0.3},
        {awardId: 900000002, title: "积分奖励", stock: 80, minimumCredit: 5, maximumCredit: 5, probability: 0.7}]
    }, null, 2);
    status.textContent = "示例最坏发行 900 P。填写未使用的编号，保存后再发布；发布须在参与开始前完成。";
  };
  form.onsubmit = function(e) {
    e.preventDefault(); if (busy) return;
    var draft; try { draft = JSON.parse(editor.value); } catch (error) { status.textContent = "请输入有效 JSON 草稿"; return; }
    busy = true;
    safeRequest("/raffle/erp/activity-pools", {method: "POST", body: JSON.stringify(draft)})
      .then(function(r) { status.textContent = "草稿 " + r.data.activityId + " 已保存，最坏发行 " + r.data.maximumCredit + " P；可预留预算并发布。"; })
      .catch(function(error) { status.textContent = error.message + "；若保存响应丢失，先刷新查看原编号。"; })
      .finally(function() { busy = false; load().catch(function() {}); });
  };
  document.getElementById("poolAdminRefresh").onclick = function() { load().catch(function(e) { toast(e.message); }); };
  load().catch(function(e) { list.textContent = e.message; });
})();
