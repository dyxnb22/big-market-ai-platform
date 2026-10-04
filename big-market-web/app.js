/**
 * 用户端主应用：登录门禁、工作台数据、转盘抽奖、签到兑换和 AI 对话。
 * 依赖：config.js → api-client.js；鉴权 Token 仅存 sessionStorage（CONFIG.AUTH_KEY）。
 */
var auth = readAuth();
var CHAT_KEY = "lucky-draw-chats-" + (auth.userId || "anon");

function showLanding() {
  document.body.classList.add("page-landing");
  document.body.classList.remove("page-verifying");
  document.getElementById("landingView").style.display = "";
  document.getElementById("appView").style.display = "none";
  var v = document.getElementById("verifyingView");
  if (v) v.style.display = "none";
}

function showVerifying() {
  document.body.classList.add("page-verifying");
  document.body.classList.remove("page-landing");
  document.getElementById("landingView").style.display = "none";
  document.getElementById("appView").style.display = "none";
  var v = document.getElementById("verifyingView");
  if (v) v.style.display = "";
}

// ===== 登录门禁 =====
if (!auth.token) {
  showLanding();
} else {
  showVerifying();
  apiRequest("/auth/verify", {}, {
    onAuthExpired: function() {
      clearAuth();
      toast("登录已过期，请重新登录");
      showLanding();
    }
  }).then(function() {
    initApp();
  }).catch(function(e) {
    if (e.code && e.code !== "0009") {
      clearAuth();
      toast("服务暂时不可用，请稍后再试");
      showLanding();
    } else if (!e.code) {
      toast("网络异常，请稍后刷新重试");
      showLanding();
    }
  });
}

