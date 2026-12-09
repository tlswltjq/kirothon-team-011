import { api, el, errorText, ApiError, ensureAnon, loadPageImage, showBanner } from './api.js';
import { renderNav } from './nav.js';

const $ = (id) => document.getElementById(id);
const MAX_PINS = 50;
const MIN_SUMMARY = 20;
// 핀 분류(요구사항 38). 값은 서버와 같고, 고르지 않아도 된다.
const PIN_CATEGORIES = [['', '분류 없음'], ['CONTENT', '내용'], ['WORDING', '표현'], ['FORMAT', '형식'], ['TYPO', '오탈자']];
const validCategory = (c) => (PIN_CATEGORIES.some(([v]) => v && v === c) ? c : '');
const SUBMIT_LABEL = '평가 보내고 다음 이력서 보기';
const CONNECT_FAIL = '서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.';

function announce(text) {
  const live = document.getElementById('pin-live');
  live.textContent = '';
  setTimeout(() => { live.textContent = text; }, 30);
}

const state = { target: null, pins: [], selected: -1, urls: [], busy: false, loadSeq: 0 };

function banner(text, kind) {
  showBanner($('done-area'), text, kind || 'ok', 4000);
}

function status(text, kind, retry) {
  const nodes = [];
  if (text) nodes.push(el('div', { text, cls: `msg ${kind || ''}` }));
  if (retry) {
    const b = el('button', { text: '다시 확인', cls: 'secondary', attrs: { type: 'button' } });
    b.addEventListener('click', () => loadNext(null));
    nodes.push(b);
  }
  $('status').replaceChildren(...nodes);
}

function reviewedCount() {
  return Number(sessionStorage.getItem('reviewedCount') || '0');
}

// 작성 상태와 화면만 비운다. 배너(#done-area)는 건드리지 않는다.
function resetView() {
  for (const u of state.urls) URL.revokeObjectURL(u);
  state.urls = [];
  state.target = null;
  state.pins = [];
  state.selected = -1;
  $('review-area').classList.add('hidden');
  $('empty-area').classList.add('hidden');
  $('pages').replaceChildren();
  $('pin-list').replaceChildren();
  $('summary').value = '';
  updateCounter();
  clearErrors();
  for (const r of document.querySelectorAll('input[name=score]')) r.checked = false;
}

function clearErrors() {
  $('form-error').replaceChildren();
  $('pin-error').replaceChildren();
  $('summary-error').textContent = '';
  $('score-error').textContent = '';
}

function updateCounter() {
  const n = $('summary').value.trim().length;
  const c = $('summary-len');
  if (n >= MIN_SUMMARY) {
    c.textContent = `${n}자 · 제출할 수 있어요`;
    c.className = 'counter ok';
  } else {
    c.textContent = `${n} / ${MIN_SUMMARY}자 이상`;
    c.className = 'counter short';
  }
}

// 이번 방문에서 건너뛴 이력서(요구사항 6.7): 탭을 닫으면 잊는다. 가장 최근 것이 맨 앞.
const MAX_SKIPS = 20;
function skippedIds() {
  try {
    const list = JSON.parse(sessionStorage.getItem('skippedVersions') || '[]');
    return Array.isArray(list) ? list.filter((v) => typeof v === 'string').slice(0, MAX_SKIPS) : [];
  } catch (e) {
    return [];
  }
}
function rememberSkip(id) {
  const list = [id, ...skippedIds().filter((v) => v !== id)].slice(0, MAX_SKIPS);
  try { sessionStorage.setItem('skippedVersions', JSON.stringify(list)); } catch (e) { /* 저장 못 해도 건너뛰기는 된다 */ }
}
function forgetSkips() {
  try { sessionStorage.removeItem('skippedVersions'); } catch (e) { /* 무시 */ }
}

function fetchNext(skip, resume) {
  const q = new URLSearchParams();
  // 링크나 쓰던 평가로 특정 이력서를 여는 중이 아니면, 건너뛴 이력서들을 함께 보낸다.
  const skips = [...new Set([skip, ...skippedIds()].filter(Boolean))].slice(0, MAX_SKIPS);
  if (skips.length) q.set('skip', skips.join(','));
  if (resume) q.set('resume', resume);
  const qs = q.toString();
  return api(`/api/review-queue/next${qs ? `?${qs}` : ''}`);
}

