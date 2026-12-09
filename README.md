# 이게 다 너 잘되라고 하는 소리야

이력서를 고쳐 가며 지원하는 취업 준비자가 **이름과 원문을 드러내지 않고, 익명 평가자에게 이력서 위에 직접 첨삭을 받고, 버전마다 받은 평가를 한곳에 모아 보는** 익명 이력서 평가 서비스.

**Demo:** [배포 주소(심사 기간 공개, 데모 샘플 버튼 켜짐)](https://host-10-0-0-56.tail21684f.ts.net:8443) · [데모 영상(YouTube, 79초 핵심 시연)](https://youtu.be/NpGPTHtYJJQ).

<img src="docs/images/demo-qr.png" alt="배포 주소 QR 코드" width="140"> 휴대폰 카메라로 찍으면 배포 주소가 바로 열린다. 주소: https://host-10-0-0-56.tail21684f.ts.net:8443 본인(신지섭)의 실제 이력서로 녹화했고 이름·연락처·사진은 가려져 있다. 녹화 스크립트는 `e2e/demo.spec.cjs`(실행: `e2e/run.sh demo`), 편집·MP4 변환은 `e2e/to-mp4.sh`. 로컬 실행 방법은 아래 6. 설치와 실행.

---

## 1. 문제 정의

### 대상 사용자
이력서를 여러 번 고쳐 가며 지원하는 취업·이직 준비자. 특히 이력서를 파일(Typst·워드·PDF)로 직접 관리하며 버전을 쌓아 가는 사람.

### 문제 상황
1. **평가를 많이 받기 어렵다:** 취업 준비자가 이력서를 고칠 때마다(상황) 평가를 부탁할 수 있는 사람은 지인 몇 명뿐이고, 채용 플랫폼과 연계된 첨삭 서비스는(직접 이용해 본 서비스 기준) 이름과 이력서 원문을 그대로 공개해야 해서(상황) 부담스럽고 망설이게 된다(불편).
2. **개인정보를 지우면 디자인을 평가받지 못한다:** 개인정보를 가리려고 텍스트만 복사해 보여 주면(상황) 레이아웃·가독성 같은 이력서 디자인은 평가받을 수 없다(불편).
3. **버전별 평가가 흩어진다:** 이력서를 개인 Git 저장소에서 Typst(.typ)로 작성해 push하고 태그로 릴리즈를 관리하면(상황), 버전은 남지만 각 버전에 받은 피드백은 메신저·메일에 흩어져 어떤 수정이 효과가 있었는지 비교할 수 없고, 버전마다 사본을 만들어 공유하는 일이 피곤하다(불편).

### 기존 방식과 한계
| 기존 방식 | 한계 |
|---|---|
| 지인·스터디에 부탁 | 평가자 수가 적고, 이름이 드러나 솔직한 평가를 받기 어렵다 |
| 채용 플랫폼 첨삭·이력서 공개 | 이름·연락처·원문이 공개된다. 평가 이력이 버전별로 남지 않는다 |
| 텍스트만 복사해 커뮤니티에 올리기 | 개인정보는 손으로 지워야 하고 빠뜨리기 쉽다. 디자인은 평가받지 못한다 |
| Git 저장소 + 태그 릴리즈로 버전 관리 | 버전은 남지만 피드백이 버전에 붙지 않는다. 공유할 때마다 개인정보를 지운 사본을 따로 만들어야 한다 |

### 근거
- **개발자 본인 경험(신지섭):** 개인 Git 저장소에서 이력서를 Typst(.typ)로 작성해 push하고, 태그로 릴리즈(버전)를 관리해 왔다. 버전을 만들 때마다 빌드·태그·공유용 사본 정리를 반복하는 일이 피곤했고, 평가를 많이 받고 싶어도 부탁할 사람이 적어 현실적으로 어려웠다.
- **그 저장소의 실제 기록:** 본인의 개인 이력서 저장소의 Git 릴리즈·태그 목록과 `notes/` 폴더를 직접 세어 집계했다. 2026-10-22부터 11-06까지 16일 동안 이력서·포트폴리오 **릴리즈 8개, 태그 20개**를 만들었다. 각 버전에 대한 리뷰·검토 내용은 버전과 분리된 메모 파일 **7개**로 흩어져 있다. 버전은 쌓이지만 "어느 버전에 어떤 평가를 받았는지"는 한곳에서 볼 수 없다.
- 같은 불편을 겪는 대상: 이력서를 버전으로 관리하며 여러 회사에 지원하는 취업·이직 준비자.

### 목표
- 이메일·전화번호·링크·이미지는 자동으로 가리고, 이름·회사·학교는 사용자가 가릴 단어로 지정해 **레이아웃은 그대로 둔** 이력서 페이지 이미지로, 익명 평가자에게 익명 평가를 받게 한다.
- 평가자는 이력서의 **해당 위치를 클릭해 첨삭**하고 총평·총점을 남긴다.
- 주인은 **버전마다 받은 첨삭을 페이지 위에 겹쳐** 보고, 버전별 평균 총점을 비교한다.

---

## 2. 핵심 기능

| 기능 | 해결하는 불편 | 코드 위치 |
|---|---|---|
| PDF 업로드와 검사(5MB·10쪽·암호화·페이지 크기 상한) | 문제 3: 사본을 따로 만들지 않고 PDF 한 번 업로드 | `src/main/java/dev/kirothon/resume/pdf/PdfIngestor.java`, `resume/PdfProcessor.java` |
| 자동 마스킹 영역 계산: 이메일·전화·URL 정규식, 지정 단어(이름·회사·학교), 페이지 안의 모든 이미지(사진) | 문제 1·2: 개인정보를 손으로 지우다 빠뜨리는 일 | `src/main/java/dev/kirothon/resume/pdf/MaskRegionFinder.java` |
| 페이지를 PNG(150DPI)로 렌더링하고 검은 박스 칠하기, 픽셀 검증 | 문제 2: 디자인은 그대로, 텍스트 복사로도 개인정보가 새지 않음 | `src/main/java/dev/kirothon/resume/pdf/PageRenderer.java` |
| 수동 박스 마스킹: 미리보기 위를 드래그해 자동으로 안 가려진 곳(주소·생년월일 등)을 직접 가림. 스캔본 PDF도 직접 가려서 게시 | 문제 1·2: 자동 마스킹이 놓친 개인정보, 텍스트가 없는 PDF | `src/main/java/dev/kirothon/resume/resume/ResumeService.java`(`addManualMask`), `src/main/resources/static/js/upload.js` |
| 마스킹 미리보기 확인 후에만 게시, 게시하면 원본 PDF 삭제 | 문제 1: 공개 전에 직접 확인, 원본 유출 위험 축소 | `src/main/java/dev/kirothon/resume/resume/ResumeService.java`, `MyResumeController.java` |
| 회원가입 없는 익명 토큰 | 문제 1: 이름을 드러내지 않고 참여 | `src/main/java/dev/kirothon/resume/security/AnonTokenFilter.java`, `user/UserController.java` |
| 복구 코드로 다른 브라우저에서 이어 쓰기(코드는 한 번만 표시, 서버에는 해시만, 이전 토큰 무효화, 연속 5회 실패 시 10분 잠금) | 문제 3: 가입이 없어도 브라우저를 바꾸거나 기록을 지운 뒤 버전별 평가 이력을 잃지 않음 | `src/main/java/dev/kirothon/resume/user/RecoveryService.java`, `src/main/resources/static/js/recover.js` |
| 무작위 평가 대상과 첨삭 핀(페이지 위 클릭 위치) + 총평·총점(1~5) | 문제 1: 지인 밖의 모르는 평가자에게 받는 평가(평가자 풀 규모는 미검증), 위치를 짚는 구체적 피드백 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`, `ReviewController.java`, `src/main/resources/static/js/review.js` |
| 버전 간 변경 비교(줄 단위 추가·삭제·유지)와 평가자별 필터 | 문제 3: 어떤 수정이 어떤 평가로 이어졌는지 버전 옆에서 바로 확인 | `src/main/java/dev/kirothon/resume/diff/LineDiff.java`, `src/main/resources/static/js/my.js` |
| 핀 반영 체크: 받은 핀마다 '반영했어요'를 표시하고 '핀 N개 중 M개 반영'을 봄(평가자에게는 개수만 전해짐) | 문제 3: 어떤 피드백을 반영해 다음 버전을 만들었는지 기록 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`resolvePin`), `src/main/resources/static/js/my.js` |
| 평가 숨기기: 도움이 안 되거나 악의적인 평가를 숨겨 평균·핀 화면에서 뺌(지우지 않고 되돌릴 수 있음) | 문제 2: 익명 평가의 부작용(악성 평가)에 주인이 대응 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`hideReview`), `src/main/resources/static/js/my.js` |
| 내가 남긴 평가: 평가자가 자기 평가와 '핀 N개 중 M개 반영'을 봄(누구 이력서인지는 모름) | 문제 2: 평가자에게 돌아가는 보상이 없어 평가가 모이지 않음 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`givenReviews`), `src/main/resources/static/given.html` |
| 새 평가 알림: 지난번에 본 뒤로 온 평가 수를 상단 메뉴와 목록에 표시 | 문제 3: 평가가 왔는지 확인하러 매번 들어가 봐야 함 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`newReviewCount`), `src/main/resources/static/js/nav.js` |
| 평가 받기 멈춤: 이력서를 지우지 않고 평가 대상에서만 뺌(받은 평가는 유지, 되돌릴 수 있음) | 문제 1: 공개 범위를 주인이 계속 통제 | `src/main/java/dev/kirothon/resume/resume/ResumeService.java`(`setPaused`), `src/main/resources/static/js/my.js` |
| 평가 한눈에 보기: 점수 분포와 쪽별 핀 수 요약 | 문제 3: 평가가 쌓이면 어디부터 고칠지 한눈에 안 보임 | `src/main/resources/static/js/my.js`(`renderStats`) |
| 쓰던 평가 이어 쓰기: 새로 고침·창 닫기에도 핀·총평·총점을 브라우저에 임시 저장해 되살림 | 문제 2: 공들인 평가가 실수 한 번에 사라지면 평가자가 떠남 | `src/main/resources/static/js/review.js`(`saveDraft`, `applyDraft`) |
| 평가 부탁 링크: 주인이 버전마다 평가 화면으로 바로 가는 주소를 복사해 아는 사람에게 부탁 | 문제 2: 평가자가 적은 초기에 첫 평가를 받기 어려움 | `src/main/resources/static/js/my.js`(`data-ask`), `src/main/resources/static/js/review.js`(`linkedVersion`) |
| 개인정보 보임 알림: 평가자가 가려지지 않은 정보를 보면 쪽 번호만 알리고, 그 버전은 즉시 평가 대상에서 빠짐 | 문제 1: 자동 마스킹이 놓친 정보가 계속 퍼지는 것을 막음 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`flagPrivacy`), `src/main/resources/static/js/review.js` |
| 평가 글의 연락처·링크 거르기: 총평·핀 코멘트의 이메일·전화번호·링크를 거부 | 문제 2: 익명 평가가 연락 유도·홍보 통로가 되는 것을 막음 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`submit`), `src/main/java/dev/kirothon/resume/pdf/MaskRegionFinder.java`(`containsDirectContact`) |
| 평가자에게 남길 말: 주인이 특히 봐 주었으면 하는 점을 한 줄로 적어 평가 화면에 보여 줌 | 문제 2: 평가가 주인이 궁금한 곳을 비켜 가는 것을 줄임 | `src/main/java/dev/kirothon/resume/resume/ResumeService.java`(`updateMeta`), `src/main/resources/static/js/review.js` |
| 핀 분류: 평가자가 핀마다 내용·표현·형식·오탈자를 고르고, 주인은 분류별 핀 수를 봄 | 문제 2: 받은 지적 중 무엇부터 고칠지 정하기 쉬움 | `src/main/java/dev/kirothon/resume/review/Annotation.java`, `src/main/resources/static/js/review.js`, `src/main/resources/static/js/my.js`(`renderStats`) |
| 메신저·SNS 아이디 자동 가림: "카카오톡: 아이디"처럼 서비스 이름과 쌍점 뒤의 아이디를 가림 | 문제 1: 아이디만으로도 사람을 찾을 수 있음 | `src/main/java/dev/kirothon/resume/pdf/MaskRegionFinder.java`(`HANDLE`) |
| 개인정보 안내: 무엇이 가려지고 저장·삭제되는지 올리기 전에 볼 수 있는 화면 | 문제 1: 무엇이 공개되는지 몰라 올리기를 망설임 | `src/main/resources/static/privacy.html` |
| 도움이 됐어요: 주인이 고마운 평가에 표시하면 그 평가자만 알게 됨 | 문제 2: 평가자에게 돌아가는 보상이 없음 | `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`thankReview`), `src/main/resources/static/js/given.js` |
| 주민등록번호·생년월일 자동 가림: 주민번호 형식과 '생년월일' 표지가 붙은 날짜를 자동으로 가림 | 문제 1: 가려야 할 개인정보를 사람이 놓침 | `src/main/java/dev/kirothon/resume/pdf/MaskRegionFinder.java`(`IDNUM`) |
| 주소 자동 가림: '주소:' 표지가 붙은 줄을 자동으로 가림 | 문제 1: 가려야 할 개인정보를 사람이 놓침 | `src/main/java/dev/kirothon/resume/pdf/MaskRegionFinder.java`(`ADDRESS`) |
| 평가 내려받기: 버전의 총평·핀을 체크리스트 Markdown 파일로 저장(이력서 Git 저장소의 notes/에 버전과 함께 보관) | 문제 3: 메모 파일로 흩어지던 피드백을 버전 이름이 붙은 파일 하나로 | `src/main/resources/static/js/my.js`(`buildMarkdown`) |
| 이력서 삭제·내 데이터 모두 지우기(버전·가린 이미지·받은 평가·계정을 서버에서 삭제) | 문제 1: 올린 뒤에도 언제든 거둘 수 있어야 부담 없이 올림 | `src/main/java/dev/kirothon/resume/resume/ResumeService.java`(`deleteResume`, `deleteAccount`) |
| 버전별 평가 모아 보기: 핀 오버레이, 총평·총점 목록, 평균 총점 | 문제 3: 흩어진 피드백을 버전에 붙여 비교 | `src/main/java/dev/kirothon/resume/review/OwnerReviewController.java`, `src/main/resources/static/js/my.js` |