// ===== 主应用 =====
function initApp() {
  document.body.classList.remove("page-landing", "page-verifying");
  document.getElementById("landingView").style.display = "none";
  document.getElementById("appView").style.display = "";
  var verifying = document.getElementById("verifyingView");
  if (verifying) verifying.style.display = "none";

  // DOM 元素引用。
  var d = {
    userMenuBtn:     qs("#userMenuBtn"),
    userNameBadge:   qs("#userNameBadge"),
    creditDisplay:   qs("#creditDisplay"),
    apiStatusDot:    qs("#apiStatusDot"),
    apiStatusText:   qs("#apiStatusText"),
    wheel:           qs("#wheel"),
    drawBtn:         qs("#drawBtn"),
    drawResult:      qs("#drawResult"),
    refreshCampaign: qs("#refreshCampaignBtn"),
    signInBtn:       qs("#signInBtn"),
    signInStatus:    qs("#signInStatus"),
    surplusMetric:   qs("#surplusMetric"),
    dayMetric:       qs("#dayMetric"),
    creditMetric:    qs("#creditMetric"),
    convList:        qs("#conversationList"),
    convTitle:       qs("#activeConversationTitle"),
    msgList:         qs("#messageList"),
    msgInput:        qs("#messageInput"),
    chatForm:        qs("#chatForm"),
    sendBtn:         qs("#sendBtn"),
    newChatBtn:      qs("#newChatBtn"),
    clearChatBtn:    qs("#clearChatBtn"),
    openLotteryBtn:  qs("#openLotteryBtn"),
    mobileLotteryBtn: qs("#mOpenLotteryBtn"),
    closeDrawerBtn:  qs("#closeDrawerBtn"),
    lotteryDrawer:   qs("#lotteryDrawer"),
    userCenterBtn:   qs("#userCenterBtn"),
    drawerOverlay:   qs("#drawerOverlay"),
    contextMenu:     qs("#contextMenu"),
    renameDialog:    qs("#renameDialog"),
    renameInput:     qs("#renameInput"),
    renameConfirm:   qs("#renameConfirm"),
    renameCancel:    qs("#renameCancel"),
    userAvatar:      qs("#userAvatar"),
    userName:        qs("#userName"),
    userIdDisplay:   qs("#userIdDisplay"),
    ucCredit:        qs("#ucCredit"),
    ucSurplus:       qs("#ucSurplus"),
    ucSigned:        qs("#ucSigned"),
    logoutBtn:       qs("#logoutBtn"),
    toast:           qs("#toast"),
    exchangeInfo:    qs("#exchangeInfo"),
    exchangeBtn:     qs("#exchangeBtn"),
    ucSignInBtn:     qs("#ucSignInBtn"),
    ucExchangeBtn:   qs("#ucExchangeBtn"),
    ucExchangeHint:  qs("#ucExchangeHint"),
    activityLabel:   qs("#activityLabel"),
    activityCopy:    qs("#activityCopy"),
    drawHistoryList: qs("#drawHistoryList"),
    creditLedgerList: qs("#creditLedgerList"),
    usageBillList:   qs("#usageBillList"),
    rewardTaskList:  qs("#rewardTaskList"),
    signHistoryList: qs("#signHistoryList"),
    composer:        qs("#chatForm"),
    composerDisabledMsg: null
  };

  function qs(sel) { return document.querySelector(sel); }
  var chatState = readJson(CHAT_KEY, defaultChats());
  var awards = [];
  var rotation = 0;
  var loadCampaignSeq = 0;
  var ctxTargetId = null;
  var signedToday = false;
  var signState = null;
  var signPollTimer = null;
  var chatbotEnabled = true;
  var activityDisplayReady = true;
  var metricsLoading = true;
  var pendingAssistant = false;
  var drawing = false;
  var signInSubmitting = false;
  var exchangeSubmitting = false;
  var ledgerGeneration = 0;
  var drawHistoryGeneration = 0;
  var creditBalanceKnown = false;
  var workspaceReady = false;
  var workspace = ConsoleUI.mount({
    onNavigate: refreshWorkspace,
    onPricing: function(quote) { chatbotEnabled = quote.available; applyChatbotGate(); }
  });
  var accountSettings = AccountSettings.mount({onIdentity: function(identity) {
    d.userNameBadge.textContent = d.userName.textContent = identity.loginName;
    d.userIdDisplay.textContent = "用户 ID：" + identity.userId;
    d.userAvatar.textContent = identity.loginName[0].toUpperCase();
    qs("#toolbarAvatar").textContent = d.userAvatar.textContent;
    qs("#overviewUserName").textContent = identity.loginName;
  }});
  var usageBills = UsageBills.mount(d.usageBillList);
  var activityPools = ActivityPools.mount(qs("#activityPoolList"), {onChange: function() { loadCampaign().catch(function() {}); renderCreditLedger(); }});
  var rewardTasks = RewardTasks.mount(d.rewardTaskList, {
    isVisible: isActivitiesOpen,
    onDelivered: function() { loadCampaign().catch(function() {}); renderCreditLedger(); }
  });
  var signHistory = SignInHistory.mount(d.signHistoryList, function() {
    loadCampaign().catch(function() {});
    renderCreditLedger();
  });

  function isRandomCreditAward(title) {
    return title && String(title).indexOf("随机积分") >= 0;
  }

  function mirror(selector, value) {
    document.querySelectorAll(selector).forEach(function(el) { el.textContent = value; });
  }

  function showCreditBalance(value) {
    creditBalanceKnown = value !== null && value !== undefined && String(value).trim() !== ""
      && Number.isFinite(Number(value));
    var text = creditBalanceKnown ? String(value) : "—";
    d.creditMetric.textContent = d.ucCredit.textContent = text;
    d.creditDisplay.textContent = "积分: " + text;
    mirror("[data-credit-balance]", text);
    mirror("[data-balance-status]", creditBalanceKnown ? "已核实当前余额" : "余额暂时无法确认，请刷新重试");
    updateExchangeBtn();
  }

  function postJson(path, extra) {
    return apiRequest(path, Object.assign({ method: "POST", body: "{}" }, extra || {}));
  }

  function formatTime(ts) {
    if (ts == null) return "时间待确认";
    var date = new Date(ts);
    return isNaN(date.getTime()) ? "时间待确认" : date.toLocaleString();
  }

  // ---- 服务端历史记录（抽奖记录 / 积分流水均来自服务端持久化数据）----
  // completed 只证明发放已被持久接管，不单独证明账户到账。
  var AWARD_STATE_LABEL = { create: "发放中", completed: "发放已接管", complete: "发放已接管", fail: "发放失败" };

  function isActivitiesOpen() {
    return workspace.activePage() === "activities";
  }

  /** 业务操作后只刷新正在显示的记录；不重新创建任何参与／领取请求。 */
  function refreshHistoriesIfVisible() {
    var page = workspace.activePage();
    if (page === "activities") renderActivityHistories();
    else if (page === "wallet") renderCreditLedger();
    else if (page === "usage") usageBills.refresh();
  }

  function renderActivityHistories() {
    renderDrawHistory();
    activityPools.refresh();
    rewardTasks.refresh();
    signHistory.refresh();
  }

  function refreshWorkspace(page, initial) {
    if (!initial) closeAll();
    if (workspaceReady && ["overview", "activities", "wallet"].indexOf(page) >= 0) loadCampaign();
    if (workspaceReady && ["overview", "chat", "usage", "settings"].indexOf(page) >= 0) workspace.refreshPricing();
    if (page === "activities") renderActivityHistories();
    if (page === "wallet") { loadExchangeSku(); renderCreditLedger(); }
    if (page === "usage") usageBills.refresh();
    if (page === "settings") accountSettings.refresh();
  }

  function renderDrawHistory() {
    if (!d.drawHistoryList) return;
    var generation = ++drawHistoryGeneration;
    d.drawHistoryList.innerHTML = '<p class="history-empty">正在查询抽奖记录…</p>';
    postJson("/raffle/activity/query_user_award_record_by_token").then(function(r) {
      if (generation !== drawHistoryGeneration) return;
      var list = r.data || [];
      d.drawHistoryList.innerHTML = list.length
        ? list.map(function(item) {
            var stateKey = String(item.awardState || "").toLowerCase();
            var stateLabel = AWARD_STATE_LABEL[stateKey] || "状态待确认";
            var stateClass = stateKey === "fail" ? "state-fail" : "state-pending";
            return '<div class="history-item"><strong>' + esc(item.awardTitle || "奖品") +
              (stateLabel ? ' <span class="history-state ' + stateClass + '">' + esc(stateLabel) + '</span>' : '') +
              '</strong><span>' + esc(formatTime(item.awardTime)) + '</span></div>';
          }).join("")
        : '<p class="history-empty">暂无记录</p>';
    }).catch(function() {
      if (generation !== drawHistoryGeneration) return;
      d.drawHistoryList.innerHTML = '<p class="history-empty">加载失败，请稍后重试</p>';
    });
  }

  function renderCreditLedger() {
    if (!d.creditLedgerList) return;
    var generation = ++ledgerGeneration;
    d.creditLedgerList.innerHTML = '<p class="history-empty">正在查询账户流水…</p>';
    postJson("/raffle/activity/query_user_credit_order_by_token").then(function(r) {
      if (generation !== ledgerGeneration) return;
      var list = r.data || [];
      var rows = list.map(function(item) {
            var reverse = item.tradeType === "reverse";
            var knownDirection = reverse || item.tradeType === "forward";
            var knownAmount = item.tradeAmount !== null && item.tradeAmount !== undefined && Number.isFinite(Number(item.tradeAmount));
            var amount = knownDirection && knownAmount ? (reverse ? "-" : "+") + Math.abs(Number(item.tradeAmount)) + " 积分" : "待确认";
            return '<tr class="history-item"><td><span class="table-primary">' + esc(item.tradeName || "积分变动") +
              '</span><span class="table-secondary">' + esc(item.orderId || "订单号待确认") + '</span></td><td>' +
              (knownDirection ? (reverse ? "支出" : "收入") : "方向待确认") + '</td><td class="numeric ' +
              (knownDirection && knownAmount ? (reverse ? "ledger-out" : "ledger-in") : "") + '">' + esc(amount) +
              '</td><td>' + esc(formatTime(item.createTime)) + '</td></tr>';
          }).join("");
      d.creditLedgerList.innerHTML = '<div class="data-table-wrap" role="region" aria-label="积分流水表，可横向滚动" tabindex="0"><table class="data-table ledger-table"><thead><tr><th scope="col">交易与订单</th><th scope="col">方向</th><th scope="col">积分变动</th><th scope="col">时间</th></tr></thead><tbody>' +
        (rows || '<tr><td colspan="4" class="table-empty">暂无积分流水，参与活动后可在这里查看记录。</td></tr>') + '</tbody></table></div>';
    }).catch(function() {
      if (generation !== ledgerGeneration) return;
      d.creditLedgerList.innerHTML = '<p class="history-empty">加载失败，请稍后重试</p>';
    });
  }

  // ---- Chatbot 门禁 / 活动展示 ----
  function applyActivityGate(state) {
    var preparing = state !== "active" && state !== "online";
    if (d.drawBtn) {
      d.drawBtn.disabled = drawing || preparing || !activityDisplayReady || metricsLoading || !awards.length;
    }
    if (preparing && d.drawResult && !d.drawResult.textContent.startsWith("恭喜")) {
      d.drawResult.textContent = "活动准备中，请稍后再试";
    }
    if (d.activityCopy && preparing) {
      d.activityCopy.textContent = "活动准备中，请等待管理员上架后再参与抽奖。";
      d.activityCopy.style.display = "";
    }
  }

  function applyChatbotGate() {
    var disabled = !chatbotEnabled;
    if (d.msgInput) {
      d.msgInput.disabled = disabled;
      d.msgInput.placeholder = disabled ? "AI 对话已在管理端关闭" : "给 AI 发送消息...";
    }
    if (d.sendBtn) d.sendBtn.disabled = disabled || pendingAssistant;
    if (d.chatForm) d.chatForm.classList.toggle("disabled-hint", disabled);
    var hint = d.chatForm && d.chatForm.querySelector(".composer-disabled-msg");
    if (disabled) {
      if (!hint && d.chatForm) {
        hint = document.createElement("p");
        hint.className = "composer-disabled-msg";
        d.chatForm.insertBefore(hint, d.chatForm.firstChild);
      }
      if (hint) hint.textContent = "AI 对话入口已关闭，请联系管理员或稍后再试。";
    } else if (hint) {
      hint.remove();
    }
  }

  /**
   * 解析当前活动 ID：采用 stage API 返回值，与后端上架活动保持一致。
   */
  function resolveActivityId() {
    return apiRequest("/raffle/activity/query_stage_activity_id?channel=" + encodeURIComponent(CONFIG.CHANNEL) + "&source=" + encodeURIComponent(CONFIG.SOURCE), {
      method: "GET"
    }).then(function(r) {
      var staged = (r.data && Number(r.data) > 0) ? Number(r.data) : null;
      CONFIG.ACTIVITY_ID = staged || CONFIG.DEFAULT_ACTIVITY_ID;
      return CONFIG.ACTIVITY_ID;
    }).catch(function() {
      CONFIG.ACTIVITY_ID = CONFIG.DEFAULT_ACTIVITY_ID;
      return CONFIG.ACTIVITY_ID;
    });
  }

  function isMetricPlaceholder(text) {
    if (text == null) return true;
    var t = String(text).trim();
    return t === "" || t === "-" || t === "—" || t === "加载中" || t === "加载中...";
  }

  function setMetricsLoading(loading) {
    metricsLoading = loading;
    if (!loading) {
      [d.surplusMetric, d.dayMetric, d.creditMetric, d.ucCredit, d.ucSurplus].forEach(function(el) {
        if (el) el.classList.remove("loading");
      });
      return;
    }
    [d.surplusMetric, d.dayMetric, d.creditMetric, d.ucCredit, d.ucSurplus].forEach(function(el) {
      if (!el) return;
      if (isMetricPlaceholder(el.textContent)) {
        el.textContent = "加载中";
        el.classList.add("loading");
      }
    });
    if (d.creditDisplay) {
      var cur = d.creditDisplay.textContent.replace(/^积分:\s*/, "");
      if (isMetricPlaceholder(cur)) d.creditDisplay.textContent = "积分: ...";
    }
  }

  function loadDisplayConfig() {
    return fetch(CONFIG.API_BASE + "/admin/config/public/display?activityId=" + CONFIG.ACTIVITY_ID)
      .then(function(r) { return r.json(); })
      .then(function(r) {
        if (r.code !== "0000" || !r.data) return;
        var data = r.data;
        if (d.activityLabel) {
          d.activityLabel.textContent = data.title || ("活动 " + CONFIG.ACTIVITY_ID);
          mirror("[data-activity-title]", d.activityLabel.textContent);
        }
        if (d.activityCopy) {
          d.activityCopy.textContent = data.copy || "";
          d.activityCopy.style.display = data.copy ? "" : "none";
        }
        chatbotEnabled = data.chatbotEnabled !== false;
        applyChatbotGate();
        activityDisplayReady = data.state === "online" || data.state === "active";
        mirror("[data-activity-status]", activityDisplayReady ? "活动开放中" : "活动准备中");
        applyActivityGate(data.state);
      })
      .catch(function() {
        if (d.activityLabel) d.activityLabel.textContent = "活动 " + CONFIG.ACTIVITY_ID;
        mirror("[data-activity-title]", "活动 " + CONFIG.ACTIVITY_ID);
        mirror("[data-activity-status]", "活动展示暂时无法查询");
      });
  }

  function readJson(key, fallback) {
    try { var v = localStorage.getItem(key); return v ? JSON.parse(v) : fallback; }
    catch (e) { return fallback; }
  }

  function defaultChats() {
    var id = crypto.randomUUID();
    return { activeId: id, conversations: [{ id: id, title: "新的对话", messages: [] }] };
  }
  function saveChats() { localStorage.setItem(CHAT_KEY, JSON.stringify(chatState)); }

  // ---- 健康检查（经 gateway）——仅在 loadCampaign 尚未设置业务状态时更新。
  // loadCampaign 调用 setConnStatus 同时写入样式和文本，因此最近一次 API 返回业务错误时，
  // 不能让这个轻量检查的绿色圆点覆盖业务错误提示。
  function healthCheck() {
    fetch(CONFIG.API_BASE.replace(/\/api\/v1\/?$/, "") + "/actuator/health")
      .then(function(r) { return r.json(); })
      .then(function(data) {
        var up = data.status === "UP";
        // 只有当前文本仍是默认状态时才更新；loadCampaign 设置的业务错误
        //（例如“加载积分失败”）优先级更高。
        var cur = d.apiStatusText.textContent;
        if (cur === "已连接" || cur === "未连接" || cur === "连接中") {
          d.apiStatusDot.className = "status-dot" + (up ? " online" : "");
          d.apiStatusText.textContent = up ? "已连接" : "未连接";
        }
      })
      .catch(function() {
        var cur = d.apiStatusText.textContent;
        if (cur === "已连接" || cur === "未连接" || cur === "连接中") {
          d.apiStatusDot.className = "status-dot";
          d.apiStatusText.textContent = "未连接";
        }
      });
  }

  // ---- 鉴权界面 ----
  d.userNameBadge.textContent = auth.userId || "用户";
  d.userName.textContent = auth.userId || "用户";
  d.userIdDisplay.textContent = "ID: " + (auth.userId || "-");
  d.userAvatar.textContent = (auth.userId || "?")[0].toUpperCase();
  qs("#toolbarAvatar").textContent = d.userAvatar.textContent;
  qs("#overviewUserName").textContent = auth.userId || "用户";
  accountSettings.refresh();

  // ---- 退出登录 ----
  function logout() {
    var token = auth.token;
    var revoke = token
      ? apiRequest("/auth/logout", { method: "POST", headers: { Authorization: "Bearer " + token } }).catch(function() {})
      : Promise.resolve();
    revoke.finally(function() {
      clearAuth();
      location.reload();
    });
  }

  // ---- 转盘 / 活动 / 抽奖 ----
  function renderWheel() {
    if (!awards.length) { d.wheel.replaceChildren(); return; }
    var seg = 360 / awards.length;
    var colors = ["#5674a9", "#416888", "#527f84", "#7b73a1", "#48608f", "#52769c", "#637aa4", "#467982"];
    var grad = awards.map(function(a,i) { return colors[i%colors.length]+" "+(i*seg)+"deg "+((i+1)*seg)+"deg"; }).join(", ");
    d.wheel.style.background = "conic-gradient(" + grad + ")";
    d.wheel.innerHTML = "";
    var mobile = window.innerWidth < 640;
    // 让标签保持在圆形内部，避免被 border-radius 裁切。
    var fontSize = mobile ? (awards.length > 6 ? 9 : 11) : (awards.length > 8 ? 10 : awards.length > 6 ? 12 : 14);
    var labelWidth = mobile ? (awards.length > 6 ? 54 : 70) : (awards.length > 6 ? 68 : 90);
    var radius = mobile ? 72 : 112;
    awards.forEach(function(award, i) {
      var el = document.createElement("span");
      el.className = "wheel-label";
      el.style.fontSize = fontSize + "px";
      el.style.width = labelWidth + "px";
      el.style.marginLeft = "-" + (labelWidth/2) + "px";
      el.style.transform = "rotate(" + (i*seg+seg/2) + "deg) translateY(-" + radius + "px) rotate(90deg)";
      el.textContent = award.awardTitle || ("奖品"+(i+1));
      d.wheel.appendChild(el);
    });
  }

  /** 更新连接状态指示器。 */
  function setConnStatus(ok, msg) {
    d.apiStatusDot.className = "status-dot" + (ok ? " online" : "");
    d.apiStatusText.textContent = msg || (ok ? "已连接" : "未连接");
  }

  /** 刷新全部活动数据，并返回在刷新完成后兑现的 Promise。 */
  function loadCampaign() {
    var seq = ++loadCampaignSeq;
    setMetricsLoading(true);
    var errors = [];
    var proms = [];

    proms.push(
      apiRequest("/raffle/activity/query_user_activity_account_by_token", {
        method: "POST", body: JSON.stringify({activityId: CONFIG.ACTIVITY_ID})
      }).then(function(r) {
        if (seq !== loadCampaignSeq) return;
        var total = r.data?.totalCountSurplus, day = r.data?.dayCountSurplus;
        if (total == null || day == null || !Number.isFinite(Number(total)) || !Number.isFinite(Number(day))) {
          throw new Error("活动配额暂时无法确认");
        }
        d.surplusMetric.textContent = d.ucSurplus.textContent = total;
        d.dayMetric.textContent = day;
        mirror("[data-day-surplus]", d.dayMetric.textContent);
        if (!d.drawResult.textContent.startsWith("恭喜")) {
          d.drawResult.textContent = Number(r.data?.totalCountSurplus || 0) > 0
            ? "准备好了，点击 GO 开始抽奖" : "暂无可用抽奖次数";
        }
      }).catch(function() {
        if (seq !== loadCampaignSeq) return;
        d.surplusMetric.textContent = d.dayMetric.textContent = d.ucSurplus.textContent = "—";
        mirror("[data-day-surplus]", "—");
        errors.push("活动配额查询失败");
      })
    );
    proms.push(
      apiRequest("/raffle/activity/query_user_credit_account_by_token", {method: "POST", body: "{}"}).then(function(r) {
        if (seq !== loadCampaignSeq) return;
        showCreditBalance(r.data);
        if (!creditBalanceKnown) errors.push("积分余额待确认");
      }).catch(function() {
        if (seq !== loadCampaignSeq) return;
        showCreditBalance(null);
        errors.push("加载积分失败");
      })
    );
    proms.push(
      apiRequest("/rewards/sign-in").then(function(r) {
        if (seq !== loadCampaignSeq) return;
        if (!r.data || typeof r.data.signedToday !== "boolean" || !r.data.rewardState) throw new Error("签到状态暂时无法查询");
        applySignStatus(r.data);
      }).catch(function(e) {
        if (seq !== loadCampaignSeq) return;
        if (d.signInStatus) d.signInStatus.textContent = e.message || "签到状态暂时无法查询";
        mirror("[data-sign-status]", "待确认");
        mirror("[data-sign-message]", e.message || "签到状态暂时无法查询，请刷新重试");
        d.ucSigned.textContent = "待确认";
        [d.signInBtn, d.ucSignInBtn].forEach(function(btn) { btn.disabled = true; btn.textContent = "签到状态待确认"; });
        errors.push("签到状态查询失败");
      })
    );
    proms.push(
      apiRequest("/raffle/strategy/query_raffle_award_list_by_token", {
        method: "POST", body: JSON.stringify({activityId: CONFIG.ACTIVITY_ID})
      }).then(function(r) {
        if (seq !== loadCampaignSeq) return;
        awards = r.data || [];
        renderWheel();
      }).catch(function() { if (seq === loadCampaignSeq) errors.push("加载奖品列表失败"); })
    );
    return Promise.all(proms).finally(function() {
      if (seq !== loadCampaignSeq) return;
      setMetricsLoading(false);
      setConnStatus(errors.length === 0, errors.length ? errors.join("；") : "已连接");
      applyActivityGate(activityDisplayReady ? "active" : "offline");
      updateExchangeBtn();
    });
  }

  // 中奖与到账分开展示，不能用同时发生的余额差推断单笔奖励金额。
  function draw() {
    if (drawing) return;
    if (!activityDisplayReady || metricsLoading || !awards.length) {
      toast("活动数据尚未就绪，请稍后再试");
      return;
    }
    drawing = true;
    busy(d.drawBtn, true);
    d.drawBtn.textContent = "抽奖中...";
    apiRequest("/raffle/activity/draw_by_token", {
      method: "POST", body: JSON.stringify({activityId: CONFIG.ACTIVITY_ID})
    }).then(function(r) {
      var title = r.data?.awardTitle || "奖品";
      var idx = Math.max(0, awards.findIndex(function(a) { return a.awardId === r.data?.awardId; }));
      var seg = 360 / awards.length;
      rotation = (rotation + 1440 + (360 - idx * seg - seg / 2)) % 5760;
      d.wheel.style.transform = "rotate(" + rotation + "deg)";
      var displayTitle = isRandomCreditAward(title) ? title + "（到账状态请查看钱包流水）" : title;
      d.drawResult.textContent = "恭喜获得：" + displayTitle;
      refreshHistoriesIfVisible();
      setTimeout(function() { loadCampaign(); }, 1200);
    }).catch(function(e) { toast(e.message); })
      .finally(function() {
        drawing = false;
        busy(d.drawBtn, false);
        applyActivityGate(activityDisplayReady ? "active" : "offline");
        d.drawBtn.textContent = "GO";
      });
  }

  function requestSignIn(retry) {
    return postJson("/raffle/activity/calendar_sign_rebate_by_token").catch(function(e) {
      if (!retry && (e.code === "0001" || e.code === "0007")) {
        return new Promise(function(resolve) {
          setTimeout(function() { resolve(requestSignIn(true)); }, 800);
        });
      }
      throw e;
    });
  }

  // ---- 签到 ----
  function applySignStatus(data) {
    signState = data;
    signedToday = data.signedToday === true;
    var state = data.rewardState || (signedToday ? "legacy_recorded" : "available");
    var pending = ["prepared", "dispatching", "legacy_pending", "legacy_recorded"].indexOf(state) >= 0;
    var label = signedToday ? (pending ? "查询签到到账" : "今日已签到") : "每日签到";
    if (!signedToday && pending) label = "继续确认签到";
    if (state === "declined") label = "重新申请签到";
    if (state === "ineligible") label = "积分达到签到门槛";
    if (state === "paused" || state === "unavailable") label = "签到暂未开放";
    if (state === "available" && data.rewardMinCredit !== null && data.rewardMinCredit !== undefined) {
      label = "签到 +" + data.rewardMinCredit + (data.rewardMaxCredit !== data.rewardMinCredit ? "–" + data.rewardMaxCredit : "") + " 积分";
    }
    [d.signInBtn, d.ucSignInBtn].forEach(function(btn) {
      if (!btn) return;
      btn.textContent = label;
      btn.classList.toggle("done", signedToday && !pending);
      btn.disabled = signInSubmitting || (!signedToday && data.canClaim === false);
    });
    var status = pending ? "待确认" : state === "declined" ? "未授予"
      : state === "ineligible" ? "未达条件" : state === "paused" || state === "unavailable" ? "未开放"
      : signedToday ? "已签到" : "未签到";
    if (d.ucSigned) d.ucSigned.textContent = status;
    mirror("[data-sign-status]", status);
    mirror("[data-sign-message]", data.message || "");
    if (d.signInStatus) d.signInStatus.textContent = data.message || "";
    var ruleText = qs("#signRuleText");
    if (ruleText && data.rewardMinCredit !== null && data.rewardMinCredit !== undefined) {
      ruleText.textContent = "今日签到奖励 " + data.rewardMinCredit +
        (data.rewardMaxCredit !== data.rewardMinCredit ? "–" + data.rewardMaxCredit : "") + " 积分" +
        (data.holdingThreshold ? "；持有积分低于 " + data.holdingThreshold + " 可领" : "");
    }
  }

  function pollSignStatus(attempts) {
    clearTimeout(signPollTimer);
    apiRequest("/rewards/sign-in").then(function(r) {
      var data = r.data || {};
      applySignStatus(data);
      if (["prepared", "dispatching", "legacy_pending"].indexOf(data.rewardState) >= 0 && attempts > 0) {
        signPollTimer = setTimeout(function() { pollSignStatus(attempts - 1); }, 2000);
      } else if (data.rewardState === "delivered" || data.rewardState === "legacy_delivered") {
        loadCampaign().catch(function() {});
        refreshHistoriesIfVisible();
      }
    }).catch(function() {});
  }

  function signIn() {
    if (signInSubmitting) return;
    if (signedToday) {
      if (signState && ["legacy_pending", "legacy_recorded"].indexOf(signState.rewardState) >= 0) {
        pollSignStatus(12);
      } else toast("今日已签到，明天再来");
      return;
    }
    signInSubmitting = true;
    busy(d.signInBtn, true); busy(d.ucSignInBtn, true);
    if (d.signInBtn) d.signInBtn.textContent = "签到中...";
    if (d.ucSignInBtn) d.ucSignInBtn.textContent = "签到中...";
    requestSignIn(false).then(function(r) {
      var data = r.data || {};
      applySignStatus(data);
      toast(data.message || "签到申请已记录，到账状态请查询");
      if (data.creditBalance !== undefined && data.creditBalance !== null) {
        showCreditBalance(data.creditBalance);
      }
      refreshHistoriesIfVisible();
      loadCampaign().catch(function(){});
      pollSignStatus(12);
    }).catch(function(e) {
      if (e.code === "0003" || e.code === "0004" || (e.message && e.message.indexOf("已签到") >= 0)) {
        treatSignedIn();
        toast("今日已签到，明天再来");
        loadCampaign().catch(function(){});
      } else {
        if (d.signInBtn) { d.signInBtn.textContent = "每日签到"; d.signInBtn.classList.remove("done"); }
        if (d.ucSignInBtn) { d.ucSignInBtn.textContent = "每日签到"; d.ucSignInBtn.classList.remove("done"); }
        toast(e.message || "签到失败，请稍后重试");
      }
    }).finally(function() {
      signInSubmitting = false;
      busy(d.signInBtn, false); busy(d.ucSignInBtn, false);
      if (signState) applySignStatus(signState);
    });
  }

  function treatSignedIn() {
    signedToday = true;
    if (d.signInBtn) { d.signInBtn.textContent = "今日已签到"; d.signInBtn.classList.add("done"); }
    if (d.ucSignInBtn) { d.ucSignInBtn.textContent = "今日已签到"; d.ucSignInBtn.classList.add("done"); }
    if (d.signInStatus) d.signInStatus.textContent = "今日已完成签到";
    if (d.ucSigned) d.ucSigned.textContent = "已签到";
    mirror("[data-sign-status]", "已签到");
  }

  // ---- Chat 对话 ----
  // ---- Chat 会话列表 ----
  function activeConv() {
    if (!chatState.conversations.length) {
      var id = crypto.randomUUID();
      chatState.conversations.push({id:id, title:"新的对话", messages:[]});
      chatState.activeId = id;
    }
    return chatState.conversations.find(function(c){return c.id===chatState.activeId;}) || chatState.conversations[0];
  }

  function createMsgElement(m) {
    var el = document.createElement("div");
    el.className = "message " + m.role;
    var content;
    if (m.role === "assistant") {
      if (typeof marked !== "undefined" && typeof DOMPurify !== "undefined") {
        content = DOMPurify.sanitize(marked.parse(m.content, {breaks: true, gfm: true}));
      } else {
        content = esc(m.content);
      }
    } else {
      content = esc(m.content);
    }
    el.innerHTML = '<div class="avatar">'+(m.role==="user"?"我":"AI")+'</div><div class="bubble">'+content+'</div>';
    return el;
  }

  function renderConvListSidebar() {
    var active = activeConv();
    d.convTitle.textContent = active.title;
    d.convList.innerHTML = "";
    chatState.conversations.forEach(function(c) {
      var el = document.createElement("div");
      el.className = "conversation-item" + (c.id===chatState.activeId?" active":"");
      var last = c.messages.length ? c.messages[c.messages.length-1].content.slice(0,30) : "";
      el.innerHTML = '<button class="conv-content" type="button"><span class="conv-title">'+esc(c.title)+'</span><span class="conv-preview">'+esc(last)+'</span></button><button class="conv-menu-btn" type="button" aria-label="对话操作：'+esc(c.title)+'">⋯</button>';
      el.querySelector(".conv-content").onclick = function() {
        chatState.activeId=c.id; saveChats(); renderChats();
        workspace.closeNavigation();
        qs("#chatHeading").focus({preventScroll: true});
      };
      el.querySelector(".conv-menu-btn").onclick = function(e) {
        e.stopPropagation(); ctxTargetId = c.id;
        var r = e.currentTarget.getBoundingClientRect();
        d.contextMenu.style.display = "block";
        d.contextMenu.style.left = Math.min(r.left, window.innerWidth-150)+"px";
        d.contextMenu.style.top = (r.bottom+4)+"px";
      };
      d.convList.appendChild(el);
    });
  }

  function renderChats() {
    var active = activeConv();
    renderConvListSidebar();

    d.msgList.innerHTML = "";
    if (active.messages.length === 0 && !pendingAssistant) {
      d.msgList.innerHTML =
        '<div class="welcome-message">'+
        '<h1>你好，'+esc(auth.userId||"用户")+'</h1>'+
        '<p class="welcome-sub">我是 Lucky Draw AI 助手，可以回答你的问题。</p>'+
        '<p class="welcome-sub">签到与奖励在「活动与奖励」，消费记录在「使用账单」。</p>'+
        '<div class="suggestion-row">'+
        '<button data-s="这个平台有哪些功能？">平台有哪些功能？</button>'+
        '<button data-s="如何参与抽奖活动？">如何参与抽奖？</button>'+
        '<button data-s="积分可以用来做什么？">积分有什么用？</button>'+
        '<button data-s="介绍一下这个抽奖平台">介绍平台</button>'+
        '</div></div>';
      d.msgList.querySelectorAll("[data-s]").forEach(function(b) {
        b.onclick = function() { d.msgInput.value = b.dataset.s; d.msgInput.focus(); };
      });
    } else {
      active.messages.forEach(function(m) {
        d.msgList.appendChild(createMsgElement(m));
      });
    }
    if (pendingAssistant) {
      var typing = document.createElement("div");
      typing.className = "message assistant typing";
      typing.innerHTML = '<div class="avatar">AI</div><div class="bubble"><span class="typing-dots">思考中...</span></div>';
      d.msgList.appendChild(typing);
    }
    d.msgList.scrollTop = d.msgList.scrollHeight;
  }

  function addMsg(role, content, payload, conversation) {
    var a = conversation || activeConv();
    a.messages.push({role:role, content:content, payload:payload, at:Date.now()});
    if (role==="user" && a.title==="新的对话") a.title = content.slice(0,18);
    saveChats(); renderChats();
  }

  /** 调用 chatbot 服务；失败退积分由后端处理，前端仅展示余额与错误提示。 */
  function ask(text) {
    text = text.trim(); if (!text) return;
    if (pendingAssistant) return;
    if (!chatbotEnabled) { toast("AI 对话已在管理端关闭"); return; }
    var conversation = activeConv();
    var requestId = createChatRequestId();
    addMsg("user", text, {requestId: requestId}, conversation);
    d.msgInput.value = ""; d.msgInput.style.height = "auto";
    pendingAssistant = true;
    renderChats();
    busy(d.sendBtn, true);
    d.sendBtn.textContent = "...";
    apiRequest("/chatbot/ask", {
      method:"POST",
      body: JSON.stringify({requestId: requestId, activityId:CONFIG.ACTIVITY_ID, message:text})
    }).then(function(r) {
      pendingAssistant = false;
      var data = r.data || {};
      if (data.toolName === "disabled") {
        chatbotEnabled = false;
        applyChatbotGate();
        addMsg("assistant", data.answer || "AI 对话当前不可用。", {requestId: requestId}, conversation);
        return;
      }
      if (data.success === false) {
        addMsg("assistant", data.answer || "本次请求尚未完成，请查看用量账单。", {requestId: requestId}, conversation);
        return;
      }
      var answer = data.answer || r.info || "已处理。";
      if (data.creditDeducted && data.creditDeducted > 0) {
        answer += "\n\n---\n*本次消耗 " + data.creditDeducted + " 积分*";
      }
      addMsg("assistant", answer, {creditDeducted: data.creditDeducted, creditBalance: data.creditBalance,
        requestId: requestId, invocationId: data.invocationId}, conversation);
      // 更新积分展示。
      if (data.creditBalance !== undefined && data.creditBalance !== null) {
        showCreditBalance(data.creditBalance);
        if (data.creditDeducted && data.creditDeducted > 0) {
          refreshHistoriesIfVisible();
        }
      }
    }).catch(function(e) {
      if (e.code === "0003" || (e.message && e.message.indexOf("积分不足") >= 0)) {
        addMsg("assistant", "积分不足，无法发送消息。请到「活动与奖励」签到或领取奖励，然后再试。扣费情况可在「使用账单」查询。", {requestId: requestId}, conversation);
      } else {
        addMsg("assistant", "请求失败：" + (e.message || "未知错误") + "。请到「使用账单」查询原请求状态。", {requestId: requestId}, conversation);
      }
    }).finally(function() {
      pendingAssistant = false;
      refreshHistoriesIfVisible();
      busy(d.sendBtn, false);
      d.sendBtn.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none"><path d="M22 2L11 13M22 2l-7 20-4-9-9-4 20-7z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/></svg>';
      applyChatbotGate();
    });
  }

  function newChat() {
    var id = crypto.randomUUID();
    chatState.conversations.unshift({id:id, title:"新的对话", messages:[]});
    chatState.activeId = id; saveChats(); renderChats();
    workspace.go("chat");
  }

  function deleteConv(id) {
    if (!confirm("确定删除该对话吗？")) return;
    if (chatState.conversations.length <= 1) {
      chatState.conversations[0].messages = [];
      chatState.conversations[0].title = "新的对话";
    } else {
      chatState.conversations = chatState.conversations.filter(function(c){return c.id!==id;});
      if (chatState.activeId===id) chatState.activeId = chatState.conversations[0].id;
    }
    saveChats(); renderChats();
  }

  function renameConv(id) {
    var c = chatState.conversations.find(function(c){return c.id===id;});
    if (!c) return;
    workspace.closeNavigation();
    d.renameInput.value = c.title;
    d.renameDialog.showModal();
    d.renameInput.focus(); d.renameInput.select();
    ctxTargetId = id;
  }

  // ---- 轮盘面板；其他能力使用独立工作区 ----
  function openDrawer(drawer) {
    drawer.classList.add("open");
    d.drawerOverlay.classList.add("open");
    document.getElementById("consoleMain").inert = true;
    document.getElementById("consoleSidebar").inert = true;
    drawer.setAttribute("role", "dialog");
    drawer.setAttribute("aria-modal", "true");
    drawer.inert = false;
    d.closeDrawerBtn.focus();
  }
  var lotteryTrigger = null;
  function closeAll() {
    d.lotteryDrawer.classList.remove("open");
    d.lotteryDrawer.inert = true;
    d.drawerOverlay.classList.remove("open");
    d.lotteryDrawer.removeAttribute("aria-modal");
    document.getElementById("consoleMain").inert = false;
    document.getElementById("consoleSidebar").inert = window.matchMedia("(max-width: 900px)").matches;
  }
  function openLottery() {
    lotteryTrigger = document.activeElement;
    workspace.closeNavigation();
    openDrawer(d.lotteryDrawer);
    loadCampaign(); loadExchangeSku();
  }
  function closeLottery() {
    closeAll();
    var target = lotteryTrigger;
    if (!target || target.closest("[inert]") || !target.getClientRects().length || getComputedStyle(target).visibility !== "visible") {
      target = qs("#navToggleBtn");
    }
    target.focus();
  }
  function openUserCenter() { workspace.go("settings"); }

  // ---- 积分兑换 ----
  var exchangeSku = null; // 服务端返回的 SKU 缓存信息。
  var exchangeGeneration = 0;
  function loadExchangeSku() {
    var generation = ++exchangeGeneration;
    apiRequest("/raffle/activity/query_sku_product_list_by_activity_id?activityId=" + CONFIG.ACTIVITY_ID, {
      method: "POST"
    }).then(function(r) {
      if (generation !== exchangeGeneration) return;
      var list = r.data || [];
      exchangeSku = list.length > 0 ? list[0] : null;
      if (exchangeSku) {
        var cost = exchangeSku.productAmount || 0;
        var surplus = exchangeSku.stockCountSurplus || 0;
        var info = cost + " 积分 = 1 次抽奖机会";
        if (surplus > 0) info += "（剩余库存: " + surplus + "）";
        else info += "（库存不足）";
        if (d.exchangeInfo) d.exchangeInfo.textContent = info;
        qs("#walletExchangeInfo").textContent = info;
        updateExchangeBtn();
      } else {
        if (d.exchangeInfo) d.exchangeInfo.textContent = "暂无可兑换商品";
        qs("#walletExchangeInfo").textContent = "当前活动暂无可兑换商品";
        updateExchangeBtn();
      }
    }).catch(function() {
      if (generation !== exchangeGeneration) return;
      if (d.exchangeInfo) d.exchangeInfo.textContent = "加载兑换信息失败";
      qs("#walletExchangeInfo").textContent = "兑换价格暂时无法查询，请刷新重试";
      exchangeSku = null;
      disableExchange("兑换价格待确认");
    });
  }

  function updateExchangeBtn() {
    if (exchangeSubmitting) { disableExchange("兑换中..."); return; }
    if (!exchangeSku) { disableExchange("暂无可兑换商品"); return; }
    if (!creditBalanceKnown) { disableExchange("积分余额待确认，请刷新"); return; }
    var cost = exchangeSku.productAmount || 0;
    var surplus = exchangeSku.stockCountSurplus || 0;
    var currentCredit = parseFloat(d.creditMetric.textContent) || 0;
    if (surplus <= 0) { disableExchange("库存不足"); return; }
    if (currentCredit < cost) { disableExchange("积分不足，需要 " + cost + " 积分"); return; }
    // 启用兑换按钮。
    if (d.exchangeBtn) { d.exchangeBtn.disabled = false; d.exchangeBtn.textContent = "兑换 1 次抽奖机会（消耗 " + cost + " 积分）"; }
    if (d.ucExchangeBtn) { d.ucExchangeBtn.disabled = false; d.ucExchangeBtn.textContent = "兑换 1 次抽奖机会（" + cost + " 积分）"; }
    if (d.ucExchangeHint) { d.ucExchangeHint.hidden = true; }
  }

  function disableExchange(msg) {
    if (d.exchangeBtn) { d.exchangeBtn.disabled = true; d.exchangeBtn.textContent = msg || "无法兑换"; }
    if (d.ucExchangeBtn) { d.ucExchangeBtn.disabled = true; d.ucExchangeBtn.textContent = msg || "无法兑换"; }
    if (d.ucExchangeHint && msg) { d.ucExchangeHint.hidden = false; d.ucExchangeHint.textContent = msg; }
  }

  function doExchange() {
    if (exchangeSubmitting) return;
    if (!exchangeSku) { toast("暂无可兑换商品"); return; }
    if (!creditBalanceKnown) { toast("积分余额待确认，请刷新后再兑换"); return; }
    var cost = exchangeSku.productAmount || 0;
    var currentCredit = parseFloat(d.creditMetric.textContent) || 0;
    if (currentCredit < cost) { toast("积分不足，先签到赚积分"); return; }
    exchangeSubmitting = true;
    busy(d.exchangeBtn, true);
    if (d.exchangeBtn) d.exchangeBtn.textContent = "兑换中...";
    if (d.ucExchangeBtn) { busy(d.ucExchangeBtn, true); d.ucExchangeBtn.textContent = "兑换中..."; }
    apiRequest("/raffle/activity/credit_pay_exchange_sku_by_token", {
      method: "POST",
      body: JSON.stringify({ sku: exchangeSku.sku, requestId: crypto.randomUUID() })
    }).then(function() {
      toast("兑换成功，获得 1 次抽奖机会");
      refreshHistoriesIfVisible();
      loadCampaign().catch(function(){});
    }).catch(function(e) {
      toast(e.message || "兑换失败");
    }).finally(function() {
      exchangeSubmitting = false;
      busy(d.exchangeBtn, false); updateExchangeBtn();
      if (d.ucExchangeBtn) { busy(d.ucExchangeBtn, false); updateExchangeBtn(); }
    });
  }

  // ---- 工具函数 ----
  function busy(el, v) { if (el) { el.disabled = v; el.style.opacity = v?"0.5":""; } }

  // 暴露给 HTML 内联 onclick 处理器。
  window._uc = openUserCenter;
  window._lottery = openLottery;

  // ===== 事件绑定 =====
  d.userMenuBtn.onclick = openUserCenter;
  d.userCenterBtn.onclick = openUserCenter;
  d.openLotteryBtn.onclick = openLottery;
  if (d.mobileLotteryBtn) d.mobileLotteryBtn.onclick = openLottery;
  d.closeDrawerBtn.onclick = closeLottery;
  d.drawerOverlay.onclick = closeLottery;
  d.lotteryDrawer.inert = true;
  document.querySelectorAll("[data-open-lottery]").forEach(function(btn) { btn.onclick = openLottery; });
  qs("#refreshDrawHistoryBtn").onclick = renderDrawHistory;
  qs("#refreshOverviewBtn").onclick = function() { loadDisplayConfig(); loadCampaign(); workspace.refreshPricing(); };
  qs("#refreshWalletBtn").onclick = function() { loadCampaign(); loadExchangeSku(); renderCreditLedger(); };
  d.drawBtn.onclick = draw;
  d.refreshCampaign.onclick = function() {
    if (d.refreshCampaign) {
      d.refreshCampaign.classList.add("refreshing");
      d.refreshCampaign.textContent = "刷新中";
    }
    loadCampaign().then(function(){ toast("已刷新"); }).catch(function(e){ toast(e.message); }).finally(function() {
      if (d.refreshCampaign) {
        d.refreshCampaign.classList.remove("refreshing");
        d.refreshCampaign.textContent = "刷新";
      }
    });
  };
  d.logoutBtn.onclick = logout;
  if (d.exchangeBtn) d.exchangeBtn.onclick = doExchange;
  if (d.signInBtn) d.signInBtn.onclick = signIn;
  if (d.ucSignInBtn) d.ucSignInBtn.onclick = signIn;
  if (d.ucExchangeBtn) d.ucExchangeBtn.onclick = doExchange;

  // 上下文菜单。
  document.addEventListener("click", function() { d.contextMenu.style.display = "none"; });
  d.contextMenu.querySelector("[data-action=delete]").onclick = function() {
    if (ctxTargetId) deleteConv(ctxTargetId); d.contextMenu.style.display = "none";
  };
  d.contextMenu.querySelector("[data-action=rename]").onclick = function() {
    if (ctxTargetId) renameConv(ctxTargetId); d.contextMenu.style.display = "none";
  };

  // 重命名对话框。
  d.renameConfirm.onclick = function() {
    var n = d.renameInput.value.trim();
    if (n && ctxTargetId) {
      var c = chatState.conversations.find(function(c){return c.id===ctxTargetId;});
      if (c) { c.title = n; saveChats(); renderChats(); }
    }
    d.renameDialog.close();
  };
  d.renameCancel.onclick = function() { d.renameDialog.close(); };
  d.renameInput.onkeydown = function(e) { if (e.key==="Enter") d.renameConfirm.click(); };
  d.renameDialog.addEventListener("close", function() {
    if (window.matchMedia("(max-width: 900px)").matches) qs("#navToggleBtn").focus();
  });
  d.renameDialog.onclick = function(e) {
    if (e.target !== d.renameDialog) return;
    var r = d.renameDialog.getBoundingClientRect();
    if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) d.renameDialog.close();
  };

  // Chat 对话。
  d.newChatBtn.onclick = newChat;
  d.clearChatBtn.onclick = function() {
    if (!confirm("确定清空当前对话吗？")) return;
    var a = activeConv(); a.messages = []; a.title = "新的对话"; saveChats(); renderChats();
  };
  d.chatForm.onsubmit = function(e) { e.preventDefault(); ask(d.msgInput.value); };
  d.msgInput.onkeydown = function(e) { if (e.key==="Enter"&&!e.shiftKey) { e.preventDefault(); d.chatForm.requestSubmit(); } };
  d.msgInput.oninput = function() {
    d.msgInput.style.height = "auto";
    d.msgInput.style.height = Math.min(d.msgInput.scrollHeight, 150)+"px";
  };

  // 全局快捷键。
  document.addEventListener("keydown", function(e) {
    if (d.lotteryDrawer.classList.contains("open")) {
      if (e.key === "Escape") { e.preventDefault(); closeLottery(); }
      if (e.key === "Tab") {
        var nodes = Array.from(d.lotteryDrawer.querySelectorAll("button:not(:disabled)")).filter(function(el) { return el.getClientRects().length > 0; });
        var first = nodes[0], last = nodes[nodes.length - 1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
      }
      return;
    }
    if ((e.metaKey||e.ctrlKey) && e.key==="k") {
      e.preventDefault(); workspace.go("chat");
      setTimeout(function() { d.msgInput.focus(); }, 0);
    }
  });

  // 活动编号就绪后才加载工作区记录，避免启动时抢用默认活动。
  renderWheel();
  renderChats();
  healthCheck();
  resolveActivityId()
    .then(function() { return loadDisplayConfig(); })
    .then(function() {
      loadCampaign();
      loadExchangeSku();
      workspace.refreshPricing();
      workspace.start();
      workspaceReady = true;
    })
    .catch(function(){});
  setInterval(healthCheck, 8000);
}
