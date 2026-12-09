// 내 이력서가 받은 평가 화면. 계약: design.md "요청·응답 JSON 계약".
import { api, el, errorText, getToken, loadPageImage, clearIdentity } from './api.js';
import { refreshNewReviews, renderNav, reissueRecoveryCode } from './nav.js';

// 평가자별 고정 팔레트 8색(라벨 순환).
// 흰 글자 대비 4.5:1 이상인 색만 쓴다. 첫 색은 서비스 보라(--purple)와 같다.
const PALETTE = ['#7c3aed', '#1d4ed8', '#15803d', '#b45309', '#be185d', '#0e7490', '#b91c1c', '#5b21b6'];
const colorOf = (label) => PALETTE[(((label - 1) % 8) + 8) % 8];

const $ = (id) => document.getElementById(id);
const state = { resumeId: null, versionNo: null, blobUrls: [], seq: 0, diffSeq: 0, reviews: [], wraps: [], filter: null, catFilter: null };

function setStatus(msg, info) {
  const s = $('status');
  s.textContent = msg || '';
  s.className = 'my-status' + (info ? ' my-info' : '');
}

function revokeBlobs() {
  state.blobUrls.forEach((u) => URL.revokeObjectURL(u));
  state.blobUrls = [];
}

function clear(node) {
  while (node.firstChild) node.removeChild(node.firstChild);
}

function fmtTime(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? String(iso) : d.toLocaleString('ko-KR');
}

function fmtScore(v) {
  return v === null || v === undefined ? '평가 없음' : `평균 ${Number(v).toFixed(2)}점`;
}

function mark(listId, selector, pred) {
  for (const li of $(listId).children) li.classList.toggle('my-selected', pred(li));
}

const SVGNS = 'http://www.w3.org/2000/svg';

function svg(tag, attrs, text) {
  const n = document.createElementNS(SVGNS, tag);
  for (const [k, v] of Object.entries(attrs || {})) n.setAttribute(k, String(v));
  if (text !== undefined) n.textContent = text;
  return n;
}

function show(id, on) {
  $(id).hidden = !on;
}

function showEmpty() {
  setStatus('');
  show('empty-state', true);
  show('error-state', false);
  show('list-section', false);
  show('versions-section', false);
  show('detail-section', false);
  show('trend-card', false);
}

function showError(e) {
  setStatus('');
  show('error-state', true);
  show('empty-state', false);
  const msg = errorText(e);
  if (msg) setStatus(msg);
}

function resumeRow(r) {
  const btn = el('button', { text: '열기', attrs: { type: 'button' } });
  btn.addEventListener('click', () => openResume(r.resumeId));
  const li = el('li', { attrs: { 'data-id': r.resumeId } },
    el('strong', { text: r.title }),
    el('span', { text: `지원 직무: ${r.targetRole || '-'}` }),
    el('span', { text: `최신 v${r.latestVersionNo}` }),
    el('span', { text: `평가 ${r.reviewCount}개` }));
  if (r.newReviewCount > 0) li.appendChild(el('span', { text: `새 평가 ${r.newReviewCount}개`, cls: 'my-badge my-new' }));
  li.appendChild(btn);
  return li;
}

// 평가를 열거나 숨긴 뒤 이력서 목록 줄의 평가 수·새 평가 수를 다시 맞춘다. 실패해도 화면은 그대로 둔다.
async function refreshListRows() {
  try {
    const items = await api('/api/my/resumes');
    for (const r of items) {
      const old = document.querySelector(`#resume-list li[data-id="${CSS.escape(String(r.resumeId))}"]`);
      if (!old) continue;
      const row = resumeRow(r);
      row.className = old.className; // 선택 표시 유지
      old.replaceWith(row);
    }
  } catch (e) {
    // 다음 새로 고침에서 맞춰진다.
  }
}

async function loadList() {
  setStatus('불러오는 중이에요…', true);
  show('error-state', false);
  show('empty-state', false);
  if (!getToken()) {
    showEmpty();
    return;
  }
  try {
    const items = await api('/api/my/resumes');
    setStatus('');
    if (!items.length) {
      showEmpty();
      return;
    }
    show('list-section', true);
    const ul = $('resume-list');
    clear(ul);
    for (const r of items) ul.appendChild(resumeRow(r));
    const wanted = new URLSearchParams(window.location.search).get('resumeId');
    const hit = wanted && items.find((r) => String(r.resumeId) === wanted);
    if (hit) await openResume(hit.resumeId, true);
    else if (items.length === 1) await openResume(items[0].resumeId, true);
  } catch (e) {
    if (e.status === 401) showEmpty();
    else showError(e);
  }
}

function publishedOf(versions) {
  return versions.filter((v) => v.status === 'PUBLISHED').sort((a, b) => a.versionNo - b.versionNo);
}

// 숫자 받침에 맞춘 목적격 조사(1·3·6·7·8·10은 '을').
const objParticle = (n) => ([0, 1, 3, 6, 7, 8].includes(n % 10) ? '을' : '를');

const hasAvg = (v) => v && v.averageScore !== null && v.averageScore !== undefined;

