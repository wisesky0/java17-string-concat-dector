package com.lguplus.wafful.plugins.concat.migrate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.detect.BytecodeScanner;
import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.support.CompilerSupport;
import com.lguplus.wafful.plugins.concat.support.GoldenSupport;

/**
 * T-05(최우선): 패턴별 변환 전·후 런타임 결과 문자열 동일.
 * T-08: 멱등성(변환 후 재스캔 finding 0).
 * T-09: 주석/들여쓰기 등 미변경 코드 보존.
 */
public class GoldenConversionTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** "SELECT " + c1 + ", " + c2 + ... + cN + " FROM t" 형태 소스 생성. */
    private static String genSqlConcat(String fqcn, int n) {
        String pkg = fqcn.substring(0, fqcn.lastIndexOf('.'));
        String cls = fqcn.substring(fqcn.lastIndexOf('.') + 1);
        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(pkg).append(";\n");
        sb.append("public class ").append(cls).append(" {\n");
        sb.append("  // 변환되어도 보존되어야 하는 주석\n");
        sb.append("  public static String build() {\n");
        for (int i = 1; i <= n; i++) {
            sb.append("    String c").append(i).append(" = \"v").append(i).append("\";\n");
        }
        sb.append("    String sql = \"SELECT \"");
        for (int i = 1; i <= n; i++) {
            sb.append(" + c").append(i);
            if (i < n) {
                sb.append(" + \", \"");
            }
        }
        sb.append(" + \" FROM t\";\n");
        sb.append("    return sql;\n");
        sb.append("  }\n");
        sb.append("}\n");
        return sb.toString();
    }

    private void assertRuntimeEqual(GoldenSupport.Result r) {
        assertEquals("변환 전후 런타임 문자열이 동일해야 함", r.beforeOutput, r.afterOutput);
    }

    @Test
    public void builderChainPreservesRuntimeString() throws Exception {
        Path work = tmp.newFolder("chain").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Chain",
                genSqlConcat("com.sample.Chain", 25), 20, PatternType.BUILDER_CHAIN, true);
        assertRuntimeEqual(r);
        assertEquals(1, r.report.getConvertedCount());
        assertTrue(r.afterSource.contains("new StringBuilder"));
        assertTrue("주석 보존(T-09)", r.afterSource.contains("변환되어도 보존되어야 하는 주석"));
    }

    @Test
    public void builderStmtPreservesRuntimeString() throws Exception {
        Path work = tmp.newFolder("stmt").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Stmt",
                genSqlConcat("com.sample.Stmt", 25), 20, PatternType.BUILDER_STMT, true);
        assertRuntimeEqual(r);
        assertEquals(1, r.report.getConvertedCount());
        assertTrue("append 분리문 생성", r.afterSource.contains(".append("));
    }

    @Test
    public void textBlockPreservesRuntimeString() throws Exception {
        Path work = tmp.newFolder("tb").toPath();
        // vars 8, threshold 3 → TEXT_BLOCK 강제. 리터럴에 % 없음.
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Tb",
                genSqlConcat("com.sample.Tb", 8), 3, PatternType.TEXT_BLOCK, true);
        assertRuntimeEqual(r);
        assertEquals(1, r.report.getConvertedCount());
        assertTrue("텍스트블록 + formatted 생성", r.afterSource.contains(".formatted("));
        assertTrue(r.afterSource.contains("\"\"\""));
    }

    @Test
    public void withCapacityHintEmitted() throws Exception {
        Path work = tmp.newFolder("cap").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Cap",
                genSqlConcat("com.sample.Cap", 22), 20, PatternType.BUILDER_CHAIN, true);
        assertRuntimeEqual(r);
        // R-02: new StringBuilder(<용량>) — 괄호 안에 숫자
        assertTrue(r.afterSource.matches("(?s).*new StringBuilder\\(\\d+\\).*"));
    }

    @Test
    public void autoSelectsBuilderStmtForVeryHighArity() throws Exception {
        Path work = tmp.newFolder("auto").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Auto",
                genSqlConcat("com.sample.Auto", 42), 20, PatternType.AUTO, true);
        assertRuntimeEqual(r);
        // arity 42 >= 40 → BUILDER_STMT
        assertEquals(Integer.valueOf(1),
                r.report.getPatternDistribution().get(PatternType.BUILDER_STMT));
    }

    /** T-08: 변환(apply) 후 재컴파일·재스캔 시 finding 0 (StringBuilder는 indy 미생성). */
    @Test
    public void idempotentAfterApply() throws Exception {
        Path work = tmp.newFolder("idem").toPath();
        GoldenSupport.Result r = GoldenSupport.run(work, "com.sample.Idem",
                genSqlConcat("com.sample.Idem", 25), 20, PatternType.BUILDER_CHAIN, true);
        assertRuntimeEqual(r);

        // 변환된 소스를 다시 컴파일 → jar → 스캔
        Path src = work.resolve("src");
        Path classes2 = work.resolve("rescan-classes");
        CompilerSupport.compileDir(src, classes2);
        Path jar2 = work.resolve("rescan.jar.original");
        CompilerSupport.jarOf(classes2, jar2);
        List<Finding> again = new BytecodeScanner(20,
                Collections.emptyList(), Collections.emptyList()).scan(jar2);
        assertTrue("멱등성: 재스캔 finding 0", again.isEmpty());
        assertFalse(r.afterSource.isEmpty());
    }
}
