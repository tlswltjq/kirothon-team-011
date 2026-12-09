import { getToken, saveIdentity, setPendingRecoveryCode, el, errorText, ApiError } from './api.js';
import { renderNav } from './nav.js';

const $ = (id) => document.getElementById(id);

renderNav();

// 복구 코드로 이어 쓰기(요구사항 14.2, 14.3).
if (getToken()) $('recover-warn').classList.remove('hidden');
$('recover-form').addEventListener('submit', async (ev) => {
  ev.preventDefault();
  const msg = $('recover-msg');
  const btn = $('recover-btn');
  const code = $('recover-code').value.trim();
  msg.replaceChildren();
  if (!code) {
    msg.appendChild(el('div', { text: '복구 코드를 입력해 주세요.', cls: 'msg error' }));
    $('recover-code').focus();
    return;
  }
  btn.disabled = true;
  try {
    // 토큰 헤더 없이 보낸다(인증 제외 경로). 실패 횟수는 서버가 쿠키로 센다.
    const res = await fetch('/api/users/recover', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'same-origin',
      body: JSON.stringify({ code }),
    });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) throw new ApiError(res.status, body.code, body.message, body.fields);
    saveIdentity(body.token, body.nickname);
    setPendingRecoveryCode(null);
    location.href = '/my.html';
  } catch (err) {
    btn.disabled = false;
    msg.appendChild(el('div', { text: errorText(err), cls: 'msg error', attrs: { role: 'alert' } }));
  }
});