### 화면 (가상 인물 샘플 이력서로 촬영)

| 화면 | 설명 |
|---|---|
| ![마스킹 미리보기](docs/images/01-mask-preview.png) | 1. 평가받기: 이메일·전화·링크·사진이 자동으로 검게 가려지고, 이름은 지정한 단어로 가린 미리보기 |
| ![평가하기](docs/images/02-review-pins.png) | 2. 평가하기: 이미지 위에 핀 2개를 꽂고 총평·총점(1~5)을 입력. 키보드는 '핀 추가' 버튼과 X·Y 칸으로 위치를 지정 |
| ![내 이력서](docs/images/03-my-resume-pins.png) | 3. 내 이력서: 받은 핀을 페이지 위에 겹쳐 보고, 핀별 코멘트와 총평·총점을 모아 봄 |
| ![버전 점수 추이](docs/images/04-version-trend.png) | 4. 버전 점수 추이: v1 평균 2.67점(평가 3개) → v2 5.00점(평가 1개). '데모용 샘플 데이터' 버튼과 시연 평가로 만든 값이며 실제 사용자 평가가 아님 |

## 3. 사용 시나리오

1. 회원가입이나 이름 입력 없이 시작한다. 첫 화면의 '평가받기'·'평가하기' 두 버튼 중 하나를 누르면 익명 토큰이 자동 발급된다.
2. 이력서 PDF를 올리면 이메일·전화·URL·사진이 자동으로 검게 가려진 페이지 미리보기가 나온다. 이름·회사·학교를 가릴 단어로 추가하면 미리보기가 다시 만들어진다.
3. 마스킹을 확인했다고 체크하고 게시한다. 원본 PDF는 이때 서버에서 지워진다.
4. 다른 사용자가 '평가하기'에서 무작위로 받은 이력서 이미지 위를 클릭해 첨삭 핀을 남기고, 총평과 총점(1~5)을 제출한다.
5. 주인은 '내 이력서'에서 버전을 골라 페이지 위에 겹쳐진 모든 핀과 총평·총점을 본다. 이력서를 고치면 새 버전(v2)을 올려 같은 과정을 반복하고, 버전별 평균 총점을 비교한다.

