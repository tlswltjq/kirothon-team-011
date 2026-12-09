import { api, el, errorText, ensureAnon, loadPageImage, ApiError } from './api.js';
import { renderNav } from './nav.js';

const $ = (id) => document.getElementById(id);
const params = new URLSearchParams(location.search);
const presetResumeId = params.get('resumeId');
const presetVersionNo = params.get('versionNo');

const ERRORS = {
  UNAUTHENTICATED: '이 브라우저에 저장된 열쇠가 없어서 초안을 이어 갈 수 없어요. PDF를 처음부터 다시 올려 주세요.',
  NOT_PDF: 'PDF 파일이 아니에요. PDF만 올릴 수 있어요.',
  FILE_TOO_LARGE: '파일이 5MB를 넘어요. 이미지를 줄여 다시 저장한 PDF를 올려 주세요.',
  TOO_MANY_PAGES: 'PDF가 10쪽을 넘어요. 10쪽 이하로 줄여 올려 주세요.',
  ENCRYPTED_PDF: '암호가 걸린 PDF예요. 암호를 풀고 다시 올려 주세요.',
  NO_TEXT_LAYER: '글자를 복사할 수 없는 PDF(스캔본)라 자동으로 가릴 수 없어요. 글자가 들어 있는 PDF로 다시 저장해 올려 주세요.',
  PDF_PARSE_FAILED: 'PDF를 읽지 못했어요. 다른 프로그램에서 PDF로 다시 저장해 올려 주세요.',
  PDF_TOO_COMPLEX: 'PDF가 너무 복잡해 처리하지 못했어요. 단순한 PDF로 다시 시도해 주세요.',
  UNSUPPORTED_PAGE_ROTATION: '회전된 페이지가 있는 PDF는 지원하지 않아요. 회전을 풀고 다시 저장해 주세요.',
  PREVIEW_OUTDATED: '가린 곳이 바뀌어서 이미지를 새로 만들었어요. 모든 쪽을 다시 확인하고 게시해 주세요.',
  MASKING_INCOMPLETE: '가림이 덜 된 곳이 있어 게시하지 않았어요. 가릴 단어를 한 번 더 저장하면 다시 가려요.',
  DRAFT_SOURCE_EXPIRED: '초안 원본은 24시간 뒤 지우는데 그 시간이 지났어요. 같은 PDF를 다시 올려 주세요.',
  ALREADY_PUBLISHED: '이미 게시한 버전이에요. 고친 이력서는 새 버전으로 올려 주세요.',
  MANUAL_MASK_REQUIRED: '글자를 읽을 수 없는 PDF라 자동으로 가린 곳이 없어요. 가릴 곳을 직접 박스로 가린 뒤 게시해 주세요.',
  NOT_FOUND: '이력서를 찾지 못했어요. 이 브라우저에서 올린 이력서만 볼 수 있어요.',
};
const ROLE_ERROR = '지원 직무에는 이메일·전화번호·링크를 넣을 수 없어요. 평가자에게 그대로 보여요.';

function message(err) {
  if (err instanceof ApiError) {
    if (err.code === 'VALIDATION_FAILED') {
      const f = Object.values(err.fields || {}).join(' / ');
      return `입력한 내용을 확인해 주세요.${f ? ' ' + f : ''}`;
    }
    if (ERRORS[err.code]) return ERRORS[err.code];
    if (err.status === 413) return ERRORS.FILE_TOO_LARGE;
    if (err.status === 401) return ERRORS.UNAUTHENTICATED;
  }
  return errorText(err);
}

// 받침 있는 숫자(1,3,6,7,8,10...)는 '을', 나머지는 '를'. E2E 정규식(1~2글자)과 호환.
function josa(n) {
  return [1, 3, 6, 7, 8, 0].includes(Number(n) % 10) ? '을' : '를';
}

function show(host, text, kind) {
  host.replaceChildren(el('div', { text, cls: `msg ${kind || ''}` }));
}

const state = {
  resumeId: presetResumeId || null, versionNo: null, version: null, urls: [],
  busy: false, rebuilding: false, seen: false, fileName: '', role: '', drawing: false,
};

function base() {
  return `/api/my/resumes/${state.resumeId}/versions/${state.versionNo}`;
}