function renderChart(pub) {
  const box = $('trend-chart');
  clear(box);
  const W = 320;
  const H = 140;
  const left = 32;
  const right = W - 20;
  const top = 20;
  const bottom = 108;
  const root = svg('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': '버전별 평균 총점 추이' });
  const yOf = (sc) => bottom - ((sc - 1) / 4) * (bottom - top);
  for (let sc = 1; sc <= 5; sc++) {
    root.appendChild(svg('line', { x1: left, x2: right, y1: yOf(sc), y2: yOf(sc), class: 'my-grid' }));
    root.appendChild(svg('text', { x: left - 6, y: yOf(sc) + 3, 'text-anchor': 'end', class: 'my-axis' }, String(sc)));
  }
  const n = pub.length;
  const xOf = (i) => (n === 1 ? (left + right) / 2 : left + 12 + (i * (right - left - 24)) / (n - 1));
  for (let i = 0; i < n; i++) {
    root.appendChild(svg('text', { x: xOf(i), y: bottom + 18, 'text-anchor': 'middle', class: 'my-axis' }, `v${pub[i].versionNo}`));
    if (i > 0 && hasAvg(pub[i]) && hasAvg(pub[i - 1])) {
      root.appendChild(svg('line', {
        x1: xOf(i - 1), y1: yOf(pub[i - 1].averageScore), x2: xOf(i), y2: yOf(pub[i].averageScore), class: 'my-line',
      }));
    }
  }
  for (let i = 0; i < n; i++) {
    if (!hasAvg(pub[i])) continue;
    const cx = xOf(i);
    const cy = yOf(pub[i].averageScore);
    root.appendChild(svg('circle', { cx, cy, r: 5, class: 'my-dot' + (i === n - 1 ? ' latest' : '') }));
    root.appendChild(svg('text', { x: cx, y: cy - 9, 'text-anchor': 'middle', class: 'my-val' }, Number(pub[i].averageScore).toFixed(2)));
  }
  box.appendChild(root);
}

function renderTrend(r) {
  const pub = publishedOf(r.versions);
  show('trend-card', pub.length > 0);
  if (!pub.length) return;
  $('trend-title').textContent = r.title;
  $('trend-role').textContent = `지원 직무: ${r.targetRole || '-'}`;
  const last = pub[pub.length - 1];
  const prev = pub.length > 1 ? pub[pub.length - 2] : null;
  const badge = $('trend-badge');
  badge.hidden = true;
  $('trend-wait').hidden = hasAvg(last);
  if (!prev) {
    $('trend-summary').textContent = hasAvg(last) ? `v${last.versionNo} 평균 ${Number(last.averageScore).toFixed(2)}점` : `v${last.versionNo} 평가 없음`;
    $('trend-chart').hidden = true;
    clear($('trend-chart'));
    show('trend-single', true);
    $('trend-single-text').textContent = hasAvg(last)
      ? `평균 ${Number(last.averageScore).toFixed(2)}점 · 평가 ${last.reviewCount}개`
      : '아직 받은 평가가 없어요.';
    $('trend-single-hint').textContent = `v${last.versionNo + 1}${objParticle(last.versionNo + 1)} 올리면 여기서 점수 변화를 비교해요.`;
    $('trend-latest-note').hidden = true;
    $('trend-upload').href = `upload.html?resumeId=${encodeURIComponent(r.resumeId)}`;
    $('trend-upload').textContent = `고친 이력서 올리기 (v${last.versionNo + 1})`;
    return;
  }
  show('trend-single', false);
  $('trend-chart').hidden = false;
  const fmt = (v) => (hasAvg(v) ? `${Number(v.averageScore).toFixed(2)}점` : '평가 없음');
  $('trend-summary').textContent = `v${prev.versionNo} ${fmt(prev)} → v${last.versionNo} ${fmt(last)}`;
  if (hasAvg(last) && hasAvg(prev)) {
    const d = Math.round((last.averageScore - prev.averageScore) * 100) / 100;
    badge.hidden = false;
    badge.className = 'my-delta ' + (d > 0 ? 'up' : d < 0 ? 'down' : '');
    badge.textContent = d === 0 ? '±0.00' : `${d > 0 ? '+' : '-'}${Math.abs(d).toFixed(2)}`;
  }
  const note = $('trend-latest-note');
  note.hidden = !(last.reviewCount > 0);
  note.textContent = `v${last.versionNo}에 평가 ${last.reviewCount}개가 쌓였어요.`;
  renderChart(pub);
}

