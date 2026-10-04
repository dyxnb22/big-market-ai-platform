/** 开放注册只创建 USER 账户；成功后仍需使用密码登录。 */
(function() {
  var form = document.getElementById("registerForm");
  var status = document.getElementById("registrationStatus");
  var error = document.getElementById("registrationError");
  var name = document.getElementById("registerLoginName");
  var password = document.getElementById("registerPassword");
  var confirmPassword = document.getElementById("registerConfirmPassword");
  var button = document.getElementById("registerBtn");
  var enabled = false, submitting = false;
  apiRequest("/auth/registration").then(function(r) {
    enabled = Boolean(r.data && r.data.enabled === true);
    form.hidden = !enabled;
    status.textContent = enabled ? "注册已开放" : "注册暂未开放，请使用已有账户登录。";
    if (enabled) name.focus();
  }).catch(function() { status.textContent = "注册状态暂时无法查询，请刷新重试。"; });

  function fail(message, input) {
    error.textContent = message;
    error.hidden = false;
    if (input) input.focus();
  }
  form.onsubmit = function(e) {
    e.preventDefault();
    if (!enabled || submitting) return;
    error.hidden = true;
    var loginName = name.value.trim();
    if (!/^[A-Za-z0-9][A-Za-z0-9_.-]{2,31}$/.test(loginName)) { fail("登录名需为 3–32 个字符，以字母或数字开头，可包含下划线、点和连字符。", name); return; }
    if (!password.value.trim() || password.value.length < 8 || password.value.length > 128) { fail("密码长度需为 8–128 个字符，不能全部为空格。", password); return; }
    if (password.value !== confirmPassword.value) { fail("两次输入的密码不一致。", confirmPassword); return; }
    submitting = true;
    button.disabled = true; button.textContent = "正在创建…";
    apiRequest("/auth/register", {method: "POST", body: JSON.stringify({loginName: loginName, password: password.value})})
      .then(function(r) {
        if (!r.data || !r.data.userId || !r.data.loginName) throw new Error("创建结果暂时无法确认，请使用登录名尝试登录。");
        password.value = confirmPassword.value = "";
        location.replace("./login.html?registered=1&loginName=" + encodeURIComponent(r.data.loginName));
      }).catch(function(e) {
        fail(e.message || "创建结果暂时无法确认，请尝试登录或刷新注册状态。 ");
      }).finally(function() { submitting = false; button.disabled = false; button.textContent = "创建账户"; });
  };
})();
