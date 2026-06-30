package com.lguplus.wafful.plugins.concat.report;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

import com.lguplus.wafful.plugins.concat.detect.Finding;

/**
 * 리포터 단위 테스트: JSON 결정성(NFR-06), HTML 골격, diff 동작.
 */
public class ReporterTest {

    private List<Finding> sample() {
        Finding a = new Finding("com.lguplus.A", "m", "()Ljava/lang/String;", 10, 30, "(30 args)");
        Finding b = new Finding("com.lguplus.B", "n", "()Ljava/lang/String;", 20, 25, "(25 args)");
        return Arrays.asList(a, b);
    }

    @Test
    public void jsonIsDeterministic() {
        JsonReporter r = new JsonReporter();
        String a = r.render(sample(), 20);
        String b = r.render(sample(), 20);
        assertEquals("동일 입력 → 동일 출력", a, b);
        assertTrue(a.contains("\"findingCount\": 2"));
        assertTrue(a.contains("\"arity\": 30"));
        assertTrue(a.contains("\"sourceFile\": \"com/lguplus/A.java\""));
    }

    @Test
    public void jsonEscapesSpecialChars() {
        Finding f = new Finding("com.lguplus.C\"x", "m\\y", "()V", 1, 21, "d\n");
        String out = new JsonReporter().render(Arrays.asList(f), 20);
        assertTrue(out.contains("\\\""));
        assertTrue(out.contains("\\\\"));
    }

    @Test
    public void htmlContainsRows() {
        String html = new HtmlReporter().render(sample(), 20);
        assertTrue(html.contains("<table>"));
        assertTrue(html.contains("com.lguplus.A"));
        assertTrue(html.contains("sev-mid"));   // arity 30 → 중간 위험 강조
    }

    @Test
    public void emptyReportsAreClean() {
        assertTrue(new JsonReporter().render(java.util.Collections.emptyList(), 20)
                .contains("\"findingCount\": 0"));
        assertTrue(new HtmlReporter().render(java.util.Collections.emptyList(), 20)
                .contains("위반 없음"));
    }

    @Test
    public void diffShowsChange() {
        String before = "line1\nString s = a + b;\nline3\n";
        String after = "line1\nString s = new StringBuilder().append(a).append(b).toString();\nline3\n";
        String diff = new DiffReporter().unifiedDiff("X.java", before, after);
        assertTrue(diff.contains("--- a/X.java"));
        assertTrue(diff.contains("+++ b/X.java"));
        assertTrue(diff.contains("-String s = a + b;"));
        assertTrue(diff.contains("+String s = new StringBuilder"));
    }
}
