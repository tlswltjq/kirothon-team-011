# 변경 기록

해커톤 제출(2026-11-14, 커밋 `e280b02`) 이후의 변경을 적는다. 제출 시점의 기록은 `BUILD_REPORT.md`와 `KIRO-USAGE.md`에 있고, 아래 작업은 그 문서들의 Kiro 활용 내역에 포함되지 않는다.

## 2026-12-09 제출 이후 고도화

`.kiro/specs/resume-review/tasks.md`의 미완료 확장 작업(12, 15, 16b)과 README의 '다음 단계'를 구현했다. 요구사항 번호는 `requirements.md` 기준.

| 기능 | 요구사항 | 주요 코드 | 테스트 |
|---|---|---|---|
| 복구 코드로 다른 브라우저에서 이어 쓰기 | 14 | `user/RecoveryService.java`, `static/recover.html` | `RecoveryApiTest` |
| 버전 간 변경 비교, 평가자 필터 | 9.6, 10 | `diff/LineDiff.java`, `static/js/my.js` | `LineDiffTest`, `MyResumeApiTest.req10_*` |
| 수동 박스 마스킹, 스캔본 PDF 지원 | 13 | `ResumeService.addManualMask`, `static/js/upload.js` | `ManualMaskApiTest` |
| 평가한 만큼 먼저 노출(선택 설정 `REVIEW_QUEUE_MODE=fair`) | 15 | `ReviewService.fairFront` | `FairQueueApiTest` |
| 이력서 삭제, 내 데이터 모두 지우기 | 16 | `ResumeService.deleteResume`·`deleteAccount` | `DeleteApiTest` |
| 평가를 Markdown으로 내려받기 | 17 | `static/js/my.js`(`buildMarkdown`) | E2E |
| 핀 반영 표시 | 18 | `ReviewService.resolvePin` | `ReviewApiTest.req18_*` |

검증: `./gradlew test`(JUnit 190개 통과), 브라우저 E2E 5개(`e2e/run-local.sh`, Docker 없이 미리 설치된 Chromium 사용) 통과.

동작이 바뀐 점:
- 텍스트 레이어가 없는 PDF(스캔본)는 더 이상 업로드에서 거부하지 않는다. 초안으로 받고, 수동 박스를 하나 이상 그려야 게시할 수 있다(`MANUAL_MASK_REQUIRED`).
- `POST /api/users` 응답에 `recoveryCode`가 추가됐다(이 응답에서만 한 번).
- 주인용 미리보기 응답(`preview`)에 `manualMasks`, `noText`, `counts.MANUAL`이, 핀 응답에 `resolved`가 추가됐다.
- 평가 대상 노출의 기본값은 그대로 균등 무작위다.

아직 하지 않은 것: 실제 평가자 풀에서 fair 노출의 효과 검증, 배포 서버(심사 기간 공개 주소)에 이 변경을 반영하는 일.

### 독립 코드 리뷰 반영 (같은 날)
변경분 전체를 별도 리뷰어에게 읽혀 나온 지적을 고쳤다. 원문·평가자 정보가 새는 경로는 발견되지 않았다.
- 계정 삭제와 진행 중인 첫 업로드의 경합: 업로드 저장과 계정 삭제가 사용자 행 잠금으로 직렬화된다(지워진 계정에 이력서가 남지 않음).
- 이력서 삭제와 평가 제출의 경합: 제출 트랜잭션이 이력서 행을 잠그고 게시 상태를 다시 확인한다(주인 없는 평가가 남지 않음).
- 삭제 시 잠금 순서를 미리보기 재생성·게시와 같게(이력서 → 버전) 맞췄다.
- 복구 실패 기록 표에 상한(10,000행)을 두고, 같은 코드의 동시 복구는 사용자 행 잠금으로 하나씩 처리한다.
- 변경 비교의 메모리 상한을 낮추고(LCS 표 100만 칸) 동시 계산을 2개로 제한했다.
- Markdown 내려받기가 다른 버전의 평가와 섞일 수 있던 화면 상태 문제를 고쳤다.

알고 남겨 둔 점: 복구 실패 제한은 쿠키 기준이라 쿠키를 지우면 다시 시도할 수 있다(무차별 대입은 100비트 코드 길이로 막는다). TLS를 앞단 프록시가 끝내는 배포에서는 복구 쿠키에 `Secure`가 붙지 않는다. 스캔본은 수동 박스 1개만 있으면 게시할 수 있어 미리보기 확인이 유일한 안전장치다.

### 평가 숨기기 (요구사항 19)
- 주인이 받은 평가를 하나씩 숨길 수 있다. 숨긴 평가는 평균 총점·평가 수·핀 화면·내려받기에서 빠지고, 목록에는 '숨김'으로 남아 다시 보이게 할 수 있다.
- 숨겨도 평가 자체는 지워지지 않는다. 그 평가자의 재제출 금지와 fair 노출 계산은 그대로다(숨겨서 노출을 늘릴 수 없다).
- 375px 화면에서 새 화면들의 가로 넘침을 확인하는 브라우저 테스트를 더했다.

### 내가 남긴 평가 (요구사항 20)
- 평가자가 `given.html`에서 자기가 남긴 평가와 "핀 N개 중 M개 반영"을 본다. 주인의 반영 표시가 평가자에게 돌아가는 유일한 신호다.
- 어느 이력서였는지, 평가가 숨겨졌는지는 알려 주지 않는다.
