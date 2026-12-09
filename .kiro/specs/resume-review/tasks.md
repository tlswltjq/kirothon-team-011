# 구현 계획: 익명 이력서 평가와 버전별 평가 이력

작업 하나는 20~30분 크기다. 각 작업이 끝나면 `./gradlew test bootJar`를 실행한다. 병렬 표시가 있는 작업은 파일 경계가 달라 `spawn_run(tasks=[...])`로 동시에 돌릴 수 있다.
MVP 핵심은 이력서 마스킹과 익명 평가다(2026-11-14 사용자 결정). 확장 작업은 핵심·배포·녹화 준비가 끝난 뒤에만 시작한다.
컷 기준(05:30 UTC): 작업 1~7이 안 끝났으면 작업 10을 버전 목록과 평가 목록만으로 줄인다.

## MVP 핵심: 이력서 마스킹과 익명 평가

- [x] 1. 프로젝트 골격과 익명 토큰
  - Spring Boot 앱, Gradle Wrapper(배포 SHA-256 고정), 의존성(web·validation·data-jpa·actuator·h2·pdfbox 3.0.x) 호환 확인, `app.jar`
  - `127.0.0.1` 바인딩, actuator health만, H2 파일 DB(`DATA_DIR`), CSP·nosniff 헤더
  - `POST /api/users`, `GET /api/users/me`, `AnonTokenFilter`(해시 조회, 401), 전역 오류 형식 `{code,message,fields}`, 미매핑 경로 404 `NOT_FOUND`, 본문·토큰 비로깅
  - HTTP 테스트: 닉네임 경계값, 토큰 없음·모르는 토큰
  - _요구사항: 1.2, 1.4, 1.5, 11.6, 11.8_

- [x] 2. PdfIngestor: 업로드 검사와 좌표 포함 줄 텍스트 추출 (작업 3·4와 병렬)
  - `%PDF-`, 5MB, 10쪽, 암호화, 회전, 해석 실패, 텍스트 100자 미만, 거대 이미지, 20초 타임아웃
  - `LineText{page, text, charBoxes}`, 이미지 상자(`PDFGraphicsStreamEngine.drawImage`), 매핑 불가 글자 경고
  - 단위 테스트: 테스트 코드에서 만든 PDF 픽스처로 실패 코드별 1개씩, 줄 텍스트·글자 상자 대응
  - _요구사항: 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.9, 2.10, 2.13_

- [x] 3. MaskRegionFinder: 정규식·가릴 단어·이미지 → 마스킹 영역 (작업 2·4와 병렬, 입력 타입은 작업 2와 먼저 합의)
  - 이메일·URL·한국 전화 정규식, 가릴 단어(대소문자 무시, 글자 사이 공백 허용, 긴 단어 우선), 이미지 영역, 유형별 개수, 일치 없음, 이름 후보, 지원 직무 검사 함수
  - 단위 테스트: 표 기반 사례(design.md 테스트 전략)
  - _요구사항: 2.12, 3.1, 3.2, 3.3, 3.7, 3.8_

- [x] 4. PageRenderer: 150DPI PNG 렌더링, 검은 박스, 픽셀 검사 (작업 2·3과 병렬)
  - `renderImageWithDPI(150)`, 주석 필터로 주석·양식 끔, pt→px 변환(floor/ceil), RGB(0,0,0) 채우기, PNG 인코딩, previewHash, `verifyBlack`
  - 단위 테스트: 영역 픽셀 전부 `0x000000`, 주석 위치가 그려지지 않음, 같은 입력의 해시가 같음
  - _요구사항: 3.4, 3.5, 4.4_

- [x] 5. 업로드·미리보기·가릴 단어 API와 버전
  - `POST /api/my/resumes`, `POST .../versions`(초안 교체·직전 단어 이월), `GET .../versions/{no}`, `GET .../pages/{p}`(주인, no-store), `PUT .../mask-terms`
  - 엔티티: resume, resume_version, draft_source, mask_term, mask_region, page_image. 거부 시 아무것도 저장 안 함
  - HTTP 테스트: 업로드 정상·실패 경로, 단어 검증, 일치 없음, 남의 이력서 404
  - _요구사항: 2.1, 2.11, 3.3, 3.6, 3.9, 5.1, 5.2, 5.3, 5.4, 11.1_