// 쓰던 평가 임시 저장(요구사항 26): 이 브라우저에만 둔다. 새로 고침·실수로 닫기에서 핀과 총평을 지킨다.
const DRAFT_KEY = 'reviewDraft';
let restorePending = true; // 화면을 연 뒤 첫 이력서를 받을 때까지만 임시 저장을 되살린다.
let saveTimer = null;

function linkedVersion() {
  const v = new URLSearchParams(window.location.search).get('resume');
  return v && /^[0-9a-fA-F-]{36}$/.test(v) ? v.toLowerCase() : null;
}

function readDraft() {
  try {
    const d = JSON.parse(localStorage.getItem(DRAFT_KEY) || 'null');
    if (!d || typeof d.versionId !== 'string' || !Array.isArray(d.pins)) return null;
    return d;
  } catch (e) {
    return null;
  }
}

function clearDraft() {
  clearTimeout(saveTimer);
  try { localStorage.removeItem(DRAFT_KEY); } catch (e) { /* 저장소를 못 쓰면 임시 저장 없이 동작한다. */ }
}

function saveDraft() {
  clearTimeout(saveTimer);
  if (!state.target || restorePending) return;
  const checked = document.querySelector('input[name=score]:checked');
  const summary = $('summary').value;
  if (!state.pins.length && !summary.trim() && !checked) {
    clearDraft();
    return;
  }
  try {
    localStorage.setItem(DRAFT_KEY, JSON.stringify({
      versionId: state.target.versionId,
      pins: state.pins.map((p) => ({ page: p.page, x: p.x, y: p.y, comment: p.comment, category: p.category || '' })),
      summary,
      score: checked ? Number(checked.value) : null,
    }));
  } catch (e) {
    // 용량 초과 등: 임시 저장만 건너뛴다.
  }
}

function scheduleSave() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveDraft, 300);
}

// 저장된 값은 믿지 않고 모양과 범위를 다시 확인한다.
function applyDraft(draft, target) {
  const pins = [];
  for (const p of draft.pins.slice(0, MAX_PINS)) {
    if (!p || !Number.isInteger(p.page) || p.page < 1 || p.page > target.pageCount) continue;
    const x = Number(p.x);
    const y = Number(p.y);
    if (!Number.isFinite(x) || !Number.isFinite(y)) continue;
    pins.push({ page: p.page, x: clamp01(x), y: clamp01(y), comment: typeof p.comment === 'string' ? p.comment.slice(0, 500) : '', category: validCategory(p.category) });
  }
  state.pins = pins;
  $('summary').value = typeof draft.summary === 'string' ? draft.summary.slice(0, 1000) : '';
  updateCounter();
  if (Number.isInteger(draft.score)) {
    const radio = document.querySelector(`input[name=score][value="${draft.score}"]`);
    if (radio) radio.checked = true;
  }
  return pins.length > 0 || $('summary').value.trim().length > 0;
}

