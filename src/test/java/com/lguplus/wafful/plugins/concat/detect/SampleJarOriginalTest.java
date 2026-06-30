package com.lguplus.wafful.plugins.concat.detect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * T-12: 체크인된 샘플 {@code sample-app.jar.original}(Q3=C) 입력 처리.
 * 엔트리 순회 · com/lguplus 필터 · 입력 부재 예외(스캐너 레벨 IOException) 검증.
 */
public class SampleJarOriginalTest {

    private Path sampleJar() throws Exception {
        URL url = getClass().getClassLoader().getResource("sample-app.jar.original");
        if (url == null) {
            throw new IllegalStateException("테스트 리소스 sample-app.jar.original 없음");
        }
        return Paths.get(url.toURI());
    }

    @Test
    public void scansCheckedInOriginal() throws Exception {
        List<Finding> f = new BytecodeScanner(20, Collections.emptyList(), Collections.emptyList())
                .scan(sampleJar());
        assertEquals("OrderQueryBuilder.build의 high-arity concat 1건", 1, f.size());
        Finding only = f.get(0);
        assertEquals("com.lguplus.sample.OrderQueryBuilder", only.getClassName());
        assertEquals("build", only.getMethodName());
        assertEquals(30, only.getArity());
        // greet(저-arity), noop(람다 indy)은 보고되지 않음
    }

    @Test
    public void includeFilterAppliesToEntryPath() throws Exception {
        List<Finding> none = new BytecodeScanner(20,
                Collections.singletonList("com/other/**"), Collections.emptyList()).scan(sampleJar());
        assertTrue("com/lguplus만 있는 jar에 com/other 필터 → 0건", none.isEmpty());

        List<Finding> lg = new BytecodeScanner(20,
                Collections.singletonList("com/lguplus/**"), Collections.emptyList()).scan(sampleJar());
        assertEquals(1, lg.size());
    }

    @Test
    public void missingInputThrows() {
        BytecodeScanner scanner = new BytecodeScanner(20,
                Collections.emptyList(), Collections.emptyList());
        assertThrows(IOException.class, () -> scanner.scan(Paths.get("no-such-file.jar.original")));
    }
}