- [x] 6. 게시와 원본 PDF 삭제
  - `POST .../publish`: 확인값 → ALREADY_PUBLISHED → DRAFT_SOURCE_EXPIRED → 해시 비교 → 영역 재계산·픽셀 검사 → 게시 + draft_source 삭제(한 트랜잭션)
  - `DraftSourceCleaner`(24시간), 게시 후 단어 변경 거부, 이전 버전 보존
  - HTTP 테스트: 미리보기 없이·오래된 해시로 게시 거부, MASKING_INCOMPLETE(영역을 일부러 지운 경우), 게시 후 draft_source 행 0개, 마스킹 픽셀 검사 통합 테스트
  - _요구사항: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8, 4.9, 5.5_

- [x] 7. 무작위 평가 대상과 평가 제출(핀 + 총평 + 총점) API
  - `GET /api/review-queue/next?skip=`, `GET /api/versions/{id}/pages/{p}`(게시본만), `POST /api/versions/{id}/reviews`
  - 엔티티: review(unique(version_id, reviewer_id)), annotation(page_no, x, y CHECK 0~1, comment 1~500, seq). 한 트랜잭션 저장
  - HTTP 테스트: 후보 제외 규칙(고정 RandomPicker), 후보 없음, 정규화 좌표 경계값·거부값, 거부 시 행 0개, 중복(동시 2요청), 자기 평가, 초안 404, 이전 버전 평가
  - _요구사항: 6.1, 6.3, 6.4, 6.5, 6.6, 7.2, 7.5, 7.6, 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, 8.9, 11.5_

- [x] 8. 주인 평가 조회 API와 접근 경계 테스트
  - `GET /api/my/resumes`, `GET /api/my/resumes/{id}`(버전별 상태·평가 수·평균 총점), `GET .../reviews`(평가자 라벨, 핀, 최신순). 추이·증감·diff는 작업 16
  - HTTP 테스트: 반올림, 평가 0개, 평가자 API 응답에 원문·제목·`%PDF-`·타인 토큰·타인 핀 없음, 주인 응답에 평가자 id·닉네임 없음, 다른 토큰으로 `/api/my/**` 전부 404
  - _요구사항: 1.6, 9.1, 9.2, 9.8, 11.1, 11.2, 11.3, 11.4_

- [x] 9. 화면: 시작·업로드·미리보기·게시·평가(핀) (작업 10과 병렬, `upload.html`·`review.html`·공통 `api.js`)
  - 닉네임 시작과 분실 안내, 업로드·미리보기(경고·개수·일치 없음·이름 후보)·가릴 단어·확인 체크·게시
  - 평가 화면: fetch→blob 이미지, 클릭으로 퍼센트 배치 핀, 코멘트 수정·삭제(브라우저 상태), 총평·총점, 제출, "다른 이력서", 후보 없음 안내
  - 모든 사용자 입력은 `textContent`
  - _요구사항: 1.1, 1.3, 3.6, 3.7, 3.8, 6.2, 6.6, 7.1, 7.2, 7.3, 7.4, 8.1, 11.7_

- [x] 10. 화면: 내 이력서가 받은 평가 (작업 9와 병렬, `my.html`·`my.js`)
  - 버전 목록(상태·평균 총점·평가 수), 핀 오버레이(평가자별 색, "2-3" 라벨), 핀 코멘트·총평·총점 목록(누르면 핀 강조)
  - _요구사항: 9.1, 9.2, 9.5, 9.7, 9.8, 11.7_

- [x] 11. 데모 샘플 데이터와 Playwright E2E
  - 가상 인물 샘플 PDF는 미리 만든 리소스 파일(`src/main/resources/demo/`)로 두고 실제 업로드 경로로 투입한다(런타임 PDF 생성 금지). 사용자 3명, 요청자 v1(시드)과 v2 PDF(시연에서 직접 업로드, 레이아웃·문장 개선, Noto CJK 포함, 가상 사진), `GET /api/demo`, `POST /api/demo/seed`(@Profile demo, 핀 포함 평가), 샘플 표시, 중복 409
  - `e2e/`: 주인·평가자 두 컨텍스트. 주인 v1 업로드·마스킹 미리보기·게시 → 평가자 핀 2개·총평·총점 제출 → 주인 화면에서 핀 오버레이와 총평 확인 → 주인 v2 게시 후 v1 핀이 v2에 없음(9.8) → 창 폭 변경 후 핀 위치 유지. 단계별 스크린샷
  - _요구사항: 12.1, 12.2, 12.3, 12.4, 12.5, 7.3_

