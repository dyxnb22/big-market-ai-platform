/**
 * 控制台页游戏域模块：转盘抽奖、每日签到、AI 聊天会话（app.js 渐进 TS 化）。
 *
 * 通过 mountGame(deps) 挂载：deps 是 app.js 侧的真实耦合面（元素表、请求封装、
 * 业务回调、共享标志的访问器），会话/抽奖/签到的可变状态自本模块起内聚于此。
 * app.js 通过 window.ConsoleGame 桥接调用。
 */
import { defaultChats, isRandomCreditAward, mirror, readJson } from './console-shared';

declare const createChatRequestId: () => string;

export interface GameDeps {
  d: Record<string, any>;
  qs: (sel: string) => any;
  auth: { userId: string };
  /** ACTIVITY_ID 由 app.js 的 resolveActivityId 原地更新，须传对象引用。 */
  config: { ACTIVITY_ID: any; CHANNEL: string; SOURCE: string };
  workspace: { go: (page: string) => void; closeNavigation: () => void };
  apiRequest: (path: string, opts?: any, ext?: any) => Promise<any>;
  postJson: (path: string, extra?: any) => Promise<any>;
  toast: (msg: string) => void;
  busy: (el: any, v: boolean) => void;
  esc: (v: unknown) => string;
  loadCampaign: () => Promise<void>;
  refreshHistoriesIfVisible: () => void;
  showCreditBalance: (v: any) => void;
  applyActivityGate: (state: string) => void;
  updateExchangeBtn: () => void;
  loadExchangeSku: () => void;
  flags: {
    activityDisplayReady: () => boolean;
    pendingAssistant: () => boolean;
    metricsLoading: () => boolean;
    chatbotEnabled: () => boolean;
    /** 管理端关闭 AI 对话时回调：app.js 置位标志并刷新门控 UI。 */
    onChatbotDisabled: () => void;
  };
}