async function openResume(resumeId, autoOpen) {
  const seq = ++state.seq;
  state.resumeId = resumeId;
  state.versionNo = null;
  resetLoaded();
  revokeBlobs();
  $('detail-section').hidden = true;
  mark('resume-list', null, (li) => li.getAttribute('data-id') === String(resumeId));
  setStatus('불러오는 중이에요…', true);
  try {
    const r = await api(`/api/my/resumes/${encodeURIComponent(resumeId)}`);
    if (seq !== state.seq) return;
    setStatus('');
    state.versions = r.versions;
    state.title = r.title;
    state.targetRole = r.targetRole;
    $('versions-section').hidden = false;
    $('versions-title').textContent = `버전: ${r.title}`;
    $('versions-meta').textContent = `지원 직무: ${r.targetRole || '-'}`;
    $('meta-title').value = r.title;
    $('meta-role').value = r.targetRole || '';
    $('meta-focus').value = r.reviewFocus || '';
    $('meta-msg').textContent = '';
    const link = $('new-version-link');
    link.href = `upload.html?resumeId=${encodeURIComponent(resumeId)}`;
    const maxNo = Math.max(0, ...r.versions.map((v) => v.versionNo));
    link.textContent = `고친 이력서 올리기 (v${maxNo + 1})`;
    renderTrend({ ...r, resumeId });
    const ul = $('version-list');
    clear(ul);
    const minNo = Math.min(...r.versions.map((v) => v.versionNo));
    show('diff-section', false);
    for (const v of r.versions) {
      const published = v.status === 'PUBLISHED';
      const li = el('li', { attrs: { 'data-no': v.versionNo } },
        el('strong', { text: `v${v.versionNo}` }),
        el('span', { text: published ? '게시됨' : '초안', cls: 'my-badge ' + (published ? 'my-published' : 'my-draft') }),
        el('span', { text: published ? `게시 ${fmtTime(v.publishedAt)}` : '게시 전' }),
        el('span', { text: published ? fmtScore(v.averageScore) : '-' }),
        el('span', { text: `평가 ${v.reviewCount}개` }));
      // 버전별 반영 현황(요구사항 39): 평가를 열지 않아도 핀을 얼마나 처리했는지 보인다.
      if (v.pinCount > 0) li.appendChild(el('span', { text: `핀 ${v.pinCount}개 중 ${v.resolvedPinCount}개 반영`, cls: 'my-pinsum', attrs: { 'data-pinsum': v.versionNo } }));
      if (v.newReviewCount > 0) li.appendChild(el('span', { text: `새 평가 ${v.newReviewCount}개`, cls: 'my-badge my-new' }));
      if (published) {
        const btn = el('button', { text: '평가 보기', attrs: { type: 'button' } });
        btn.addEventListener('click', () => openVersion(resumeId, v));
        li.appendChild(btn);
        // 평가 받기 멈춤(요구사항 24): 평가 대상에서 빼고, 받은 평가는 그대로 둔다.
        if (v.paused) li.appendChild(el('span', { text: '평가 받지 않는 중', cls: 'my-badge my-draft' }));
        // 개인정보 알림(요구사항 35): 평가자가 가려지지 않은 정보를 봤다고 알린 버전.
        if (v.privacyFlagged) {
          const where = v.privacyFlagPage ? `${v.privacyFlagPage}쪽에 ` : '';
          const text = v.paused
            ? `평가자가 ${where}가려지지 않은 개인정보가 보인다고 알려서 평가 받기를 멈췄어요. 이미지를 확인하고, 가릴 곳을 더한 새 버전을 올려 주세요. 문제가 없으면 ‘다시 평가 받기’를 누르세요.`
            : `평가자가 ${where}가려지지 않은 개인정보가 보인다고 다시 알렸어요. 이미 한 번 확인한 버전이라 평가 받기는 멈추지 않았어요. 이미지를 다시 확인해 주세요.`;
          const note = el('p', { text, cls: 'msg warn my-flag', attrs: { role: 'status', 'data-flag': v.versionNo } });
          if (!v.paused) {
            // 멈추지 않은 알림은 '확인했어요'로 닫는다(서버에서는 다시 받기와 같은 요청).
            const ackBtn = el('button', { text: '확인했어요', cls: 'secondary', attrs: { type: 'button', 'data-flag-ack': v.versionNo } });
            ackBtn.addEventListener('click', async () => {
              ackBtn.disabled = true;
              try {
                await api(`/api/my/resumes/${encodeURIComponent(resumeId)}/versions/${encodeURIComponent(v.versionNo)}/paused`,
                  { method: 'PUT', body: { paused: false } });
                await openResume(resumeId, false);
              } catch (e) {
                ackBtn.disabled = false;
                setStatus(`바꾸지 못했어요. ${errorText(e)}`);
              }
            });
            note.append(' ', ackBtn);
          }
          li.appendChild(note);
        }
        const pauseBtn = el('button', {
          text: v.paused ? '다시 평가 받기' : '평가 그만 받기',
          cls: 'secondary',
          attrs: { type: 'button', 'data-pause': v.versionNo },
        });
        pauseBtn.addEventListener('click', async () => {
          pauseBtn.disabled = true;
          try {
            await api(`/api/my/resumes/${encodeURIComponent(resumeId)}/versions/${encodeURIComponent(v.versionNo)}/paused`,
              { method: 'PUT', body: { paused: !v.paused } });
            await openResume(resumeId, false);
          } catch (e) {
            pauseBtn.disabled = false;
            setStatus(`바꾸지 못했어요. ${errorText(e)}`);
          }
        });
        li.appendChild(pauseBtn);
        // 평가 부탁 링크(요구사항 34): 아는 사람에게 이 버전을 바로 평가해 달라고 보낼 수 있다.
        if (!v.paused && v.versionId) {
          const link = `${window.location.origin}/review.html?resume=${encodeURIComponent(v.versionId)}`;
          const askBtn = el('button', { text: '평가 부탁 링크 복사', cls: 'secondary', attrs: { type: 'button', 'data-ask': v.versionNo, 'data-link': link } });
          askBtn.addEventListener('click', async () => {
            let copied = false;
            try {
              await navigator.clipboard.writeText(link);
              copied = true;
            } catch (e) {
              copied = false;
            }
            const note = '링크로 부탁하면 누가 평가했는지 짐작할 수 있어요. 받는 사람에게는 가린 이미지와 지원 직무만 보여요.';
            setStatus(copied ? `링크를 복사했어요. ${note}` : `복사하지 못했어요. 이 주소를 직접 보내 주세요: ${link} ${note}`);
          });
          li.appendChild(askBtn);
        }
        if (v.versionNo > minNo) {
          const diffBtn = el('button', { text: '변경 비교', cls: 'secondary', attrs: { type: 'button', 'data-diff': v.versionNo } });
          diffBtn.addEventListener('click', () => openDiff(resumeId, v.versionNo));
          li.appendChild(diffBtn);
        }
      } else {
        li.appendChild(el('a', {
          text: '이어서 게시',
          attrs: { href: `upload.html?resumeId=${encodeURIComponent(resumeId)}&versionNo=${encodeURIComponent(v.versionNo)}` },
        }));
      }
      ul.appendChild(li);
    }
    if (autoOpen) {
      const pub = publishedOf(r.versions);
      if (pub.length) await openVersion(resumeId, pub[pub.length - 1]);
    }
  } catch (e) {
    if (seq !== state.seq) return;
    if (e.status === 401) showEmpty();
    else showError(e);
  }
}