## 배포와 제출

- [x] 13. 로컬 컨테이너 배포와 smoke
  - `.kiro/templates/deploy/` 기반, `fonts-noto-cjk` 설치, `DATA_DIR=/data` 볼륨, `127.0.0.1:18080` 바인딩, `SPRING_PROFILES_ACTIVE=demo`
  - `python3 scripts/tools.py smoke --port 18080` 종료 코드 기록, 샘플 PNG의 한글 렌더링 눈 확인
  - _요구사항: 11.8, 2.13_

- [x] 14. 데모 녹화와 KIRO-USAGE.md (실제 이력서로 녹화한 79초 핵심 시연 youtu.be/NpGPTHtYJJQ. 운영자료 확인 후 발표 5분 기준으로 바뀜(product.md). `kiro_log.py status` 점검: 미기록 task_run·monitor는 kiro-workflow.md 회고에 사유 기록)
  - 첫 30초: 이름이 드러난 원본·흩어진 피드백(문제) → 버전별 평균 총점 추이와 핀 오버레이(결과). 이어서 주인 창 업로드·마스킹·게시, 시크릿 창에서 실제 평가, 주인 창에서 새 핀 확인
  - `python3 scripts/kiro_log.py status`로 미기록 기능 점검, 실패 시도 포함 기록
  - _요구사항: 12.3, 9.3, 9.5_

## 확장 (MVP 핵심·배포·녹화 준비 후, 이 순서로)

- [x] 12. 확장 1: 복구 코드로 다른 브라우저에서 이어 쓰기 (2026-11-14 확정 기능, 핵심 이후 첫 순위. 2026-12-09 구현: `user/RecoveryService.java`, `user/RecoveryAttempt.java`, `UserController`의 `/recover`·`/me/recovery-code`, 화면 `recover.html`·`js/recover.js`·`js/nav.js`(`renderRecoveryNotice`), 테스트 `RecoveryApiTest` 8개 + E2E 1개)
  - 첫 발급 때 복구 코드 1회 표시·해시 저장, `POST /api/users/recover`, 이전 토큰 무효화, 연속 실패 제한
  - 착수 전 설계 보완(교차 리뷰 2026-11-14): `POST /api/users` 응답에 일회성 `recoveryCode` 필드, recover는 인증 필터 제외, 토큰 해시 교체와 이전 토큰 무효화를 한 트랜잭션, 실패 횟수는 복구 전용 세션 쿠키 기준 `recovery_attempt(session_id, failed_count, locked_until)`, 잠금 중 `429 RECOVERY_RATE_LIMITED`, design.md의 '선택' 표기 제거
  - 화면: 토큰 발급 직후 모든 화면 위쪽에 복구 코드 1회 표시('적어 뒀어요'를 누르면 브라우저에서도 지움), 랜딩의 '복구 코드로 이어 쓰기' 링크 → `recover.html` 입력(랜딩에는 입력 칸을 두지 않는 원칙 유지), 내 이력서의 '복구 코드 새로 받기'
  - HTTP 테스트: 코드 1회 노출, 올바른 코드로 새 토큰·이전 토큰 401, 틀린 코드 401, 연속 5회 실패 차단
  - _요구사항: 14.1, 14.2, 14.3_