function setStep(n) {
  for (const li of $('steps').children) {
    const k = Number(li.dataset.step);
    li.classList.toggle('current', k === n);
    li.classList.toggle('done', k < n);
  }
}

// 체크·게시 버튼 활성 여부는 이 함수 한 곳에서 계산한다.
function imagesOk() {
  const count = state.version && state.version.preview ? state.version.preview.pageCount : 0;
  const wraps = $('pages').querySelectorAll('.page-wrap');
  if (!count || wraps.length !== count) return false;
  // 불러오기에 실패한 쪽에는 .page-fallback(다시 불러오기 버튼)이 남는다. 수동 박스의 삭제 버튼과 구분한다.
  return [...wraps].every((w) => w.querySelector('img') && !w.querySelector('.page-fallback'));
}

function updateGate() {
  $('pages').setAttribute('aria-busy', state.rebuilding ? 'true' : 'false');
  const v = state.version;
  const published = !v || v.status === 'PUBLISHED';
  const ok = !published && !state.busy && !state.rebuilding && state.seen && imagesOk();
  const c = $('confirm');
  c.disabled = !ok;
  if (!ok) c.checked = false;
  $('publish-btn').disabled = !(ok && c.checked);
  let hint = '';
  if (!published) {
    if (state.rebuilding) hint = '다시 가리는 중이에요. 끝나면 체크할 수 있어요.';
    else if (!state.seen) hint = '마지막 쪽 끝까지 내려 보면 체크할 수 있어요.';
    else if (!imagesOk()) hint = '모든 쪽 이미지가 뜨면 체크할 수 있어요.';
  }
  $('confirm-hint').textContent = hint;
}

new MutationObserver(updateGate).observe($('pages'), {
  childList: true, subtree: true, attributes: true, attributeFilter: ['src', 'class'],
});

let endObserver = null;
function watchEnd() {
  state.seen = false;
  if (endObserver) endObserver.disconnect();
  if (!('IntersectionObserver' in window)) { state.seen = true; return; }
  endObserver = new IntersectionObserver((entries) => {
    if (entries.some((e) => e.isIntersecting)) {
      state.seen = true;
      endObserver.disconnect();
      updateGate();
    }
  });
  endObserver.observe($('pages-end'));
}

function renderPages() {
  const host = $('pages');
  for (const u of state.urls) URL.revokeObjectURL(u);
  state.urls = [];
  host.replaceChildren();
  const count = state.version.preview.pageCount;
  const hash = state.version.preview.previewHash;
  const jobs = [];
  for (let p = 1; p <= count; p++) {
    const wrap = el('div', { cls: 'page-wrap' + (state.drawing ? ' drawing' : ''), attrs: { 'data-page': p } });
    host.appendChild(el('div', {}, el('div', { text: `${p} / ${count}쪽`, cls: 'page-label' }), wrap));
    renderManualOverlays(wrap, p);
    enableDrawing(wrap, p);
    const track = (url) => {
      if (state.version.preview.previewHash !== hash) { URL.revokeObjectURL(url); return; }
      state.urls.push(url);
    };
    jobs.push(Promise.resolve(loadPageImage(wrap, `${base()}/pages/${p}`, `${p}쪽 가린 미리보기`, track))
      .catch(() => {}));
  }
  watchEnd();
  Promise.allSettled(jobs).then(updateGate);
}

const TYPE_LABELS = { EMAIL: '이메일', PHONE: '전화번호', URL: '링크', IMAGE: '사진', TERM: '지정 단어', MANUAL: '직접 가림', IDNUM: '주민번호·생년월일', ADDRESS: '주소', HANDLE: '메신저·SNS 아이디' };