## 4. 기대 효과

| 항목 | 기존 | 이 서비스 |
|---|---|---|
| 평가를 부탁할 수 있는 사람 | 지인 몇 명 | 익명 평가자에게 무작위로 배정(로컬 데모이며 실제 평가자 풀은 검증 전) |
| 공유용 사본 만들기(개인정보 지우기) | 버전마다 손으로 1회 | 0회: 업로드 1회로 자동 마스킹 + 미리보기 확인 |
| 자동으로 가려지는 개인정보 | 0개(수동) | 텍스트 추출이 되는 PDF에서 이메일·전화·URL·이미지 자동(일부 글꼴은 빠질 수 있어 게시 전 미리보기 확인 필수), 이름·회사·학교는 단어 지정. 데모 샘플 이력서 4개 모두에서 4종이 검출됨(`DemoPdfTest`) |
| 디자인 평가 | 텍스트 공유 시 불가 | 레이아웃이 보존된 페이지 이미지로 가능 |
| 버전별 피드백 위치 | 메신저·메일에 흩어짐 | 버전마다 한 화면(핀 오버레이 + 총평·평균 총점) |

**평가자가 적은 초기(콜드 스타트) 대책:** 평가하는 만큼 평가받게 한다. `REVIEW_QUEUE_MODE=fair`로 실행하면 (받은 평가 수 - 주인이 남에게 써 준 평가 수(최대 3))가 가장 작은 이력서부터 보여 준다. 평가를 적게 받은 이력서와 남을 평가해 준 사람의 이력서가 먼저 나오고, 한쪽에 평가가 몰리지 않는다. 기본값은 순수 무작위(`uniform`)이며, 실제 평가자 풀에서 효과는 아직 검증하지 않았다. 코드: `src/main/java/dev/kirothon/resume/review/ReviewService.java`(`fairFront`), 테스트: `FairQueueApiTest`.