- [x] 16. 확장 2: 점수 추이 차트, 평가자 필터, 버전 간 변경 비교
  - [x] 16a. 화면: SVG 점수 추이 차트와 최신 vs 직전 게시 버전 증감 배지, 평가 없음 버전의 점·증감 생략. 근거: `src/main/resources/static/js/my.js`(`renderTrend`, `createElementNS`), 서버 추이 필드는 만들지 않고 `versions[].averageScore`로 화면 계산(ux-flow 7절). E2E가 추이 카드를 확인한다
  - [x] 16b. (2026-12-09 구현) `GET /api/my/resumes/{id}/versions/{no}/diff`: `diff/LineDiff.java`(LCS, 공통 앞뒤 줄 제거, 칸 수 상한 초과 시 전부 삭제·추가로 처리), `ResumeService.diff`, v1은 409 `NO_PREVIOUS_VERSION`, 주인 전용(남은 404), `Cache-Control: no-store`. 화면: `js/my.js`의 `openDiff`(추가·삭제·유지 색 + `+`/`-` 기호, '바뀐 줄만 보기'), `renderFilter`·`renderFiltered`(평가자 2명 이상일 때 '전체'·평가자별 버튼, 핀·핀 목록·총평을 함께 거름)
  - 서버 추이 API는 만들지 않는다: 추이는 `versions[].averageScore`로 화면이 계산한다(16a 결정 유지)
  - 테스트: `LineDiffTest` 8개, `MyResumeApiTest`의 `req10_*` 4개(줄 구분·요약, 동일 텍스트, v1 409, 주인 전용), E2E 1개(필터로 핀 수 변화, v1 → v2 비교)
  - _요구사항: 9.3, 9.4, 9.6, 10.1, 10.2, 10.3, 10.4_

- [x] 15. 확장 3: 수동 박스 마스킹(2순위) (2026-12-09 구현)
  - API: `POST .../versions/{no}/manual-masks` {page, x, y, w, h}(페이지에 대한 비율 0~1), `DELETE .../manual-masks/{maskId}`. 둘 다 새 `OwnerVersionView`(새 previewHash, `preview.manualMasks[]`, `counts.MANUAL`)를 돌려준다. 근거: `ResumeService.addManualMask`·`deleteManualMask`·`rebuild`, `PdfProcessor.process(pdf, terms, manual)`
  - 검증(13.3): 페이지 밖, 한 변 4픽셀 미만(150DPI 기준), 페이지당 50개 초과는 400 `VALIDATION_FAILED`, 이전 미리보기 유지. 박스는 픽셀 격자에 맞춰(왼쪽·위 내림, 오른쪽·아래 올림) `mask_region`에 `MANUAL`로 저장
  - 유지(13.4): 가릴 단어 변경(`replaceTerms`)은 저장된 수동 영역을 그대로 넘겨 다시 그린다. 새 PDF로 초안을 바꾸면 수동 영역은 지운다(다른 문서이므로)
  - 게시(13.6): 저장된 모든 영역(수동 포함)의 픽셀이 검은지 검사하는 기존 4.4 검사에 포함. 게시 트랜잭션에서 수동 영역이 그사이 바뀌었으면 409 `PREVIEW_OUTDATED`
  - 스캔본(13.5): 공백 제외 100자 미만이어도 초안을 만들고 `preview.noText=true`와 경고를 넣는다. 스캔본에서 페이지의 80% 이상을 덮는 이미지는 페이지 자체로 보고 자동으로 가리지 않는다(가리면 쪽이 통째로 검게 된다). 보완 규칙: 수동 박스가 하나도 없으면 게시를 422 `MANUAL_MASK_REQUIRED`로 거부한다
  - 화면: `upload.html`의 '직접 가리기' 카드. '박스 그리기' 토글 후 미리보기 위 드래그(pointer 이벤트, 터치 포함), 박스 위 × 삭제, 목록의 삭제, 키보드용 숫자 입력 폼(`js/upload.js`의 `enableDrawing`·`renderManualOverlays`·`addManualMask`)
  - 테스트: `ManualMaskApiTest` 6개(추가·삭제와 픽셀, 검증 실패, 50개 상한, 단어 변경 후 유지·게시, 스캔본, 주인 전용), E2E 1개(드래그·삭제·숫자 입력·게시 후 픽셀)
  - _요구사항: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6_

