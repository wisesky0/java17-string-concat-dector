package com.lguplus.wafful.plugins.concat.migrate.lombok;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.detect.BytecodeScanner;
import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.MigrationReport;
import com.lguplus.wafful.plugins.concat.migrate.SourceMigrator;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.support.CompilerSupport;
import com.lguplus.wafful.plugins.concat.support.LombokGoldenSupport;

/**
 * (1) 안전 폴백: 생성 toString 실행 중 오류 시 Object 기본 표현 반환(예외 전파 안 함).
 * (2) 통합: SourceMigrator(generateLombok=true) 경유로 jar.original finding → 소스 toString 생성.
 */
public class LombokSafeAndIntegrationTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static List<Path> collectJava(Path dir) throws Exception {
        List<Path> out = new ArrayList<>();
        Files.walk(dir).filter(p -> p.toString().endsWith(".java")).forEach(out::add);
        return out;
    }

    /** toString 중 필드의 toString이 예외를 던져도, 생성 메서드는 Object 표현을 반환한다. */
    @Test
    public void safeToStringSwallowsErrors() throws Exception {
        Path work = tmp.newFolder("safe").toPath();
        Path src = work.resolve("src");
        // 필드 b의 toString이 예외를 던진다.
        CompilerSupport.writeSource(src, "g.Bomb",
                "package g;\npublic class Bomb {\n"
                + "  @Override public String toString(){ throw new RuntimeException(\"boom\"); }\n}\n");
        Path dtoFile = CompilerSupport.writeSource(src, "g.SafeDto",
                "package g;\nimport lombok.ToString;\nimport lombok.AllArgsConstructor;\n"
                + "@ToString @AllArgsConstructor\npublic class SafeDto {\n"
                + "  private String a; private Bomb b;\n}\n");
        CompilerSupport.writeSource(src, "g.Runner",
                "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new SafeDto(\"x\", new Bomb()).toString(); }\n}\n");

        LombokGoldenSupport.applyGenerator(dtoFile, "SafeDto", true, PatternType.AUTO);
        String modified = Files.readString(dtoFile, StandardCharsets.UTF_8);
        assertTrue("try/catch 래핑", modified.contains("try") && modified.contains("catch"));
        assertTrue("Object 표현 폴백", modified.contains("identityHashCode"));

        Path out = work.resolve("out");
        LombokGoldenSupport.compileWithLombok(collectJava(src), out);
        String result = LombokGoldenSupport.invoke(out, "g.Runner", "run");
        assertTrue("오류 무시하고 Object 표현 반환: " + result, result.matches("g\\.SafeDto@[0-9a-f]+"));
    }

    /** SourceMigrator(generateLombok=true)로 jar.original finding을 받아 toString을 생성한다. */
    @Test
    public void migratorGeneratesFromFinding() throws Exception {
        int n = 25;
        StringBuilder fields = new StringBuilder();
        StringBuilder args = new StringBuilder();
        for (int i = 0; i < n; i++) {
            fields.append("  private String f").append(i).append(";\n");
            args.append(i > 0 ? ", " : "").append("\"v").append(i).append('"');
        }
        Path work = tmp.newFolder("integ").toPath();
        Path src = work.resolve("src");
        Path dtoFile = CompilerSupport.writeSource(src, "g.DataN",
                "package g;\nimport lombok.Data;\nimport lombok.AllArgsConstructor;\n"
                + "@Data @AllArgsConstructor\npublic class DataN {\n" + fields + "}\n");
        CompilerSupport.writeSource(src, "g.Runner",
                "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new DataN(" + args + ").toString(); }\n}\n");

        // Lombok으로 컴파일 → jar.original 합성 → 원본 출력 확보
        Path classes = work.resolve("classes");
        LombokGoldenSupport.compileWithLombok(collectJava(src), classes);
        String lombokOut = LombokGoldenSupport.invoke(classes, "g.Runner", "run");
        Path jar = work.resolve("app.jar.original");
        CompilerSupport.jarOf(classes, jar);

        List<Finding> findings = new BytecodeScanner(20,
                Collections.emptyList(), Collections.emptyList()).scan(jar);
        assertTrue("toString finding 존재",
                findings.stream().anyMatch(f -> "toString".equals(f.getMethodName())));

        // generateLombok=true 로 변환
        SourceMigrator migrator = new SourceMigrator(PatternType.AUTO, true, false,
                work.resolve("backup"), true, true);
        MigrationReport report = migrator.migrate(findings, Collections.singletonList(src));
        assertTrue("toString 생성됨", report.getConvertedCount() >= 1);

        String modified = Files.readString(dtoFile, StandardCharsets.UTF_8);
        assertTrue(modified.contains("@jakarta.annotation.Generated"));

        // 재컴파일·재실행 → 원본 Lombok 출력과 동일
        Path classes2 = work.resolve("classes2");
        LombokGoldenSupport.compileWithLombok(collectJava(src), classes2);
        String oursOut = LombokGoldenSupport.invoke(classes2, "g.Runner", "run");
        assertEquals(lombokOut, oursOut);
    }
}
