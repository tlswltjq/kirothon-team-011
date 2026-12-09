// 핵심 흐름 E2E (tasks.md 작업 11, design.md '테스트 전략'): 컨텍스트 2개(주인, 평가자).
// 주인 v1 업로드·마스킹 미리보기·게시 -> 평가자 핀 2개(수정 1, 삭제 후 재추가 1)·총평·총점 제출
// -> 주인 화면 핀 오버레이·총평 -> 주인 v2 게시 후 v1 핀이 v2에 없음 -> 창 폭 변경 후 핀 위치 비율 유지.
const path = require('path');
const fs = require('fs');
const { test, expect } = require('@playwright/test');

const DEMO = path.resolve(__dirname, '../src/main/resources/demo');
const SHOTS = path.resolve(__dirname, '../artifacts/e2e');
fs.mkdirSync(SHOTS, { recursive: true });

const SUMMARY = '경력 요약을 줄이고 성과에 수치를 넣으면 훨씬 읽기 좋아질 이력서입니다.';
const PIN_A = { x: 0.3, y: 0.2 };
const PIN_B = { x: 0.6, y: 0.45 };
const PIN_C = { x: 0.55, y: 0.7 };

async function shot(page, name) {
  await page.screenshot({ path: path.join(SHOTS, `${name}.png`), fullPage: true });
}

/** 랜딩의 큰 링크(평가받기/평가하기)를 눌러 들어간다. 입력 칸은 없다. */
async function start(page, linkName) {
  await page.goto('/');
  await expect(page.locator('input')).toHaveCount(0);
  await page.locator('main .big-btn', { hasText: linkName }).click();
}

async function imageLoaded(locator) {
  await expect.poll(() => locator.evaluate((img) => img.complete && img.naturalWidth > 0)).toBe(true);
}

/** 이미지 위 비율 위치를 눌러 핀을 만든다. */
async function clickAt(img, frac) {
  const box = await img.boundingBox();
  await img.click({ position: { x: box.width * frac.x, y: box.height * frac.y } });
}

/** 핀 중심의 이미지 대비 비율. */
async function pinRatio(pin, img) {
  const [p, i] = [await pin.boundingBox(), await img.boundingBox()];
  return { x: (p.x + p.width / 2 - i.x) / i.width, y: (p.y + p.height / 2 - i.y) / i.height };
}

function near(actual, expected, tol = 0.012) {
  expect(Math.abs(actual - expected), `${actual} vs ${expected}`).toBeLessThan(tol);
}

async function openLatest(page, versionNo) {
  await page.goto('/my.html');
  await page.locator('#resume-list li button').first().click();
  const row = page.locator(`#version-list li[data-no="${versionNo}"]`);
  await expect(row).toBeVisible();
  await row.getByRole('button', { name: '평가 보기' }).click();
  await expect(page.locator('#detail-title')).toContainText(`v${versionNo}`);
  return row;
}

