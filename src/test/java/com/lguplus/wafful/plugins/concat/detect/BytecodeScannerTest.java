package com.lguplus.wafful.plugins.concat.detect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.support.FixtureBuilder;

/**
 * Phase 1 ASM 스캐너 테스트: T-01(arity), T-02(indy 식별), T-04(임계값 경계), T-12(필터).
 */
public class BytecodeScannerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private List<Finding> scan(Path jar, int threshold, List<String> inc, List<String> exc) throws Exception {
        return new BytecodeScanner(threshold, inc, exc).scan(jar);
    }

    /** T-01: String/프리미티브 혼합 descriptor의 arity가 정확히 동적 피연산자 수와 같다. */
    @Test
    public void arityCountsDynamicOperands() throws Exception {
        Map<String, String> src = new LinkedHashMap<>();
        src.put("com.sample.Mixed",
                "package com.sample;\n"
                + "public class Mixed {\n"
                + "  public static String mixed(String s, int i, long l, double d, boolean b, char c) {\n"
                + "    return \"v=\" + s + i + l + d + b + c;\n"
                + "  }\n"
                + "}\n");
        Path jar = FixtureBuilder.buildJar(tmp.newFolder("t1").toPath(), src);

        List<Finding> f = scan(jar, 3, Collections.emptyList(), Collections.emptyList());
        assertEquals(1, f.size());
        // 동적 피연산자: s,i,l,d,b,c = 6 (리터럴 "v="는 recipe 인라인 → 제외)
        assertEquals(6, f.get(0).getArity());
        assertEquals("com.sample.Mixed", f.get(0).getClassName());
        assertEquals("mixed", f.get(0).getMethodName());
    }

    /** T-02: StringConcatFactory만 식별. 람다(LambdaMetafactory) indy는 무시. */
    @Test
    public void ignoresNonConcatIndy() throws Exception {
        Map<String, String> src = new LinkedHashMap<>();
        src.put("com.sample.WithLambda",
                "package com.sample;\n"
                + "import java.util.function.Supplier;\n"
                + "public class WithLambda {\n"
                + "  public static String concat(String a, String b, String c, String d) {\n"
                + "    Supplier<String> s = () -> \"lambda\";\n"   // LambdaMetafactory indy
                + "    return a + b + c + d + s.get();\n"          // StringConcatFactory indy, arity 5
                + "  }\n"
                + "}\n");
        Path jar = FixtureBuilder.buildJar(tmp.newFolder("t2").toPath(), src);

        List<Finding> f = scan(jar, 2, Collections.emptyList(), Collections.emptyList());
        assertEquals(1, f.size());
        assertEquals(5, f.get(0).getArity());
    }

    /** T-04: arity==threshold는 미보고, threshold+1 초과는 보고. */
    @Test
    public void thresholdBoundary() throws Exception {
        Map<String, String> src = new LinkedHashMap<>();
        src.put("com.sample.Five",
                "package com.sample;\n"
                + "public class Five {\n"
                + "  public static String f(String a, String b, String c, String d, String e) {\n"
                + "    return a + b + c + d + e;\n"   // arity 5
                + "  }\n"
                + "}\n");
        Path jar = FixtureBuilder.buildJar(tmp.newFolder("t4").toPath(), src);

        assertTrue("threshold=5 → arity 5 미보고", scan(jar, 5,
                Collections.emptyList(), Collections.emptyList()).isEmpty());
        assertEquals("threshold=4 → arity 5 보고", 1, scan(jar, 4,
                Collections.emptyList(), Collections.emptyList()).size());
    }

    /** T-12: includes/excludes glob이 엔트리 경로에 적용된다. */
    @Test
    public void includeExcludeFilter() throws Exception {
        Map<String, String> src = new LinkedHashMap<>();
        src.put("com.lguplus.app.Sql",
                "package com.lguplus.app;\n"
                + "public class Sql {\n"
                + "  public static String f(String a, String b, String c) { return a+b+c; }\n"
                + "}\n");
        src.put("com.other.lib.Util",
                "package com.other.lib;\n"
                + "public class Util {\n"
                + "  public static String f(String a, String b, String c) { return a+b+c; }\n"
                + "}\n");
        Path jar = FixtureBuilder.buildJar(tmp.newFolder("t12").toPath(), src);

        List<Finding> onlyLg = scan(jar, 2,
                Collections.singletonList("com/lguplus/**"), Collections.emptyList());
        assertEquals(1, onlyLg.size());
        assertEquals("com.lguplus.app.Sql", onlyLg.get(0).getClassName());

        List<Finding> excluded = scan(jar, 2,
                Collections.emptyList(), Collections.singletonList("com/other/**"));
        assertEquals(1, excluded.size());
        assertEquals("com.lguplus.app.Sql", excluded.get(0).getClassName());
    }

    /** FR-D-09: arity 내림차순 정렬. */
    @Test
    public void sortedByArityDescending() throws Exception {
        Map<String, String> src = new LinkedHashMap<>();
        src.put("com.sample.Multi",
                "package com.sample;\n"
                + "public class Multi {\n"
                + "  public static String small(String a, String b, String c) { return a+b+c; }\n"
                + "  public static String big(String a, String b, String c, String d, String e, String f) {\n"
                + "    return a+b+c+d+e+f;\n"
                + "  }\n"
                + "}\n");
        Path jar = FixtureBuilder.buildJar(tmp.newFolder("sort").toPath(), src);

        List<Finding> f = scan(jar, 2, Collections.emptyList(), Collections.emptyList());
        assertEquals(2, f.size());
        assertTrue(f.get(0).getArity() >= f.get(1).getArity());
        assertEquals(6, f.get(0).getArity());
        assertFalse(f.isEmpty());
    }
}