function prefersReducedMotion() {
  return window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

function clearActive() {
  document.querySelectorAll('.my-pin-active').forEach((n) => n.classList.remove('my-pin-active'));
}

function activatePin(key) {
  clearActive();
  const target = document.querySelector(`.my-pin[data-key="${key}"]`);
  const item = document.querySelector(`.my-pinitem[data-key="${key}"]`);
  if (item) item.classList.add('my-pin-active');
  if (target) {
    target.classList.add('my-pin-active');
    target.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'center' });
  }
}

function resetLoaded() {
  state.version = null;
  state.reviews = [];
  state.wraps = [];
  $('export-btn').disabled = true;
}

// keep: 같은 버전을 다시 여는 경우(숨기기·다시 보기 뒤)에 고른 필터 { filter, catFilter }를 유지한다.
async function openVersion(resumeId, v, keep) {
  const seq = ++state.seq;
  resetLoaded();
  state.versionNo = v.versionNo;
  revokeBlobs();
  mark('version-list', null, (li) => li.getAttribute('data-no') === String(v.versionNo));
  $('detail-section').hidden = false;
  const avg = hasAvg(v) ? `평균 ${Number(v.averageScore).toFixed(2)}점 · ` : '';
  $('detail-title').textContent = `v${v.versionNo} 평가 결과 · ${avg}평가 ${v.reviewCount}개`;
  clear($('pages'));
  clear($('pin-list'));
  clear($('review-list'));
  $('pin-empty').hidden = true;
  $('review-empty').hidden = true;
  show('reviewer-filter', false);
  $('review-stats').hidden = true;
  const base = `/api/my/resumes/${encodeURIComponent(resumeId)}/versions/${encodeURIComponent(v.versionNo)}`;
  const wraps = buildPages(v.pageCount, base, seq);
  setStatus('평가를 불러오는 중이에요…', true);
  try {
    const reviews = await api(`${base}/reviews`);
    if (seq !== state.seq) return;
    setStatus('');
    state.reviews = reviews;
    // 목록을 열었으니 이 버전의 '새 평가' 표시를 걷고 상단 메뉴 숫자를 다시 센다(요구사항 23).
    const row = document.querySelector(`#version-list li[data-no="${v.versionNo}"] .my-new`);
    if (row) row.remove();
    refreshNewReviews();
    refreshListRows();
    state.version = v;
    state.wraps = wraps;
    state.filter = keep ? keep.filter : null;
    state.catFilter = keep ? keep.catFilter : null;
    $('export-btn').disabled = false;
    renderFilter();
    renderFiltered();
  } catch (e) {
    if (seq !== state.seq) return;
    setStatus('');
    const retry = el('button', { text: '다시 시도', cls: 'my-retry', attrs: { type: 'button' } });
    retry.addEventListener('click', () => openVersion(resumeId, v));
    $('review-list').appendChild(el('li', {}, el('span', { text: `평가를 불러오지 못했어요. ${errorText(e)}` }), retry));
  }
}

// 평가자 필터(요구사항 9.6): 라벨(제출 순서)로만 고른다. 평가자가 2명 이상일 때만 보인다.
function renderFilter() {
  const box = $('reviewer-filter');
  clear(box);
  // 숨긴 평가의 평가자는 고르는 대상에서 뺀다(숨긴 평가 카드는 '전체'에서 계속 보인다).
  const labels = [...new Set(state.reviews.filter((r) => !r.hidden).map((r) => r.reviewerLabel))].sort((a, b) => a - b);
  if (state.filter !== null && !labels.includes(state.filter)) state.filter = null;
  show('reviewer-filter', labels.length > 1);
  if (labels.length <= 1) return;
  const add = (label, text, color) => {
    const pressed = state.filter === label;
    const btn = el('button', { text, cls: 'my-filterbtn', attrs: { type: 'button', 'aria-pressed': String(pressed) } });
    if (color) btn.style.setProperty('--filter-color', color);
    btn.addEventListener('click', () => {
      state.filter = label;
      renderFilter();
      renderFiltered();
    });
    box.appendChild(btn);
  };
  add(null, `전체 (${labels.length}명)`);
  for (const label of labels) add(label, `평가자 ${label}`, colorOf(label));
}