test('주인 v1 게시 -> 평가자 핀·총평·총점 -> 핀 오버레이 -> v2에는 핀 없음 -> 창 폭 변경', async ({ browser }) => {
  const owner = await (await browser.newContext({ viewport: { width: 1280, height: 1000 } })).newPage();
  const rater = await (await browser.newContext({ viewport: { width: 1280, height: 1000 } })).newPage();

  // ---- 주인: v1 업로드, 마스킹 미리보기, 게시 ----
  await start(owner, '평가받기');
  await expect(owner).toHaveURL(/upload\.html/);
  await owner.locator('#title').fill('백엔드 개발자 이력서');
  await owner.locator('#targetRole').fill('백엔드 개발자');
  await owner.locator('#file').setInputFiles(path.join(DEMO, 'owner-v1.pdf'));
  await owner.locator('#upload-btn').click();
  await expect(owner.locator('#preview-card')).toBeVisible();
  const counts = owner.locator('#summary');
  for (const label of ['이메일', '전화번호', '링크', '사진']) {
    await expect(counts).toContainText(new RegExp(`${label} [1-9]\\d*`));
  }
  await owner.locator('#term').fill('김하늘');
  await owner.locator('#term-btn').click();
  await expect(owner.locator('#terms .chip')).toContainText('김하늘');
  await expect(owner.locator('#summary')).toContainText(/지정 단어 [1-9]\d*/);
  await expect(owner.locator('#unmatched .msg')).toHaveCount(0);
  await imageLoaded(owner.locator('#pages img').first());
  await shot(owner, '01-owner-v1-masked-preview');
  // 375px: 미리보기와 게시 바가 열린 업로드 화면에도 가로 넘침이 없다
  await owner.setViewportSize({ width: 375, height: 800 });
  {
    const w = await owner.evaluate(() => ({ s: document.documentElement.scrollWidth, c: document.documentElement.clientWidth }));
    expect(w.s, '업로드(미리보기 열림) 가로 넘침').toBeLessThanOrEqual(w.c);
  }
  await owner.setViewportSize({ width: 1280, height: 1000 });
  await owner.locator('#pages-end').scrollIntoViewIfNeeded();
  await expect(owner.locator('#confirm')).toBeEnabled();
  await owner.locator('#confirm').check();
  await owner.locator('#publish-btn').click();
  await expect(owner.locator('#done-card')).toContainText(/v1.{1,2} 게시했어요/);
  await shot(owner, '02-owner-v1-published');

  // ---- 평가자: 핀 2개(수정 1, 삭제 후 재추가 1), 총평, 총점 ----
  await start(rater, '평가하기');
  await expect(rater).toHaveURL(/review\.html/);
  await expect(rater.locator('#review-area')).toBeVisible();
  const img = rater.locator('#pages img').first();
  await imageLoaded(img);
  const comments = rater.locator('#pin-list textarea');

  await clickAt(img, PIN_A);
  await comments.nth(0).fill('A 처음 코멘트');
  await clickAt(img, PIN_B);
  await comments.nth(1).fill('B 곧 지울 코멘트');
  await expect(rater.locator('.page-wrap .pin')).toHaveCount(2);

  await comments.nth(0).fill('A 수정한 코멘트: 경력 요약을 줄여 보세요');
  await rater.locator('#pin-list .pin-item').nth(1).getByRole('button', { name: '삭제' }).click();
  await expect(rater.locator('.page-wrap .pin')).toHaveCount(1);
  await clickAt(img, PIN_C);
  await comments.nth(1).fill('C 다시 추가한 코멘트: 성과에 수치를 넣어 주세요');
  await expect(rater.locator('.page-wrap .pin')).toHaveCount(2);
  await expect(rater.locator('#pin-count')).toContainText('2 / 50');
  await rater.locator('#summary').fill(SUMMARY);
  await rater.locator('input[name=score][value="4"]').check();
  await shot(rater, '03-rater-pins-before-submit');
  await rater.locator('#submit-btn').click();
  await expect(rater.locator('#done-area .banner')).toBeVisible();
  // 제출하면 다음 이력서를 자동으로 받는다. 후보가 더 없으니 빈 화면이 뜬다.
  await expect(rater.locator('#empty-area')).toBeVisible();
  await expect(rater.locator('#review-area')).toBeHidden();
  await shot(rater, '03b-rater-after-submit');

  // ---- 주인: 핀 오버레이와 총평 ----
  const v1Row = await openLatest(owner, 1);
  await expect(v1Row).toContainText('평균 4.00점');
  const pins = owner.locator('.my-page .my-pin');
  await expect(pins).toHaveCount(2);
  await expect(pins.nth(0)).toHaveText('1-1');
  await expect(pins.nth(1)).toHaveText('1-2');
  await expect(owner.locator('#pin-list')).toContainText('A 수정한 코멘트');
  await expect(owner.locator('#pin-list')).toContainText('C 다시 추가한 코멘트');
  await expect(owner.locator('#pin-list')).not.toContainText('곧 지울');
  await expect(owner.locator('#review-list')).toContainText(SUMMARY);
  await expect(owner.locator('#review-list')).toContainText('총점 4점');
  await imageLoaded(owner.locator('.my-page img').first());
  await shot(owner, '04-owner-v1-pin-overlay');

  // ---- 창 폭 변경 후 핀 위치 비율 유지(7.3) ----
  const ownerImg = owner.locator('.my-page img').first();
  for (const width of [1280, 900, 520]) {
    await owner.setViewportSize({ width, height: 1000 });
    await expect(pins).toHaveCount(2);
    const a = await pinRatio(pins.nth(0), ownerImg);
    const c = await pinRatio(pins.nth(1), ownerImg);
    near(a.x, PIN_A.x); near(a.y, PIN_A.y);
    near(c.x, PIN_C.x); near(c.y, PIN_C.y);
  }
  await shot(owner, '05-owner-v1-narrow');

  // ---- 375px 모바일: 랜딩·평가하기·내 이력서에 가로 넘침이 없다 ----
  await owner.setViewportSize({ width: 375, height: 800 });
  await rater.setViewportSize({ width: 375, height: 800 });
  const noOverflow = async (pg, label) => {
    const w = await pg.evaluate(() => ({ s: document.documentElement.scrollWidth, c: document.documentElement.clientWidth }));
    expect(w.s, `${label} 가로 넘침`).toBeLessThanOrEqual(w.c);
  };
  await noOverflow(owner, '내 이력서');
  await owner.goto('/');
  await noOverflow(owner, '랜딩');
  await rater.goto('/review.html');
  await rater.waitForLoadState('networkidle');
  await noOverflow(rater, '평가하기');
  await owner.goto('/my.html');
  await owner.locator('#resume-list li button').first().click();
  await owner.locator('#version-list li[data-no="1"]').getByRole('button', { name: '평가 보기' }).click();
  await noOverflow(owner, '내 이력서(평가 보기)');
  await owner.setViewportSize({ width: 1280, height: 1000 });
  await rater.setViewportSize({ width: 1280, height: 1000 });

  // ---- 주인: v2 업로드·게시. v1 핀은 v2에 없다(9.8) ----
  await owner.goto('/my.html');
  await owner.locator('#resume-list li button').first().click();
  await owner.locator('#trend-upload, #new-version-link').locator('visible=true').first().click();
  await owner.locator('#file').setInputFiles(path.join(DEMO, 'owner-v2.pdf'));
  await owner.locator('#upload-btn').click();
  await expect(owner.locator('#preview-card')).toBeVisible();
  await expect(owner.locator('#terms .chip')).toContainText('김하늘'); // 직전 버전 단어 이월
  await owner.locator('#pages-end').scrollIntoViewIfNeeded();
  await expect(owner.locator('#confirm')).toBeEnabled();
  await owner.locator('#confirm').check();
  await owner.locator('#publish-btn').click();
  await expect(owner.locator('#done-card')).toContainText(/v2.{1,2} 게시했어요/);

  const v2Row = await openLatest(owner, 2);
  await expect(v2Row).toContainText('평가 없음');
  await expect(owner.locator('.my-page .my-pin')).toHaveCount(0);
  await expect(owner.locator('#pin-empty')).toBeVisible();
  await expect(owner.locator('#review-empty')).toBeVisible();
  await imageLoaded(owner.locator('.my-page img').first());
  await shot(owner, '06-owner-v2-no-pins');

  // v1은 그대로 핀 2개
  await owner.locator('#version-list li[data-no="1"]').getByRole('button', { name: '평가 보기' }).click();
  await expect(owner.locator('.my-page .my-pin')).toHaveCount(2);
});