## 5. 차별점

- **레이아웃을 지키는 익명화:** 텍스트만 뽑아 공유하는 대신 페이지를 이미지로 렌더링한 뒤 검은 박스를 칠한다. 디자인은 평가받고, 텍스트 레이어가 없어 복사로도 개인정보가 새지 않는다. 게시 전에 서버가 마스킹 영역 픽셀이 실제로 검은지 다시 검사한다.
- **위치를 짚는 첨삭:** "전반적으로 좋네요" 대신 이력서의 특정 위치에 핀을 꽂아 코멘트한다. 핀은 페이지 크기에 대한 비율 좌표로 저장해 화면 크기가 달라도 같은 자리에 보인다.
- **버전 단위 평가 이력:** 평가가 버전에 묶여 쌓인다. Git 태그로 버전만 관리하던 방식에 "버전별 피드백"을 더한다.
- **가입 없는 익명:** 브라우저에 저장된 익명 토큰만 쓴다. 평가자 정보는 주인에게, 주인 정보는 평가자에게 보이지 않는다.

---

## 6. 설치와 실행

요구 사항: JDK 21 (Gradle Wrapper 포함, 별도 설치 불필요). 외부 API·AI 키 없이 동작한다.

```bash
# 1. 빌드와 테스트
./gradlew test bootJar

# 2. 실행 (127.0.0.1:18080)
SERVER_ADDRESS=127.0.0.1 SERVER_PORT=18080 java -jar build/libs/app.jar
# 브라우저에서 http://127.0.0.1:18080

# (선택) 샘플 데이터 버튼을 켜려면 demo 프로필로 실행
SPRING_PROFILES_ACTIVE=demo SERVER_ADDRESS=127.0.0.1 SERVER_PORT=18080 java -jar build/libs/app.jar

# (선택) Docker 로컬 배포: 한글 글꼴 포함 이미지
docker compose -p kirothon up -d --build
```
- 데이터는 `DATA_DIR`(기본 `./data`)의 H2 파일 DB에 저장된다. Docker 사용법은 [`DEPLOY.md`](DEPLOY.md).

