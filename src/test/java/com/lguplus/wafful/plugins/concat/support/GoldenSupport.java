package com.lguplus.wafful.plugins.concat.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import com.lguplus.wafful.plugins.concat.detect.BytecodeScanner;
import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.MigrationReport;
import com.lguplus.wafful.plugins.concat.migrate.SourceMigrator;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;

/**
 * 골든 테스트 종단 지원: before 소스를 컴파일→탐지→변환(apply)→재컴파일→실행하여
 * 변환 전후의 런타임 문자열을 비교할 수 있게 한다 (T-05/T-08/T-09 토대).
 */
public final class GoldenSupport {

    public static final class Result {
        public final String beforeOutput;
        public final String afterOutput;
        public final String afterSource;
        public final MigrationReport report;
        public final List<Finding> findings;

        Result(String beforeOutput, String afterOutput, String afterSource,
               MigrationReport report, List<Finding> findings) {
            this.beforeOutput = beforeOutput;
            this.afterOutput = afterOutput;
            this.afterSource = afterSource;
            this.report = report;
            this.findings = findings;
        }
    }

    private GoldenSupport() {
    }

    /**
     * @param work          작업 디렉터리
     * @param fqcn          fixture 클래스 FQCN (no-arg static {@code build()} 보유)
     * @param beforeSource  변환 전 소스
     * @param threshold     arity 임계값
     * @param pattern       요청 패턴(AUTO 포함)
     * @param withCapacity  용량 힌트
     */
    public static Result run(Path work, String fqcn, String beforeSource,
                             int threshold, PatternType pattern, boolean withCapacity) throws IOException {
        Path src = work.resolve("src");
        Path classesBefore = work.resolve("classes-before");
        Path classesAfter = work.resolve("classes-after");
        Path backup = work.resolve("backup");

        CompilerSupport.writeSource(src, fqcn, beforeSource);
        CompilerSupport.compileDir(src, classesBefore);
        Path jar = work.resolve("app.jar.original");
        CompilerSupport.jarOf(classesBefore, jar);

        List<Finding> findings = new BytecodeScanner(threshold,
                Collections.emptyList(), Collections.emptyList()).scan(jar);

        SourceMigrator migrator = new SourceMigrator(pattern, withCapacity, false, backup);
        MigrationReport report = migrator.migrate(findings, Collections.singletonList(src));

        String afterSource = Files.readString(
                src.resolve(fqcn.replace('.', '/') + ".java"), StandardCharsets.UTF_8);

        String beforeOut = CompilerSupport.invokeNoArgString(classesBefore, fqcn, "build");
        CompilerSupport.compileDir(src, classesAfter);
        String afterOut = CompilerSupport.invokeNoArgString(classesAfter, fqcn, "build");

        return new Result(beforeOut, afterOut, afterSource, report, findings);
    }
}
