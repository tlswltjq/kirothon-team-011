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
