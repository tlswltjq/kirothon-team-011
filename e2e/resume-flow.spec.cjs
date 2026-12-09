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
// 접근성 자동 점검(axe): WCAG 2.1 A·AA의 심각·중대 위반이 없어야 한다.
async function axeCheck(page, label) {
  const { AxeBuilder } = require('@axe-core/playwright');
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  const bad = result.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => `${v.id}: ${v.help} -> ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join(' | ')}`);
  expect(bad, `${label} 접근성 위반`).toEqual([]);
}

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
  await axeCheck(owner, '평가받기(미리보기)');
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
  // 핀 분류(요구사항 38): 고른 분류는 임시 저장에 남고 주인 화면에 보인다.
  await rater.locator('#pin-cat-0').selectOption('WORDING');
  await rater.locator('#pin-list .pin-item').nth(1).getByRole('button', { name: '삭제' }).click();
  await expect(rater.locator('.page-wrap .pin')).toHaveCount(1);
  await clickAt(img, PIN_C);
  await comments.nth(1).fill('C 다시 추가한 코멘트: 성과에 수치를 넣어 주세요');
  await expect(rater.locator('.page-wrap .pin')).toHaveCount(2);
  await expect(rater.locator('#pin-count')).toContainText('2 / 50');
  await rater.locator('#summary').fill(SUMMARY);
  await rater.locator('input[name=score][value="4"]').check();
  await shot(rater, '03-rater-pins-before-submit');
  // 좋은 평가 쓰는 법 안내를 펼친 상태로도 점검한다(요구사항 32).
  await rater.locator('#review-guide summary').click();
  await expect(rater.locator('#review-guide li')).toHaveCount(6);
  await axeCheck(rater, '평가하기(핀 2개 작성 중)');

  // 쓰던 평가 임시 저장: 새로 고쳐도 같은 이력서에 핀·총평·총점이 돌아온다(요구사항 26).
  await rater.reload();
  await expect(rater.locator('#done-area .banner')).toContainText('쓰던 평가를 불러왔어요');
  await expect(rater.locator('.page-wrap .pin')).toHaveCount(2);
  await expect(comments.nth(0)).toHaveValue('A 수정한 코멘트: 경력 요약을 줄여 보세요');
  await expect(rater.locator('#pin-cat-0')).toHaveValue('WORDING');
  await expect(rater.locator('#pin-cat-1')).toHaveValue('');
  await expect(comments.nth(1)).toHaveValue('C 다시 추가한 코멘트: 성과에 수치를 넣어 주세요');
  await expect(rater.locator('#summary')).toHaveValue(SUMMARY);
  await expect(rater.locator('input[name=score][value="4"]')).toBeChecked();
  await rater.locator('#submit-btn').click();
  await expect(rater.locator('#done-area .banner')).toBeVisible();
  // 제출하면 다음 이력서를 자동으로 받는다. 후보가 더 없으니 빈 화면이 뜬다.
  await expect(rater.locator('#empty-area')).toBeVisible();
  await expect(rater.locator('#review-area')).toBeHidden();
  expect(await rater.evaluate(() => localStorage.getItem('reviewDraft'))).toBeNull();
  await shot(rater, '03b-rater-after-submit');

  // ---- 주인: 핀 오버레이와 총평 ----
  // 새 평가 알림: 상단 메뉴에 숫자가 붙고, 평가를 열면 사라진다(요구사항 23).
  await owner.goto('/');
  await expect(owner.locator('#nav-new')).toHaveText('1');
  const v1Row = await openLatest(owner, 1);
  await expect(v1Row).toContainText('평균 4.00점');
  await expect(owner.locator('#nav-new')).toHaveCount(0);
  await expect(owner.locator('#version-list .my-new')).toHaveCount(0);
  const pins = owner.locator('.my-page .my-pin');
  await expect(pins).toHaveCount(2);
  await expect(pins.nth(0)).toHaveText('1-1');
  await expect(pins.nth(1)).toHaveText('1-2');
  await expect(owner.locator('#pin-list')).toContainText('A 수정한 코멘트');
  await expect(owner.locator('#pin-list')).toContainText('핀 1 · 표현');
  await expect(owner.locator('#stats-categories')).toHaveText('분류별 핀: 표현 1개');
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

  // ---- 평가 부탁 링크: 새 사람이 링크로 들어오면 그 버전(v2)을 바로 받는다(요구사항 34) ----
  await owner.locator('#resume-list li button').first().click();
  // ---- 평가자에게 남길 말: 주인이 적으면 평가 화면에 보인다(요구사항 37) ----
  await owner.locator('#meta-edit summary').click();
  await owner.locator('#meta-focus').fill('경력 기술이 읽기 쉬운지 봐 주세요');
  await owner.locator('#meta-save').click();
  await expect(owner.locator('#meta-msg')).toContainText('저장했어요');
  const askLink = await owner.locator('button[data-ask="2"]').getAttribute('data-link');
  expect(askLink).toMatch(/\/review\.html\?resume=[0-9a-f-]{36}$/);
  const friend = await (await browser.newContext({ viewport: { width: 1280, height: 1000 } })).newPage();
  await friend.goto(askLink);
  await expect(friend.locator('#review-area')).toBeVisible();
  await expect(friend.locator('#target-version')).toContainText('v2');
  await expect(friend.locator('#target-focus')).toHaveText('주인이 남긴 말: 경력 기술이 읽기 쉬운지 봐 주세요');
  await expect(friend).toHaveURL(/review\.html$/);
  // ---- 개인정보 알림: 알리면 그 버전이 멈추고, 주인은 안내를 보고 다시 받는다(요구사항 35) ----
  await friend.locator('#flag-box summary').click();
  await friend.locator('#flag-page').selectOption('1');
  await shot(friend, '12-friend-flag-box');
  await axeCheck(friend, '평가하기(개인정보 알림 상자·주인이 남긴 말)');
  friend.once('dialog', (d) => d.accept());
  await friend.locator('#flag-btn').click();
  await expect(friend.locator('#done-area .banner')).toContainText('알려 주셔서 고마워요');
  await owner.goto('/my.html');
  await owner.locator('#resume-list li button').first().click();
  await expect(owner.locator('[data-flag="2"]')).toContainText('1쪽에 가려지지 않은 개인정보');
  await shot(owner, '13-owner-flag-notice');
  await axeCheck(owner, '내 이력서(개인정보 알림 안내)');
  await expect(owner.locator('button[data-ask="2"]')).toHaveCount(0);
  await owner.locator('button[data-pause="2"]').click();
  await expect(owner.locator('[data-flag="2"]')).toHaveCount(0);
  await expect(owner.locator('button[data-ask="2"]')).toHaveCount(1);
  // 이미 그 버전을 평가할 수 없는 사람(주인 자신)은 안내와 함께 다른 이력서나 빈 화면을 본다.
  await owner.goto(askLink);
  await expect(owner.locator('#done-area .banner')).toContainText('링크의 이력서는 지금 평가할 수 없어요');
  await owner.goto('/my.html');
  await owner.locator('#resume-list li button').first().click();
  await owner.locator('#version-list li[data-no="1"]').getByRole('button', { name: '평가 보기' }).click();
  await expect(owner.locator('.my-page .my-pin')).toHaveCount(2);

  // ---- 평가자: 주인이 핀을 반영 표시하면 '내가 남긴 평가'에 보인다(요구사항 20) ----
  await rater.goto('/review.html');
  await rater.locator('#given-link').click();
  await expect(rater).toHaveURL(/given\.html/);
  await expect(rater.locator('#given-list > li')).toHaveCount(1);
  await expect(rater.locator('#given-list')).toContainText('핀 2개 중 0개 반영');
  await owner.locator('input[data-resolve="1-1"]').check();
  await expect(owner.locator('#pin-progress')).toHaveText('핀 2개 중 1개 반영');
  await rater.reload();
  await expect(rater.locator('#given-list')).toContainText('핀 2개 중 1개 반영');
  await expect(rater.locator('#given-total')).toHaveText('평가 1개, 핀 2개를 남겼고 그중 1개가 반영됐어요.');
  // 도움이 됐어요: 주인이 표시하면 평가자 화면에 전해진다(요구사항 27).
  await owner.locator('button[data-thanks="1"]').click();
  await expect(owner.locator('button[data-thanks="1"]')).toHaveAttribute('aria-pressed', 'true');
  await rater.reload();
  await expect(rater.locator('#given-list .given-thanks')).toHaveText('이력서 주인이 도움이 됐다고 했어요.');
  await expect(rater.locator('#given-total')).toContainText('도움이 됐다는 표시를 1번 받았어요.');
  await rater.setViewportSize({ width: 375, height: 800 });
  await noOverflow(rater, '내가 남긴 평가');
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