function renderVersion() {
  const v = state.version;
  const pv = v.preview || {};
  $('preview-card').classList.remove('hidden');
  const counts = $('summary');
  counts.replaceChildren();
  for (const [key, label] of Object.entries(TYPE_LABELS)) {
    const n = (pv.counts && pv.counts[key]) || 0;
    counts.appendChild(el('span', { text: `${label} ${n}`, cls: 'count-chip' + (n ? '' : ' zero') }));
  }

  const warns = $('warnings');
  warns.replaceChildren();
  for (const w of pv.warnings || []) {
    const text = typeof w === 'string' ? w : (w.message || w.code || '');
    warns.appendChild(el('div', { text, cls: 'msg warn' }));
  }

  const terms = $('terms');
  terms.replaceChildren();
  const unmatched = new Set(pv.unmatchedTerms || []);
  const list = v.maskTerms || [];
  for (const t of list) {
    const chip = el('span', { cls: 'chip' + (unmatched.has(t) ? ' nomatch' : '') }, el('span', { text: t }));
    if (unmatched.has(t)) chip.appendChild(el('small', { text: '문서에서 못 찾았어요' }));
    const rm = el('button', { text: '삭제', attrs: { type: 'button', 'aria-label': `${t} 삭제` } });
    rm.addEventListener('click', () => saveTerms((state.version.maskTerms || []).filter((x) => x !== t)));
    chip.appendChild(rm);
    terms.appendChild(chip);
  }
  const um = $('unmatched');
  um.replaceChildren();
  if (unmatched.size) show(um, '문서에서 못 찾은 단어가 있어요. 오타가 없는지 확인해 주세요.', 'warn');

  const nc = $('name-candidate');
  nc.replaceChildren();
  if (list.length === 0 && pv.nameCandidate) {
    const words = [...new Set(String(pv.nameCandidate).split(/\s+/).filter((w) => w.length >= 2))];
    for (const w of words) {
      const btn = el('button', { text: `+ ${w}`, cls: 'secondary', attrs: { type: 'button' } });
      btn.addEventListener('click', () => saveTerms([...(state.version.maskTerms || []), w]));
      nc.appendChild(btn);
    }
  }

  renderManualList();
  $('confirm').checked = false;
  $('publish-msg').replaceChildren();
  if (v.status === 'PUBLISHED') lockPublished();
  updateGate();
  renderPages();
}

// ---------- 수동 박스 마스킹(요구사항 13) ----------

function manualMasks() {
  return (state.version && state.version.preview && state.version.preview.manualMasks) || [];
}

// 미리보기를 다시 만드는 요청 공통 처리: 응답의 새 버전으로 화면을 다시 그린다.
async function rebuildWith(request, msgHost, busyText) {
  if (state.busy) return false;
  state.busy = true;
  state.rebuilding = true;
  updateGate();
  show(msgHost, busyText);
  try {
    state.version = await request();
    msgHost.replaceChildren();
    state.rebuilding = false;
    state.busy = false;
    renderVersion();
    return true;
  } catch (err) {
    show(msgHost, message(err), 'error');
    return false;
  } finally {
    state.busy = false;
    state.rebuilding = false;
    updateGate();
  }
}

function addManualMask(box) {
  return rebuildWith(() => api(`${base()}/manual-masks`, { method: 'POST', body: box }), $('manual-msg'), '박스를 칠하는 중이에요…');
}

function deleteManualMask(id) {
  return rebuildWith(() => api(`${base()}/manual-masks/${encodeURIComponent(id)}`, { method: 'DELETE' }), $('manual-msg'), '박스를 지우는 중이에요…');
}

function maskName(m, index) {
  return `${m.page}쪽 박스 ${index + 1}`;
}

function renderManualList() {
  const ul = $('manual-list');
  ul.replaceChildren();
  const masks = manualMasks();
  masks.forEach((m, i) => {
    const rm = el('button', { text: '삭제', attrs: { type: 'button', 'aria-label': `${maskName(m, i)} 삭제` } });
    rm.addEventListener('click', () => deleteManualMask(m.id));
    ul.appendChild(el('li', { cls: 'chip' }, el('span', { text: maskName(m, i) }), rm));
  });
  $('mm-page').max = String((state.version.preview && state.version.preview.pageCount) || 1);
}

// 이미 칠해진 박스 위에 점선 테두리와 삭제 버튼을 얹는다(이미지 자체는 서버가 검게 칠해 둔 상태).
function renderManualOverlays(wrap, page) {
  manualMasks().forEach((m, i) => {
    if (m.page !== page) return;
    const rm = el('button', { text: '×', cls: 'manual-del', attrs: { type: 'button', 'aria-label': `${maskName(m, i)} 삭제`, title: '이 박스 지우기' } });
    rm.addEventListener('click', (ev) => { ev.stopPropagation(); deleteManualMask(m.id); });
    const box = el('div', { cls: 'manual-box', attrs: { 'data-mask-id': m.id } }, rm);
    box.style.setProperty('left', `${m.x * 100}%`);
    box.style.setProperty('top', `${m.y * 100}%`);
    box.style.setProperty('width', `${m.w * 100}%`);
    box.style.setProperty('height', `${m.h * 100}%`);
    wrap.appendChild(box);
  });
}

