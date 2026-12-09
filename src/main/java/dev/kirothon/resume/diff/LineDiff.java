package dev.kirothon.resume.diff;

import java.util.ArrayList;
import java.util.List;

/**
 * 두 텍스트를 줄 단위로 비교한다(요구사항 10.1). 최장 공통 부분열(LCS)로 유지 줄을 찾고,
 * 나머지를 삭제(이전에만 있음)·추가(새 버전에만 있음)로 나눈다. 빈 줄과 줄 끝 공백은 비교에서 뺀다.
 */
public final class LineDiff {
    /** LCS 표 칸 수 상한. 넘으면 가운데 구간을 '전부 삭제 후 전부 추가'로 처리한다. */
    static final long MAX_CELLS = 4_000_000L;

    public enum Kind {
        KEPT, REMOVED, ADDED
    }

    public record Line(Kind type, String text) {
    }

    public record Result(List<Line> lines, int added, int removed, int kept) {
    }

    private LineDiff() {
    }

    public static Result diff(String before, String after) {
        List<String> a = lines(before);
        List<String> b = lines(after);
        int prefix = 0;
        while (prefix < a.size() && prefix < b.size() && a.get(prefix).equals(b.get(prefix))) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < a.size() - prefix && suffix < b.size() - prefix
                && a.get(a.size() - 1 - suffix).equals(b.get(b.size() - 1 - suffix))) {
            suffix++;
        }
        List<Line> out = new ArrayList<>(a.size() + b.size());
        for (int i = 0; i < prefix; i++) {
            out.add(new Line(Kind.KEPT, a.get(i)));
        }
        middle(a.subList(prefix, a.size() - suffix), b.subList(prefix, b.size() - suffix), out);
        for (int i = a.size() - suffix; i < a.size(); i++) {
            out.add(new Line(Kind.KEPT, a.get(i)));
        }
        int added = 0;
        int removed = 0;
        for (Line l : out) {
            if (l.type() == Kind.ADDED) {
                added++;
            } else if (l.type() == Kind.REMOVED) {
                removed++;
            }
        }
        return new Result(List.copyOf(out), added, removed, out.size() - added - removed);
    }

    private static void middle(List<String> a, List<String> b, List<Line> out) {
        int n = a.size();
        int m = b.size();
        if (n == 0 || m == 0 || (long) n * m > MAX_CELLS) {
            a.forEach(s -> out.add(new Line(Kind.REMOVED, s)));
            b.forEach(s -> out.add(new Line(Kind.ADDED, s)));
            return;
        }
        // lcs[i][j] = a[i..]와 b[j..]의 LCS 길이
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = a.get(i).equals(b.get(j)) ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (a.get(i).equals(b.get(j))) {
                out.add(new Line(Kind.KEPT, a.get(i)));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                out.add(new Line(Kind.REMOVED, a.get(i++)));
            } else {
                out.add(new Line(Kind.ADDED, b.get(j++)));
            }
        }
        while (i < n) {
            out.add(new Line(Kind.REMOVED, a.get(i++)));
        }
        while (j < m) {
            out.add(new Line(Kind.ADDED, b.get(j++)));
        }
    }

    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String raw : text.split("\\R")) {
            String s = raw.strip();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }
}