test('수동 박스 마스킹: 드래그로 가리고, 지우고, 숫자로 넣고, 게시한다(요구사항 13)', async ({ browser }) => {
  const page = await (await browser.newContext({ viewport: { width: 1280, height: 1000 } })).newPage();
  await start(page, '평가받기');
  await page.locator('#title').fill('수동 마스킹 이력서');
  await page.locator('#targetRole').fill('백엔드 개발자');
  await page.locator('#file').setInputFiles(path.join(DEMO, 'owner-v1.pdf'));
  await page.locator('#upload-btn').click();
  await expect(page.locator('#preview-card')).toBeVisible();
  const img = page.locator('#pages img').first();
  await imageLoaded(img);

  // 이미지의 한 점(비율)이 검은지 캔버스로 읽는다.
  const isBlack = (frac) => page.locator('#pages img').first().evaluate((el, f) => {
    const c = document.createElement('canvas');
    c.width = el.naturalWidth; c.height = el.naturalHeight;
    const g = c.getContext('2d');
    g.drawImage(el, 0, 0);
    const d = g.getImageData(Math.floor(f.x * c.width), Math.floor(f.y * c.height), 1, 1).data;
    return d[0] === 0 && d[1] === 0 && d[2] === 0;
  }, frac);
  const target = { x: 0.5, y: 0.9 };
  expect(await isBlack(target)).toBe(false);

  // 그리기를 켜고 드래그한다.
  await page.locator('#draw-toggle').click();
  await expect(page.locator('#draw-toggle')).toHaveAttribute('aria-pressed', 'true');
  await img.scrollIntoViewIfNeeded();
  const drag = async (from, to) => {
    const b = await page.locator('#pages img').first().boundingBox();
    await page.mouse.move(b.x + b.width * from.x, b.y + b.height * from.y);
    await page.mouse.down();
    await page.mouse.move(b.x + b.width * to.x, b.y + b.height * to.y, { steps: 5 });
    await page.mouse.up();
  };
  // 끝까지 내려가면 게시 바의 안내 문구가 사라지며 화면이 조금 움직이므로, 그 뒤에 좌표를 잰다.
  await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
  await expect(page.locator('#confirm')).toBeEnabled();
  await drag({ x: 0.4, y: 0.87 }, { x: 0.6, y: 0.93 });
  await expect(page.locator('#summary')).toContainText('직접 가림 1');
  await expect(page.locator('#manual-list li')).toHaveCount(1);
  await expect(page.locator('.manual-box')).toHaveCount(1);
  await imageLoaded(page.locator('#pages img').first());
  expect(await isBlack(target)).toBe(true);
  await shot(page, '10-manual-mask');

  // 가릴 단어를 바꿔도 박스는 남는다(13.4).
  await page.locator('#term').fill('김하늘');
  await page.locator('#term-btn').click();
  await expect(page.locator('#terms .chip')).toContainText('김하늘');
  await expect(page.locator('#manual-list li')).toHaveCount(1);

  // 박스 위 × 로 지우면 다시 흰색.
  await page.locator('.manual-del').click();
  await expect(page.locator('#manual-list li')).toHaveCount(0);
  await expect(page.locator('#summary')).toContainText('직접 가림 0');
  await imageLoaded(page.locator('#pages img').first());
  expect(await isBlack(target)).toBe(false);

  // 키보드용 숫자 입력으로 넣는다. 쪽 밖으로 나가면 거부.
  await page.locator('#manual-keyboard summary').click();
  await page.locator('#mm-x').fill('90');
  await page.locator('#mm-w').fill('30');
  await page.locator('#mm-add').click();
  await expect(page.locator('#manual-msg')).toContainText('쪽 밖으로');
  await page.locator('#mm-x').fill('40');
  await page.locator('#mm-y').fill('87');
  await page.locator('#mm-w').fill('20');
  await page.locator('#mm-h').fill('6');
  await page.locator('#mm-add').click();
  await expect(page.locator('#manual-list li')).toHaveCount(1);
  await imageLoaded(page.locator('#pages img').first());
  expect(await isBlack(target)).toBe(true);

  // 게시하고, 게시된 이미지에도 박스가 남아 있는지 본다.
  await page.locator('#pages-end').scrollIntoViewIfNeeded();
  await expect(page.locator('#confirm')).toBeEnabled();
  await page.locator('#confirm').check();
  await page.locator('#publish-btn').click();
  await expect(page.locator('#done-card')).toContainText(/v1.{1,2} 게시했어요/);
  await page.locator('#done-my').click();
  await expect(page.locator('#detail-title')).toContainText('v1');
  const pub = page.locator('.my-page img').first();
  await imageLoaded(pub);
  const black = await pub.evaluate((el, f) => {
    const c = document.createElement('canvas');
    c.width = el.naturalWidth; c.height = el.naturalHeight;
    const g = c.getContext('2d');
    g.drawImage(el, 0, 0);
    const d = g.getImageData(Math.floor(f.x * c.width), Math.floor(f.y * c.height), 1, 1).data;
    return d[0] + d[1] + d[2];
  }, target);
  expect(black).toBe(0);
});

