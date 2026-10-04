import { captureSource, element, message, post, request } from './api';
captureSource();
const form = element<HTMLFormElement>('registerForm');
const status = element('registrationStatus'), error = element('registrationError');
const name = element<HTMLInputElement>('registerLoginName'), password = element<HTMLInputElement>('registerPassword');
const confirm = element<HTMLInputElement>('registerConfirmPassword'), button = element<HTMLButtonElement>('registerBtn');
let enabled = false, submitting = false;
request<{ enabled: boolean }>('/auth/registration').then(result => {
  enabled = result.enabled === true; form.hidden = !enabled;
  status.textContent = enabled ? '注册已开放' : '注册暂未开放，请使用已有账户登录。'; if (enabled) name.focus();
}).catch(() => { status.textContent = '注册状态暂时无法查询，请刷新重试。'; });
function fail(text: string, input?: HTMLElement): void { error.textContent = text; error.hidden = false; input?.focus(); }
form.addEventListener('submit', async event => {
  event.preventDefault(); if (!enabled || submitting) return; error.hidden = true;
  const loginName = name.value.trim();
  if (!/^[A-Za-z0-9][A-Za-z0-9_.-]{2,31}$/.test(loginName)) { fail('登录名需为 3–32 个字符，以字母或数字开头，可包含下划线、点和连字符。', name); return; }
  if (!password.value.trim() || password.value.length < 8 || password.value.length > 128) { fail('密码长度需为 8–128 个字符，不能全部为空格。', password); return; }
  if (password.value !== confirm.value) { fail('两次输入的密码不一致。', confirm); return; }
  submitting = true; button.disabled = true; button.textContent = '正在创建…';
  try {
    const attribution = sessionStorage.getItem('first-attribution');
    const result = await post<{ userId: string; loginName: string }>('/auth/register', { loginName, password: password.value, ...(attribution ? { attribution } : {}) });
    if (!result.userId || !result.loginName) throw new Error('创建结果暂时无法确认，请使用登录名尝试登录。');
    password.value = confirm.value = ''; location.replace('./login.html?registered=1&loginName=' + encodeURIComponent(result.loginName));
  } catch (reason) { fail(message(reason)); }
  finally { submitting = false; button.disabled = false; button.textContent = '创建账户'; }
});