- [x] 17. 확장 4: 평가한 만큼 먼저 노출(fair 모드, 선택 설정) (2026-12-09 구현)
  - `app.review-queue.mode`(기본 `uniform`, `REVIEW_QUEUE_MODE=fair`로 켬). 잘못된 값이면 기동 실패
  - `ReviewService.fairFront`: 우선순위 = 받은 평가 수 - min(주인이 써 준 평가 수, 3), 최솟값 후보 안에서 균등 무작위. 후보 통계는 묶음 쿼리 3개(`ReviewRepository.countsByVersions`·`ownersByVersions`·`givenCounts`)
  - `GET /api/review-queue/policy`, 평가하기 화면 안내(`#fair-note`)
  - 테스트: `FairQueueApiTest` 6개, `ReviewApiTest.req6_4_defaultQueuePolicyIsUniform`
  - _요구사항: 15.1, 15.2, 15.3, 15.4, 15.5_

- [x] 18. 확장 5: 이력서 삭제·내 데이터 지우기·평가 내려받기 (2026-12-09 구현)
  - `DELETE /api/my/resumes/{id}`, `DELETE /api/users/me`: `ResumeService.deleteResume`·`deleteAccount`·`purge`(Resume 행 잠금 뒤 평가·핀·영역·이미지·단어·초안·버전·이력서 순서로 삭제)
  - 화면: 내 이력서의 '이 이력서 지우기'·'내 데이터 모두 지우기'(확인 창 1회), '이 버전의 평가를 Markdown으로 내려받기'(`js/my.js`의 `buildMarkdown`, 서버 추가 API 없음)
  - 함께 고침: `POST /api/users/recover` 본문이 JSON `null`일 때 500이 나던 문제(401로)
  - 테스트: `DeleteApiTest` 5개, E2E 1개(내려받은 파일 내용, 삭제 후 빈 상태, 계정 삭제 후 토큰 제거)
  - _요구사항: 16.1, 16.2, 16.3, 16.4, 17.1_

- [x] 19. 확장 6: 핀 반영 표시 (2026-12-09 구현)
  - `annotation.resolved_at`, `ReviewService.resolvePin`, `PUT .../pins/{label}/{seq}`, `PinView.resolved`
  - 화면: 핀 목록의 '반영했어요' 체크, 진행 수(`#pin-progress`), 반영한 핀은 이미지 위에서 흐리게, Markdown 내려받기의 `[x]`
  - 테스트: `ReviewApiTest.req18_*` 2개, E2E(체크 후 새로 고침 유지, Markdown 체크 상태)
  - _요구사항: 18.1, 18.2, 18.3_
- [x] 20. 확장 7: 평가 숨기기 (2026-12-09 구현)
  - `review.hidden_at`, 주인 전용 PUT, 평균·평가 수에서 제외, 화면에서 접기·다시 보기
  - _요구사항: 19.1~19.5_
- [x] 21. 확장 8: 내가 남긴 평가 (2026-12-09 구현)
  - `GET /api/my/reviews`, `given.html`, 평가하기 화면의 링크
  - _요구사항: 20.1~20.3_
- [x] 22. 확장 9: 평가 도배 방지 (2026-12-09 구현)
  - 한 시간 평가 수 상한(`REVIEW_MAX_PER_HOUR`), 429 응답
  - _요구사항: 21.1~21.2_
- [x] 23. 확장 10: 익명 계정 발급 상한 (2026-12-09 구현)
  - `SignupLimiter`(메모리 카운터), `SIGNUP_MAX_PER_HOUR`, 429 응답
  - _요구사항: 22.1~22.2_
- [x] 24. 확장 11: 새 평가 알림 (2026-12-09 구현)
  - `reviews_seen_at`, `GET /api/my/new-review-count`, 상단 메뉴 숫자와 목록 배지
  - _요구사항: 23.1~23.4_
- [x] 25. 확장 12: 평가 받기 멈춤 (2026-12-09 구현)
  - `paused_at`, 주인 전용 PUT, 후보·제출·이미지에서 제외, 버전 목록의 버튼과 배지
  - _요구사항: 24.1~24.4_
- [x] 26. 확장 13: 평가 한눈에 보기 (2026-12-09 구현)
  - 점수 분포·쪽별 핀 수 요약(화면 계산), 반영 표시가 평가자에게 개수로 전해진다는 안내
  - _요구사항: 25.1~25.3, 18.3_
- [x] 27. 확장 14: 쓰던 평가 이어 쓰기 (2026-12-09 구현)
  - `resume` 쿼리 파라미터, 브라우저 임시 저장·복원·삭제
  - _요구사항: 26.1~26.4_
