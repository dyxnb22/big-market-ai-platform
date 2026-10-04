/** 身份展示与管理员定点权限管理；所有权限及版本检查由 auth 服务执行。 */
window.AccountSettings = (function() {
  var ROLES = {USER: "用户", REVIEWER: "审核员", OPERATOR: "运营员", ADMIN: "管理员"};
  function mount(options) {
    options = options || {};
    var self = null, target = null, generation = 0, lookupGeneration = 0, saving = false, expired = false;
    function el(id) { return document.getElementById(id); }
    var adminPanel = el("accountAdminPanel"), accessForm = el("accountAccessForm"), accessFields = el("accountAccessFields");
    var sessionDialog = el("identitySessionDialog");
    function profile(value) {
      return value && typeof value.userId === "string" && value.userId.length > 0
        && typeof value.loginName === "string" && value.loginName.length > 0
        && ["active", "disabled"].indexOf(value.status) >= 0
        && Array.isArray(value.roles) && value.roles.length > 0 && value.roles.every(function(role) { return Object.prototype.hasOwnProperty.call(ROLES, role); })
        && Number.isSafeInteger(value.sessionVersion) && value.sessionVersion >= 1;
    }
    function showExpired(message) {
      if (expired) return;
      expired = true; generation++; lookupGeneration++; self = target = null;
      clearAuth(); adminPanel.hidden = true;
      el("accountSession").textContent = "已失效，请重新登录";
      el("identitySessionMessage").textContent = message || "当前会话已失效，账户可能已停用或权限已变更。请重新登录。";
      el("identityReloginLink").href = "./login.html?redirect=" + encodeURIComponent(location.pathname + location.search + location.hash);
      if (!sessionDialog.open) sessionDialog.showModal();
    }
    sessionDialog.addEventListener("cancel", function(e) { e.preventDefault(); });
    window.addEventListener("auth-session-expired", function() { showExpired(); });
    function failure(error, messageId) {
      if (error.code === "0009" || error.status === 401) { showExpired(); return; }
      el(messageId).textContent = error.message || "账户资料暂时无法查询，请刷新重试。";
    }
    function refresh() {
      if (expired || saving) return;
      var current = ++generation;
      el("refreshIdentityBtn").disabled = true;
      return apiRequest("/auth/me").then(function(r) {
        if (current !== generation || expired) return;
        if (!profile(r.data)) throw new Error("账户资料暂时无法确认，请刷新重试。");
        if (r.data.userId !== readAuth().userId) { showExpired("账户身份已发生变化，请重新登录。"); return; }
        self = r.data;
        el("accountLoginName").textContent = self.loginName;
        el("accountUserId").textContent = self.userId;
        el("accountStatus").textContent = self.status === "active" ? "正常" : "已停用";
        el("accountRoles").textContent = self.roles.map(function(role) { return ROLES[role]; }).join("、");
        el("accountSession").textContent = "已验证登录";
        el("identityMessage").textContent = "账户资料已确认";
        adminPanel.hidden = self.roles.indexOf("ADMIN") < 0;
        if (adminPanel.hidden) { target = null; accessForm.hidden = true; lookupGeneration++; }
        if (self.status !== "active") { showExpired("账户已停用，请联系管理员。恢复后需要重新登录。"); return; }
        if (options.onIdentity) options.onIdentity(self);
      }).catch(function(e) {
        if (current !== generation || expired) return;
        self = target = null; adminPanel.hidden = accessForm.hidden = true;
        ["accountLoginName", "accountStatus", "accountRoles"].forEach(function(id) { el(id).textContent = "暂时无法查询"; });
        failure(e, "identityMessage");
      }).finally(function() { if (current === generation) el("refreshIdentityBtn").disabled = false; });
    }
    function renderTarget(account) {
      target = account;
      el("managedLoginName").textContent = account.loginName;
      el("managedUserId").textContent = account.userId;
      el("managedVersion").textContent = String(account.sessionVersion);
      el("managedStatus").value = account.status;
      accessFields.querySelectorAll('[name="managedRole"]').forEach(function(input) { input.checked = account.roles.indexOf(input.value) >= 0; });
      accessForm.hidden = false; accessFields.disabled = false;
    }
    el("accountLookupForm").onsubmit = function(e) {
      e.preventDefault();
      if (expired || saving || !self || self.roles.indexOf("ADMIN") < 0) return;
      var id = el("accountLookupId").value.trim();
      if (!id) { el("accountAdminMessage").textContent = "请输入不可变用户 ID。"; return; }
      var current = ++lookupGeneration;
      target = null; accessForm.hidden = true;
      el("accountLookupBtn").disabled = true; el("accountAdminMessage").textContent = "正在查询账户…";
      apiRequest("/auth/users?userId=" + encodeURIComponent(id)).then(function(r) {
        if (current !== lookupGeneration || expired) return;
        if (!profile(r.data) || r.data.userId !== id) throw new Error("查询结果与用户 ID 不一致，请重新查询。");
        renderTarget(r.data); el("accountAdminMessage").textContent = "已读取当前资料，保存会基于此版本检查。";
      }).catch(function(e) { if (current === lookupGeneration && !expired) failure(e, "accountAdminMessage"); })
        .finally(function() { if (current === lookupGeneration) el("accountLookupBtn").disabled = false; });
    };
    accessForm.onsubmit = function(e) {
      e.preventDefault();
      if (expired || saving || !target || !self || self.roles.indexOf("ADMIN") < 0) return;
      var roles = Array.from(accessFields.querySelectorAll('[name="managedRole"]:checked')).map(function(input) { return input.value; });
      if (!roles.length) { el("accountAdminMessage").textContent = "请至少选择一个角色。"; return; }
      var account = target, status = el("managedStatus").value;
      saving = true; accessFields.disabled = true; el("accountLookupBtn").disabled = true;
      el("refreshIdentityBtn").disabled = true;
      el("accountAdminMessage").textContent = "正在保存权限…";
      apiRequest("/auth/users/" + encodeURIComponent(account.userId) + "/access", {method: "PUT", body: JSON.stringify({status: status, roles: roles, expectedVersion: account.sessionVersion})})
        .then(function(r) {
          if (expired) return;
          if (!profile(r.data) || r.data.userId !== account.userId) throw new Error("保存结果暂时无法确认，请重新查询账户。");
          var changed = r.data.sessionVersion !== account.sessionVersion;
          renderTarget(r.data); el("accountAdminMessage").textContent = changed ? "权限已保存，该账户原有会话已失效。" : "账户权限未变化，当前会话继续有效。";
          if (changed && account.userId === self.userId) showExpired("你的账户权限已更新，原有会话已失效。请重新登录。");
        }).catch(function(e) {
          if (expired) return;
          target = null; accessFields.disabled = true;
          failure(e, "accountAdminMessage");
          if (e.status === 409 || (e.code === "0003" && /版本|重新查询/.test(e.message))) el("accountAdminMessage").textContent = "账户版本已变化，请重新查询后再保存。";
          else if (e.code !== "0009" && e.status !== 401) el("accountAdminMessage").textContent += " 请重新查询账户后再保存。";
        }).finally(function() {
          saving = false;
          if (!expired) { el("accountLookupBtn").disabled = false; el("refreshIdentityBtn").disabled = false; }
        });
    };
    el("refreshIdentityBtn").onclick = refresh;
    return {refresh: refresh};
  }
  return {mount: mount};
})();
