/**
 * 用户端主应用：登录门禁、工作台数据、转盘抽奖、签到兑换和 AI 对话。
 * 依赖：config.js → api-client.js；鉴权 Token 仅存 sessionStorage（CONFIG.AUTH_KEY）。
 */
var auth = readAuth();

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
    function whenModulesReady(cb) {
      function check() {
        if (window.ConsoleGame && window.ConsoleOps && window.ConsoleHistories && window.ConsoleShared) {
          cb();
        } else {
          setTimeout(check, 16);
        }
      }
      if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", check);
      } else {
        check();
      }
    }
    whenModulesReady(function() {
      try { initApp(); } catch (e) { console.error("[init-debug] initApp failed:", e && e.stack || e); }
    });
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
  var loadCampaignSeq = 0;
  var chatbotEnabled = true;
  var activityDisplayReady = true;
  var metricsLoading = true;
  var exchangeSubmitting = false;
  var creditBalanceKnown = false;
  var workspaceReady = false;
  var histories = window.ConsoleHistories.mountHistories({
    drawHistoryList: d.drawHistoryList,
    creditLedgerList: d.creditLedgerList,
    postJson: postJson,
    esc: esc
  });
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
  var activityPools = ActivityPools.mount(qs("#activityPoolList"), {onChange: function() { loadCampaign().catch(function() {}); histories.renderCreditLedger(); }});
  var rewardTasks = RewardTasks.mount(d.rewardTaskList, {
    isVisible: isActivitiesOpen,
    onDelivered: function() { loadCampaign().catch(function() {}); histories.renderCreditLedger(); }
  });
  var signHistory = SignInHistory.mount(d.signHistoryList, function() {
    loadCampaign().catch(function() {});
    histories.renderCreditLedger();
  });
  var game = window.ConsoleGame.mountGame({
    d: d, qs: qs, auth: auth, config: CONFIG, workspace: workspace,
    apiRequest: apiRequest, postJson: postJson, toast: toast, busy: busy, esc: esc,
    loadCampaign: loadCampaign,
    refreshHistoriesIfVisible: refreshHistoriesIfVisible,
    showCreditBalance: showCreditBalance,
    applyActivityGate: applyActivityGate,
    applyChatbotGate: applyChatbotGate,
    updateExchangeBtn: updateExchangeBtn,
    loadExchangeSku: loadExchangeSku,
    flags: {
      activityDisplayReady: function() { return activityDisplayReady; },
      pendingAssistant: function() { return game.pendingAssistant(); },
      metricsLoading: function() { return metricsLoading; },
      chatbotEnabled: function() { return chatbotEnabled; },
      onChatbotDisabled: function() { chatbotEnabled = false; applyChatbotGate(); }
    }
  });

  function showCreditBalance(value) {
    creditBalanceKnown = value !== null && value !== undefined && String(value).trim() !== ""
      && Number.isFinite(Number(value));
    var text = creditBalanceKnown ? String(value) : "—";
    d.creditMetric.textContent = d.ucCredit.textContent = text;
    d.creditDisplay.textContent = "积分: " + text;
    window.ConsoleShared.mirror("[data-credit-balance]", text);
    window.ConsoleShared.mirror("[data-balance-status]", creditBalanceKnown ? "已核实当前余额" : "余额暂时无法确认，请刷新重试");
    updateExchangeBtn();
  }

  function postJson(path, extra) {
    return apiRequest(path, Object.assign({ method: "POST", body: "{}" }, extra || {}));
  }

  // formatTime / isRandomCreditAward / AWARD_STATE_LABEL 已迁至 src/console-shared.ts（TS 检查），经 window.ConsoleShared 桥接。

  function isActivitiesOpen() {
    return workspace.activePage() === "activities";
  }

  /** 业务操作后只刷新正在显示的记录；不重新创建任何参与／领取请求。 */
  function refreshHistoriesIfVisible() {
    var page = workspace.activePage();
    if (page === "activities") renderActivityHistories();
    else if (page === "wallet") histories.renderCreditLedger();
    else if (page === "usage") usageBills.refresh();
  }

  function renderActivityHistories() {
    histories.renderDrawHistory();
    activityPools.refresh();
    rewardTasks.refresh();
    signHistory.refresh();
  }

  function refreshWorkspace(page, initial) {
    if (!initial) game.closeAll();
    if (workspaceReady && ["overview", "activities", "wallet"].indexOf(page) >= 0) loadCampaign();
    if (workspaceReady && ["overview", "chat", "usage", "settings"].indexOf(page) >= 0) workspace.refreshPricing();
    if (page === "activities") renderActivityHistories();
    if (page === "wallet") { loadExchangeSku(); histories.renderCreditLedger(); }
    if (page === "usage") usageBills.refresh();
    if (page === "settings") accountSettings.refresh();
  }

  
  
  // ---- Chatbot 门禁 / 活动展示 ----
  function applyActivityGate(state) {
    var preparing = state !== "active" && state !== "online";
    if (d.drawBtn) {
      d.drawBtn.disabled = game.drawing() || preparing || !activityDisplayReady || metricsLoading || !game.hasAwards();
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
    if (d.sendBtn) d.sendBtn.disabled = disabled || game.pendingAssistant();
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

  // isMetricPlaceholder / mirror / readJson / chatKeyFor / defaultChats 已迁至 src/console-shared.ts。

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
      if (window.ConsoleShared.isMetricPlaceholder(el.textContent)) {
        el.textContent = "加载中";
        el.classList.add("loading");
      }
    });
    if (d.creditDisplay) {
      var cur = d.creditDisplay.textContent.replace(/^积分:\s*/, "");
      if (window.ConsoleShared.isMetricPlaceholder(cur)) d.creditDisplay.textContent = "积分: ...";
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
          window.ConsoleShared.mirror("[data-activity-title]", d.activityLabel.textContent);
        }
        if (d.activityCopy) {
          d.activityCopy.textContent = data.copy || "";
          d.activityCopy.style.display = data.copy ? "" : "none";
        }
        chatbotEnabled = data.chatbotEnabled !== false;
        applyChatbotGate();
        activityDisplayReady = data.state === "online" || data.state === "active";
        window.ConsoleShared.mirror("[data-activity-status]", activityDisplayReady ? "活动开放中" : "活动准备中");
        applyActivityGate(data.state);
      })
      .catch(function() {
        if (d.activityLabel) d.activityLabel.textContent = "活动 " + CONFIG.ACTIVITY_ID;
        window.ConsoleShared.mirror("[data-activity-title]", "活动 " + CONFIG.ACTIVITY_ID);
        window.ConsoleShared.mirror("[data-activity-status]", "活动展示暂时无法查询");
      });
  }


  // ---- 健康检查（经 gateway）——已迁至 src/console-ops.ts（TS 检查）。
  // 优先级规则（不覆盖 loadCampaign 的业务错误提示）随模块走。
  var consoleOps = window.ConsoleOps.mountHealthCheck({
    apiBase: CONFIG.API_BASE,
    statusDot: d.apiStatusDot,
    statusText: d.apiStatusText
  });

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
        window.ConsoleShared.mirror("[data-day-surplus]", d.dayMetric.textContent);
        if (!d.drawResult.textContent.startsWith("恭喜")) {
          d.drawResult.textContent = Number(r.data?.totalCountSurplus || 0) > 0
            ? "准备好了，点击 GO 开始抽奖" : "暂无可用抽奖次数";
        }
      }).catch(function() {
        if (seq !== loadCampaignSeq) return;
        d.surplusMetric.textContent = d.dayMetric.textContent = d.ucSurplus.textContent = "—";
        window.ConsoleShared.mirror("[data-day-surplus]", "—");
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
        game.applySignStatus(r.data);
      }).catch(function(e) {
        if (seq !== loadCampaignSeq) return;
        if (d.signInStatus) d.signInStatus.textContent = e.message || "签到状态暂时无法查询";
        window.ConsoleShared.mirror("[data-sign-status]", "待确认");
        window.ConsoleShared.mirror("[data-sign-message]", e.message || "签到状态暂时无法查询，请刷新重试");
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
        game.setAwards(r.data || []);
      }).catch(function() {
        if (seq !== loadCampaignSeq) return;
        game.setAwards(null);
        errors.push("加载奖品列表失败");
      })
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


  // ---- 签到 ----




  // ---- Chat 对话 ----
  // ---- Chat 会话列表 ----





  /** 调用 chatbot 服务；失败退积分由后端处理，前端仅展示余额与错误提示。 */




  // ---- 轮盘面板；其他能力使用独立工作区 ----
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
  window._lottery = function() { game.openLottery(); };

  // ===== 事件绑定 =====
  document.addEventListener("console:refresh", function() {
    if (!workspaceReady) return;
    var page = workspace.activePage();
    if (page === "overview") loadDisplayConfig();
    refreshWorkspace(page, true);
  });
  d.userMenuBtn.onclick = openUserCenter;
  d.userCenterBtn.onclick = openUserCenter;
  d.lotteryDrawer.inert = true;
  qs("#refreshDrawHistoryBtn").onclick = histories.renderDrawHistory;
  qs("#refreshOverviewBtn").onclick = function() { loadDisplayConfig(); loadCampaign(); workspace.refreshPricing(); };
  qs("#refreshWalletBtn").onclick = function() { loadCampaign(); loadExchangeSku(); histories.renderCreditLedger(); };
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
  if (d.ucExchangeBtn) d.ucExchangeBtn.onclick = doExchange;

  // 上下文菜单。
  document.addEventListener("click", function() { d.contextMenu.style.display = "none"; });

  // 重命名对话框。

  // 首页 AI 对话快捷输入岛与建议胶囊
  var quickChatForm = qs("#quickChatForm");
  var quickChatInput = qs("#quickChatInput");
  if (quickChatForm && quickChatInput) {
    quickChatForm.onsubmit = function(e) {
      e.preventDefault();
      var text = quickChatInput.value.trim();
      if (!text) return;
      quickChatInput.value = "";
      workspace.go("chat");
      setTimeout(function() {
        if (d.msgInput) {
          d.msgInput.value = text;
          if (d.chatForm) d.chatForm.requestSubmit();
        }
      }, 80);
    };
  }
  document.querySelectorAll("[data-prompt]").forEach(function(btn) {
    btn.onclick = function() {
      var prompt = btn.getAttribute("data-prompt");
      if (!prompt) return;
      workspace.go("chat");
      setTimeout(function() {
        if (d.msgInput) {
          d.msgInput.value = prompt;
          if (d.chatForm) d.chatForm.requestSubmit();
        }
      }, 80);
    };
  });
  var overviewSignInBtn = qs("#overviewSignInBtn");
  if (overviewSignInBtn) {
    overviewSignInBtn.onclick = function() {
      if (d.signInBtn) d.signInBtn.click();
    };
  }

  // 全局快捷键已随聊天/抽奖域迁至 src/console-game.ts。
  // 活动编号就绪后才加载工作区记录，避免启动时抢用默认活动。
  game.renderWheel();
  game.renderChats();
  consoleOps.run();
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
  setInterval(consoleOps.run, 8000);
}