test('평가 내려받기(Markdown)와 이력서·내 데이터 지우기(요구사항 16)', async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 1280, height: 1000 }, acceptDownloads: true });
  const page = await context.newPage();
  page.on('dialog', (d) => d.accept());
  await page.goto('/');
  await page.locator('#demo-btn').click();
  await expect(page).toHaveURL(/my\.html/);
  await expect(page.locator('#detail-title')).toContainText('v1');
  await expect(page.locator('#review-list > li')).toHaveCount(3);

  // 핀 반영 표시: 체크하면 진행 수가 바뀌고 새로 고쳐도 남는다(요구사항 18).
  await expect(page.locator('#pin-progress')).toHaveText('핀 7개 중 0개 반영');
  await page.locator('input[data-resolve="1-1"]').check();
  await expect(page.locator('#pin-progress')).toHaveText('핀 7개 중 1개 반영');
  await expect(page.locator('.my-pin[data-key="1-1"]')).toHaveClass(/my-pin-done/);
  await expect(page.locator('#version-list [data-pinsum="1"]')).toHaveText('핀 7개 중 1개 반영');
  await page.reload();
  await expect(page.locator('#pin-progress')).toHaveText('핀 7개 중 1개 반영');
  await expect(page.locator('input[data-resolve="1-1"]')).toBeChecked();
  await expect(page.locator('input[data-resolve="1-2"]')).not.toBeChecked();

  // 평가 한눈에 보기: 점수 분포와 쪽별 핀 수(요구사항 25).
  await expect(page.locator('#stats-scores')).toContainText('점수 분포: 5점');
  await expect(page.locator('#stats-pages')).toContainText('쪽별 핀: 1쪽');
  await expect(page.locator('#stats-categories')).toHaveText('분류별 핀: 내용 4개 · 표현 2개 · 형식 1개');
  // 분류 필터: 고른 분류의 핀만 남고, 다시 누르면 모두 보인다(요구사항 38.5).
  await page.locator('#category-filter button[data-cat="FORMAT"]').click();
  await expect(page.locator('.my-page .my-pin')).toHaveCount(1);
  await expect(page.locator('#pin-list > li')).toHaveCount(1);
  await expect(page.locator('#review-list > li')).toHaveCount(3);
  await page.locator('#category-filter button[data-cat="ALL"]').click();
  await expect(page.locator('.my-page .my-pin')).toHaveCount(7);

  // 평가 숨기기: 평균이 바뀌고 그 평가자의 핀이 사라진다. 다시 보기로 되돌린다(요구사항 19).
  await expect(page.locator('#version-list li[data-no="1"]')).toContainText('평균 2.67점');
  await page.locator('button[data-hide="3"]').click();
  await expect(page.locator('#version-list li[data-no="1"]')).toContainText('평균 3.00점');
  await expect(page.locator('#version-list li[data-no="1"]')).toContainText('평가 2개');
  await expect(page.locator('#pin-progress')).toHaveText('핀 5개 중 1개 반영');
  await expect(page.locator('.my-pin[data-key^="3-"]')).toHaveCount(0);
  await expect(page.locator('#review-list li.my-hidden')).toContainText('숨긴 평가예요');
  await page.locator('button[data-hide="3"]').click();
  await expect(page.locator('#version-list li[data-no="1"]')).toContainText('평균 2.67점');
  await expect(page.locator('#pin-progress')).toHaveText('핀 7개 중 1개 반영');
  // 숨기기·다시 보기 뒤에도 고른 분류 필터가 남는다.
  await page.locator('#category-filter button[data-cat="CONTENT"]').click();
  await expect(page.locator('.my-page .my-pin')).toHaveCount(4);
  await page.locator('button[data-hide="3"]').click();
  await expect(page.locator('#review-list li.my-hidden')).toHaveCount(1);
  await expect(page.locator('#category-filter button[data-cat="CONTENT"]')).toHaveAttribute('aria-pressed', 'true');
  await expect(page.locator('.my-page .my-pin')).toHaveCount(3);
  await page.locator('button[data-hide="3"]').click();
  await expect(page.locator('.my-page .my-pin')).toHaveCount(4);
  await page.locator('#category-filter button[data-cat="ALL"]').click();
  await expect(page.locator('.my-page .my-pin')).toHaveCount(7);

  // 평가 받기 멈춤: 배지가 붙고 다시 받기로 되돌린다(요구사항 24).
  await page.locator('button[data-pause="1"]').click();
  await expect(page.locator('#version-list li[data-no="1"]')).toContainText('평가 받지 않는 중');
  await expect(page.locator('button[data-pause="1"]')).toHaveText('다시 평가 받기');
  await page.locator('button[data-pause="1"]').click();
  await expect(page.locator('#version-list li[data-no="1"]')).not.toContainText('평가 받지 않는 중');
  await page.locator('#version-list li[data-no="1"]').getByRole('button', { name: '평가 보기' }).click();
  await expect(page.locator('#review-list > li')).toHaveCount(3);

  // 내려받은 Markdown에 평가자별 총평·총점과 핀 체크리스트가 들어 있다.
  const [download] = await Promise.all([page.waitForEvent('download'), page.locator('#export-btn').click()]);
  expect(download.suggestedFilename()).toBe('resume-v1-reviews.md');
  const md = fs.readFileSync(await download.path(), 'utf8');
  expect(md).toContain('# 백엔드 개발자 이력서 (샘플) v1 평가');
  expect(md).toContain('평가 3개, 평균 2.67점');
  expect(md).toContain('## 평가자 1 · 총점 3/5 (샘플)');
  expect(md).toMatch(/- \[x\] \*\*1-1\*\* \(1쪽, 가로 50% · 세로 9%\) \[내용\] 경력 요약이 너무 깁니다/);
  expect((md.match(/^- \[ \] /gm) || []).length).toBe(6);

  // 제목·지원 직무 고치기: 연락처 모양은 거절하고, 고치면 목록과 제목에 바로 반영된다(요구사항 33).
  await page.locator('#meta-edit summary').click();
  await page.locator('#meta-role').fill('문의 010-1234-5678');
  await page.locator('#meta-save').click();
  await expect(page.locator('#meta-msg')).toContainText('쓸 수 없습니다');
  await page.locator('#meta-title').fill('고친 제목');
  await page.locator('#meta-role').fill('플랫폼 엔지니어');
  await page.locator('#meta-save').click();
  await expect(page.locator('#meta-msg')).toHaveText('저장했어요.');
  await expect(page.locator('#versions-title')).toHaveText('버전: 고친 제목');
  await expect(page.locator('#resume-list li').first()).toContainText('고친 제목');
  await expect(page.locator('#versions-meta')).toHaveText('지원 직무: 플랫폼 엔지니어');

  // 이력서 지우기: 목록이 비고 빈 상태가 나온다.
  await page.locator('#versions-section .my-danger summary').click();
  await page.locator('#delete-resume-btn').click();
  await expect(page.locator('#empty-state')).toBeVisible();

  // 내 데이터 모두 지우기: 토큰이 사라지고 랜딩으로 간다.
  await page.locator('#account-section .my-danger summary').click();
  await page.locator('#delete-account-btn').click();
  await expect(page).toHaveURL(/index\.html|\/$/);
  expect(await page.evaluate(() => localStorage.getItem('anonToken'))).toBeNull();
});