// 분류 필터(요구사항 38.5): 분류가 붙은 핀이 있을 때만 보인다. 핀과 핀 목록만 거르고 평가 카드는 그대로 둔다.
function renderCategoryFilter(reviews) {
  const box = $('category-filter');
  clear(box);
  const counts = new Map();
  for (const r of reviews) for (const p of r.pins) if (CATEGORY_LABELS[p.category]) counts.set(p.category, (counts.get(p.category) || 0) + 1);
  if (state.catFilter !== null && !counts.has(state.catFilter)) state.catFilter = null;
  show('category-filter', counts.size > 0);
  if (counts.size === 0) return;
  const add = (value, text) => {
    const btn = el('button', { text, cls: 'my-filterbtn', attrs: { type: 'button', 'aria-pressed': String(state.catFilter === value), 'data-cat': value || 'ALL' } });
    btn.addEventListener('click', () => {
      state.catFilter = value;
      renderFiltered();
    });
    box.appendChild(btn);
  };
  add(null, '모든 분류');
  for (const c of Object.keys(CATEGORY_LABELS)) if (counts.has(c)) add(c, `${CATEGORY_LABELS[c]} (${counts.get(c)})`);
}

function renderFiltered() {
  const reviews = state.filter === null ? state.reviews : state.reviews.filter((r) => r.reviewerLabel === state.filter);
  const shown = reviews.filter((r) => !r.hidden);
  for (const wrap of state.wraps) clear(wrap);
  clear($('pin-list'));
  clear($('review-list'));
  renderStats();
  renderCategoryFilter(shown);
  // 핀 객체는 그대로 두고 목록만 거른다(반영 표시가 원본에 남도록).
  const pinned = state.catFilter === null ? shown
    : shown.map((r) => ({ ...r, pins: r.pins.filter((p) => p.category === state.catFilter) }));
  renderPins(state.wraps, pinned);
  renderPinList(pinned);
  renderReviews(reviews);
}

// 변경 비교(요구사항 10): 바로 앞 버전과 추출 텍스트를 줄 단위로 비교한 결과를 색과 기호(+/-)로 보여 준다.
const DIFF_MARK = { ADDED: '+', REMOVED: '-', KEPT: ' ' };
const DIFF_WORD = { ADDED: '추가', REMOVED: '삭제', KEPT: '유지' };

async function openDiff(resumeId, versionNo) {
  const seq = ++state.diffSeq;
  show('diff-section', true);
  const summary = $('diff-summary');
  const list = $('diff-lines');
  clear(list);
  $('diff-title').textContent = `변경 비교: v${versionNo}`;
  summary.textContent = '비교하는 중이에요…';
  $('diff-section').scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'start' });
  try {
    const d = await api(`/api/my/resumes/${encodeURIComponent(resumeId)}/versions/${encodeURIComponent(versionNo)}/diff`);
    if (seq !== state.diffSeq) return;
    $('diff-title').textContent = `변경 비교: v${d.fromVersionNo} → v${d.toVersionNo}`;
    if (d.noText) summary.textContent = '텍스트 없음: 글자를 뽑을 수 없는 버전이 있어 비교할 수 없어요.';
    else if (d.added === 0 && d.removed === 0) summary.textContent = `바뀐 글자가 없어요 (같은 줄 ${d.kept}개). 디자인만 바꿨을 수 있어요.`;
    else summary.textContent = `추가 ${d.added}줄 · 삭제 ${d.removed}줄 · 그대로 ${d.kept}줄`;
    for (const line of d.lines) {
      list.appendChild(el('li', { cls: 'my-diffline my-diff-' + line.type.toLowerCase() },
        el('span', { text: DIFF_MARK[line.type], cls: 'my-diffmark', attrs: { 'aria-hidden': 'true' } }),
        el('span', { text: DIFF_WORD[line.type] + ': ', cls: 'sr-only' }),
        el('span', { text: line.text, cls: 'my-difftext' })));
    }
  } catch (e) {
    if (seq !== state.diffSeq) return;
    summary.textContent = e.code === 'NO_PREVIOUS_VERSION' ? '비교할 이전 버전이 없어요.' : `비교하지 못했어요. ${errorText(e)}`;
  }
}

function buildPages(count, base, seq) {
  const pages = $('pages');
  const wraps = [];
  for (let i = 0; i < count; i++) {
    const imgBox = el('div', { cls: 'my-imgbox' });
    const overlay = el('div', { cls: 'my-overlay' });
    const wrap = el('div', { cls: 'my-page' }, imgBox, overlay);
    pages.appendChild(el('p', { text: `${i + 1}쪽`, cls: 'my-pagelabel' }));
    pages.appendChild(wrap);
    wraps.push(overlay);
    const track = (u) => {
      if (typeof u !== 'string') return;
      if (seq !== state.seq) URL.revokeObjectURL(u);
      else state.blobUrls.push(u);
    };
    Promise.resolve(loadPageImage(imgBox, `${base}/pages/${i + 1}`, `이력서 ${i + 1}쪽 (가림 처리됨)`, track))
      .catch(() => {});
  }
  return wraps;
}