// opts.afterSubmit: 제출 직후. opts.prevId: 건너뛰기 전 versionId.
async function loadNext(skip, opts = {}) {
  if (state.busy) return;
  state.busy = true;
  const seq = ++state.loadSeq;
  resetView();
  // 첫 로드에서는 쓰던 평가를 되살리고, 그 뒤(제출·건너뛰기)에는 지난 임시 저장을 버린다.
  let draft = restorePending ? readDraft() : null;
  // 평가 부탁 링크(요구사항 34): 주소의 resume 값은 첫 로드에서만 쓰고, 쓰던 평가보다 먼저 본다.
  let linked = restorePending ? linkedVersion() : null;
  if (linked && draft && draft.versionId !== linked
      && !window.confirm('다른 이력서에 쓰던 평가가 있어요. 링크의 이력서를 열면 쓰던 평가는 사라져요. 링크의 이력서를 열까요?')) {
    // 쓰던 평가를 지키기로 했으면 링크는 쓰지 않는다.
    linked = null;
    window.history.replaceState(null, '', window.location.pathname);
  }
  if (!restorePending) clearDraft();
  status('평가할 이력서를 고르는 중이에요…');
  try {
    await ensureAnon();
    let target;
    try {
      target = await fetchNext(skip, linked || (draft && draft.versionId));
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        await ensureAnon(); // api.js가 지운 토큰을 새로 받고 한 번만 다시 요청
        draft = null; // 임시 저장은 예전 익명 계정의 것이라 새 계정에 되살리지 않는다.
        target = await fetchNext(skip, linked);
      } else {
        throw err;
      }
    }
    if (seq !== state.loadSeq) return;
    restorePending = false;
    const restored = !!(draft && target && target.versionId === draft.versionId);
    if (!restored) clearDraft();
    if (linked) {
      // 새로 고침이나 다음 이력서에서 같은 링크가 다시 적용되지 않게 주소에서 지운다.
      window.history.replaceState(null, '', window.location.pathname);
      if (!target || target.versionId !== linked) {
        banner(target ? '링크의 이력서는 지금 평가할 수 없어요. 대신 다른 이력서를 보여 드려요.' : '링크의 이력서는 지금 평가할 수 없어요.', 'warn');
      }
    }
    if (!target) {
      showEmpty(opts.afterSubmit);
      return;
    }
    if (opts.prevId && target.versionId === opts.prevId) {
      banner('다른 이력서가 없어서 같은 이력서를 다시 보여 드려요.', 'warn');
    } else if (opts.prevId && skippedIds().includes(target.versionId)) {
      // 건너뛴 이력서를 한 바퀴 다 돌았다. 기억을 비우고 처음부터 다시 돈다.
      forgetSkips();
      banner('건너뛴 이력서를 모두 봤어요. 처음부터 다시 보여 드려요.', 'warn');
    }
    state.target = target;
    status('');
    $('target-role').textContent = `지원 직무: ${target.targetRole}`;
    // 남은 대기열(요구사항 6.8): 이 이력서를 포함해 지금 평가할 수 있는 수.
    const left = target.candidateCount > 1 ? ` · 평가할 이력서 ${target.candidateCount}개` : '';
    $('target-version').textContent = `· v${target.versionNo} · ${target.pageCount}쪽${left}`;
    // 주인이 평가자에게 남긴 말(요구사항 37).
    $('target-focus').textContent = target.reviewFocus ? `주인이 남긴 말: ${target.reviewFocus}` : '';
    $('target-focus').classList.toggle('hidden', !target.reviewFocus);
    $('review-area').classList.remove('hidden');
    // 개인정보 알림(요구사항 35): 쪽 선택지를 이 이력서의 쪽수로 다시 만든다.
    $('flag-box').open = false;
    $('flag-error').textContent = '';
    $('flag-page').replaceChildren(el('option', { text: '모르겠어요', attrs: { value: '' } }),
      ...Array.from({ length: target.pageCount }, (_, i) => el('option', { text: `${i + 1}쪽`, attrs: { value: String(i + 1) } })));
    buildPages();
    if (restored && applyDraft(draft, target)) {
      banner('쓰던 평가를 불러왔어요. 이어서 써 주세요.', 'ok');
    }
    renderPins();
  } catch (err) {
    if (err instanceof ApiError) {
      status(errorText(err), 'error', true);
    } else {
      status(CONNECT_FAIL, 'error', true);
    }
  } finally {
    state.busy = false;
  }
}

function showEmpty(afterSubmit) {
  status('');
  const n = reviewedCount();
  const count = $('empty-count');
  if (n > 0 && !afterSubmit) {
    count.textContent = `이번에 ${n}개를 평가했어요. 덕분에 누군가는 더 잘돼요!`;
    count.classList.remove('hidden');
  } else {
    count.classList.add('hidden');
  }
  $('empty-area').classList.remove('hidden');
}

function buildPages() {
  const host = $('pages');
  const t = state.target;
  const versionId = t.versionId;
  for (let p = 1; p <= t.pageCount; p++) {
    const wrap = el('div', { cls: 'page-wrap clickable', attrs: { 'data-page': String(p) } });
    wrap.addEventListener('click', (e) => {
      if (e.target.closest('button')) return;
      const img = wrap.querySelector('img');
      if (!img) return;
      const rect = img.getBoundingClientRect();
      if (!rect.width || !rect.height) return;
      addPin(p, (e.clientX - rect.left) / rect.width, (e.clientY - rect.top) / rect.height);
    });
    const addBtn = el('button', { text: '핀 추가', cls: 'secondary add-pin', attrs: { type: 'button', 'aria-label': `${p}쪽에 핀 추가` } });
    addBtn.addEventListener('click', () => addPin(p, 0.5, 0.5));
    host.appendChild(el('div', {}, el('div', { cls: 'page-head' }, el('div', { text: `${p} / ${t.pageCount}쪽`, cls: 'page-label' }), addBtn), wrap));
    const track = (url) => {
      if (!state.target || state.target.versionId !== versionId) { URL.revokeObjectURL(url); return; }
      state.urls.push(url);
    };
    Promise.resolve(loadPageImage(wrap, `/api/versions/${versionId}/pages/${p}`, `${p}쪽 가려진 이력서`, track))
      .catch(() => { /* 실패 표시와 다시 불러오기는 loadPageImage가 맡는다 */ });
  }
}