test('375px 모바일: 새 화면(복구, 직접 가리기, 평가하기, 내 이력서의 삭제·필터·비교)에 가로 넘침이 없다', async ({ browser }) => {
  const page = await (await browser.newContext({ viewport: { width: 375, height: 800 } })).newPage();
  page.on('dialog', (d) => d.accept());
  const noOverflow = async (label) => {
    const w = await page.evaluate(() => ({ s: document.documentElement.scrollWidth, c: document.documentElement.clientWidth }));
    expect(w.s, `${label} 가로 넘침`).toBeLessThanOrEqual(w.c);
  };
  await page.goto('/recover.html');
  await noOverflow('복구');
  await page.goto('/privacy.html');
  await noOverflow('개인정보 안내');
  await page.goto('/');
  await page.locator('#demo-btn').click();
  await expect(page).toHaveURL(/my\.html/);
  await expect(page.locator('#recovery-notice')).toBeVisible();
  await expect(page.locator('#reviewer-filter')).toBeVisible();
  await page.locator('#versions-section .my-danger summary').click();
  await page.locator('#account-section .my-danger summary').click();
  await noOverflow('내 이력서(복구 안내·필터·삭제 펼침)');

  // 평가 화면: 주인이 남긴 말, 핀 분류 선택, 개인정보 알림 상자를 편 상태(요구사항 35, 37, 38).
  await page.goto('/review.html');
  await expect(page.locator('#review-area')).toBeVisible();
  await expect(page.locator('#target-focus')).toBeVisible();
  await page.getByRole('button', { name: '핀 추가' }).first().click();
  await expect(page.locator('#pin-cat-0')).toBeVisible();
  await page.locator('#flag-box summary').click();
  await page.locator('#review-guide summary').click();
  await noOverflow('평가하기(핀 분류·알림 상자 펼침)');
  await shot(page, '14-mobile-review');
  await axeCheck(page, '평가하기(모바일, 핀 분류)');

  await page.goto('/upload.html');
  await page.locator('#title').fill('모바일 확인');
  await page.locator('#targetRole').fill('백엔드 개발자');
  await page.locator('#file').setInputFiles(path.join(DEMO, 'owner-v2.pdf'));
  await page.locator('#upload-btn').click();
  await expect(page.locator('#preview-card')).toBeVisible();
  await page.locator('#draw-toggle').click();
  await page.locator('#manual-keyboard summary').click();
  await page.locator('#mm-add').click();
  await expect(page.locator('#manual-list li')).toHaveCount(1);
  await noOverflow('업로드(직접 가리기 펼침, 박스 1개)');
  await shot(page, '11-mobile-manual-mask');
});