function renderPins(wraps, reviews) {
  for (const r of reviews) {
    for (const p of r.pins) {
      const wrap = wraps[p.page - 1];
      if (!wrap) continue;
      const key = `${r.reviewerLabel}-${p.seq}`;
      const pin = el('button', {
        text: key,
        cls: 'my-pin' + (p.resolved ? ' my-pin-done' : ''),
        attrs: {
          type: 'button', 'data-key': key, title: p.comment,
          'aria-label': `${r.reviewerLabel}-${p.seq} 핀: 평가자 ${r.reviewerLabel}의 ${p.seq}번 핀, ${p.page}쪽`,
        },
      });
      pin.style.setProperty('left', `${p.x * 100}%`);
      pin.style.setProperty('top', `${p.y * 100}%`);
      pin.style.setProperty('background-color', colorOf(r.reviewerLabel));
      pin.addEventListener('click', () => activatePin(key));
      wrap.appendChild(pin);
    }
  }
}

function renderPinList(reviews) {
  const ul = $('pin-list');
  const rows = [];
  for (const r of reviews) for (const p of r.pins) rows.push({ r, p });
  rows.sort((a, b) => a.r.reviewerLabel - b.r.reviewerLabel || a.p.seq - b.p.seq);
  $('pin-empty').hidden = rows.length > 0;
  renderProgress();
  for (const { r, p } of rows) {
    const key = `${r.reviewerLabel}-${p.seq}`;
    const chip = el('span', { text: key, cls: 'my-chip' });
    chip.style.backgroundColor = colorOf(r.reviewerLabel);
    const btn = el('button', { cls: 'my-pinitem', attrs: { type: 'button', 'data-key': key } },
      chip,
      el('span', { text: `평가자 ${r.reviewerLabel} · ${p.page}쪽 · 핀 ${p.seq}${CATEGORY_LABELS[p.category] ? ` · ${CATEGORY_LABELS[p.category]}` : ''}`, cls: 'my-pinmeta' }),
      el('span', { text: p.comment }));
    btn.addEventListener('click', () => activatePin(key));
    // 반영 표시(요구사항 18): 그 핀을 남긴 평가자에게는 반영된 개수만 전해진다(요구사항 20).
    const box = el('input', { attrs: { type: 'checkbox', 'data-resolve': key } });
    box.checked = !!p.resolved;
    box.addEventListener('change', () => toggleResolved(r, p, box));
    const li = el('li', { cls: p.resolved ? 'my-resolved' : '' }, btn,
      el('label', { cls: 'my-resolve' }, box, el('span', { text: '반영했어요' })));
    ul.appendChild(li);
  }
}

// 평가 한눈에 보기(요구사항 25): 숨기지 않은 평가의 점수 분포와 쪽별 핀 수.
// 핀 분류(요구사항 38)의 표시 이름.
const CATEGORY_LABELS = { CONTENT: '내용', WORDING: '표현', FORMAT: '형식', TYPO: '오탈자' };

function renderStats() {
  const node = $('review-stats');
  const shown = state.reviews.filter((r) => !r.hidden);
  node.hidden = shown.length === 0;
  node.replaceChildren();
  if (shown.length === 0) return;
  const scores = [5, 4, 3, 2, 1].map((n) => `${n}점 ${shown.filter((r) => r.totalScore === n).length}명`);
  node.appendChild(el('div', { text: `점수 분포: ${scores.join(' · ')}`, attrs: { id: 'stats-scores' } }));
  const perPage = new Map();
  for (const r of shown) for (const p of r.pins) perPage.set(p.page, (perPage.get(p.page) || 0) + 1);
  if (perPage.size > 0) {
    const pages = [...perPage.entries()].sort((a, b) => a[0] - b[0]).map(([page, n]) => `${page}쪽 ${n}개`);
    node.appendChild(el('div', { text: `쪽별 핀: ${pages.join(' · ')}`, attrs: { id: 'stats-pages' } }));
  }
  const perCat = new Map();
  for (const r of shown) for (const p of r.pins) if (CATEGORY_LABELS[p.category]) perCat.set(p.category, (perCat.get(p.category) || 0) + 1);
  if (perCat.size > 0) {
    const cats = Object.keys(CATEGORY_LABELS).filter((c) => perCat.has(c)).map((c) => `${CATEGORY_LABELS[c]} ${perCat.get(c)}개`);
    node.appendChild(el('div', { text: `분류별 핀: ${cats.join(' · ')}`, attrs: { id: 'stats-categories' } }));
  }
}

