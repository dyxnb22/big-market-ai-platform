/** 用户工作台：可回退的页面导航、窄屏导航和只读报价。业务操作仍由原模块负责。 */
window.ConsoleUI = (function() {
  var TITLES = {
    overview: "账户概览", chat: "AI 对话", activities: "活动与奖励",
    wallet: "钱包与流水", usage: "使用账单", settings: "账户设置"
  };

  function mount(options) {
    options = options || {};
    var root = document.getElementById("appView");
    var main = document.getElementById("consoleMain");
    var sidebar = document.getElementById("consoleSidebar");
    var toggle = document.getElementById("navToggleBtn");
    var closeBtn = document.getElementById("navCloseBtn");
    var backdrop = document.getElementById("navBackdrop");
    var scroll = document.getElementById("workspaceScroll");
    var mobile = window.matchMedia("(max-width: 900px)");
    var ready = false;
    var active = null;
    var pricingGeneration = 0;

    function closeNav(restoreFocus) {
      var wasOpen = root.classList.contains("nav-open");
      root.classList.remove("nav-open");
      toggle.setAttribute("aria-expanded", "false");
      sidebar.removeAttribute("role");
      sidebar.removeAttribute("aria-modal");
      var lotteryOpen = document.getElementById("lotteryDrawer").classList.contains("open");
      main.inert = lotteryOpen;
      sidebar.inert = lotteryOpen || mobile.matches;
      if (wasOpen && restoreFocus && !lotteryOpen) toggle.focus();
    }

    function openNav() {
      root.classList.add("nav-open");
      toggle.setAttribute("aria-expanded", "true");
      sidebar.inert = false;
      sidebar.setAttribute("role", "dialog");
      sidebar.setAttribute("aria-modal", "true");
      main.inert = true;
      closeBtn.focus();
    }

    function showPage(focus) {
      var key = location.hash.slice(1);
      if (!Object.prototype.hasOwnProperty.call(TITLES, key)) {
        key = "overview";
        history.replaceState(null, "", location.pathname + location.search + "#overview");
      }
      var changed = key !== active;
      active = key;
      root.dataset.workspace = key;
      root.querySelectorAll("[data-workspace-view]").forEach(function(view) {
        view.hidden = view.dataset.workspaceView !== key;
      });
      root.querySelectorAll("[data-nav-page]").forEach(function(link) {
        var current = link.dataset.navPage === key;
        link.classList.toggle("active", current);
        if (current) link.setAttribute("aria-current", "page");
        else link.removeAttribute("aria-current");
      });
      root.querySelectorAll("[data-chat-only]").forEach(function(el) { el.hidden = key !== "chat"; });
      document.getElementById("workspaceTitle").textContent = TITLES[key];
      document.title = TITLES[key] + " · Lucky Draw AI";
      closeNav(false);
      if (changed) {
        scroll.scrollTop = 0;
        if (ready && options.onNavigate) options.onNavigate(key);
        if (focus) {
          var heading = root.querySelector('[data-workspace-view="' + key + '"] h1');
          if (heading) heading.focus({preventScroll: true});
        }
      }
    }

    function go(key) {
      if (!Object.prototype.hasOwnProperty.call(TITLES, key)) return;
      if (active === key) { closeNav(true); return; }
      location.hash = key;
    }

    root.querySelectorAll("[data-nav-page]").forEach(function(link) {
      link.addEventListener("click", function(e) {
        if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
        e.preventDefault();
        go(link.dataset.navPage);
      });
    });
    root.querySelector(".skip-link").onclick = function(e) { e.preventDefault(); scroll.focus(); };
    toggle.onclick = function() { root.classList.contains("nav-open") ? closeNav(true) : openNav(); };
    closeBtn.onclick = backdrop.onclick = function() { closeNav(true); };
    document.addEventListener("keydown", function(e) {
      if (!root.classList.contains("nav-open")) return;
      if (e.key === "Escape") { e.preventDefault(); closeNav(true); }
      if (e.key === "Tab") {
        var nodes = Array.from(sidebar.querySelectorAll('a[href], button:not(:disabled)')).filter(function(el) {
          return el.getClientRects().length > 0;
        });
        if (!nodes.length) return;
        var idx = nodes.indexOf(document.activeElement);
        if (e.shiftKey) {
          if (idx <= 0) { e.preventDefault(); nodes[nodes.length - 1].focus(); }
          else { e.preventDefault(); nodes[idx - 1].focus(); }
        } else {
          if (idx === -1 || idx >= nodes.length - 1) { e.preventDefault(); nodes[0].focus(); }
          else { e.preventDefault(); nodes[idx + 1].focus(); }
        }
      }
    });
    mobile.addEventListener("change", function() { closeNav(true); });
    window.addEventListener("hashchange", function() { showPage(true); });
    showPage(false);

    function pricingCopy(value, model) {
      root.querySelectorAll("[data-pricing-copy]").forEach(function(el) { el.textContent = value; });
      root.querySelectorAll("[data-ai-dock-pricing]").forEach(function(el) { el.textContent = value; });
      root.querySelectorAll("[data-model-label]").forEach(function(el) { el.textContent = model; });
    }

    function refreshPricing() {
      var generation = ++pricingGeneration;
      pricingCopy("正在查询当前报价…", "查询中");
      return apiRequest("/chatbot/pricing").then(function(r) {
        if (generation !== pricingGeneration) return;
        var quote = r.data || {};
        var cost = quote.quotedCredit;
        if (typeof quote.available !== "boolean" || (quote.replyMode !== "local" && quote.replyMode !== "remote")
            || cost === null || cost === undefined || !Number.isFinite(Number(cost)) || Number(cost) < 0) {
          throw new Error("报价暂时无法查询");
        }
        var model = quote.replyMode === "local" ? "本地演示回复" : (quote.model || "远程模型");
        var copy = !quote.available ? "AI 对话暂不可用，请稍后再试"
          : quote.replyMode === "local" ? "本地演示回复免费"
          : model + "，当前报价 " + cost + " 积分 / 次";
        pricingCopy(copy, model);
        if (options.onPricing) options.onPricing(quote);
      }).catch(function() {
        if (generation === pricingGeneration) pricingCopy("报价暂时无法查询，以本次账单为准", "暂时无法查询");
      });
    }

    return {
      go: go,
      navigate: go,
      activePage: function() { return active; },
      closeNavigation: function() { closeNav(false); },
      refreshPricing: refreshPricing,
      start: function() { ready = true; if (options.onNavigate) options.onNavigate(active, true); }
    };
  }

  return { mount: mount };
})();
