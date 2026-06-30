package com.lguplus.wafful.plugins.concat.detect;

import static org.junit.Assert.assertEquals;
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
 * T-03: 멀티라인 concat의 소스 라인번호가 LineNumberTable로부터 정확히 매핑된다.
 */
public class LineNumberTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void multilineConcatLineMapped() throws Exception {
        // concat은 5~7행에 걸쳐 있다.
        String src =
                "package com.sample;\n"                                  // 1
                + "public class L {\n"                                   // 2
                + "  public static String build() {\n"                   // 3
                + "    String a=\"1\",b=\"2\",c=\"3\",d=\"4\",e=\"5\",f=\"6\";\n" // 4
                + "    String s = \"x\"\n"                               // 5
                + "        + a + b + c\n"                                // 6
                + "        + d + e + f;\n"                               // 7
                + "    return s;\n"                                      // 8
                + "  }\n"                                                // 9
                + "}\n";                                                 // 10

        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("com.sample.L", src);
        Path jar = FixtureBuilder.buildJar(tmp.newFolder("ln").toPath(), sources);

        List<Finding> f = new BytecodeScanner(2, Collections.emptyList(), Collections.emptyList()).scan(jar);
        assertEquals(1, f.size());
        assertEquals(6, f.get(0).getArity());
        int line = f.get(0).getLine();
        assertTrue("라인번호는 concat 구간(5~7) 안에 매핑되어야 함: " + line, line >= 5 && line <= 7);
    }
}