function renderProgress() {
  const all = state.reviews.filter((r) => !r.hidden).flatMap((r) => r.pins);
  const done = all.filter((p) => p.resolved).length;
  const node = $('pin-progress');
  node.hidden = all.length === 0;
  node.textContent = `핀 ${all.length}개 중 ${done}개 반영`;
  // 버전 목록의 같은 숫자도 맞춘다(요구사항 39).
  const row = document.querySelector(`#version-list [data-pinsum="${state.versionNo}"]`);
  if (row) row.textContent = `핀 ${all.length}개 중 ${done}개 반영`;
}

async function toggleResolved(r, p, box) {
  const want = box.checked;
  box.disabled = true;
  try {
    await api(`/api/my/resumes/${encodeURIComponent(state.resumeId)}/versions/${encodeURIComponent(state.versionNo)}/pins/${r.reviewerLabel}/${p.seq}`,
      { method: 'PUT', body: { resolved: want } });
    p.resolved = want;
    box.closest('li').classList.toggle('my-resolved', want);
    const pin = document.querySelector(`.my-pin[data-key="${r.reviewerLabel}-${p.seq}"]`);
    if (pin) pin.classList.toggle('my-pin-done', want);
    renderProgress();
  } catch (e) {
    box.checked = !want;
    setStatus(`반영 표시를 저장하지 못했어요. ${errorText(e)}`);
  } finally {
    box.disabled = false;
  }
}

function renderReviews(reviews) {
  const ul = $('review-list');
  $('review-empty').hidden = reviews.length > 0;
  const sorted = [...reviews].sort((a, b) => new Date(b.createdAt) - new Date(a.createdAt));
  for (const r of sorted) {
    const head = el('div', {},
      el('span', { text: `평가자 ${r.reviewerLabel}`, cls: 'my-score' }),
      el('span', { text: ` · 총점 ${r.totalScore}점` , cls: 'my-score' }));
    if (r.sample) head.appendChild(el('span', { text: '샘플', cls: 'my-badge my-sample' }));
    if (r.hidden) head.appendChild(el('span', { text: '숨김', cls: 'my-badge my-hiddenbadge' }));
    // 평가 숨기기(요구사항 19): 평균과 핀 표시에서 빼고 내용은 접어 둔다. 지우지는 않는다.
    const toggle = el('button', {
      text: r.hidden ? '다시 보기' : '이 평가 숨기기',
      cls: 'secondary my-hidebtn',
      attrs: { type: 'button', 'data-hide': r.reviewerLabel },
    });
    toggle.addEventListener('click', () => setHidden(r, !r.hidden, toggle));
    // 도움이 됐어요(요구사항 27): 그 평가를 쓴 평가자에게만 전해지는 감사 표시.
    const thanks = el('button', {
      text: r.thanked ? '도움이 됐어요 ✓' : '도움이 됐어요',
      cls: 'secondary my-hidebtn my-thanksbtn',
      attrs: { type: 'button', 'data-thanks': r.reviewerLabel, 'aria-pressed': String(!!r.thanked) },
    });
    thanks.addEventListener('click', async () => {
      thanks.disabled = true;
      try {
        await api(`/api/my/resumes/${encodeURIComponent(state.resumeId)}/versions/${encodeURIComponent(state.versionNo)}/reviews/${r.reviewerLabel}/thanks`,
          { method: 'PUT', body: { thanked: !r.thanked } });
        r.thanked = !r.thanked;
        thanks.textContent = r.thanked ? '도움이 됐어요 ✓' : '도움이 됐어요';
        thanks.setAttribute('aria-pressed', String(r.thanked));
      } catch (e) {
        setStatus(`바꾸지 못했어요. ${errorText(e)}`);
      } finally {
        thanks.disabled = false;
      }
    });
    const li = el('li', { cls: r.hidden ? 'my-hidden' : '' },
      head,
      el('div', { text: fmtTime(r.createdAt), cls: 'my-time' }));
    if (r.hidden) li.appendChild(el('p', { text: '숨긴 평가예요. 평균 점수와 핀 표시에서 빠져 있어요.', cls: 'muted' }));
    else li.appendChild(el('p', { text: r.summary, cls: 'my-summary' }));
    if (!r.hidden) li.appendChild(thanks);
    li.appendChild(toggle);
    ul.appendChild(li);
  }
}

async function setHidden(r, hidden, btn) {
  btn.disabled = true;
  try {
    await api(`/api/my/resumes/${encodeURIComponent(state.resumeId)}/versions/${encodeURIComponent(state.versionNo)}/reviews/${r.reviewerLabel}/hidden`,
      { method: 'PUT', body: { hidden } });
    // 평균과 평가 수가 바뀌므로 버전 목록·추이·상세를 다시 불러온다.
    const resumeId = state.resumeId;
    const no = state.versionNo;
    const keep = { filter: state.filter, catFilter: state.catFilter };
    await openResume(resumeId, false);
    const v = (state.versions || []).find((x) => x.versionNo === no);
    if (v) await openVersion(resumeId, v, keep);
  } catch (e) {
    btn.disabled = false;
    setStatus(`바꾸지 못했어요. ${errorText(e)}`);
  }
}

function init() {
  renderNav();
  $('retry-btn').addEventListener('click', loadList);
  $('diff-changed-only').addEventListener('change', (ev) => {
    $('diff-lines').classList.toggle('changed-only', ev.target.checked);
  });
  window.addEventListener('pagehide', revokeBlobs);
  loadList();
}