const MIN_DRAG_PX = 6;

// 박스 그리기가 켜져 있을 때 이미지 위 드래그로 사각형을 만든다. 손을 떼면 서버에 저장한다.
function enableDrawing(wrap, page) {
  let start = null;
  let rubber = null;
  const pos = (ev) => {
    const img = wrap.querySelector('img');
    if (!img) return null;
    const r = img.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    return {
      x: Math.min(1, Math.max(0, (ev.clientX - r.left) / r.width)),
      y: Math.min(1, Math.max(0, (ev.clientY - r.top) / r.height)),
      rect: r,
    };
  };
  const cancel = () => {
    if (rubber) rubber.remove();
    rubber = null;
    start = null;
  };
  wrap.addEventListener('pointerdown', (ev) => {
    if (!state.drawing || state.busy || ev.button > 0 || ev.target.closest('button')) return;
    const p = pos(ev);
    if (!p) return;
    ev.preventDefault();
    start = p;
    rubber = el('div', { cls: 'manual-rubber' });
    wrap.appendChild(rubber);
    wrap.setPointerCapture(ev.pointerId);
  });
  wrap.addEventListener('pointermove', (ev) => {
    if (!start || !rubber) return;
    const p = pos(ev);
    if (!p) return;
    rubber.style.setProperty('left', `${Math.min(start.x, p.x) * 100}%`);
    rubber.style.setProperty('top', `${Math.min(start.y, p.y) * 100}%`);
    rubber.style.setProperty('width', `${Math.abs(p.x - start.x) * 100}%`);
    rubber.style.setProperty('height', `${Math.abs(p.y - start.y) * 100}%`);
  });
  wrap.addEventListener('pointerup', (ev) => {
    if (!start) return;
    const p = pos(ev);
    const s = start;
    cancel();
    if (!p) return;
    const w = Math.abs(p.x - s.x);
    const h = Math.abs(p.y - s.y);
    if (w * p.rect.width < MIN_DRAG_PX || h * p.rect.height < MIN_DRAG_PX) {
      show($('manual-msg'), '박스가 너무 작아요. 가릴 곳을 조금 더 크게 드래그해 주세요.', 'warn');
      return;
    }
    addManualMask({ page, x: Math.min(s.x, p.x), y: Math.min(s.y, p.y), w, h });
  });
  wrap.addEventListener('pointercancel', cancel);
}

function setDrawing(on) {
  state.drawing = on;
  const btn = $('draw-toggle');
  btn.setAttribute('aria-pressed', String(on));
  btn.textContent = on ? '박스 그리기 끄기' : '박스 그리기 켜기';
  $('draw-hint').classList.toggle('hidden', !on);
  for (const w of $('pages').querySelectorAll('.page-wrap')) w.classList.toggle('drawing', on);
}

function lockPublished() {
  $('term-btn').disabled = true;
  $('term').disabled = true;
  setDrawing(false);
  $('draw-toggle').disabled = true;
  $('mm-add').disabled = true;
  updateGate();
}

async function saveTerms(terms) {
  if (state.busy) return;
  state.busy = true;
  state.rebuilding = true;
  updateGate();
  const msg = $('term-msg');
  show(msg, '다시 가리는 중이에요…');
  try {
    state.version = await api(`${base()}/mask-terms`, { method: 'PUT', body: { terms } });
    msg.replaceChildren();
    state.rebuilding = false;
    state.busy = false;
    renderVersion();
  } catch (err) {
    show(msg, message(err), 'error');
  } finally {
    state.busy = false;
    state.rebuilding = false;
    updateGate();
  }
}

// 1단계 접기/펼치기
function collapseUpload() {
  $('summary-text').textContent = `${state.fileName} · ${state.role || '지원 직무'} · v${state.versionNo} 초안`;
  $('upload-summary').classList.remove('hidden');
  $('upload-body').classList.add('hidden');
  $('upload-card').classList.add('collapsed');
}

function expandUpload(headingText) {
  $('upload-summary').classList.add('hidden');
  $('upload-body').classList.remove('hidden');
  $('upload-card').classList.remove('collapsed', 'hidden');
  if (headingText) $('upload-heading').textContent = headingText;
  setStep(1);
}

