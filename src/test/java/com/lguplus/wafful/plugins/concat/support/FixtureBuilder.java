package com.lguplus.wafful.plugins.concat.support;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * fixture 소스 묶음을 컴파일해 jar.original을 합성하는 편의 빌더.
 */
public final class FixtureBuilder {

    private FixtureBuilder() {
    }

    /**
     * @param work     작업 임시 디렉터리
     * @param sources  fqcn → 소스 문자열
     * @return 합성된 jar.original 경로
     */
    public static Path buildJar(Path work, Map<String, String> sources) throws IOException {
        Path src = work.resolve("src");
        Path classes = work.resolve("classes");
        for (Map.Entry<String, String> e : sources.entrySet()) {
            CompilerSupport.writeSource(src, e.getKey(), e.getValue());
        }
        CompilerSupport.compileDir(src, classes);
        Path jar = work.resolve("app.jar.original");
        CompilerSupport.jarOf(classes, jar);
        return jar;
    }
}