init();

// 복구 코드 새로 받기(요구사항 14): 토큰이 있을 때만 보인다.
if (getToken()) show('account-section', true);
$('reissue-btn').addEventListener('click', async () => {
  const btn = $('reissue-btn');
  btn.disabled = true;
  $('reissue-msg').textContent = '';
  try {
    await reissueRecoveryCode();
    $('reissue-msg').textContent = '화면 위쪽에 새 복구 코드를 보여 드렸어요. 적어 둔 뒤 \'적어 뒀어요\'를 눌러 주세요.';
    document.getElementById('recovery-notice')?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  } catch (e) {
    $('reissue-msg').textContent = errorText(e);
  } finally {
    btn.disabled = false;
  }
});

// ---------- 평가 내려받기: 버전의 총평·핀을 Markdown 파일로(이력서 저장소의 notes/ 등에 그대로 둘 수 있게) ----------

function buildMarkdown() {
  const v = state.version;
  const reviews = state.reviews.filter((r) => !r.hidden).sort((a, b) => a.reviewerLabel - b.reviewerLabel);
  const oneLine = (t) => String(t).replace(/\s*\n\s*/g, ' ').trim();
  const lines = [
    `# ${state.title || '이력서'} v${v.versionNo} 평가`,
    '',
    `- 지원 직무: ${state.targetRole || '-'}`,
    `- 게시: ${v.publishedAt ? new Date(v.publishedAt).toISOString().slice(0, 10) : '-'}`,
    `- 평가 ${reviews.length}개${hasAvg(v) ? `, 평균 ${Number(v.averageScore).toFixed(2)}점` : ''}`,
    `- 내려받은 날: ${new Date().toISOString().slice(0, 10)}`,
    '',
  ];
  if (!reviews.length) lines.push('아직 받은 평가가 없습니다.', '');
  for (const r of reviews) {
    lines.push(`## 평가자 ${r.reviewerLabel} · 총점 ${r.totalScore}/5${r.sample ? ' (샘플)' : ''}`, '');
    lines.push(...String(r.summary).split('\n').map((l) => `> ${l}`), '');
    const pins = [...r.pins].sort((a, b) => a.seq - b.seq);
    for (const p of pins) {
      lines.push(`- [${p.resolved ? 'x' : ' '}] **${r.reviewerLabel}-${p.seq}** (${p.page}쪽, 가로 ${Math.round(p.x * 100)}% · 세로 ${Math.round(p.y * 100)}%)${CATEGORY_LABELS[p.category] ? ` [${CATEGORY_LABELS[p.category]}]` : ''} ${oneLine(p.comment)}`);
    }
    if (pins.length) lines.push('');
  }
  return lines.join('\n');
}

$('export-btn').addEventListener('click', () => {
  if (!state.version) return;
  const blob = new Blob([buildMarkdown()], { type: 'text/markdown;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = el('a', { attrs: { href: url, download: `resume-v${state.version.versionNo}-reviews.md` } });
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
});

// ---------- 제목·지원 직무 고치기(요구사항 33) ----------

$('meta-form').addEventListener('submit', async (ev) => {
  ev.preventDefault();
  if (!state.resumeId) return;
  const btn = $('meta-save');
  const resumeId = state.resumeId;
  btn.disabled = true;
  $('meta-msg').textContent = '';
  try {
    await api(`/api/my/resumes/${encodeURIComponent(resumeId)}`, {
      method: 'PUT',
      body: { title: $('meta-title').value, targetRole: $('meta-role').value, reviewFocus: $('meta-focus').value },
    });
    await openResume(resumeId, false);
    await refreshListRows();
    $('meta-msg').textContent = '저장했어요.';
  } catch (e) {
    const f = (e && e.fields) || {};
    $('meta-msg').textContent = f.title || f.targetRole || f.reviewFocus || `저장하지 못했어요. ${errorText(e)}`;
  } finally {
    btn.disabled = false;
  }
});

// ---------- 삭제(요구사항 16) ----------

$('delete-resume-btn').addEventListener('click', async () => {
  if (!state.resumeId) return;
  if (!window.confirm('이 이력서의 모든 버전과 받은 평가가 지워져요. 되돌릴 수 없어요. 지울까요?')) return;
  const btn = $('delete-resume-btn');
  btn.disabled = true;
  try {
    await api(`/api/my/resumes/${encodeURIComponent(state.resumeId)}`, { method: 'DELETE' });
    window.location.href = 'my.html';
  } catch (e) {
    btn.disabled = false;
    $('delete-resume-msg').textContent = `지우지 못했어요. ${errorText(e)}`;
  }
});

$('delete-account-btn').addEventListener('click', async () => {
  if (!window.confirm('내 이력서 전부와 받은 평가, 이 익명 계정이 지워져요. 되돌릴 수 없어요. 지울까요?')) return;
  const btn = $('delete-account-btn');
  btn.disabled = true;
  try {
    await api('/api/users/me', { method: 'DELETE' });
    clearIdentity();
    window.location.href = 'index.html';
  } catch (e) {
    btn.disabled = false;
    $('delete-account-msg').textContent = `지우지 못했어요. ${errorText(e)}`;
  }
});