- [x] 28. 확장 15: 도움이 됐어요 (2026-12-09 구현)
  - `thanked_at`, 주인 전용 PUT, 내가 남긴 평가에 표시
  - _요구사항: 27.1~27.4_
- [x] 29. 확장 16: 주민등록번호·생년월일 자동 가림 (2026-12-09 구현)
  - `IDNUM` 종류와 정규식, 미리보기 개수, 종류 열을 문자열로 매핑(제출 당시 DB에서 올리는 수동 확인 포함)
  - _요구사항: 28.1~28.4_
- [x] 30. 확장 17: 주소 자동 가림 (2026-12-09 구현)
  - `ADDRESS` 종류와 정규식, 미리보기 개수
  - _요구사항: 29.1~29.4_
- [x] 31. 확장 18: 빈 익명 계정 정리 (2026-12-09 구현)
  - `EmptyAccountCleaner`(주기 작업), `EMPTY_ACCOUNT_MAX_AGE_DAYS`
  - _요구사항: 30.1~30.3_
- [x] 32. 확장 19: 성의 없는 총평 거르기 (2026-12-09 구현)
  - 서버·화면 검증(서로 다른 글자 5개 이상)
  - _요구사항: 31.1~31.2_
- [x] 33. 확장 20: 좋은 평가 쓰는 법 안내 (2026-12-09 구현)
  - `review.html`의 접이식 안내
  - _요구사항: 32.1~32.2_
- [x] 34. 확장 21: 제목·지원 직무 고치기 (2026-12-09 구현)
  - `PUT /api/my/resumes/{id}`, 내 이력서 화면의 접이식 양식
  - _요구사항: 33.1~33.3_
- [x] 35. 확장 22: 평가 부탁 링크 (2026-12-09 구현)
  - 버전 요약에 `versionId`, 내 이력서 화면의 "평가 부탁 링크 복사", 평가 화면의 `?resume=` 처리
  - _요구사항: 34.1~34.4_
- [x] 36. 확장 23: 개인정보 보임 알림 (2026-12-09 구현)
  - `POST /api/versions/{versionId}/privacy-flag`, `PrivacyFlagLimiter`, 평가 화면의 접이식 알림, 내 이력서 화면의 안내
  - _요구사항: 35.1~35.6_
- [x] 37. 확장 24: 평가 글의 연락처·링크 거르기 (2026-12-09 구현)
  - `MaskRegionFinder.containsDirectContact`, `ReviewService.submit` 검증, 평가 안내 문구
  - _요구사항: 36.1~36.2_
- [x] 38. 확장 25: 평가자에게 남길 말 (2026-12-09 구현)
  - `Resume.reviewFocus`, `ResumeService.updateMeta`, 내 이력서의 입력 칸, 평가 화면의 표시
  - _요구사항: 37.1~37.4_
- [x] 39. 확장 26: 핀 분류 (2026-12-09 구현)
  - `Annotation.category`, `ReviewService.validatePins`, 평가 화면의 분류 선택, 내 이력서 화면의 분류 표시·통계·내려받기
  - 분류 필터(`renderCategoryFilter`)
  - _요구사항: 38.1~38.5_
- [x] 40. 확장 27: 버전별 반영 현황 (2026-12-09 구현)
  - `AnnotationRepository.pinCounts`, 버전 요약의 `pinCount`·`resolvedPinCount`, 버전 줄 표시
  - _요구사항: 39.1~39.2_
- [x] 41. 확장 28: 건너뛴 이력서 기억하기 (2026-12-09 구현)
  - `GET /api/review-queue/next?skip=`의 쉼표 목록, `review.js`의 `skippedVersions`(sessionStorage)
  - _요구사항: 6.7_
- [x] 42. 확장 29: 남은 대기열 보여 주기 (2026-12-09 구현)
  - `ReviewTargetView.candidateCount`, 평가 화면 표시
  - _요구사항: 6.8_
- [x] 43. 확장 30: 메신저·SNS 아이디 자동 가림 (2026-12-09 구현)
  - `MaskRegionFinder.HANDLE`, `RegionType.HANDLE`, 미리보기 개수 표시
  - _요구사항: 40.1~40.2_
