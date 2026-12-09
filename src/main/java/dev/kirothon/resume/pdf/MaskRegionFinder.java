package dev.kirothon.resume.pdf;

import dev.kirothon.resume.pdf.PdfTypes.Box;
import dev.kirothon.resume.pdf.PdfTypes.ImageBox;
import dev.kirothon.resume.pdf.PdfTypes.LineText;
import dev.kirothon.resume.pdf.PdfTypes.MaskPlan;
import dev.kirothon.resume.pdf.PdfTypes.MaskRegion;
import dev.kirothon.resume.pdf.PdfTypes.RegionType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 줄 텍스트와 이미지 상자에서 마스킹 영역을 계산하는 상태 없는 순수 함수 (요구사항 3). */
@Component
public class MaskRegionFinder {

    static final float MARGIN = 1f;
    static final int NAME_CANDIDATE_MAX = 30;

    private static final String URL_CHARS = "[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]";

    static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)+");

    static final Pattern URL = Pattern.compile(
            "(?:https?://|www\\.)" + URL_CHARS + "+"
                    + "|(?<![\\w@.\\-])(?:[A-Za-z0-9\\-]+\\.)+(?:co\\.kr|com|net|org|io|dev|me|kr)/"
                    + URL_CHARS + "*",
            Pattern.CASE_INSENSITIVE);

    private static final String SEP = "[-. ]";
    private static final String PHONE_BODY = "\\d{3,4}" + SEP + "?\\d{4}";

    static final Pattern PHONE = Pattern.compile(
            "(?<![\\d+])(?:"
                    // +82 (국가번호), 괄호 표기 (+82) 허용, 선택적 (0)
                    + "\\(?\\+82\\)?" + SEP + "?(?:\\(0\\))?" + "(?:1[016789]|\\d{1,2})" + SEP + "?" + PHONE_BODY
                    // 휴대폰: 구분자 선택
                    + "|01[016789]" + SEP + "?" + PHONE_BODY
                    // 지역번호: 구분자 필수 (날짜·학번 오탐 방지)
                    + "|0\\d{1,2}" + SEP + "\\d{3,4}" + SEP + "\\d{4}"
                    // (02) 123-4567
                    + "|\\(0\\d{1,2}\\) ?\\d{3,4}" + SEP + "\\d{4}"
                    + ")(?!\\d)");

    private static final String YMD = "(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])";
    /** 하이픈과 그 비슷한 글자(en dash, 빼기 기호, 전각 하이픈 등). */
    private static final String DASH = "[-\\u2010-\\u2015\\u2212\\uFF0D]";
    private static final String DSEP = "\\s*[.\\-/]\\s*";

    /**
     * 주민등록번호·외국인등록번호(뒷자리가 *나 X로 가려진 표기 포함)와, '생년월일' 같은 표지가 붙은 날짜(요구사항 28).
     * 표지 없는 날짜는 경력 기간일 수 있어 건드리지 않는다.
     */
    static final Pattern IDNUM = Pattern.compile(
            "(?<!\\d)\\d{2}" + YMD + " ?" + DASH + " ?[1-8*Xx][\\d*Xx]{6}(?![\\d*Xx])"
                    + "|(?<!\\d)\\d{2}" + YMD + "[1-8]\\d{6}(?!\\d)"
                    + "|(?<!\\d)(?:19|20)\\d{2}\\s?년생"
                    + "|(?:생년월일|생일|출생(?:일|년도|연도)?|Date of Birth|Birth(?:day|date)?|D\\.?O\\.?B\\.?)"
                    + "(?:\\s*\\([^)]{0,10}\\))?\\s*[:：]?\\s*"
                    + "(?:(?:19|20)\\d{2}\\s*[.\\-/년]\\s*\\d{1,2}(?:\\s*[.\\-/월]\\s*\\d{1,2}\\s*일?|\\s*월)?"
                    + "|\\d{1,2}" + DSEP + "\\d{1,2}" + DSEP + "(?:19|20)\\d{2}"
                    + "|[A-Za-z]{3,9}\\.?\\s+\\d{1,2},?\\s+(?:19|20)\\d{2}"
                    + "|\\d{2}" + DSEP + "\\d{1,2}" + DSEP + "\\d{1,2}"
                    + "|\\d{2}" + YMD + "(?!\\d)"
                    + "|(?:19|20)\\d{2}\\s?년?)",
            Pattern.CASE_INSENSITIVE);

    private static final String ADDRESS_LABEL =
            // 집 주소가 아닌 것을 가리키는 표지는 뺀다.
            "(?<!메일 )(?<!홈페이지 )(?<!웹사이트 )(?<!블로그 )(?<!서버 )(?<!회사 )(?<!사무실 )(?<!저장소 )(?<!링크 )"
                    + "(?<!mail )(?<!web )(?<!IP )(?<!API )(?<!URL )(?<!server )(?<!company )(?<!office )"
                    + "(?<![A-Za-z가-힣])"
                    + "(?:(?:(?:집|자택|현재|현|실|도로명|지번)\\s?)?주소지?|실?거주지"
                    + "|(?:(?:Home|Current|Mailing|Residential) )?Address)\\s*[:：]";

    /**
     * '주소:' 같은 표지와 그 줄의 나머지(요구사항 29). 쌍점이 있을 때만 잡고, '이메일 주소'·'서버 주소'처럼
     * 다른 것을 가리키는 표지는 건드리지 않는다. 줄 끝 공백은 뺀다.
     */
    static final Pattern ADDRESS = Pattern.compile(ADDRESS_LABEL + "\\s*\\S(?:.*\\S)?", Pattern.CASE_INSENSITIVE);

    /**
     * 메신저·SNS 아이디(요구사항 40): '카카오톡: abc123'처럼 서비스 이름과 쌍점 뒤에 오는 아이디. 쌍점이 있을 때만
     * 잡아서 "Discord 봇 개발" 같은 경력 문장은 건드리지 않는다. 표지와 아이디를 함께 가린다.
     */
    static final Pattern HANDLE = Pattern.compile(
            "(?<![A-Za-z가-힣])(?:(?:카카오톡|카톡|KakaoTalk|텔레그램|Telegram|인스타그램|인스타|Instagram|트위터|Twitter"
                    + "|디스코드|Discord|페이스북|Facebook|스카이프|Skype|위챗|WeChat)(?:\\s?(?:ID|아이디))?"
                    + "|(?:Kakao|LINE|라인)\\s?(?:ID|아이디))\\s*[:：]\\s*@?[A-Za-z0-9][A-Za-z0-9._\\-#]{1,39}",
            Pattern.CASE_INSENSITIVE);

    /** 표지만 있고 값이 다음 줄에 있는 경우. */
    static final Pattern ADDRESS_LABEL_ONLY = Pattern.compile(ADDRESS_LABEL + "\\s*$", Pattern.CASE_INSENSITIVE);

    private static final Pattern WHOLE_LINE = Pattern.compile("\\S(?:.*\\S)?");

    /** 지원 직무 검사(요구사항 2.12): 이메일·URL·전화·주민번호(생년월일) 패턴이 하나라도 있으면 true. */
    public boolean containsContactPattern(String text) {
        if (text == null) {
            return false;
        }
        String n = normalizeForCheck(text);
        return EMAIL.matcher(n).find() || URL.matcher(n).find() || PHONE.matcher(n).find()
                || IDNUM.matcher(n).find() || HANDLE.matcher(n).find();
    }

    private static final Pattern LINK = Pattern.compile(
            "https?://|www\\.|(?<![\\w.])(?:t\\.me|wa\\.me|open\\.kakao\\.com|pf\\.kakao\\.com|bit\\.ly|linktr\\.ee|discord\\.gg)/", Pattern.CASE_INSENSITIVE);

    /** 평가 글용 이메일: 끝이 글자인 도메인만 본다("react@18.2.0" 같은 버전 표기는 이메일이 아니다). */
    private static final Pattern MAIL_STRICT = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@(?!\\d+\\.\\d)[A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)*\\.[A-Za-z]{2,}");

    /** 평가 글용 전화번호 구분자: 공백·기호가 몇 개 끼어도 본다("010 - 1234 - 5678", "010)1234~5678"). */
    private static final String LOOSE_SEP = "[\\s\\-./_~,()]{0,3}";

    /** 평가 글용 전화번호: 휴대폰과 +국가번호만 본다. 지역번호 꼴은 "05.2019-2021" 같은 기간 표기와 겹쳐서 보지 않는다. */
    private static final Pattern MOBILE = Pattern.compile(
            "(?<!\\d)(?:\\+82[\\s\\-.(]{0,3}0?\\)?[\\s\\-.]{0,2}1[016789]|01[016789])"
                    + LOOSE_SEP + "\\d{3,4}" + LOOSE_SEP + "\\d{4}(?!\\d)"
                    + "|\\+\\d{1,3}[-. ]\\d{2,4}[-. ]\\d{3,4}[-. ]\\d{3,4}(?!\\d)");

    /** 전각 문자·호환 문자를 보통 글자로 바꾸고 보이지 않는 서식 문자와 결합 기호를 뺀다(패턴 우회 방지). */
    public static String normalizeForCheck(String text) {
        String n = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(n.length());
        n.codePoints().filter(c -> {
            int t = Character.getType(c);
            return t != Character.FORMAT && t != Character.NON_SPACING_MARK && t != Character.ENCLOSING_MARK;
        }).forEach(sb::appendCodePoint);
        return sb.toString();
    }

    /** 한 줄 글에 넣을 수 없는 문자(제어·서식 문자, 줄·문단 구분자)가 있으면 true. */
    public static boolean hasHiddenOrLineBreak(String text) {
        return text.codePoints().anyMatch(c -> {
            if (c == 0x200D) {
                // 이모지를 잇는 ZWJ는 허용한다(검사할 때는 normalizeForCheck가 빼고 본다).
                return false;
            }
            int t = Character.getType(c);
            return t == Character.CONTROL || t == Character.FORMAT || t == Character.LINE_SEPARATOR
                    || t == Character.PARAGRAPH_SEPARATOR;
        });
    }

    /**
     * 평가 글 검사(요구사항 36): 연락을 주고받을 수 있는 값(이메일, 휴대폰 번호, http·www·메신저 링크)이 있으면 true.
     * "github.com/아이디를 넣으세요" 같은 조언은 막지 않도록 도메인만 있는 표기는 보지 않는다.
     */
    public static boolean containsDirectContact(String text) {
        if (text == null) {
            return false;
        }
        String n = normalizeForCheck(text);
        return MAIL_STRICT.matcher(n).find() || MOBILE.matcher(n).find() || LINK.matcher(n).find()
                || HANDLE.matcher(n).find();
    }

    public MaskPlan find(List<LineText> lines, List<ImageBox> images, List<String> terms) {
        List<MaskRegion> regions = new ArrayList<>();

        // 1. 가릴 단어: 긴 단어 우선
        Set<String> cleaned = new LinkedHashSet<>();
        if (terms != null) {
            for (String t : terms) {
                String s = t == null ? "" : t.replaceAll("\\s+", "");
                if (!s.isEmpty()) {
                    cleaned.add(s);
                }
            }
        }
        List<String> byLength = new ArrayList<>(cleaned);
        byLength.sort(Comparator.comparingInt(String::length).reversed());
        Set<String> matchedTerms = new LinkedHashSet<>();
        for (String term : byLength) {
            Pattern p = termPattern(term);
            for (LineText line : lines) {
                if (scan(line, p, RegionType.TERM, regions)) {
                    matchedTerms.add(term);
                }
            }
        }
        List<String> unmatched = new ArrayList<>();
        if (terms != null) {
            for (String t : terms) {
                String s = t == null ? "" : t.replaceAll("\\s+", "");
                if (!s.isEmpty() && !matchedTerms.contains(s) && !unmatched.contains(t)) {
                    unmatched.add(t);
                }
            }
        }

        // 2. 주민등록번호·생년월일(전화 패턴보다 먼저 잡아 종류가 바르게 세어지게 한다) -> 이메일 -> URL -> 전화
        for (LineText line : lines) {
            scan(line, IDNUM, RegionType.IDNUM, regions);
        }
        for (LineText line : lines) {
            scan(line, EMAIL, RegionType.EMAIL, regions);
        }
        for (LineText line : lines) {
            scan(line, URL, RegionType.URL, regions);
        }
        for (LineText line : lines) {
            scan(line, PHONE, RegionType.PHONE, regions);
        }

        for (LineText line : lines) {
            scan(line, HANDLE, RegionType.HANDLE, regions);
        }

        // 주소: 값이 쉼표로 끝나 다음 줄로 이어지거나 표지만 있는 줄이면, 같은 쪽의 다음 줄도 통째로 가린다.
        for (int i = 0; i < lines.size(); i++) {
            LineText line = lines.get(i);
            boolean labelOnly = ADDRESS_LABEL_ONLY.matcher(line.text()).find();
            boolean hit = scan(line, ADDRESS, RegionType.ADDRESS, regions);
            boolean wraps = hit && line.text().stripTrailing().endsWith(",");
            if ((labelOnly || wraps) && i + 1 < lines.size() && lines.get(i + 1).page() == line.page()) {
                scan(lines.get(i + 1), WHOLE_LINE, RegionType.ADDRESS, regions);
            }
        }

        // 3. 이미지
        if (images != null) {
            for (ImageBox img : images) {
                regions.add(new MaskRegion(img.page(), RegionType.IMAGE, img.box()));
            }
        }

        Map<RegionType, Integer> counts = new EnumMap<>(RegionType.class);
        for (RegionType type : RegionType.values()) {
            counts.put(type, 0);
        }
        for (MaskRegion r : regions) {
            counts.merge(r.type(), 1, Integer::sum);
        }

        return new MaskPlan(List.copyOf(regions), counts, unmatched, nameCandidate(lines, regions));
    }

    private static Pattern termPattern(String term) {
        StringBuilder sb = new StringBuilder();
        term.codePoints().forEach(cp -> {
            if (sb.length() > 0) {
                sb.append("\\s*");
            }
            sb.append(Pattern.quote(new String(Character.toChars(cp))));
        });
        return Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** 줄에서 일치를 찾아 영역을 추가한다. 일치가 하나라도 있으면 true(중복 영역이라도). */
    private static boolean scan(LineText line, Pattern pattern, RegionType type, List<MaskRegion> regions) {
        Matcher m = pattern.matcher(line.text());
        boolean found = false;
        while (m.find()) {
            int start = m.start();
            int end = trimEnd(line.text(), m.end(), type);
            if (end <= start) {
                continue;
            }
            found = true;
            Box union = null;
            for (int i = start; i < end; i++) {
                Box b = line.charBoxes().get(i);
                if (b != null) {
                    union = union == null ? b : union.union(b);
                }
            }
            if (union == null) {
                continue;
            }
            Box box = union.expand(MARGIN);
            if (!covered(regions, line.page(), box)) {
                regions.add(new MaskRegion(line.page(), type, box));
            }
        }
        return found;
    }

    private static int trimEnd(String text, int end, RegionType type) {
        if (type != RegionType.URL) {
            return end;
        }
        while (end > 0 && ".,;:!'\")".indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return end;
    }

    private static boolean covered(List<MaskRegion> regions, int page, Box box) {
        for (MaskRegion r : regions) {
            if (r.page() == page && r.box().contains(box)) {
                return true;
            }
        }
        return false;
    }

    private static String nameCandidate(List<LineText> lines, List<MaskRegion> regions) {
        for (LineText line : lines) {
            if (line.text().isBlank()) {
                continue;
            }
            // 이미 가려진 글자(이메일·전화 등)는 후보 문구에서 빼서, 미리보기 화면에 다시 드러나지 않게 한다.
            StringBuilder visible = new StringBuilder();
            boolean any = false;
            for (int i = 0; i < line.text().length(); i++) {
                char c = line.text().charAt(i);
                Box b = line.charBoxes().get(i);
                if (b != null && covered(regions, line.page(), b)) {
                    if (visible.length() > 0 && visible.charAt(visible.length() - 1) != ' ') {
                        visible.append(' ');
                    }
                    continue;
                }
                visible.append(c);
                if (b != null && !Character.isWhitespace(c)) {
                    any = true;
                }
            }
            if (!any) {
                return null;
            }
            String t = visible.toString().replaceAll("\\s+", " ").strip();
            return t.length() > NAME_CANDIDATE_MAX ? t.substring(0, NAME_CANDIDATE_MAX) : t;
        }
        return null;
    }
}
