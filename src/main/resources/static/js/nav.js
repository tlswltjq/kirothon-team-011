// 공통 상단 내비. <header class="nav" id="nav"> 안에 그린다.
import { api, el, getPendingRecoveryCode, setPendingRecoveryCode, getToken } from './api.js';

const LINKS = [
  ['upload.html', '평가받기'],
  ['review.html', '평가하기'],
  ['my.html', '내 이력서'],
];

export function renderNav() {
  const host = document.getElementById('nav');
  if (!host) return;
  host.classList.add('nav');
  const current = location.pathname.split('/').pop() || 'index.html';
  const nav = el('nav', {}, el('a', { cls: 'brand', attrs: { href: 'index.html' } }, el('span', { cls: 'dot', attrs: { 'aria-hidden': 'true' } }), el('span', { text: '이게 다 너 잘되라고 하는 소리야' })));
  for (const [href, label] of LINKS) {
    nav.appendChild(el('a', { text: label, cls: href === current ? 'current' : '', attrs: { href } }));
  }
  host.replaceChildren(nav);
  renderRecoveryNotice();
  refreshNewReviews();
}

// 새 평가 알림(요구사항 23): '내 이력서' 옆에 새로 온 평가 수를 붙인다. 실패해도 화면을 막지 않는다.
// api()를 쓰지 않는 이유: 여기서 401이 나도 저장된 토큰을 지우지 않기 위해서다.
let newReviewSeq = 0;
export async function refreshNewReviews() {
  const seq = ++newReviewSeq;
  const link = document.querySelector('#nav a[href="my.html"]');
  const token = getToken();
  if (!link || !token) return;
  let count = 0;
  try {
    const res = await fetch('/api/my/new-review-count', { headers: { 'X-Anon-Token': token } });
    if (res.ok) count = Number((await res.json()).count) || 0;
  } catch (e) {
    count = 0;
  }
  if (seq !== newReviewSeq) return; // 늦게 도착한 예전 응답은 버린다.
  const old = link.querySelector('.nav-new');
  if (old) old.remove();
  if (count > 0) {
    link.appendChild(el('span', { text: count > 99 ? '99+' : String(count), cls: 'nav-new', attrs: { id: 'nav-new', 'aria-label': `새 평가 ${count}개` } }));
  }
}

// 복구 코드 안내(요구사항 14.1): 발급 직후 한 번, '적어 뒀어요'를 누를 때까지 모든 화면 위쪽에 보인다.
let noticeBound = false;
export function renderRecoveryNotice() {
  if (!noticeBound) {
    noticeBound = true;
    document.addEventListener('recovery-code-changed', renderRecoveryNotice);
    window.addEventListener('storage', renderRecoveryNotice);
  }
  const host = document.getElementById('nav');
  if (!host) return;
  const old = document.getElementById('recovery-notice');
  const code = getToken() ? getPendingRecoveryCode() : null;
  if (!code) {
    if (old) old.remove();
    return;
  }
  if (old && old.dataset.code === code) return;
  const copied = el('span', { cls: 'muted', attrs: { role: 'status' } });
  const copyBtn = el('button', { text: '복사', cls: 'secondary', attrs: { type: 'button' } });
  copyBtn.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(code);
      copied.textContent = '복사했어요.';
    } catch (e) {
      copied.textContent = '복사하지 못했어요. 직접 적어 주세요.';
    }
  });
  const doneBtn = el('button', { text: '적어 뒀어요', attrs: { type: 'button', id: 'recovery-ack' } });
  doneBtn.addEventListener('click', () => setPendingRecoveryCode(null));
  const box = el('aside', { cls: 'recovery-notice', attrs: { id: 'recovery-notice', 'aria-label': '복구 코드 안내' } },
    el('div', { cls: 'recovery-text' },
      el('strong', { text: '복구 코드를 적어 두세요' }),
      el('p', { text: '가입이 없어서, 브라우저 기록을 지우거나 다른 기기로 옮기면 이 코드로만 내 이력서를 다시 열 수 있어요. 지금 한 번만 보여 드려요.' })),
    el('code', { text: code, cls: 'recovery-code', attrs: { id: 'recovery-code' } }),
    el('div', { cls: 'recovery-actions' }, copyBtn, doneBtn),
    copied);
  box.dataset.code = code;
  if (old) old.replaceWith(box);
  else host.insertAdjacentElement('afterend', box);
}

// 복구 코드를 새로 받는다(이전 코드는 못 쓰게 된다). 성공하면 안내 상자가 다시 뜬다.
export async function reissueRecoveryCode() {
  const res = await api('/api/users/me/recovery-code', { method: 'POST' });
  setPendingRecoveryCode(res.recoveryCode);
  return res.recoveryCode;
}