function useExistingResume() {
  $('meta-fields').classList.add('hidden');
  $('title').required = false;
  $('targetRole').required = false;
}

function useNewResume() {
  $('meta-fields').classList.remove('hidden');
  $('title').required = true;
  $('targetRole').required = true;
}

function afterUpload(res) {
  state.resumeId = res.resumeId;
  state.versionNo = res.versionNo;
  state.version = res.version;
  state.fileName = $('file').files[0] ? $('file').files[0].name : state.fileName;
  $('top-msg').replaceChildren();
  $('file-msg').replaceChildren();
  $('role-msg').replaceChildren();
  $('file').value = '';
  useExistingResume();
  collapseUpload();
  setStep(2);
  $('done-card').classList.add('hidden');
  renderVersion();
}

async function init() {
  renderNav();
  setStep(1);
  if (presetResumeId) {
    useExistingResume();
    $('page-title').textContent = '새 버전 올리기';
    $('upload-heading').textContent = '수정한 PDF 올리기';
  }
  try {
    await ensureAnon();
  } catch (err) {
    show($('top-msg'), '서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.', 'error');
    return;
  }
  if (presetResumeId) {
    try {
      const r = await api(`/api/my/resumes/${encodeURIComponent(presetResumeId)}`);
      state.role = r.targetRole || '';
      $('upload-heading').textContent = `‘${r.title}’의 새 버전을 올려요`;
    } catch (err) {
      show($('top-msg'), message(err), 'error');
      return;
    }
    if (presetVersionNo && /^\d+$/.test(presetVersionNo)) {
      try {
        const v = await api(`/api/my/resumes/${encodeURIComponent(presetResumeId)}/versions/${presetVersionNo}`);
        if (v && v.status !== 'PUBLISHED' && v.preview) {
          state.versionNo = Number(presetVersionNo);
          state.version = v;
          state.fileName = '이어서 게시할 초안';
          collapseUpload();
          setStep(2);
          renderVersion();
        }
      } catch (err) {
        // 초안을 못 불러오면 기존처럼 새 PDF 업로드 화면을 그대로 둔다.
      }
    }
    return;
  }
  try {
    const items = await api('/api/my/resumes');
    if (items && items.length > 0) {
      const r = items[0];
      const box = $('existing-hint');
      box.replaceChildren(
        el('span', { text: `고친 이력서라면 ‘${r.title}’의 새 버전으로 올려야 점수 변화를 비교할 수 있어요. ` }),
        el('a', { text: '새 버전으로 올리기 →', attrs: { href: `/upload.html?resumeId=${encodeURIComponent(r.resumeId)}` } }));
      box.classList.remove('hidden');
    }
  } catch (err) {
    // 안내는 선택 사항이라 실패해도 무시한다.
  }
}

$('file').addEventListener('change', () => {
  const f = $('file').files[0];
  if (f && !state.resumeId && !$('title').value.trim()) {
    $('title').value = f.name.replace(/\.pdf$/i, '').slice(0, 60);
  }
});

$('replace-btn').addEventListener('click', () => expandUpload('다른 PDF 올리기'));

$('upload-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  if (state.busy) return;
  $('file-msg').replaceChildren();
  $('role-msg').replaceChildren();
  const file = $('file').files[0];
  if (!file) { show($('file-msg'), 'PDF 파일을 선택해 주세요.', 'error'); return; }
  const form = new FormData();
  let path;
  if (state.resumeId) {
    path = `/api/my/resumes/${encodeURIComponent(state.resumeId)}/versions`;
  } else {
    const title = $('title').value.trim();
    const role = $('targetRole').value.trim();
    if (!role) { show($('role-msg'), '지원 직무를 입력해 주세요.', 'error'); return; }
    if (!title) { show($('file-msg'), '제목을 입력해 주세요.', 'error'); return; }
    form.append('title', title);
    form.append('targetRole', role);
    state.role = role;
    path = '/api/my/resumes';
  }
  form.append('file', file);
  state.busy = true;
  const btn = $('upload-btn');
  const label = btn.textContent;
  btn.disabled = true;
  btn.textContent = '가리는 중이에요…';
  $('upload-loading').classList.remove('hidden');
  $('upload-form').setAttribute('aria-busy', 'true');
  $('pages').setAttribute('aria-busy', 'true');
  try {
    await ensureAnon();
    afterUpload(await api(path, { method: 'POST', body: form }));
  } catch (err) {
    if (err instanceof ApiError && err.code === 'VALIDATION_FAILED' && err.fields && err.fields.targetRole) {
      show($('role-msg'), ROLE_ERROR, 'error');
    } else {
      show($('file-msg'), message(err), 'error');
    }
    if (err instanceof ApiError && err.status === 401) {
      state.resumeId = null;
      useNewResume();
    }
  } finally {
    state.busy = false;
    btn.disabled = false;
    btn.textContent = label;
    $('upload-loading').classList.add('hidden');
    $('upload-form').setAttribute('aria-busy', 'false');
    $('pages').setAttribute('aria-busy', 'false');
  }
});