설정값(환경 변수, 모두 선택):

| 변수 | 기본값 | 뜻 |
|---|---|---|
| `DATA_DIR` | `./data` | H2 파일 DB를 두는 폴더 |
| `REVIEW_QUEUE_MODE` | `uniform` | 평가 대상 고르는 방식. `fair`면 평가를 적게 받은 이력서와 남을 평가해 준 사람의 이력서가 먼저 나온다 |
| `REVIEW_MAX_PER_HOUR` | `30` | 한 익명 사용자가 한 시간에 남길 수 있는 평가 수 |
| `SIGNUP_MAX_PER_HOUR` | `120` | 한 접속 주소에서 한 시간에 만들 수 있는 익명 계정 수 |
| `RECOVERY_MAX_FAILURES_PER_HOUR` | `30` | 한 접속 주소에서 한 시간에 틀릴 수 있는 복구 코드 횟수 |
| `PRIVACY_FLAG_MAX_PER_HOUR` | `3` | 한 사용자가 한 시간에 보낼 수 있는 개인정보 보임 알림 수 |
| `PRIVACY_FLAG_MAX_PER_ADDRESS_PER_HOUR` | `10` | 한 접속 주소에서 한 시간에 보낼 수 있는 개인정보 보임 알림 수 |
| `UPLOAD_MAX_PER_HOUR` | `20` | 한 사용자가 한 시간에 올릴 수 있는 PDF 수 |
| `UPLOAD_MAX_PER_ADDRESS_PER_HOUR` | `60` | 한 접속 주소에서 한 시간에 올릴 수 있는 PDF 수 |
| `EMPTY_ACCOUNT_MAX_AGE_DAYS` | `30` | 이력서도 남긴 평가도 없는 익명 계정을 지우기까지의 날수 |
| `TRUSTED_PROXIES` | 같은 기기(127.0.0.1, ::1) | `X-Forwarded-*` 헤더를 믿을 프록시 주소(정규식). 프록시는 클라이언트가 보낸 `X-Forwarded-For`를 덮어써야 한다 |