function clamp01(n) {
  if (!Number.isFinite(n)) return n;
  return Math.min(1, Math.max(0, n));
}

function addPin(page, x, y) {
  if (state.pins.length >= MAX_PINS) {
    $('pin-error').replaceChildren(el('div', { text: `핀은 ${MAX_PINS}개까지 꽂을 수 있어요. 가장 중요한 곳부터 남겨 주세요.`, cls: 'msg error' }));
    return;
  }
  $('pin-error').replaceChildren();
  state.pins.push({ page, x: clamp01(x), y: clamp01(y), comment: '', category: '' });
  state.selected = state.pins.length - 1;
  renderPins();
  const pin = state.pins[state.selected];
  announce(`${page}쪽, ${pct(pin.x)}%, ${pct(pin.y)}%에 핀 ${state.selected + 1} 추가됨. 코멘트를 입력해 주세요.`);
  const ta = document.querySelector(`#pin-list .pin-item[data-idx="${state.selected}"] textarea`);
  if (ta) ta.focus();
}

function pct(n) {
  return Math.round(n * 100);
}

// 핀 위치만 바꾼다(다시 그리지 않아 포커스를 잃지 않는다).
function movePin(idx, x, y) {
  const pin = state.pins[idx];
  if (!pin) return;
  const nx = clamp01(x);
  const ny = clamp01(y);
  if (Number.isFinite(nx)) pin.x = nx;
  if (Number.isFinite(ny)) pin.y = ny;
  const marker = document.querySelector(`.page-wrap .pin[data-idx="${idx}"]`);
  if (marker) {
    marker.style.left = `${pin.x * 100}%`;
    marker.style.top = `${pin.y * 100}%`;
    marker.setAttribute('aria-label', markerLabel(pin, idx));
  }
  const item = document.querySelector(`#pin-list .pin-item[data-idx="${idx}"]`);
  if (item) {
    const [xi, yi] = item.querySelectorAll('input[type=number]');
    if (xi) xi.value = String(pct(pin.x));
    if (yi) yi.value = String(pct(pin.y));
  }
}

function markerLabel(pin, idx) {
  return `${pin.page}쪽 ${pct(pin.x)}%, ${pct(pin.y)}%의 핀 ${idx + 1}, 코멘트 편집`;
}

function select(idx) {
  state.selected = idx;
  for (const node of document.querySelectorAll('.page-wrap .pin')) {
    node.classList.toggle('active', Number(node.dataset.idx) === idx);
  }
  for (const node of document.querySelectorAll('#pin-list .pin-item')) {
    node.classList.toggle('active', Number(node.dataset.idx) === idx);
  }
}

