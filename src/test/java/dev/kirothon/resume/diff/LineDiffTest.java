package dev.kirothon.resume.diff;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kirothon.resume.diff.LineDiff.Kind;
import dev.kirothon.resume.diff.LineDiff.Line;
import dev.kirothon.resume.diff.LineDiff.Result;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LineDiffTest {
    private static String render(Result r) {
        return r.lines().stream().map(l -> switch (l.type()) {
            case KEPT -> " ";
            case ADDED -> "+";
            case REMOVED -> "-";
        } + l.text()).collect(Collectors.joining("|"));
    }

    @Test
    void req10_1_keepsOrderAndMarksAddedRemovedKept() {
        Result r = LineDiff.diff("이름\n경력 3년\n자바\n학력", "이름\n경력 4년\n자바\n코틀린\n학력");
        assertThat(render(r)).isEqualTo(" 이름|-경력 3년|+경력 4년| 자바|+코틀린| 학력");
        assertThat(r.added()).isEqualTo(2);
        assertThat(r.removed()).isEqualTo(1);
        assertThat(r.kept()).isEqualTo(3);
    }

    @Test
    void identicalTextsHaveNoChanges() {
        Result r = LineDiff.diff("a\nb\nc", "a\nb\nc");
        assertThat(r.added()).isZero();
        assertThat(r.removed()).isZero();
        assertThat(r.lines()).extracting(Line::type).containsOnly(Kind.KEPT);
    }

    @Test
    void blankLinesAndEdgeWhitespaceAreIgnored() {
        Result r = LineDiff.diff("a  \n\n\n  b\r\nc", "a\nb\n\nc\n");
        assertThat(render(r)).isEqualTo(" a| b| c");
    }

    @Test
    void emptyOrNullSides() {
        assertThat(render(LineDiff.diff("", "a\nb"))).isEqualTo("+a|+b");
        assertThat(render(LineDiff.diff("a\nb", null))).isEqualTo("-a|-b");
        assertThat(LineDiff.diff(null, "").lines()).isEmpty();
    }

    @Test
    void movedBlockIsRemovedAndAddedButCommonPartStays() {
        Result r = LineDiff.diff("A\nB\nC\nD", "C\nD\nA\nB");
        // 길이 2의 공통 부분열 하나만 유지된다.
        assertThat(r.kept()).isEqualTo(2);
        assertThat(r.added()).isEqualTo(2);
        assertThat(r.removed()).isEqualTo(2);
    }

    @Test
    void duplicateLinesAreMatchedOneToOne() {
        Result r = LineDiff.diff("x\nx\nx", "x\nx");
        assertThat(r.kept()).isEqualTo(2);
        assertThat(r.removed()).isEqualTo(1);
        assertThat(r.added()).isZero();
    }

    @Test
    void reconstructsBothSides() {
        String before = "q\nw\ne\nr\nt\ny";
        String after = "w\nx\nr\ny\nz\nq";
        Result r = LineDiff.diff(before, after);
        List<String> left = r.lines().stream().filter(l -> l.type() != Kind.ADDED).map(Line::text).toList();
        List<String> right = r.lines().stream().filter(l -> l.type() != Kind.REMOVED).map(Line::text).toList();
        assertThat(left).isEqualTo(List.of(before.split("\n")));
        assertThat(right).isEqualTo(List.of(after.split("\n")));
    }

    @Test
    void hugeInputFallsBackWithoutQuadraticTable() {
        String before = IntStream.range(0, 2500).mapToObj(i -> "a" + i).collect(Collectors.joining("\n"));
        String after = IntStream.range(0, 2500).mapToObj(i -> "b" + i).collect(Collectors.joining("\n"));
        Result r = LineDiff.diff("same\n" + before + "\nend", "same\n" + after + "\nend");
        assertThat(r.kept()).isEqualTo(2);
        assertThat(r.removed()).isEqualTo(2500);
        assertThat(r.added()).isEqualTo(2500);
        assertThat(r.lines().get(0)).isEqualTo(new Line(Kind.KEPT, "same"));
        assertThat(r.lines().get(r.lines().size() - 1)).isEqualTo(new Line(Kind.KEPT, "end"));
    }
}