$('term-form').addEventListener('submit', (e) => {
  e.preventDefault();
  if (!state.version) return;
  const t = $('term').value.trim();
  const list = state.version.maskTerms || [];
  if (t.length < 2 || t.length > 30) { show($('term-msg'), '가릴 단어는 2~30자여야 해요.', 'error'); return; }
  if (list.includes(t)) { show($('term-msg'), '이미 추가한 단어예요.', 'error'); return; }
  if (list.length >= 50) { show($('term-msg'), '가릴 단어는 최대 50개예요.', 'error'); return; }
  $('term').value = '';
  saveTerms([...list, t]);
});

$('draw-toggle').addEventListener('click', () => setDrawing(!state.drawing));

$('manual-form').addEventListener('submit', (e) => {
  e.preventDefault();
  if (!state.version) return;
  const num = (id) => Number($(id).value);
  const page = num('mm-page');
  const [x, y, w, h] = ['mm-x', 'mm-y', 'mm-w', 'mm-h'].map((id) => num(id) / 100);
  const count = state.version.preview.pageCount;
  if (!Number.isInteger(page) || page < 1 || page > count) { show($('manual-msg'), `쪽 번호는 1~${count} 사이여야 해요.`, 'error'); return; }
  if ([x, y, w, h].some((v) => !Number.isFinite(v) || v < 0) || w <= 0 || h <= 0 || x + w > 1.0000001 || y + h > 1.0000001) {
    show($('manual-msg'), '박스가 쪽 밖으로 나가요. 왼쪽+너비, 위쪽+높이가 100을 넘지 않게 해 주세요.', 'error');
    return;
  }
  addManualMask({ page, x, y, w: Math.min(w, 1 - x), h: Math.min(h, 1 - y) });
});

$('confirm').addEventListener('change', updateGate);

$('publish-btn').addEventListener('click', async () => {
  if (state.busy || !$('confirm').checked) return;
  state.busy = true;
  $('publish-btn').disabled = true;
  const msg = $('publish-msg');
  msg.replaceChildren();
  try {
    const res = await api(`${base()}/publish`, {
      method: 'POST',
      body: { previewHash: state.version.preview.previewHash, confirmed: true },
    });
    state.version.status = res.status;
    lockPublished();
    $('preview-card').classList.add('hidden');
    $('done-title').textContent = `v${res.versionNo}${josa(res.versionNo)} 게시했어요`;
    $('done-my').setAttribute('href', `/my.html?resumeId=${encodeURIComponent(state.resumeId)}`);
    $('done-card').classList.remove('hidden');
    $('upload-card').classList.add('hidden');
    setStep(3);
    window.scrollTo(0, 0);
  } catch (err) {
    $('confirm').checked = false;
    show(msg, message(err), 'error');
    if (err instanceof ApiError && (err.code === 'PREVIEW_OUTDATED' || err.code === 'MASKING_INCOMPLETE')) {
      state.rebuilding = true;
      updateGate();
      try {
        state.version = await api(base());
        renderVersion();
      } catch (e2) {
        show(msg, message(e2), 'error');
      } finally {
        state.rebuilding = false;
      }
    }
    if (err instanceof ApiError && (err.status === 410 || err.status === 401)) {
      $('preview-card').classList.add('hidden');
      expandUpload('같은 PDF 다시 올리기');
      if (err.status === 401) { state.resumeId = null; useNewResume(); }
      show($('file-msg'), message(err), 'error');
    }
  } finally {
    state.busy = false;
    updateGate();
  }
});

init();