test('복구 코드: 한 번 보여 주고, 다른 브라우저에서 이어 쓰면 예전 브라우저는 끊긴다(요구사항 14)', async ({ browser }) => {
  const first = await (await browser.newContext()).newPage();
  await start(first, '평가받기');
  const notice = first.locator('#recovery-notice');
  await expect(notice).toBeVisible();
  const code = (await first.locator('#recovery-code').textContent()).trim();
  expect(code).toMatch(/^[A-HJ-NP-Z2-9]{5}(-[A-HJ-NP-Z2-9]{5}){3}$/);

  await first.locator('#title').fill('복구 확인용 이력서');
  await first.locator('#targetRole').fill('백엔드 개발자');
  await first.locator('#file').setInputFiles(path.join(DEMO, 'owner-v1.pdf'));
  await first.locator('#upload-btn').click();
  await expect(first.locator('#preview-card')).toBeVisible();

  // '적어 뒀어요'를 누르면 사라지고, 새로 고쳐도 다시 나오지 않는다.
  await first.locator('#recovery-ack').click();
  await expect(notice).toHaveCount(0);
  await first.goto('/my.html');
  await expect(first.locator('#resume-list')).toContainText('복구 확인용 이력서');
  await expect(first.locator('#recovery-notice')).toHaveCount(0);
  expect(await first.evaluate(() => JSON.stringify(localStorage))).not.toContain(code);

  // 다른 브라우저: 틀린 코드는 거부, 올바른 코드(소문자·공백)는 통과.
  const second = await (await browser.newContext()).newPage();
  await second.goto('/');
  await second.locator('#recover-link').click();
  await expect(second).toHaveURL(/recover\.html/);
  await second.locator('#recover-code').fill('AAAAA-AAAAA-AAAAA-AAAAA');
  await second.locator('#recover-btn').click();
  await expect(second.locator('#recover-msg')).toContainText('복구 코드가 올바르지 않습니다');
  await second.locator('#recover-code').fill(code.toLowerCase().replace(/-/g, ' '));
  await second.locator('#recover-btn').click();
  await expect(second).toHaveURL(/my\.html/);
  await expect(second.locator('#resume-list')).toContainText('복구 확인용 이력서');
  await shot(second, '07-recovered-in-second-browser');

  // 예전 브라우저의 토큰은 무효가 되어 빈 상태로 돌아간다.
  await first.reload();
  await expect(first.locator('#resume-list')).not.toContainText('복구 확인용 이력서');

  // 새로 받기: 새 코드가 뜨고 예전 코드는 더는 쓸 수 없다.
  await second.locator('#reissue-btn').click();
  await expect(second.locator('#recovery-notice')).toBeVisible();
  const fresh = (await second.locator('#recovery-code').textContent()).trim();
  expect(fresh).not.toBe(code);
  const third = await (await browser.newContext()).newPage();
  await third.goto('/recover.html');
  await third.locator('#recover-code').fill(code);
  await third.locator('#recover-btn').click();
  await expect(third.locator('#recover-msg')).toContainText('복구 코드가 올바르지 않습니다');
});