- [x] 44. 확장 31: 업로드 상한 (2026-12-09 구현)
  - `UploadLimiter`, `MyResumeController.checkUploadLimit`, 설정 `UPLOAD_MAX_PER_HOUR`·`UPLOAD_MAX_PER_ADDRESS_PER_HOUR`
  - 계정당 이력서 20개·이력서당 버전 30개 상한(`ResumeService.checkResumeQuota`)
  - _요구사항: 41.1~41.4_
- [x] 45. 확장 32: 개인정보 안내 (2026-12-09 구현)
  - `static/privacy.html`, `js/privacy.js`, 랜딩·업로드 화면의 링크
  - _요구사항: 42.1~42.3_

## UX 개편 (ux-flow.md 8절, 2026-11-14)

화면 요구사항 번호가 직접 대응하지 않는 항목은 `ux-flow 절 번호`로 적었다. 코드 존재는 `src/main/resources/static/`을 grep으로 확인했다.

- [x] T0. spec 문구 반영(requirements 1.1·1.2, design 화면 목록·E2E, tasks). 닉네임은 화면이 '익명NNNN'으로 자동 생성해 보낸다
  - _요구사항: ux-flow 7절_
- [x] T1. 공통: `ensureAnon()`, `loadPageImage()`(실패한 쪽만 `다시 불러오기`), 내비, `.banner`·`.sticky-bar` (`js/api.js`, `css/app.css`)
  - _요구사항: 1.1, 1.3, ux-flow 3.0_
- [x] T2. 랜딩: 두 큰 링크·안심 문구·데모 버튼 (`index.html`, `js/index.js`, `css/landing.css`)
  - _요구사항: 1.1, 12.1, ux-flow 3.1_
- [x] T3. 평가하기: 자동 다음 이력서, `#empty-area`, 총평 카운터, 총점 설명 (`review.html`, `js/review.js`, `css/review.css`)
  - _요구사항: 6.6, 8.1, ux-flow 3.2_
- [x] T4. 평가받기: 단계 표시, 업로드 카드 접기, `다른 PDF로 바꾸기`, 이름 후보 단어 버튼, 고정 게시 바, 완료 카드 (`upload.html`, `js/upload.js`, `css/upload.css`)
  - _요구사항: 2.1, 3.6, 3.7, 4.1, 5.3, ux-flow 3.3_
- [x] T5. 내 이력서: 추이 카드·자동 열기·빈 상태 (`my.html`, `js/my.js`, `css/my.css`)
  - _요구사항: 9.2, 9.3, 9.4, 9.5, ux-flow 3.4_
- [x] T6. E2E를 새 화면 흐름에 맞춰 갱신 (`e2e/resume-flow.spec.cjs`, `e2e/demo.spec.cjs`)
  - _요구사항: 12.3, ux-flow 8절_
- [x] T7. 평가하기 900px 이상 두 열 + sticky 패널, 좁은 화면 제출 `.sticky-bar` (`css/review.css`)
  - _요구사항: ux-flow 8절 P1 T7_
- [x] T8. `#pages-end` IntersectionObserver로 마지막 쪽 확인 전 게시 확인 잠금 (`js/upload.js`)
  - _요구사항: 4.1, ux-flow 2.3_
- [x] T9. 총점 버튼형 라벨 `label:has(input:checked)` (`css/review.css`)
  - _요구사항: 8.1, ux-flow 8절 P1 T9_
- [x] T11. 초안 `versionNo`로 2단계 바로 열기, 내 이력서 `이어서 게시` 링크 (`js/upload.js`, `js/my.js`)
  - _요구사항: 5.3, ux-flow 8절 P1 T11_
- [x] T12. 파일 이름으로 빈 제목 자동 채움 (`js/upload.js`)
  - _요구사항: 2.1, ux-flow 8절 P1 T12_
- [x] T13. 기존 이력서가 있으면 `새 버전으로 올리기 →` 안내 (`js/upload.js`)
  - _요구사항: 5.1, ux-flow 8절 P1 T13_
- T10(이미지 `다시 불러오기`)은 T1 `loadPageImage()`로 합쳐져 별도 작업이 없다.