test('접근성 자동 점검(axe): 주요 화면에 심각·중대 위반이 없다', async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 1280, height: 1000 } });
  const page = await context.newPage();
  const check = (label) => axeCheck(page, label);

  await page.goto('/');
  await check('랜딩');
  await page.goto('/recover.html');
  await check('복구');
  // 개인정보 안내(요구사항 42): 랜딩의 링크로 들어가고, 계정을 만들지 않는다.
  await page.goto('/');
  await page.locator('#privacy-link').click();
  await expect(page).toHaveURL(/privacy\.html/);
  await expect(page.locator('#privacy-page h2')).toHaveCount(4);
  expect(await page.evaluate(() => localStorage.getItem('anonToken'))).toBeNull();
  await shot(page, '15-privacy');
  await check('개인정보 안내');
  // 샘플 데이터로 내 이력서(평가 결과 포함)를 연다.
  await page.goto('/');
  await page.locator('#demo-btn').click();
  await expect(page).toHaveURL(/my\.html/);
  await expect(page.locator('#review-list > li')).toHaveCount(3);
  await check('내 이력서');
  await page.goto('/given.html');
  await expect(page.locator('#given-status, #given-list > li').first()).toBeVisible();
  await check('내가 남긴 평가');
  await page.goto('/review.html');
  await page.waitForLoadState('networkidle');
  await check('평가하기');
  await page.goto('/upload.html');
  await page.waitForLoadState('networkidle');
  await check('평가받기');
});