function renderPins() {
  for (const node of document.querySelectorAll('.page-wrap .pin')) node.remove();
  state.pins.forEach((pin, idx) => {
    const wrap = document.querySelector(`.page-wrap[data-page="${pin.page}"]`);
    if (!wrap) return;
    const marker = el('button', { text: String(idx + 1), cls: 'pin' + (idx === state.selected ? ' active' : ''),
      attrs: { type: 'button', 'data-idx': String(idx), 'aria-label': markerLabel(pin, idx) } });
    marker.addEventListener('keydown', (e) => {
      const step = e.shiftKey ? 0.1 : 0.01;
      const d = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] }[e.key];
      if (!d) return;
      e.preventDefault();
      movePin(idx, pin.x + d[0], pin.y + d[1]);
      announce(`${pct(pin.x)}%, ${pct(pin.y)}%`);
    });
    marker.style.left = `${pin.x * 100}%`;
    marker.style.top = `${pin.y * 100}%`;
    marker.addEventListener('click', (e) => {
      e.stopPropagation();
      select(idx);
      const ta = document.querySelector(`#pin-list .pin-item[data-idx="${idx}"] textarea`);
      if (ta) { ta.scrollIntoView({ block: 'center' }); ta.focus(); }
    });
    wrap.appendChild(marker);
  });

  const list = $('pin-list');
  list.replaceChildren();
  state.pins.forEach((pin, idx) => {
    const del = el('button', { text: '삭제', cls: 'danger', attrs: { type: 'button', 'aria-label': `${pin.page}쪽 핀 ${idx + 1} 삭제` } });
    del.addEventListener('click', () => {
      state.pins.splice(idx, 1);
      state.selected = -1;
      renderPins();
      announce(`핀 ${idx + 1} 삭제됨. 남은 핀 ${state.pins.length}개.`);
      const next = document.querySelector(`#pin-list .pin-item[data-idx="${idx}"] textarea`)
        || document.querySelector(`#pin-list .pin-item[data-idx="${idx - 1}"] textarea`);
      if (next) next.focus();
      else $('pin-empty').focus();
    });
    const posField = (axis, label) => {
      const id = `pin-${axis}-${idx}`;
      const input = el('input', { attrs: { type: 'number', id, min: '0', max: '100', step: '1', inputmode: 'numeric',
        'aria-label': `핀 ${idx + 1} ${label} 위치(0~100%)` } });
      input.value = String(pct(pin[axis]));
      const errId = `pin-${axis}-err-${idx}`;
      input.setAttribute('aria-describedby', errId);
      input.addEventListener('change', () => {
        const raw = input.value.trim();
        const v = Number(raw);
        const err = document.getElementById(errId);
        if (raw === '' || !Number.isFinite(v) || v < 0 || v > 100) {
          err.textContent = '0~100 사이 숫자를 입력해 주세요';
          input.setAttribute('aria-invalid', 'true');
          return;
        }
        err.textContent = '';
        input.removeAttribute('aria-invalid');
        const n = v / 100;
        movePin(idx, axis === 'x' ? n : pin.x, axis === 'y' ? n : pin.y);
        announce(`핀 ${idx + 1}, ${pct(pin.x)}%, ${pct(pin.y)}%`);
      });
      return el('label', { cls: 'pos-field', attrs: { for: id } }, el('span', { text: `${axis.toUpperCase()}(%)` }), input);
    };
    const posError = (axis) => el('div', { cls: 'field-error', attrs: { id: `pin-${axis}-err-${idx}` } });
    const count = el('span', { text: `${pin.comment.length} / 500`, cls: 'muted' });
    const ta = el('textarea', { attrs: { maxlength: '500', 'aria-label': `핀 ${idx + 1} 코멘트`, 'aria-describedby': `pin-err-${idx}`,
      placeholder: '이 위치에 대한 코멘트 (예: 성과에 숫자를 넣어 보세요)' } });
    ta.value = pin.comment;
    ta.addEventListener('input', () => {
      pin.comment = ta.value;
      count.textContent = `${ta.value.length} / 500`;
    });
    ta.addEventListener('focus', () => select(idx));
    const catId = `pin-cat-${idx}`;
    const cat = el('select', { attrs: { id: catId } },
      ...PIN_CATEGORIES.map(([value, text]) => el('option', { text, attrs: { value } })));
    cat.value = pin.category || '';
    cat.addEventListener('change', () => { pin.category = cat.value; });
    const catField = el('label', { cls: 'pos-field', attrs: { for: catId } }, el('span', { text: '분류' }), cat);
    list.appendChild(el('div', { cls: 'pin-item' + (idx === state.selected ? ' active' : ''), attrs: { 'data-idx': String(idx) } },
      el('div', { cls: 'head' },
        el('span', {}, el('span', { text: String(idx + 1), cls: 'pin', attrs: { 'aria-hidden': 'true' } }), el('span', { text: `${pin.page}쪽` })),
        del),
      el('div', { cls: 'pos-row' }, posField('x', '가로'), posField('y', '세로')),
      el('div', { cls: 'pos-row cat-row' }, catField),
      posError('x'), posError('y'),
      ta, count, el('div', { cls: 'field-error pin-err', attrs: { id: `pin-err-${idx}` } })));
  });
  $('pin-count').textContent = `(${state.pins.length} / ${MAX_PINS})`;
  $('pin-empty').classList.toggle('hidden', state.pins.length > 0);
}

$('summary').addEventListener('input', updateCounter);

function firstScroll(node) {
  if (node) node.scrollIntoView({ block: 'center' });
}

