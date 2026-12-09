// 내가 남긴 평가(요구사항 20). 평가자에게 돌아가는 신호: 내 핀 중 몇 개가 반영됐는지.
import { api, el, errorText, getToken } from './api.js';
import { renderNav } from './nav.js';

const $ = (id) => document.getElementById(id);

function fmtTime(iso) {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? '' : d.toLocaleString('ko-KR', { dateStyle: 'medium', timeStyle: 'short' });
}

function render(list) {
  const ul = $('given-list');
  ul.replaceChildren();
  if (list.length === 0) {
    $('given-status').replaceChildren(el('p', { text: '아직 남긴 평가가 없어요.', cls: 'muted', attrs: { id: 'given-empty' } }));
    return;
  }
  const pins = list.reduce((n, r) => n + r.pinCount, 0);
  const resolved = list.reduce((n, r) => n + r.resolvedCount, 0);
  const total = $('given-total');
  const thanked = list.filter((r) => r.thanked).length;
  total.textContent = `평가 ${list.length}개, 핀 ${pins}개를 남겼고 그중 ${resolved}개가 반영됐어요.${thanked ? ` 도움이 됐다는 표시를 ${thanked}번 받았어요.` : ''}`;
  total.classList.remove('hidden');
  for (const r of list) {
    const pinLine = r.pinCount === 0
      ? '핀 없이 총평만 남겼어요.'
      : `핀 ${r.pinCount}개 중 ${r.resolvedCount}개 반영`;
    const li = el('li', {},
      el('div', {}, el('span', { text: `총점 ${r.totalScore}점`, cls: 'my-score' })),
      el('div', { text: fmtTime(r.createdAt), cls: 'my-time' }),
      el('p', { text: r.summary, cls: 'my-summary' }),
      el('div', { text: pinLine, cls: r.resolvedCount > 0 ? 'given-pins given-hit' : 'given-pins' }));
    if (r.thanked) li.appendChild(el('div', { text: '이력서 주인이 도움이 됐다고 했어요.', cls: 'given-thanks' }));
    ul.appendChild(li);
  }
}

async function init() {
  renderNav();
  // 이 화면은 계정을 새로 만들지 않는다. 토큰이 없으면 남긴 평가도 없다.
  if (!getToken()) {
    render([]);
    return;
  }
  try {
    render(await api('/api/my/reviews'));
  } catch (e) {
    $('given-status').replaceChildren(el('div', { text: `불러오지 못했어요. ${errorText(e)}`, cls: 'msg warn' }));
  }
}

init();