export function mountGame(deps: GameDeps): Record<string, any> {
  const { d, qs, auth, config, workspace, apiRequest, postJson, toast, busy, esc } = deps;

  // ---- 会话与聊天状态 ----
  const chatKey = "lucky-draw-chats-" + (auth.userId || "anon");
  let chatState = readJson(chatKey, defaultChats());
  let pendingAssistant = false;
  let ctxTargetId: string | null = null;

  function saveChats(): void { localStorage.setItem(chatKey, JSON.stringify(chatState)); }

  // ---- 抽奖/轮盘状态 ----
  let awards: any[] = [];
  let rotation = 0;
  let drawing = false;

  // ---- 签到状态 ----
  let signedToday = false;
  let signState: any = null;
  let signPollTimer: any = null;
  let signInSubmitting = false;

  function renderWheel(): void {
    if (!awards.length) { d.wheel.replaceChildren(); return; }
    const seg = 360 / awards.length;
    const colors = ["#5674a9", "#416888", "#527f84", "#7b73a1", "#48608f", "#52769c", "#637aa4", "#467982"];
    const grad = awards.map((a: any, i: number) => colors[i % colors.length] + " " + (i * seg) + "deg " + ((i + 1) * seg) + "deg").join(", ");
    d.wheel.style.background = "conic-gradient(" + grad + ")";
    d.wheel.innerHTML = "";
    const mobile = window.innerWidth < 640;
    // 让标签保持在圆形内部，避免被 border-radius 裁切。
    const fontSize = mobile ? (awards.length > 6 ? 9 : 11) : (awards.length > 8 ? 10 : awards.length > 6 ? 12 : 14);
    const labelWidth = mobile ? (awards.length > 6 ? 54 : 70) : (awards.length > 6 ? 68 : 90);
    const radius = mobile ? 72 : 112;
    awards.forEach((award: any, i: number) => {
      const el = document.createElement("span");
      el.className = "wheel-label";
      el.style.fontSize = fontSize + "px";
      el.style.width = labelWidth + "px";
      el.style.marginLeft = "-" + (labelWidth / 2) + "px";
      el.style.transform = "rotate(" + (i * seg + seg / 2) + "deg) translateY(-" + radius + "px) rotate(90deg)";
      el.textContent = award.awardTitle || ("奖品" + (i + 1));
      d.wheel.appendChild(el);
    });
  }

  function setAwards(list: any[]): void {
    awards = list || [];
    renderWheel();
  }

  function draw(): void {
    if (drawing) return;
    if (!deps.flags.activityDisplayReady() || deps.flags.metricsLoading() || !awards.length) {
      toast("活动数据尚未就绪，请稍后再试");
      return;
    }
    drawing = true;
    busy(d.drawBtn, true);
    d.drawBtn.textContent = "抽奖中...";
    apiRequest("/raffle/activity/draw_by_token", {
      method: "POST", body: JSON.stringify({ activityId: config.ACTIVITY_ID })
    }).then((r: any) => {
      const title = r.data?.awardTitle || "奖品";
      const idx = Math.max(0, awards.findIndex((a: any) => a.awardId === r.data?.awardId));
      const seg = 360 / awards.length;
      rotation = (rotation + 1440 + (360 - idx * seg - seg / 2)) % 5760;
      d.wheel.style.transform = "rotate(" + rotation + "deg)";
      const displayTitle = isRandomCreditAward(title) ? title + "（到账状态请查看钱包流水）" : title;
      d.drawResult.textContent = "恭喜获得：" + displayTitle;
      deps.refreshHistoriesIfVisible();
      setTimeout(() => { deps.loadCampaign(); }, 1200);
    }).catch((e: any) => { toast(e.message); })
      .finally(() => {
        drawing = false;
        busy(d.drawBtn, false);
        deps.applyActivityGate(deps.flags.activityDisplayReady() ? "active" : "offline");
        d.drawBtn.textContent = "GO";
      });
  }

  function requestSignIn(retry: boolean): Promise<any> {
    return postJson("/raffle/activity/calendar_sign_rebate_by_token").catch((e: any) => {
      if (!retry && (e.code === "0001" || e.code === "0007")) {
        return new Promise((resolve) => {
          setTimeout(() => { resolve(requestSignIn(true)); }, 800);
        });
      }
      throw e;
    });
  }

  function applySignStatus(data: any): void {
    signState = data;
    signedToday = data.signedToday === true;
    const state = data.rewardState || (signedToday ? "legacy_recorded" : "available");
    const pending = ["prepared", "dispatching", "legacy_pending", "legacy_recorded"].indexOf(state) >= 0;
    let label = signedToday ? (pending ? "查询签到到账" : "今日已签到") : "每日签到";
    if (!signedToday && pending) label = "继续确认签到";
    if (state === "declined") label = "重新申请签到";
    if (state === "ineligible") label = "积分达到签到门槛";
    if (state === "paused" || state === "unavailable") label = "签到暂未开放";
    if (state === "available" && data.rewardMinCredit !== null && data.rewardMinCredit !== undefined) {
      label = "签到 +" + data.rewardMinCredit + (data.rewardMaxCredit !== data.rewardMinCredit ? "–" + data.rewardMaxCredit : "") + " 积分";
    }
    [d.signInBtn, d.ucSignInBtn].forEach((btn: any) => {
      if (!btn) return;
      btn.textContent = label;
      btn.classList.toggle("done", signedToday && !pending);
      btn.disabled = signInSubmitting || (!signedToday && data.canClaim === false);
    });
    const status = pending ? "待确认" : state === "declined" ? "未授予"
      : state === "ineligible" ? "未达条件" : state === "paused" || state === "unavailable" ? "未开放"
        : signedToday ? "已签到" : "未签到";
    if (d.ucSigned) d.ucSigned.textContent = status;
    mirror("[data-sign-status]", status);
    mirror("[data-sign-message]", data.message || "");
    if (d.signInStatus) d.signInStatus.textContent = data.message || "";
    const ruleText = qs("#signRuleText");
    if (ruleText && data.rewardMinCredit !== null && data.rewardMinCredit !== undefined) {
      ruleText.textContent = "今日签到奖励 " + data.rewardMinCredit +
        (data.rewardMaxCredit !== data.rewardMinCredit ? "–" + data.rewardMaxCredit : "") + " 积分" +
        (data.holdingThreshold ? "；持有积分低于 " + data.holdingThreshold + " 可领" : "");
    }
  }

  function pollSignStatus(attempts: number): void {
    clearTimeout(signPollTimer);
    apiRequest("/rewards/sign-in").then((r: any) => {
      const data = r.data || {};
      applySignStatus(data);
      if (["prepared", "dispatching", "legacy_pending"].indexOf(data.rewardState) >= 0 && attempts > 0) {
        signPollTimer = setTimeout(() => { pollSignStatus(attempts - 1); }, 2000);
      } else if (data.rewardState === "delivered" || data.rewardState === "legacy_delivered") {
        deps.loadCampaign().catch(() => { });
        deps.refreshHistoriesIfVisible();
      }
    }).catch(() => { });
  }

  function signIn(): void {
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
    requestSignIn(false).then((r: any) => {
      const data = r.data || {};
      applySignStatus(data);
      toast(data.message || "签到申请已记录，到账状态请查询");
      if (data.creditBalance !== undefined && data.creditBalance !== null) {
        deps.showCreditBalance(data.creditBalance);
      }
      deps.refreshHistoriesIfVisible();
      deps.loadCampaign().catch(() => { });
      pollSignStatus(12);
    }).catch((e: any) => {
      if (e.code === "0003" || e.code === "0004" || (e.message && e.message.indexOf("已签到") >= 0)) {
        treatSignedIn();
        toast("今日已签到，明天再来");
        deps.loadCampaign().catch(() => { });
      } else {
        if (d.signInBtn) { d.signInBtn.textContent = "每日签到"; d.signInBtn.classList.remove("done"); }
        if (d.ucSignInBtn) { d.ucSignInBtn.textContent = "每日签到"; d.ucSignInBtn.classList.remove("done"); }
        toast(e.message || "签到失败，请稍后重试");
      }
    }).finally(() => {
      signInSubmitting = false;
      busy(d.signInBtn, false); busy(d.ucSignInBtn, false);
      if (signState) applySignStatus(signState);
    });
  }

  function treatSignedIn(): void {
    signedToday = true;
    if (d.signInBtn) { d.signInBtn.textContent = "今日已签到"; d.signInBtn.classList.add("done"); }
    if (d.ucSignInBtn) { d.ucSignInBtn.textContent = "今日已签到"; d.ucSignInBtn.classList.add("done"); }
    if (d.signInStatus) d.signInStatus.textContent = "今日已完成签到";
    if (d.ucSigned) d.ucSigned.textContent = "已签到";
    mirror("[data-sign-status]", "已签到");
  }

  // ---- Chat 会话 ----
  function activeConv(): any {
    if (!chatState.conversations.length) {
      const id = crypto.randomUUID();
      chatState.conversations.push({ id, title: "新的对话", messages: [] });
      chatState.activeId = id;
    }
    return chatState.conversations.find((c: any) => c.id === chatState.activeId) || chatState.conversations[0];
  }

  function createMsgElement(m: any): HTMLElement {
    const el = document.createElement("div");
    el.className = "message " + m.role;
    let content;
    if (m.role === "assistant") {
      if (typeof marked !== "undefined" && typeof DOMPurify !== "undefined") {
        content = DOMPurify.sanitize(marked.parse(m.content, { breaks: true, gfm: true }));
      } else {
        content = esc(m.content);
      }
    } else {
      content = esc(m.content);
    }
    el.innerHTML = '<div class="avatar">' + (m.role === "user" ? "我" : "AI") + '</div><div class="bubble">' + content + '</div>';
    return el;
  }

  function renderConvListSidebar(): void {
    const active = activeConv();
    d.convTitle.textContent = active.title;
    d.convList.innerHTML = "";
    chatState.conversations.forEach((c: any) => {
      const el = document.createElement("div");
      el.className = "conversation-item" + (c.id === chatState.activeId ? " active" : "");
      const last = c.messages.length ? c.messages[c.messages.length - 1].content.slice(0, 30) : "";
      el.innerHTML = '<button class="conv-content" type="button"><span class="conv-title">' + esc(c.title) + '</span><span class="conv-preview">' + esc(last) + '</span></button><button class="conv-menu-btn" type="button" aria-label="对话操作：' + esc(c.title) + '">⋯</button>';
      el.querySelector(".conv-content").onclick = function () {
        chatState.activeId = c.id; saveChats(); renderChats();
        workspace.closeNavigation();
        qs("#chatHeading").focus({ preventScroll: true });
      };
      el.querySelector(".conv-menu-btn").onclick = function (e: Event) {
        e.stopPropagation(); ctxTargetId = c.id;
        const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
        d.contextMenu.style.display = "block";
        d.contextMenu.style.left = Math.min(r.left, window.innerWidth - 150) + "px";
        d.contextMenu.style.top = (r.bottom + 4) + "px";
      };
      d.convList.appendChild(el);
    });
  }

  function renderChats(): void {
    const active = activeConv();
    renderConvListSidebar();

    d.msgList.innerHTML = "";
    if (active.messages.length === 0 && !pendingAssistant) {
      d.msgList.innerHTML =
        '<div class="welcome-message">' +
        '<h1>你好，' + esc(auth.userId || "用户") + '</h1>' +
        '<p class="welcome-sub">我是 Lucky Draw AI 助手，可以回答你的问题。</p>' +
        '<p class="welcome-sub">签到与奖励在「活动与奖励」，消费记录在「使用账单」。</p>' +
        '<div class="suggestion-row">' +
        '<button data-s="这个平台有哪些功能？">平台有哪些功能？</button>' +
        '<button data-s="如何参与抽奖活动？">如何参与抽奖？</button>' +
        '<button data-s="积分可以用来做什么？">积分有什么用？</button>' +
        '<button data-s="介绍一下这个抽奖平台">介绍平台</button>' +
        '</div></div>';
      d.msgList.querySelectorAll("[data-s]").forEach((b: any) => {
        b.onclick = function () { d.msgInput.value = b.dataset.s; d.msgInput.focus(); };
      });
    } else {
      active.messages.forEach((m: any) => {
        d.msgList.appendChild(createMsgElement(m));
      });
    }
    if (pendingAssistant) {
      const typing = document.createElement("div");
      typing.className = "message assistant typing";
      typing.innerHTML = '<div class="avatar">AI</div><div class="bubble"><span class="typing-dots">思考中...</span></div>';
      d.msgList.appendChild(typing);
    }
    d.msgList.scrollTop = d.msgList.scrollHeight;
  }

  function addMsg(role: string, content: string, payload: any, conversation: any): void {
    const a = conversation || activeConv();
    a.messages.push({ role, content, payload, at: Date.now() });
    if (role === "user" && a.title === "新的对话") a.title = content.slice(0, 18);
    saveChats(); renderChats();
  }

  /** 调用 chatbot 服务；失败退积分由后端处理，前端仅展示余额与错误提示。 */
  function ask(text: string): void {
    text = text.trim(); if (!text) return;
    if (pendingAssistant) return;
    if (!deps.flags.chatbotEnabled()) { toast("AI 对话已在管理端关闭"); return; }
    const conversation = activeConv();
    const requestId = createChatRequestId();
    addMsg("user", text, { requestId }, conversation);
    d.msgInput.value = ""; d.msgInput.style.height = "auto";
    pendingAssistant = true;
    renderChats();
    busy(d.sendBtn, true);
    d.sendBtn.textContent = "...";
    apiRequest("/chatbot/ask", {
      method: "POST",
      body: JSON.stringify({ requestId, activityId: config.ACTIVITY_ID, message: text })
    }).then((r: any) => {
      pendingAssistant = false;
      const data = r.data || {};
      if (data.toolName === "disabled") {
        deps.flags.onChatbotDisabled();
        addMsg("assistant", data.answer || "AI 对话当前不可用。", { requestId }, conversation);
        return;
      }
      if (data.success === false) {
        addMsg("assistant", data.answer || "本次请求尚未完成，请查看用量账单。", { requestId }, conversation);
        return;
      }
      let answer = data.answer || r.info || "已处理。";
      if (data.creditDeducted && data.creditDeducted > 0) {
        answer += "\n\n---\n*本次消耗 " + data.creditDeducted + " 积分*";
      }
      addMsg("assistant", answer, { creditDeducted: data.creditDeducted, creditBalance: data.creditBalance,
        requestId, invocationId: data.invocationId }, conversation);
      // 更新积分展示。
      if (data.creditBalance !== undefined && data.creditBalance !== null) {
        deps.showCreditBalance(data.creditBalance);
        if (data.creditDeducted && data.creditDeducted > 0) {
          deps.refreshHistoriesIfVisible();
        }
      }
    }).catch((e: any) => {
      if (e.code === "0003" || (e.message && e.message.indexOf("积分不足") >= 0)) {
        addMsg("assistant", "积分不足，无法发送消息。请到「活动与奖励」签到或领取奖励，然后再试。扣费情况可在「使用账单」查询。", { requestId }, conversation);
      } else {
        addMsg("assistant", "请求失败：" + (e.message || "未知错误") + "。请到「使用账单」查询原请求状态。", { requestId }, conversation);
      }
    }).finally(() => {
      pendingAssistant = false;
      deps.refreshHistoriesIfVisible();
      busy(d.sendBtn, false);
      d.sendBtn.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none"><path d="M22 2L11 13M22 2l-7 20-4-9-9-4 20-7z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/></svg>';
      deps.applyChatbotGate();
    });
  }

  function newChat(): void {
    const id = crypto.randomUUID();
    chatState.conversations.unshift({ id, title: "新的对话", messages: [] });
    chatState.activeId = id; saveChats(); renderChats();
    workspace.go("chat");
  }

  function deleteConv(id: string): void {
    if (!confirm("确定删除该对话吗？")) return;
    if (chatState.conversations.length <= 1) {
      chatState.conversations[0].messages = [];
      chatState.conversations[0].title = "新的对话";
    } else {
      chatState.conversations = chatState.conversations.filter((c: any) => c.id !== id);
      if (chatState.activeId === id) chatState.activeId = chatState.conversations[0].id;
    }
    saveChats(); renderChats();
  }

  function renameConv(id: string): void {
    const c = chatState.conversations.find((c: any) => c.id === id);
    if (!c) return;
    workspace.closeNavigation();
    d.renameInput.value = c.title;
    d.renameDialog.showModal();
    d.renameInput.focus(); d.renameInput.select();
    ctxTargetId = id;
  }

  // ---- 轮盘抽屉 ----
  function openDrawer(drawer: any): void {
    drawer.classList.add("open");
    d.drawerOverlay.classList.add("open");
    document.getElementById("consoleMain")!.inert = true;
    document.getElementById("consoleSidebar")!.inert = true;
    drawer.setAttribute("role", "dialog");
    drawer.setAttribute("aria-modal", "true");
    drawer.inert = false;
    d.closeDrawerBtn.focus();
  }
  let lotteryTrigger: any = null;
  function closeAll(): void {
    d.lotteryDrawer.classList.remove("open");
    d.lotteryDrawer.inert = true;
    d.drawerOverlay.classList.remove("open");
    d.lotteryDrawer.removeAttribute("aria-modal");
    document.getElementById("consoleMain")!.inert = false;
    document.getElementById("consoleSidebar")!.inert = window.matchMedia("(max-width: 900px)").matches;
  }
  function openLottery(): void {
    lotteryTrigger = document.activeElement;
    workspace.closeNavigation();
    openDrawer(d.lotteryDrawer);
    deps.loadCampaign(); deps.loadExchangeSku();
  }
  function closeLottery(): void {
    closeAll();
    let target = lotteryTrigger;
    if (!target || target.closest("[inert]") || !target.getClientRects().length || getComputedStyle(target).visibility !== "visible") {
      target = qs("#navToggleBtn");
    }
    target.focus();
  }

  // ---- 事件接线（聊天/签到/抽奖域专属）----
  d.drawBtn.onclick = draw;
  if (d.signInBtn) d.signInBtn.onclick = signIn;
  if (d.ucSignInBtn) d.ucSignInBtn.onclick = signIn;
  d.openLotteryBtn.onclick = openLottery;
  if (d.mobileLotteryBtn) d.mobileLotteryBtn.onclick = openLottery;
  d.closeDrawerBtn.onclick = closeLottery;
  d.drawerOverlay.onclick = closeLottery;
  document.querySelectorAll("[data-open-lottery]").forEach((btn: any) => { btn.onclick = openLottery; });
  d.newChatBtn.onclick = newChat;
  d.clearChatBtn.onclick = function () {
    if (!confirm("确定清空当前对话吗？")) return;
    const a = activeConv(); a.messages = []; a.title = "新的对话"; saveChats(); renderChats();
  };
  d.chatForm.onsubmit = function (e: Event) { e.preventDefault(); ask(d.msgInput.value); };
  d.msgInput.onkeydown = function (e: KeyboardEvent) { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); d.chatForm.requestSubmit(); } };
  d.msgInput.oninput = function () {
    d.msgInput.style.height = "auto";
    d.msgInput.style.height = Math.min(d.msgInput.scrollHeight, 150) + "px";
  };
  d.contextMenu.querySelector("[data-action=delete]").onclick = function () {
    if (ctxTargetId) deleteConv(ctxTargetId); d.contextMenu.style.display = "none";
  };
  d.contextMenu.querySelector("[data-action=rename]").onclick = function () {
    if (ctxTargetId) renameConv(ctxTargetId); d.contextMenu.style.display = "none";
  };
  d.renameConfirm.onclick = function () {
    const n = d.renameInput.value.trim();
    if (n && ctxTargetId) {
      const c = chatState.conversations.find((c: any) => c.id === ctxTargetId);
      if (c) { c.title = n; saveChats(); renderChats(); }
    }
    d.renameDialog.close();
  };
  d.renameCancel.onclick = function () { d.renameDialog.close(); };
  d.renameInput.onkeydown = function (e: KeyboardEvent) { if (e.key === "Enter") d.renameConfirm.click(); };
  d.renameDialog.addEventListener("close", function () {
    if (window.matchMedia("(max-width: 900px)").matches) qs("#navToggleBtn").focus();
  });
  d.renameDialog.onclick = function (e: Event) {
    if (e.target !== d.renameDialog) return;
    const r = d.renameDialog.getBoundingClientRect();
    if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) d.renameDialog.close();
  };
  document.addEventListener("keydown", function (e: KeyboardEvent) {
    if (d.lotteryDrawer.classList.contains("open")) {
      if (e.key === "Escape") { e.preventDefault(); closeLottery(); }
      if (e.key === "Tab") {
        const nodes = Array.from(d.lotteryDrawer.querySelectorAll("button:not(:disabled)")).filter((el: any) => el.getClientRects().length > 0);
        const first = nodes[0], last = nodes[nodes.length - 1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
      }
      return;
    }
    if ((e.metaKey || e.ctrlKey) && e.key === "k") {
      e.preventDefault(); workspace.go("chat");
      setTimeout(function () { d.msgInput.focus(); }, 0);
    }
  });

  return {
    renderWheel, setAwards, draw, applySignStatus, signIn, renderChats, renderConvListSidebar,
    addMsg, ask, newChat, deleteConv, renameConv, activeConv, saveChats, closeLottery,
    openLottery, closeAll,
    pendingAssistant: () => pendingAssistant,
    drawing: () => drawing,
    hasAwards: () => awards.length > 0
  };
}

declare global {
  interface Window {
    ConsoleGame: { mountGame: typeof mountGame };
  }
}

window.ConsoleGame = { mountGame };
