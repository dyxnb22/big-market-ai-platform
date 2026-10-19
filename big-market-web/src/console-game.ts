/**
 * 控制台页游戏域模块：转盘抽奖、每日签到、AI 聊天会话（app.js 渐进 TS 化）。
 *
 * 通过 mountGame(deps) 挂载：deps 是 app.js 侧的真实耦合面（元素表、请求封装、
 * 业务回调、共享标志的访问器），会话/抽奖/签到的可变状态自本模块起内聚于此。
 * app.js 通过 window.ConsoleGame 桥接调用。
 */
import {
  calculateWheelRotation,
  defaultChats,
  fireConfetti,
  isRandomCreditAward,
  mirror,
  readJson,
} from './console-shared';
import { eventBus } from './event-bus';

declare const createChatRequestId: () => string;
declare const marked: any;
declare const DOMPurify: any;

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
  applyChatbotGate: () => void;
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
  let pendingConversationId: string | null = null;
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
    const grad = awards.map((_a: any, i: number) => colors[i % colors.length] + " " + (i * seg) + "deg " + ((i + 1) * seg) + "deg").join(", ");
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

  function setAwards(list: any[] | null): void {
    awards = Array.isArray(list) ? list : [];
    renderWheel();
    const preview = document.getElementById("overviewAwardList");
    if (!preview) return;
    preview.replaceChildren();
    if (!awards.length) {
      preview.textContent = list === null
        ? "奖品列表暂时无法查询，请刷新重试"
        : "当前活动暂无可展示奖品";
      return;
    }
    awards.forEach((award: any, index: number) => {
      const row = document.createElement("div");
      row.className = "prize-item-row";
      row.textContent = award.awardTitle || ("奖品" + (index + 1));
      preview.appendChild(row);
    });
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
    if (d.drawResult) {
      d.drawResult.classList.remove("revealed");
      d.drawResult.textContent = "好运旋转中，正在确定奖品...";
    }
    if (d.wheel) {
      d.wheel.classList.add("spinning");
    }

    apiRequest("/raffle/activity/draw_by_token", {
      method: "POST", body: JSON.stringify({ activityId: config.ACTIVITY_ID })
    }).then((r: any) => {
      const title = r.data?.awardTitle || "奖品";
      const idx = Math.max(0, awards.findIndex((a: any) => a.awardId === r.data?.awardId));
      rotation = calculateWheelRotation(rotation, idx, awards.length, 4);
      d.wheel.style.transform = "rotate(" + rotation + "deg)";

      const onAnimationDone = () => {
        if (d.wheel) d.wheel.classList.remove("spinning");
        const displayTitle = isRandomCreditAward(title) ? title + "（到账状态请查看钱包流水）" : title;
        if (d.drawResult) {
          d.drawResult.textContent = "恭喜获得：" + displayTitle;
          d.drawResult.classList.add("revealed");
        }
        fireConfetti(d.wheelWrap || d.wheel);

        eventBus.emit("draw:completed", {
          awardId: r.data?.awardId,
          awardTitle: title,
          activityId: config.ACTIVITY_ID,
        });

        deps.refreshHistoriesIfVisible();
        setTimeout(() => { deps.loadCampaign(); }, 500);

        drawing = false;
        busy(d.drawBtn, false);
        deps.applyActivityGate(deps.flags.activityDisplayReady() ? "active" : "offline");
        d.drawBtn.textContent = "GO";
      };

      let finished = false;
      const finishOnce = () => {
        if (finished) return;
        finished = true;
        d.wheel.removeEventListener("transitionend", finishOnce);
        clearTimeout(fallbackTimer);
        onAnimationDone();
      };
      d.wheel.addEventListener("transitionend", finishOnce, { once: true });
      const fallbackTimer = setTimeout(finishOnce, 4200);
    }).catch((e: any) => {
      if (d.wheel) d.wheel.classList.remove("spinning");
      if (d.drawResult) d.drawResult.textContent = "准备好了，点击 GO 开始抽奖";
      toast(e.message);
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
        eventBus.emit("credit:updated", { balance: Number(data.creditBalance), source: "signIn" });
      }
      eventBus.emit("sign:completed", { reward: data.message });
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

  function enhanceCodeBlocks(container: HTMLElement): void {
    const preElements = container.querySelectorAll("pre");
    preElements.forEach((pre) => {
      if (pre.parentElement?.classList.contains("code-block-wrapper")) return;

      const codeEl = pre.querySelector("code");
      if (!codeEl) return;

      let lang = "CODE";
      const className = codeEl.className || "";
      const match = className.match(/language-(\w+)/i);
      if (match && match[1]) {
        lang = match[1].toUpperCase();
      }

      const wrapper = document.createElement("div");
      wrapper.className = "code-block-wrapper";

      const header = document.createElement("div");
      header.className = "code-block-header";

      const langLabel = document.createElement("span");
      langLabel.className = "code-block-lang";
      langLabel.textContent = lang;

      const copyBtn = document.createElement("button");
      copyBtn.className = "code-copy-btn";
      copyBtn.type = "button";
      copyBtn.setAttribute("aria-label", "复制代码");
      copyBtn.innerHTML = '<svg class="ui-icon" style="width:13px;height:13px;" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/></svg><span class="copy-text">复制</span>';

      copyBtn.onclick = () => {
        const codeText = codeEl.textContent || "";
        if (navigator.clipboard) {
          navigator.clipboard.writeText(codeText).then(() => {
            copyBtn.classList.add("copied");
            const textSpan = copyBtn.querySelector(".copy-text");
            if (textSpan) textSpan.textContent = "已复制 ✓";
            setTimeout(() => {
              copyBtn.classList.remove("copied");
              if (textSpan) textSpan.textContent = "复制";
            }, 2000);
          }).catch(() => {
            if (typeof toast === "function") toast("复制失败，请手动选择复制");
          });
        }
      };

      header.append(langLabel, copyBtn);
      pre.parentNode?.insertBefore(wrapper, pre);
      wrapper.append(header, pre);
    });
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
    enhanceCodeBlocks(el);
    return el;
  }

  let currentStreamingTimer: any = null;

  function stopStreaming(): void {
    if (currentStreamingTimer) {
      clearInterval(currentStreamingTimer);
      currentStreamingTimer = null;
    }
  }

  function getDraftKey(id: string): string {
    return "bigmarket_chat_draft_" + id;
  }

  function saveDraftForActiveChat(): void {
    if (!chatState.activeId || !d.msgInput) return;
    const val = d.msgInput.value;
    if (val && val.trim().length > 0) {
      sessionStorage.setItem(getDraftKey(chatState.activeId), val);
    } else {
      sessionStorage.removeItem(getDraftKey(chatState.activeId));
    }
  }

  function restoreDraftForActiveChat(): void {
    if (!chatState.activeId || !d.msgInput) return;
    const saved = sessionStorage.getItem(getDraftKey(chatState.activeId));
    if (saved !== null && saved !== undefined) {
      d.msgInput.value = saved;
      d.msgInput.style.height = "auto";
      const h = Math.min(Math.max(d.msgInput.scrollHeight, 24), 160);
      d.msgInput.style.height = h + "px";
    } else {
      d.msgInput.value = "";
      d.msgInput.style.height = "auto";
    }
  }

  function clearDraftForActiveChat(): void {
    if (!chatState.activeId) return;
    sessionStorage.removeItem(getDraftKey(chatState.activeId));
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
      const contentBtn = el.querySelector<HTMLButtonElement>(".conv-content");
      if (contentBtn) {
        contentBtn.onclick = function () {
          saveDraftForActiveChat();
          chatState.activeId = c.id; saveChats(); renderChats();
          restoreDraftForActiveChat();
          workspace.closeNavigation();
          qs("#chatHeading").focus({ preventScroll: true });
        };
      }
      const menuBtn = el.querySelector<HTMLButtonElement>(".conv-menu-btn");
      if (menuBtn) {
        menuBtn.onclick = function (e: Event) {
          e.stopPropagation(); ctxTargetId = c.id;
          const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
          d.contextMenu.style.display = "block";
          d.contextMenu.style.left = Math.min(r.left, window.innerWidth - 150) + "px";
          d.contextMenu.style.top = (r.bottom + 4) + "px";
        };
      }
      d.convList.appendChild(el);
    });
  }

  function renderChats(): void {
    stopStreaming();
    const active = activeConv();
    const waitingForActive = pendingAssistant && pendingConversationId === active.id;
    renderConvListSidebar();

    d.msgList.innerHTML = "";
    if (active.messages.length === 0 && !waitingForActive) {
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
    if (waitingForActive) {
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

  function addAssistantMsg(content: string, payload: any, conversation: any): void {
    const targetConv = conversation || activeConv();
    targetConv.messages.push({ role: "assistant", content, payload, at: Date.now() });
    saveChats();

    if (targetConv.id !== chatState.activeId) {
      renderChats();
      return;
    }

    const isReducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    const typingPlaceholder = d.msgList.querySelector(".message.assistant.typing");

    if (isReducedMotion || !typingPlaceholder) {
      stopStreaming();
      renderChats();
      return;
    }

    stopStreaming();
    typingPlaceholder.className = "message assistant";
    const bubble = typingPlaceholder.querySelector(".bubble");
    if (!bubble) {
      renderChats();
      return;
    }

    bubble.innerHTML = '<div class="streaming-content"></div><span class="typing-cursor"></span>';
    const streamingContent = bubble.querySelector(".streaming-content") as HTMLElement;

    const totalLen = content.length;
    const totalSteps = Math.min(25, Math.max(8, Math.ceil(totalLen / 6)));
    const chunkSize = Math.max(1, Math.ceil(totalLen / totalSteps));
    let currentIdx = 0;

    function smartScroll(): void {
      const isNearBottom = d.msgList.scrollHeight - d.msgList.scrollTop - d.msgList.clientHeight < 120;
      if (isNearBottom) {
        d.msgList.scrollTop = d.msgList.scrollHeight;
      }
    }

    currentStreamingTimer = setInterval(() => {
      if (targetConv.id !== chatState.activeId) {
        stopStreaming();
        return;
      }

      currentIdx = Math.min(currentIdx + chunkSize, totalLen);
      const partial = content.slice(0, currentIdx);

      if (typeof marked !== "undefined" && typeof DOMPurify !== "undefined") {
        streamingContent.innerHTML = DOMPurify.sanitize(marked.parse(partial, { breaks: true, gfm: true }));
      } else {
        streamingContent.textContent = partial;
      }

      smartScroll();

      if (currentIdx >= totalLen) {
        stopStreaming();
        const cursor = bubble.querySelector(".typing-cursor");
        if (cursor) cursor.remove();
        enhanceCodeBlocks(bubble);
        smartScroll();
        renderConvListSidebar();
      }
    }, 20);
  }

  /** 调用 chatbot 服务；失败退积分由后端处理，前端仅展示余额与错误提示。 */
  function ask(text: string): void {
    text = text.trim(); if (!text) return;
    if (pendingAssistant) return;
    if (typeof window !== "undefined" && window.NetworkResilienceInstance && !window.NetworkResilienceInstance.isOnline()) {
      toast("当前处于离线状态，请检查网络连接后发送");
      return;
    }
    if (!deps.flags.chatbotEnabled()) { toast("AI 对话已在管理端关闭"); return; }
    const conversation = activeConv();
    const requestId = createChatRequestId();
    addMsg("user", text, { requestId }, conversation);
    clearDraftForActiveChat();
    d.msgInput.value = ""; d.msgInput.style.height = "auto";
    pendingAssistant = true;
    pendingConversationId = conversation.id;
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
        addAssistantMsg(data.answer || "AI 对话当前不可用。", { requestId }, conversation);
        return;
      }
      if (data.success === false) {
        addAssistantMsg(data.answer || "本次请求尚未完成，请查看用量账单。", { requestId }, conversation);
        return;
      }
      let answer = data.answer || r.info || "已处理。";
      if (data.creditDeducted && data.creditDeducted > 0) {
        answer += "\n\n---\n*本次消耗 " + data.creditDeducted + " 积分*";
      }
      addAssistantMsg(answer, { creditDeducted: data.creditDeducted, creditBalance: data.creditBalance,
        requestId, invocationId: data.invocationId }, conversation);
      // 更新积分展示。
      if (data.creditBalance !== undefined && data.creditBalance !== null) {
        deps.showCreditBalance(data.creditBalance);
        eventBus.emit("credit:updated", {
          balance: Number(data.creditBalance),
          delta: data.creditDeducted ? -Number(data.creditDeducted) : undefined,
          source: "chat",
        });
        if (data.creditDeducted && data.creditDeducted > 0) {
          deps.refreshHistoriesIfVisible();
        }
      }
      eventBus.emit("chat:completed", {
        requestId,
        invocationId: data.invocationId,
        creditDeducted: data.creditDeducted,
      });
    }).catch((e: any) => {
      pendingAssistant = false;
      if (e.code === "0003" || (e.message && e.message.indexOf("积分不足") >= 0)) {
        addAssistantMsg("积分不足，无法发送消息。请到「活动与奖励」签到或领取奖励，然后再试。扣费情况可在「使用账单」查询。", { requestId }, conversation);
      } else {
        addAssistantMsg("请求失败：" + (e.message || "未知错误") + "。请到「使用账单」查询原请求状态。", { requestId }, conversation);
      }
    }).finally(() => {
      pendingAssistant = false;
      pendingConversationId = null;
      deps.refreshHistoriesIfVisible();
      busy(d.sendBtn, false);
      d.sendBtn.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none"><path d="M22 2L11 13M22 2l-7 20-4-9-9-4 20-7z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/></svg>';
      deps.applyChatbotGate();
    });
  }

  function newChat(): void {
    saveDraftForActiveChat();
    const id = crypto.randomUUID();
    chatState.conversations.unshift({ id, title: "新的对话", messages: [] });
    chatState.activeId = id; saveChats(); renderChats();
    restoreDraftForActiveChat();
    workspace.go("chat");
  }

  function deleteConv(id: string): void {
    if (!confirm("确定删除该对话吗？")) return;
    const deletingActive = chatState.activeId === id;
    sessionStorage.removeItem(getDraftKey(id));
    if (chatState.conversations.length <= 1) {
      chatState.conversations[0].messages = [];
      chatState.conversations[0].title = "新的对话";
    } else {
      chatState.conversations = chatState.conversations.filter((c: any) => c.id !== id);
      if (chatState.activeId === id) chatState.activeId = chatState.conversations[0].id;
    }
    saveChats(); renderChats();
    if (deletingActive) restoreDraftForActiveChat();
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
    const navOpen = document.getElementById("appView")?.classList.contains("nav-open");
    document.getElementById("consoleSidebar")!.inert = !navOpen && window.matchMedia("(max-width: 900px)").matches;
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
    const h = Math.min(Math.max(d.msgInput.scrollHeight, 24), 160);
    d.msgInput.style.height = h + "px";
    saveDraftForActiveChat();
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
  d.renameDialog.onclick = function (e: MouseEvent) {
    if (e.target !== d.renameDialog) return;
    const r = d.renameDialog.getBoundingClientRect();
    if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) d.renameDialog.close();
  };
  document.addEventListener("keydown", function (e: KeyboardEvent) {
    if (d.lotteryDrawer.classList.contains("open")) {
      if (e.key === "Escape") { e.preventDefault(); closeLottery(); }
      if (e.key === "Tab") {
        const drawer = d.lotteryDrawer as HTMLElement;
        const nodes = (Array.from(drawer.querySelectorAll("button:not(:disabled)")) as HTMLElement[]).filter((el) => el.getClientRects().length > 0);
        const first = nodes[0], last = nodes[nodes.length - 1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last?.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first?.focus(); }
      }
      return;
    }
  });

  // 初始化恢复当前会话草稿
  restoreDraftForActiveChat();

  return {
    renderWheel, setAwards, draw, applySignStatus, signIn, renderChats, renderConvListSidebar,
    addMsg, ask, newChat, deleteConv, renameConv, activeConv, saveChats, closeLottery,
    openLottery, closeAll, saveDraftForActiveChat, restoreDraftForActiveChat, clearDraftForActiveChat,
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