test('샘플 데이터: 평가자 필터로 핀을 골라 보고, v1 → v2 변경 비교를 본다(요구사항 9.6, 10)', async ({ browser }) => {
  const page = await (await browser.newContext({ viewport: { width: 1280, height: 1000 } })).newPage();
  await page.goto('/');
  await page.locator('#demo-btn').click();
  await expect(page).toHaveURL(/my\.html/);
  await page.locator('#version-list li[data-no="1"]').getByRole('button', { name: '평가 보기' }).click();
  await expect(page.locator('#detail-title')).toContainText('v1');

  // 필터: 평가자가 2명 이상이면 '전체' + 평가자별 버튼이 나온다.
  const filter = page.locator('#reviewer-filter');
  await expect(filter).toBeVisible();
  const pins = page.locator('.my-page .my-pin');
  const total = await pins.count();
  expect(total).toBeGreaterThan(1);
  await filter.getByRole('button', { name: '평가자 2', exact: true }).click();
  await expect(filter.getByRole('button', { name: '평가자 2', exact: true })).toHaveAttribute('aria-pressed', 'true');
  const only2 = await pins.allTextContents();
  expect(only2.length).toBeGreaterThan(0);
  expect(only2.length).toBeLessThan(total);
  for (const t of only2) expect(t).toMatch(/^2-\d+$/);
  await expect(page.locator('#review-list > li')).toHaveCount(1);
  await expect(page.locator('#review-list')).toContainText('평가자 2');
  await shot(page, '08-reviewer-filter');
  await filter.getByRole('button', { name: /^전체/ }).click();
  await expect(pins).toHaveCount(total);

  // v2를 올려 게시한다(샘플은 v1까지만 만든다).
  await page.locator('#trend-upload, #new-version-link').locator('visible=true').first().click();
  await page.locator('#file').setInputFiles(path.join(DEMO, 'owner-v2.pdf'));
  await page.locator('#upload-btn').click();
  await expect(page.locator('#preview-card')).toBeVisible();
  await page.locator('#pages-end').scrollIntoViewIfNeeded();
  await page.locator('#confirm').check();
  await page.locator('#publish-btn').click();
  await expect(page.locator('#done-card')).toContainText(/v2.{1,2} 게시했어요/);
  await page.goto('/my.html');
  await expect(page.locator('#version-list li[data-no="2"]')).toBeVisible();

  // 변경 비교: v1에는 버튼이 없고 v2에만 있다.
  await expect(page.locator('#version-list li[data-no="1"] [data-diff]')).toHaveCount(0);
  await page.locator('#version-list li[data-no="2"] [data-diff]').click();
  await expect(page.locator('#diff-title')).toContainText('v1 → v2');
  await expect(page.locator('#diff-summary')).toContainText(/추가 [1-9]\d*줄 · 삭제 [1-9]\d*줄/);
  // 샘플 v2는 전면 개편이라 같은 줄이 없다: 추가·삭제 줄이 모두 보이고, 삭제가 추가보다 먼저 나온다.
  const added = page.locator('#diff-lines .my-diff-added');
  const removed = page.locator('#diff-lines .my-diff-removed');
  expect(await added.count()).toBeGreaterThan(0);
  expect(await removed.count()).toBeGreaterThan(0);
  await expect(page.locator('#diff-lines')).toContainText('평균 응답 시간을 40% 단축');
  await expect(removed.first()).toContainText('김하늘');
  await page.locator('#diff-changed-only').check();
  await expect(page.locator('#diff-lines')).toHaveClass(/changed-only/);
  await expect(added.first()).toBeVisible();
  await shot(page, '09-version-diff');
  // 375px에서도 가로 넘침이 없다.
  await page.setViewportSize({ width: 375, height: 800 });
  const w = await page.evaluate(() => ({ s: document.documentElement.scrollWidth, c: document.documentElement.clientWidth }));
  expect(w.s, '변경 비교 가로 넘침').toBeLessThanOrEqual(w.c);
});