$('review-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  if (state.busy || !state.target) return;
  clearErrors();
  for (const n of document.querySelectorAll('.pin-err')) n.textContent = '';
  let first = null;
  const problems = [];
  const summary = $('summary').value.trim();
  if (summary.length < MIN_SUMMARY || summary.length > 1000) {
    $('summary-error').textContent = '총평을 20자 이상 써 주세요. 앞뒤 공백은 세지 않아요.';
    first = first || $('summary');
    problems.push('총평');
  } else if (new Set([...summary.replace(/\s/g, '')]).size < 5) {
    // 서버와 같은 기준(요구사항 31): 같은 글자만 되풀이한 총평은 받지 않는다.
    $('summary-error').textContent = '총평을 조금 더 구체적으로 적어 주세요. 같은 글자만 되풀이할 수는 없어요.';
    first = first || $('summary');
    problems.push('총평');
  }
  const checked = document.querySelector('input[name=score]:checked');
  if (!checked) {
    $('score-error').textContent = '총점을 1~5 중에서 골라 주세요.';
    first = first || $('score');
    problems.push('총점');
  }
  const badPins = [];
  let firstPinTa = null;
  state.pins.forEach((pin, idx) => {
    const c = pin.comment.trim();
    if (c.length < 1 || c.length > 500) {
      const item = document.querySelector(`#pin-list .pin-item[data-idx="${idx}"]`);
      const slot = item && item.querySelector('.pin-err');
      if (slot) slot.textContent = `핀 ${idx + 1}의 코멘트를 1~500자로 써 주세요.`;
      badPins.push(idx + 1);
      const t = item && item.querySelector('textarea');
      if (!firstPinTa) firstPinTa = t || item;
    }
  });
  if (badPins.length) problems.push(`핀 ${badPins.join(', ')} 코멘트`);
  if (!first) first = firstPinTa;
  if (first) {
    $('form-error').appendChild(el('div', { text: `입력한 내용을 확인해 주세요: ${problems.join(', ')}`, cls: 'msg error' }));
    if (typeof first.focus === 'function') first.focus({ preventScroll: true });
    firstScroll(first);
    return;
  }

  const versionId = state.target.versionId;
  state.busy = true;
  const btn = $('submit-btn');
  btn.disabled = true;
  btn.textContent = '보내는 중이에요…';
  let outcome = null;
  try {
    await api(`/api/versions/${versionId}/reviews`, {
      method: 'POST',
      body: {
        totalScore: Number(checked.value),
        summary,
        pins: state.pins.map((p) => ({ page: p.page, x: p.x, y: p.y, comment: p.comment.trim(), category: p.category || null })),
      },
    });
    sessionStorage.setItem('reviewedCount', String(reviewedCount() + 1));
    outcome = { text: '익명으로 전달했어요. 고마워요! 다음 이력서예요.', kind: 'ok', afterSubmit: true };
  } catch (ex) {
    if (ex instanceof ApiError && (ex.status === 409 || ex.status === 404)) {
      outcome = { text: '이미 평가했거나 내려간 이력서라 다음 이력서로 넘어왔어요.', kind: 'warn' };
    } else if (ex instanceof ApiError && ex.status === 403) {
      outcome = { text: '내 이력서라서 다음 이력서로 넘어왔어요.', kind: 'warn' };
    } else if (ex instanceof ApiError && ex.status === 400) {
      const f = ex.fields || {};
      let focus = null;
      const rest = [];
      for (const [key, text] of Object.entries(f)) {
        const pm = /^pins\[(\d+)\]/.exec(key);
        if (key === 'summary') {
          $('summary-error').textContent = text;
          focus = focus || $('summary');
        } else if (key === 'totalScore') {
          $('score-error').textContent = text;
          focus = focus || $('score');
        } else if (pm) {
          const item = document.querySelector(`#pin-list .pin-item[data-idx="${pm[1]}"]`);
          const slot = item && item.querySelector('.pin-err');
          if (slot) {
            slot.textContent = slot.textContent ? `${slot.textContent} ${text}` : text;
            focus = focus || item.querySelector('textarea') || item;
          } else {
            rest.push(text);
          }
        } else {
          rest.push(text);
        }
      }
      const names = [];
      if (f.summary) names.push('총평');
      if (f.totalScore) names.push('총점');
      const pinNos = [...new Set(Object.keys(f).map((k) => /^pins\[(\d+)\]/.exec(k)).filter(Boolean).map((m) => Number(m[1]) + 1))];
      if (pinNos.length) names.push(`핀 ${pinNos.join(', ')} 코멘트`);
      const head = names.length ? `입력한 내용을 확인해 주세요: ${names.join(', ')}` : '입력한 내용을 확인해 주세요.';
      $('form-error').appendChild(el('div', { text: rest.length ? `${head} ${rest.join(' / ')}` : head, cls: 'msg error' }));
      if (focus) {
        if (typeof focus.focus === 'function') focus.focus({ preventScroll: true });
        firstScroll(focus);
      }
    } else if (ex instanceof ApiError) {
      $('form-error').appendChild(el('div', { text: errorText(ex), cls: 'msg error' }));
    } else {
      $('form-error').appendChild(el('div', { text: '서버에 연결하지 못했어요. 작성한 내용은 그대로 있으니 다시 보내 주세요.', cls: 'msg error' }));
    }
  } finally {
    state.busy = false;
    btn.disabled = false;
    btn.textContent = SUBMIT_LABEL;
  }
  if (outcome) {
    banner(outcome.text, outcome.kind);
    // 같은 이력서가 다시 오지 않도록 방금 낸 versionId를 건너뛴다(후보가 하나뿐이면 서버가 그대로 돌려준다)
    await loadNext(outcome.afterSubmit || outcome.kind === 'warn' ? versionId : null, { afterSubmit: outcome.afterSubmit });
  }
});

