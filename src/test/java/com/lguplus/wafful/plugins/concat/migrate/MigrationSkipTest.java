package com.lguplus.wafful.plugins.concat.migrate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Path;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.support.GoldenSupport;

/**
 * T-06(종단): 보류 케이스에서 변환이 일어나지 않고 manual-review에 기록된다.
 * - SK-07: TEXT_BLOCK 전용, 인라인 리터럴에 % 포함.
 * - SK-02: 부수효과 가능 메서드 호출 포함(AUTO에서도 보류).
 */
public class MigrationSkipTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static String varsConcat(String fqcn, String firstLiteral, boolean withHelper, int n) {
        String pkg = fqcn.substring(0, fqcn.lastIndexOf('.'));
        String cls = fqcn.substring(fqcn.lastIndexOf('.') + 1);
        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(pkg).append(";\n");
        sb.append("public class ").append(cls).append(" {\n");
        if (withHelper) {
            sb.append("  static String helper() { return \"H\"; }\n");
        }
        sb.append("  public static String build() {\n");
        for (int i = 1; i <= n; i++) {
            sb.append("    String c").append(i).append(" = \"v").append(i).append("\";\n");
        }
        sb.append("    String sql = \"").append(firstLiteral).append("\"");
        if (withHelper) {
            sb.append(" + helper()");
        }
        for (int i = 1; i <= n; i++) {
            sb.append(" + c").append(i);
        }
        sb.append(";\n");
        sb.append("    return sql;\n");
        sb.append("  }\n}\n");
        return sb.toString();
    }

    @Test
    public void sk07_textBlockWithPercentLiteralHeld() throws Exception {
        Path work = tmp.newFolder("sk07").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Pct",
                varsConcat("com.sample.Pct", "a%b", false, 8), 3, PatternType.TEXT_BLOCK, true);

        assertEquals("변환 없음", 0, r.report.getConvertedCount());
        assertEquals("런타임 결과 불변", r.beforeOutput, r.afterOutput);
        assertTrue(r.report.getManualReviews().stream()
                .anyMatch(m -> "SK-07".equals(m.reasonCode)));
    }

    @Test
    public void sk02_methodCallHeldUnderAuto() throws Exception {
        Path work = tmp.newFolder("sk02").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Side",
                varsConcat("com.sample.Side", "a", true, 8), 3, PatternType.AUTO, true);

        assertEquals("부수효과 가능 → 변환 없음", 0, r.report.getConvertedCount());
        assertEquals(r.beforeOutput, r.afterOutput);
        assertTrue(r.report.getManualReviews().stream()
                .anyMatch(m -> "SK-02".equals(m.reasonCode)));
    }
}
