package dev.kirothon.resume.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kirothon.resume.pdf.PdfTypes.Box;
import dev.kirothon.resume.pdf.PdfTypes.ImageBox;
import dev.kirothon.resume.pdf.PdfTypes.LineText;
import dev.kirothon.resume.pdf.PdfTypes.MaskPlan;
import dev.kirothon.resume.pdf.PdfTypes.MaskRegion;
import dev.kirothon.resume.pdf.PdfTypes.RegionType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MaskRegionFinderTest {

    private static final float W = 10f;
    private static final float H = 12f;

    private final MaskRegionFinder finder = new MaskRegionFinder();

    /** 글자마다 폭 10pt 상자. 공백은 null (스트리퍼가 넣은 공백). */
    private static LineText line(int page, float y, String text) {
        List<Box> boxes = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            boxes.add(text.charAt(i) == ' ' ? null : new Box(i * W, y, W, H));
        }
        return new LineText(page, text, boxes);
    }

    private static LineText line(String text) {
        return line(1, 100f, text);
    }

    private MaskPlan find(String text, String... terms) {
        return finder.find(List.of(line(text)), List.of(), List.of(terms));
    }

    private static int count(MaskPlan plan, RegionType type) {
        return plan.counts().get(type);
    }

    // --- 이메일 / URL ---

    @ParameterizedTest
    @ValueSource(strings = {"hong.gildong+x@naver.com", "a_b@sub.example.co.kr"})
    void email_3_1(String email) {
        MaskPlan plan = find("연락 " + email + " 입니다");
        assertThat(plan.regions()).hasSize(1);
        MaskRegion r = plan.regions().get(0);
        assertThat(r.type()).isEqualTo(RegionType.EMAIL);
        int start = 3;
        assertThat(r.box().x()).isEqualTo(start * W - 1);
        assertThat(r.box().width()).isEqualTo(email.length() * W + 2);
        assertThat(r.box().y()).isEqualTo(99f);
        assertThat(r.box().height()).isEqualTo(H + 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://github.com/hong", "http://a.b/c?d=1", "www.example.com", "github.com/hong/repo",
            "blog.naver.co.kr/hong"})
    void url_3_1(String url) {
        MaskPlan plan = find("링크 " + url);
        assertThat(count(plan, RegionType.URL)).isEqualTo(1);
        assertThat(plan.regions()).hasSize(1);
        assertThat(plan.regions().get(0).box().width()).isEqualTo(url.length() * W + 2);
    }

    @Test
    void url_trailingPunctuationNotMasked() {
        MaskPlan plan = find("see https://x.com/a.");
        assertThat(plan.regions().get(0).box().width()).isEqualTo("https://x.com/a".length() * W + 2);
    }

    @Test
    void bareDomainWithoutPathIsNotUrl() {
        assertThat(find("Spring.io 와 Node.js 사용").regions()).isEmpty();
    }

    @Test
    void emailNotDuplicatedAsUrl() {
        MaskPlan plan = find("a@b.com www.b.com/x");
        assertThat(count(plan, RegionType.EMAIL)).isEqualTo(1);
        assertThat(count(plan, RegionType.URL)).isEqualTo(1);
    }

    // --- 전화 ---

    @ParameterizedTest
    @ValueSource(strings = {
            "010-1234-5678", "010.1234.5678", "010 1234 5678", "01012345678", "011-123-4567",
            "02-123-4567", "02 1234 5678", "031-123-4567", "031.123.4567",
            "(02) 123-4567", "+82-10-1234-5678", "+82 10 1234 5678", "+82 (0)10-1234-5678", "+82-2-123-4567",
            // 실제 이력서에서 놓친 형식(2026-11-14): 국가번호를 괄호로 감싼 표기
            "(+82) 10-1234-5678", "(+82)10-1234-5678"})
    void phone_3_1(String phone) {
        MaskPlan plan = find("전화 " + phone + " 끝");
        assertThat(count(plan, RegionType.PHONE)).as(phone).isEqualTo(1);
        assertThat(plan.regions()).hasSize(1);
        assertThat(plan.regions().get(0).box().width()).isEqualTo(phone.length() * W + 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2024-01-01", "2024.01.01", "2020-2024", "2020.03 - 2024.02", "20190101", "2019010123",
            "학번 20240101", "01-01-2024", "1234-5678", "123-4567-8901", "점수 100-200-3000",
            "v1.2.3", "2024-12-31 ~ 2025-01-31"})
    void notPhone_falsePositives(String text) {
        assertThat(find(text).regions()).as(text).isEmpty();
    }

    @Test
    void phoneInsideLongerDigitRunIsNotMatched() {
        assertThat(find("9010-1234-5678").regions()).isEmpty();
        assertThat(find("010-1234-56789").regions()).isEmpty();
    }

    @Test
    void containsContactPattern_2_12() {
        assertThat(finder.containsContactPattern("백엔드 a@b.com")).isTrue();
        assertThat(finder.containsContactPattern("010-1234-5678")).isTrue();
        assertThat(finder.containsContactPattern("https://x.com")).isTrue();
        assertThat(finder.containsContactPattern("www.x.com")).isTrue();
        assertThat(finder.containsContactPattern("백엔드 개발자 (2024-01-01)")).isFalse();
        assertThat(finder.containsContactPattern("프론트엔드")).isFalse();
        assertThat(finder.containsContactPattern("")).isFalse();
        assertThat(finder.containsContactPattern(null)).isFalse();
    }

    // --- 가릴 단어 ---

    @Test
    void term_caseInsensitive_3_3() {
        MaskPlan plan = find("Name: HONG Gildong", "hong");
        assertThat(plan.regions()).hasSize(1);
        assertThat(plan.regions().get(0).type()).isEqualTo(RegionType.TERM);
        assertThat(plan.regions().get(0).box().x()).isEqualTo(6 * W - 1);
        assertThat(plan.regions().get(0).box().width()).isEqualTo(4 * W + 2);
    }

    @Test
    void term_spacesBetweenLetters_nullBoxesSkipped() {
        // "홍 길 동": 공백 null 상자는 합집합에서 제외, 영역은 홍~동 글자 상자 합
        MaskPlan plan = find("홍 길 동 입니다", "홍길동");
        assertThat(plan.regions()).hasSize(1);
        Box b = plan.regions().get(0).box();
        assertThat(b.x()).isEqualTo(-1f);
        assertThat(b.width()).isEqualTo(5 * W + 2);
    }

    @Test
    void term_termItselfContainingSpacesMatchesCompact() {
        assertThat(find("홍길동", "홍 길동").regions()).hasSize(1);
    }

    @Test
    void term_longerFirstThenContainedIsNotDuplicated() {
        MaskPlan plan = find("홍길동 입니다", "홍길", "홍길동");
        assertThat(plan.regions()).hasSize(1);
        assertThat(plan.regions().get(0).box().width()).isEqualTo(3 * W + 2);
        assertThat(plan.unmatchedTerms()).isEmpty();
        assertThat(count(plan, RegionType.TERM)).isEqualTo(1);
    }

    @Test
    void term_multipleOccurrencesAcrossLines() {
        MaskPlan plan = finder.find(
                List.of(line(1, 10f, "ACME 근무"), line(2, 10f, "acme 인턴 Acme")), List.of(), List.of("Acme"));
        assertThat(plan.regions()).hasSize(3);
        assertThat(count(plan, RegionType.TERM)).isEqualTo(3);
    }

    @Test
    void term_overlappingPartially_bothKept() {
        MaskPlan plan = find("abcdef", "abcd", "cdef");
        assertThat(count(plan, RegionType.TERM)).isEqualTo(2);
    }

    @Test
    void term_regexMetaCharsAreLiteral() {
        MaskPlan plan = find("C++ and a.b", "c++", "a.b");
        assertThat(count(plan, RegionType.TERM)).isEqualTo(2);
        assertThat(find("axb", "a.b").regions()).isEmpty();
    }

    @Test
    void term_noMatch_3_7() {
        MaskPlan plan = find("아무 내용", "없는단어", "내용");
        assertThat(plan.unmatchedTerms()).containsExactly("없는단어");
        assertThat(count(plan, RegionType.TERM)).isEqualTo(1);
    }

    @Test
    void term_blankAndNullIgnored() {
        MaskPlan plan = finder.find(List.of(line("abc")), List.of(), Arrays.asList(" ", "", null));
        assertThat(plan.regions()).isEmpty();
        assertThat(plan.unmatchedTerms()).isEmpty();
    }

    @Test
    void term_insideEmail_bothRegionsKept() {
        MaskPlan plan = find("hong@x.com", "hong");
        // 단어 영역이 이메일 전체를 덮지 않으므로 이메일 영역은 따로 유지된다.
        assertThat(count(plan, RegionType.TERM)).isEqualTo(1);
        assertThat(count(plan, RegionType.EMAIL)).isEqualTo(1);
    }

    @Test
    void sameEmailTwice_twoRegions() {
        MaskPlan plan = find("a@b.com a@b.com");
        assertThat(count(plan, RegionType.EMAIL)).isEqualTo(2);
    }

    // --- 일치 없음 / 이미지 / counts ---

    @Test
    void noMatch_empty() {
        MaskPlan plan = find("아무 개인정보 없는 문장");
        assertThat(plan.regions()).isEmpty();
        assertThat(plan.unmatchedTerms()).isEmpty();
        assertThat(plan.counts().values()).allMatch(v -> v == 0);
    }

    @Test
    void images_3_2() {
        Box box = new Box(50, 60, 100, 120);
        MaskPlan plan = finder.find(List.of(line("본문")), List.of(new ImageBox(2, box), new ImageBox(1, box)), List.of());
        assertThat(plan.regions()).containsExactly(
                new MaskRegion(2, RegionType.IMAGE, box), new MaskRegion(1, RegionType.IMAGE, box));
        assertThat(count(plan, RegionType.IMAGE)).isEqualTo(2);
    }

    @Test
    void counts_perType() {
        MaskPlan plan = finder.find(
                List.of(line("홍길동"), line(1, 120f, "a@b.com 010-1234-5678 www.x.com"), line(1, 140f, "Acme Acme")),
                List.of(new ImageBox(1, new Box(0, 0, 10, 10))),
                List.of("홍길동", "Acme"));
        assertThat(count(plan, RegionType.TERM)).isEqualTo(3);
        assertThat(count(plan, RegionType.EMAIL)).isEqualTo(1);
        assertThat(count(plan, RegionType.PHONE)).isEqualTo(1);
        assertThat(count(plan, RegionType.URL)).isEqualTo(1);
        assertThat(count(plan, RegionType.IMAGE)).isEqualTo(1);
        assertThat(count(plan, RegionType.MANUAL)).isZero();
        assertThat(plan.regions()).hasSize(7);
    }

    @Test
    void regionStaysOnItsPage() {
        MaskPlan plan = finder.find(List.of(line(3, 10f, "a@b.com")), List.of(), List.of());
        assertThat(plan.regions().get(0).page()).isEqualTo(3);
    }

    // --- 이름 후보 ---

    @Test
    void nameCandidate_firstNonBlankLineUncovered_3_8() {
        MaskPlan plan = finder.find(List.of(line(" "), line(1, 20f, "홍길동"), line(1, 40f, "백엔드")), List.of(), List.of());
        assertThat(plan.nameCandidate()).isEqualTo("홍길동");
    }

    @Test
    void nameCandidate_nullWhenFirstLineFullyCovered() {
        MaskPlan plan = finder.find(List.of(line("홍길동"), line(1, 40f, "백엔드")), List.of(), List.of("홍길동"));
        assertThat(plan.nameCandidate()).isNull();
    }

    @Test
    void nameCandidate_partiallyCoveredLineIsCandidateWithoutMaskedText() {
        // 실제 이력서에서 발견(2026-11-14): 후보 문구에 이미 가린 이메일이 그대로 드러났다.
        MaskPlan plan = find("홍길동 a@b.com");
        assertThat(plan.nameCandidate()).isEqualTo("홍길동");
        assertThat(find("홍길동 a@b.com 백엔드").nameCandidate()).isEqualTo("홍길동 백엔드");
    }

    @Test
    void nameCandidate_coveredByImage() {
        MaskPlan plan = finder.find(List.of(line("홍길동")), List.of(new ImageBox(1, new Box(0, 90, 100, 40))), List.of());
        assertThat(plan.nameCandidate()).isNull();
    }

    @Test
    void nameCandidate_truncatedTo30() {
        MaskPlan plan = find("가".repeat(45));
        assertThat(plan.nameCandidate()).isEqualTo("가".repeat(30));
    }

    @Test
    void nameCandidate_noLines() {
        MaskPlan plan = finder.find(List.of(), List.of(), List.of());
        assertThat(plan.nameCandidate()).isNull();
        assertThat(plan.regions()).isEmpty();
    }

    // --- 주민등록번호·생년월일 (요구사항 28) ---

    @ParameterizedTest
    @ValueSource(strings = {"950312-1234567", "9503121234567", "950312 - 2******", "010203-4XXXXXX",
        "생년월일: 1995.03.12", "생년월일 1995년 3월 12일", "출생 95.03.12", "DOB: 1995-03-12",
        "Date of Birth 1995/3/12", "생일 950312", "950312\u20131234567", "950312\u22121234567", "950312-*******",
        "생년월일(양력): 1995.03.12", "출생년도: 1995", "1995년생", "생년월일: 1995.03", "Date of Birth: Mar 12, 1995",
        "D.O.B. 1995-03-12", "DOB 03/12/1995"})
    void idnum_28_1(String text) {
        MaskPlan plan = find("인적 " + text + " 끝");
        assertThat(count(plan, RegionType.IDNUM)).isEqualTo(1);
        assertThat(count(plan, RegionType.PHONE)).isZero();
        MaskRegion r = plan.regions().get(0);
        assertThat(r.box().x()).isEqualTo(3 * W - 1);
        assertThat(r.box().width()).isEqualTo(text.length() * W + 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2019.03 ~ 2021.12 백엔드 개발", "2021년 3월 12일 입사", "매출 9503121234567890원",
        "951312-1234567", "950312-9234567", "주문 950312-12345678", "버전 1995.03.12 배포"})
    void idnum_28_2_notMatched(String text) {
        assertThat(count(find(text), RegionType.IDNUM)).isZero();
    }

    // --- 주소 (요구사항 29) ---

    @ParameterizedTest
    @ValueSource(strings = {"주소: 서울특별시 강남구 테헤란로 123, 45동 678호", "현주소 : 경기도 성남시 분당구",
        "거주지：부산 해운대구", "Address: 123 Main St, Seoul", "Home Address: Seoul", "집주소: 서울 마포구", "자택 주소: 서울 마포구",
        "도로명주소: 서울 마포구 월드컵로 1", "주소지: 인천 연수구", "실거주지: 대전 유성구", "Mailing Address: Seoul"})
    void address_29_1(String text) {
        MaskPlan plan = find(text + "  ");
        assertThat(count(plan, RegionType.ADDRESS)).isEqualTo(1);
        MaskRegion r = plan.regions().get(0);
        assertThat(r.box().x()).isEqualTo(-1f);
        assertThat(r.box().width()).isEqualTo(text.length() * W + 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"이메일 주소: hong@example.com", "홈페이지 주소: example.com/me", "주소 체계를 개편한 프로젝트",
        "IP 주소 관리 도구: 사내 배포", "배송지주소: 검증 로직 개발", "Email address: a@b.co", "주소:", "서버 주소: 10.0.0.1 대역 설계", "API 주소: /v1/users 설계",
        "IP 주소: 고정 할당 자동화", "회사 주소: 서울 강남구", "Mail Address: a@b.co", "IP Address: 10.0.0.1"})
    void address_29_2_notMatched(String text) {
        assertThat(count(find(text), RegionType.ADDRESS)).isZero();
    }

    @Test
    void address_29_5_continuationAndLabelOnlyLinesAreMasked() {
        // 쉼표로 끝나 다음 줄로 이어지는 주소
        MaskPlan wrapped = finder.find(List.of(line(1, 100f, "주소: 서울특별시 강남구 테헤란로 123,"),
                line(1, 120f, "101동 1203호"), line(1, 140f, "경력 사항")), List.of(), List.of());
        assertThat(count(wrapped, RegionType.ADDRESS)).isEqualTo(2);
        assertThat(wrapped.regions().get(1).box().y()).isEqualTo(119f);
        assertThat(wrapped.regions().get(1).box().width()).isEqualTo("101동 1203호".length() * W + 2);

        // 표지만 있는 줄: 다음 줄이 값이다.
        MaskPlan split = finder.find(List.of(line(1, 100f, "주소:"), line(1, 120f, "부산 해운대구 우동"),
                line(1, 140f, "경력 사항")), List.of(), List.of());
        assertThat(count(split, RegionType.ADDRESS)).isEqualTo(1);
        assertThat(split.regions().get(0).box().y()).isEqualTo(119f);

        // 다음 쪽으로는 넘어가지 않는다. 쉼표 없이 끝난 주소는 한 줄만 가린다.
        MaskPlan nextPage = finder.find(List.of(line(1, 700f, "주소:"), line(2, 50f, "경력 사항")), List.of(), List.of());
        assertThat(count(nextPage, RegionType.ADDRESS)).isZero();
        MaskPlan single = finder.find(List.of(line(1, 100f, "주소: 서울 마포구"), line(1, 120f, "경력 사항")),
                List.of(), List.of());
        assertThat(count(single, RegionType.ADDRESS)).isEqualTo(1);
    }

    @Test
    void containsContactPattern_alsoCatchesResidentNumbersAndLabeledBirthDates() {
        assertThat(finder.containsContactPattern("백엔드 950312-1234567")).isTrue();
        assertThat(finder.containsContactPattern("백엔드 (1995년생)")).isTrue();
        assertThat(finder.containsContactPattern("백엔드 개발자 3년차")).isFalse();
        assertThat(finder.containsContactPattern("2024 신입 공채 백엔드")).isFalse();
    }

    @Test
    void messengerAndSnsHandlesWithALabelAndColonAreMasked() {
        for (String text : new String[] {"카카오톡: gildong_92", "카톡 ID : hong.gd", "KakaoTalk ID: honggd", "Telegram: @hong_gd",
            "인스타그램：hong.gildong", "Kakao ID: abc123", "LINE ID: hong-gd", "Discord: hong#1234", "연락처 | 텔레그램: honggd | 서울"}) {
            assertThat(count(find(text), RegionType.HANDLE)).as(text).isEqualTo(1);
        }
        // 쌍점이 없거나 서비스 이름이 경력·기술 설명에 쓰인 문장은 건드리지 않는다.
        for (String text : new String[] {"Discord 봇 개발 및 Telegram API 연동", "Kakao: Backend Engineer", "생산 라인: A2 공정 개선",
            "카카오톡 채널 운영 경험", "Instagram 광고 성과 분석: 전환율 12% 개선"}) {
            assertThat(count(find(text), RegionType.HANDLE)).as(text).isZero();
        }
    }
}
