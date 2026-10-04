/** 只读用量表与单笔详情。查询原调用结果不会触发新的 ask 或扣费。 */
window.UsageBills = (function() {
  var EXECUTION = {
    created: "等待处理", deducting: "扣费待确认", deducted: "已扣费，等待调用",
    calling: "调用中或结果待确认", succeeded: "调用完成", failed: "调用失败",
    rejected: "未发起调用", legacy_pending: "历史结果待确认"
  };
  var BILLING = {
    free: "免费", settled: "已结算", charged: "已扣费，结果待确认",
    refunded: "已退款", refund_pending: "退款处理中", rejected: "未消费",
    charge_pending: "消费待确认", manual_pending: "待核验"
  };

  function node(tag, className, value) {
    var el = document.createElement(tag);
    el.className = className || "";
    if (value !== undefined) el.textContent = value;
    return el;
  }
  function credits(value) { return value === null || value === undefined ? "待确认" : String(value) + " 积分"; }
  function time(value) {
    if (value == null) return "时间待确认";
    var date = new Date(value);
    return isNaN(date.getTime()) ? "时间待确认" : date.toLocaleString();
  }
  function state(bill) {
    var el = node("span", "history-state", BILLING[bill.billingState] || "状态待确认");
    el.classList.add(["settled", "free", "refunded"].indexOf(bill.billingState) >= 0
      ? "state-done" : bill.billingState === "rejected" ? "state-fail" : "state-pending");
    return el;
  }

  function mount(container) {
    if (!container) return { refresh: function() {} };
    var list = node("tbody", "usage-bill-items");
    var table = node("table", "data-table usage-table");
    var head = node("thead");
    var header = node("tr");
    ["调用时间", "模型与结果", "原报价", "实际消费", "结算状态", "详情"].forEach(function(label) {
      var th = node("th", "", label); th.scope = "col"; header.appendChild(th);
    });
    head.appendChild(header);
    table.append(head, list);
    var wrapper = node("div", "data-table-wrap");
    wrapper.setAttribute("role", "region");
    wrapper.setAttribute("aria-label", "使用账单表，可横向滚动");
    wrapper.tabIndex = 0;
    wrapper.appendChild(table);
    var controls = node("div", "usage-bill-controls");
    var refreshBtn = node("button", "action-btn", "刷新账单");
    var moreBtn = node("button", "action-btn", "更早账单");
    refreshBtn.type = moreBtn.type = "button";
    controls.append(refreshBtn, moreBtn);
    container.replaceChildren(wrapper, controls);
    var cursor = null, generation = 0, loading = false, detailGeneration = 0;
    moreBtn.hidden = true;

    var dialog = node("dialog", "bill-dialog");
    dialog.setAttribute("aria-labelledby", "billDetailHeading");
    var dialogHeader = node("div", "bill-dialog-header");
    var heading = node("h2", "", "账单详情"); heading.id = "billDetailHeading";
    var closeBtn = node("button", "icon-btn", "×"); closeBtn.type = "button";
    closeBtn.setAttribute("aria-label", "关闭账单详情");
    dialogHeader.append(heading, closeBtn);
    var body = node("div", "bill-dialog-body");
    dialog.append(dialogHeader, body);
    document.getElementById("appView").appendChild(dialog);
    closeBtn.onclick = function() { dialog.close(); };
    dialog.addEventListener("close", function() { detailGeneration++; });
    dialog.onclick = function(e) {
      if (e.target === dialog) {
        var r = dialog.getBoundingClientRect();
        if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) dialog.close();
      }
    };
    window.addEventListener("hashchange", function() { if (dialog.open) dialog.close(); });

    function renderDetail(bill) {
      body.replaceChildren();
      var facts = node("dl", "bill-facts");
      [
        ["调用结果", EXECUTION[bill.invocationState] || "待确认"],
        ["结算状态", BILLING[bill.billingState] || "待确认"],
        ["模型", bill.model || "待确认"],
        ["本次原报价", credits(bill.quotedCredit)],
        ["已扣积分", credits(bill.chargedCredit)],
        ["已退积分", credits(bill.refundedCredit)],
        ["实际消费", credits(bill.netCredit)],
        ["调用时间", time(bill.createTime)],
        ["请求编号", bill.requestId || "待确认"],
        ["账单编号", bill.invocationId || "待确认"],
        ["价格版本", bill.priceVersion || "待确认"],
        ["扣费业务号", bill.debitBusinessNo || "不适用"],
        ["退款业务号", bill.refundBusinessNo || "不适用"]
      ].forEach(function(pair) { facts.append(node("dt", "", pair[0]), node("dd", "", pair[1])); });
      body.appendChild(facts);
      if (bill.message) body.appendChild(node("p", "status-note", bill.message));
      var reloadBtn = node("button", "usage-result-btn", "刷新原账单"); reloadBtn.type = "button";
      body.appendChild(reloadBtn);
      reloadBtn.onclick = function() {
        var current = ++detailGeneration;
        reloadBtn.disabled = true;
        apiRequest("/chatbot/usage-bills/" + encodeURIComponent(bill.invocationId)).then(function(r) {
          if (current !== detailGeneration || !dialog.open) return;
          if (!r.data || r.data.invocationId !== bill.invocationId) throw new Error("原账单暂时无法查询");
          renderDetail(r.data);
          load(true);
        }).catch(function(e) {
          if (current === detailGeneration && dialog.open) toast(e.message || "原账单暂时无法查询");
        }).finally(function() { reloadBtn.disabled = false; });
      };
      if (bill.invocationState === "succeeded") {
        var resultBtn = node("button", "usage-result-btn", "查看本次回答"); resultBtn.type = "button";
        resultBtn.style.marginLeft = "20px";
        var answer = node("div", "usage-answer"); answer.hidden = true;
        resultBtn.onclick = function() {
          var current = ++detailGeneration;
          resultBtn.disabled = true;
          apiRequest("/chatbot/usage-bills/" + encodeURIComponent(bill.invocationId) + "/result").then(function(r) {
            if (current !== detailGeneration || !dialog.open) return;
            answer.textContent = (r.data && r.data.answer) || "本次调用没有回答正文";
            answer.hidden = false; resultBtn.hidden = true;
          }).catch(function(e) {
            if (current !== detailGeneration || !dialog.open) return;
            answer.textContent = e.message || "回答暂时无法查询，请重试"; answer.hidden = false;
          }).finally(function() { resultBtn.disabled = false; });
        };
        body.append(resultBtn, answer);
      }
    }

    function item(bill) {
      var row = node("tr", "usage-bill-item");
      row.appendChild(node("td", "", time(bill.createTime)));
      var model = node("td");
      model.append(node("span", "table-primary", bill.model === "legacy" ? "历史模型调用" : bill.model || "模型调用"),
        node("span", "table-secondary", EXECUTION[bill.invocationState] || "待确认"));
      row.append(model, node("td", "numeric", credits(bill.quotedCredit)), node("td", "numeric", credits(bill.netCredit)));
      var status = node("td"); status.appendChild(state(bill)); row.appendChild(status);
      var detail = node("td"), btn = node("button", "usage-result-btn", "查看详情"); btn.type = "button";
      btn.disabled = !bill.invocationId;
      btn.onclick = function() { detailGeneration++; renderDetail(bill); dialog.showModal(); };
      detail.appendChild(btn); row.appendChild(detail);
      return row;
    }
    function empty(message) {
      var row = node("tr"), cell = node("td", "table-empty", message); cell.colSpan = 6;
      row.appendChild(cell); list.replaceChildren(row);
    }
    function load(reset) {
      if (loading && !reset) return;
      var current = ++generation;
      loading = true;
      refreshBtn.disabled = moreBtn.disabled = true;
      if (reset) { cursor = null; moreBtn.hidden = true; empty("正在查询账单…"); }
      var path = "/chatbot/usage-bills?limit=20" + (cursor ? "&beforeId=" + encodeURIComponent(cursor) : "");
      apiRequest(path).then(function(r) {
        if (current !== generation) return;
        var page = r.data || {}, rows = page.items || [];
        if (reset) list.replaceChildren();
        rows.forEach(function(bill) { list.appendChild(item(bill)); });
        if (reset && rows.length === 0) empty("暂无 AI 调用账单，开始对话后可在这里查看。");
        cursor = page.nextCursor;
        moreBtn.hidden = !cursor;
      }).catch(function(e) {
        if (current !== generation) return;
        if (reset) empty(e.message || "账单暂时无法查询，请刷新重试");
        else toast(e.message || "更早账单加载失败");
      }).finally(function() {
        if (current !== generation) return;
        loading = false; refreshBtn.disabled = moreBtn.disabled = false;
      });
    }
    refreshBtn.onclick = function() { load(true); };
    moreBtn.onclick = function() { load(false); };
    return { refresh: function() { load(true); } };
  }
  return { mount: mount };
})();