푸시·PR마다 GitHub Actions(`.github/workflows/ci.yml`)가 위 테스트와 브라우저 테스트 7개(Playwright, 접근성 자동 점검 axe 포함)를 돌린다.
- 데모용 가상 인물 이력서 PDF: `src/main/resources/demo/`.

## 7. 테스트

```bash
./gradlew test          # 테스트 285개: JUnit 단위·HTTP 통합 테스트 (PDF 추출, 마스킹 영역, 렌더링 픽셀, 업로드·게시, 평가 API, 접근 경계, 동시성)
python3 -B -m unittest discover -s tests   # 개발 도구(scripts/) 테스트
```

## 기술 스택과 Kiro 활용

- Java 21, Spring Boot 4.1.2, Gradle 8.14.3(Wrapper SHA-256 고정), Apache PDFBox 3.0.7, H2, 정적 HTML/JS(외부 CDN 없음, CSP 적용)
- Kiro 활용 내역: [`BUILD_REPORT.md`](BUILD_REPORT.md) / 명세·규칙·에이전트·워크플로: [`.kiro/`](.kiro/) / 실행 기록: [`KIRO-USAGE.md`](KIRO-USAGE.md)

---

## 팀

- **팀 번호:** team-011
- **팀명:** 취업하자

| 이름 | 역할 |
|---|---|
| 신지섭 | 기획, 설계, 개발, Kiro 에이전트 운영(개인 참가) |