$('other-btn').addEventListener('click', () => {
  if (state.pins.length || $('summary').value.trim()) {
    if (!window.confirm('작성 중인 핀과 총평이 사라져요. 건너뛸까요?')) return;
  }
  const prevId = state.target ? state.target.versionId : null;
  // 제출·알림이 진행 중이면 건너뛰지 않으므로 기억하지도 않는다.
  if (state.busy) return;
  if (prevId) rememberSkip(prevId);
  loadNext(prevId, { prevId });
});

// 개인정보 알림(요구사항 35): 쪽 번호만 보낸다. 성공하면 쓰던 내용을 버리고 다음 이력서로 간다.
$('flag-btn').addEventListener('click', async () => {
  if (!state.target || state.busy) return;
  if (!window.confirm('이 이력서에 개인정보가 보인다고 알릴까요? 쓰던 핀과 총평은 사라지고 다음 이력서로 넘어가요.')) return;
  const versionId = state.target.versionId;
  const page = $('flag-page').value;
  const btn = $('flag-btn');
  btn.disabled = true;
  $('flag-error').textContent = '';
  // 보내는 동안 건너뛰기·제출이 끼어들지 않게 한다.
  state.busy = true;
  try {
    await api(`/api/versions/${versionId}/privacy-flag`, { method: 'POST', body: page ? { page: Number(page) } : {} });
  } catch (err) {
    // 이미 내려갔거나 멈춘 이력서(404)는 알릴 필요가 없으니 그대로 다음으로 넘어간다.
    if (!(err instanceof ApiError && err.status === 404)) {
      $('flag-error').textContent = err instanceof ApiError ? errorText(err) : CONNECT_FAIL;
      btn.disabled = false;
      state.busy = false;
      return;
    }
  }
  btn.disabled = false;
  state.busy = false;
  // 멈추지 않는 알림(주인이 한 번 확인한 버전)이어도 알린 사람에게는 다시 보여 주지 않는다.
  rememberSkip(versionId);
  banner('알려 주셔서 고마워요. 주인에게 전했어요.', 'ok');
  await loadNext(versionId);
});

$('retry-btn').addEventListener('click', () => loadNext(null));

// 핀·코멘트·총평·총점이 바뀔 때마다 잠깐 뒤 임시 저장한다. 화면을 떠날 때는 바로 저장한다.
for (const type of ['input', 'change', 'click', 'keyup', 'pointerup']) {
  $('review-area').addEventListener(type, scheduleSave);
}
window.addEventListener('pagehide', saveDraft);

renderNav();
loadNext(null).finally(showPolicy);

// 노출 방식이 fair일 때만 '평가하면 내 이력서가 먼저 보인다'는 안내를 보인다(요구사항 15).
async function showPolicy() {
  try {
    const p = await api('/api/review-queue/policy');
    if (p && p.mode === 'fair') document.getElementById('fair-note').classList.remove('hidden');
  } catch (err) {
    // 안내는 선택 사항이라 실패해도 무시한다.
  }
}
