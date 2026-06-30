package com.lguplus.wafful.plugins.concat.migrate.lombok;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.support.CompilerSupport;
import com.lguplus.wafful.plugins.concat.support.LombokGoldenSupport;

/**
 * 생성한 toString()의 런타임 문자열이 실제 Lombok 출력과 <b>바이트 단위로 동일</b>함을 검증한다.
 * (실제 Lombok을 forked javac로 컴파일하여 비교)
 */
public class LombokToStringGoldenTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final String RUNNER_PKG = "g";

    /** DTO/Runner 소스를 컴파일·실행해 Lombok 원본 출력을 얻고, 생성기 적용 후 재실행해 비교. */
    private String assertGoldenEqual(String dtoSimple, String dtoSource, String runnerSource,
                                     PatternType pattern) throws Exception {
        Path work = tmp.newFolder(dtoSimple).toPath();
        Path src = work.resolve("src");
        Path dtoFile = CompilerSupport.writeSource(src, RUNNER_PKG + "." + dtoSimple, dtoSource);
        CompilerSupport.writeSource(src, RUNNER_PKG + ".Runner", runnerSource);

        List<Path> sources = collectJava(src);

        // 1) Lombok 원본
        Path outLombok = work.resolve("out-lombok");
        LombokGoldenSupport.compileWithLombok(sources, outLombok);
        String lombokOut = LombokGoldenSupport.invoke(outLombok, RUNNER_PKG + ".Runner", "run");

        // 2) 생성기 적용
        LombokToStringGenerator.Result r =
                LombokGoldenSupport.applyGenerator(dtoFile, dtoSimple, true, pattern);
        assertEquals("생성되어야 함: " + dtoSimple,
                LombokToStringGenerator.Result.Status.GENERATED, r.status);

        String modified = Files.readString(dtoFile, StandardCharsets.UTF_8);
        assertTrue("@Generated 마커", modified.contains("@jakarta.annotation.Generated"));
        assertTrue("StringBuilder 사용", modified.contains("new StringBuilder"));

        // 3) 생성물 재컴파일·재실행
        Path outOurs = work.resolve("out-ours");
        LombokGoldenSupport.compileWithLombok(collectJava(src), outOurs);
        String oursOut = LombokGoldenSupport.invoke(outOurs, RUNNER_PKG + ".Runner", "run");

        assertEquals("Lombok 출력과 생성물 출력이 동일해야 함", lombokOut, oursOut);
        return modified;
    }

    private static List<Path> collectJava(Path dir) throws Exception {
        List<Path> out = new ArrayList<>();
        Files.walk(dir).filter(p -> p.toString().endsWith(".java")).forEach(out::add);
        return out;
    }

    @Test
    public void defaultDataChain() throws Exception {
        int n = 25;
        StringBuilder fields = new StringBuilder();
        StringBuilder args = new StringBuilder();
        for (int i = 0; i < n; i++) {
            fields.append("  private String f").append(i).append(";\n");
            args.append(i > 0 ? ", " : "").append("\"v").append(i).append('"');
        }
        String dto = "package g;\nimport lombok.Data;\nimport lombok.AllArgsConstructor;\n"
                + "@Data @AllArgsConstructor\npublic class DataN {\n" + fields + "}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new DataN(" + args + ").toString(); }\n}\n";
        assertGoldenEqual("DataN", dto, runner, PatternType.AUTO);
    }

    @Test
    public void veryHighArityStmt() throws Exception {
        int n = 42;
        StringBuilder fields = new StringBuilder();
        StringBuilder args = new StringBuilder();
        for (int i = 0; i < n; i++) {
            fields.append("  private String f").append(i).append(";\n");
            args.append(i > 0 ? ", " : "").append("\"v").append(i).append('"');
        }
        String dto = "package g;\nimport lombok.Data;\nimport lombok.AllArgsConstructor;\n"
                + "@Data @AllArgsConstructor\npublic class BigN {\n" + fields + "}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new BigN(" + args + ").toString(); }\n}\n";
        String modified = assertGoldenEqual("BigN", dto, runner, PatternType.AUTO);
        assertTrue("초고 arity → 분리문(append 문 다수)", modified.split("\\.append\\(").length > 40);
    }

    @Test
    public void includeFieldNamesFalse() throws Exception {
        String dto = "package g;\nimport lombok.ToString;\nimport lombok.AllArgsConstructor;\n"
                + "@ToString(includeFieldNames=false) @AllArgsConstructor\n"
                + "public class NoNames {\n"
                + "  private String a; private int b; private String c;\n}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new NoNames(\"x\", 7, \"z\").toString(); }\n}\n";
        assertGoldenEqual("NoNames", dto, runner, PatternType.AUTO);
    }

    @Test
    public void excludeField() throws Exception {
        String dto = "package g;\nimport lombok.ToString;\nimport lombok.AllArgsConstructor;\n"
                + "@ToString @AllArgsConstructor\npublic class Excl {\n"
                + "  private String a;\n"
                + "  @ToString.Exclude private String secret;\n"
                + "  private int c;\n}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new Excl(\"a\", \"hidden\", 3).toString(); }\n}\n";
        String modified = assertGoldenEqual("Excl", dto, runner, PatternType.AUTO);
        assertTrue("제외 필드는 생성물에 없어야 함", !modified.contains("this.secret"));
    }

    @Test
    public void callSuper() throws Exception {
        // 부모(일반 클래스) + 자식 @ToString(callSuper=true)
        String parent = "package g;\npublic class Base {\n"
                + "  protected int id = 99;\n"
                + "  @Override public String toString(){ return \"Base(id=\" + id + \")\"; }\n}\n";
        String dto = "package g;\nimport lombok.ToString;\nimport lombok.AllArgsConstructor;\n"
                + "@ToString(callSuper=true) @AllArgsConstructor\n"
                + "public class Child extends Base {\n  private String name;\n}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new Child(\"kim\").toString(); }\n}\n";
        Path work = tmp.newFolder("callsuper").toPath();
        Path src = work.resolve("src");
        CompilerSupport.writeSource(src, "g.Base", parent);
        Path dtoFile = CompilerSupport.writeSource(src, "g.Child", dto);
        CompilerSupport.writeSource(src, "g.Runner", runner);

        Path outLombok = work.resolve("out-lombok");
        LombokGoldenSupport.compileWithLombok(collectJava(src), outLombok);
        String lombokOut = LombokGoldenSupport.invoke(outLombok, "g.Runner", "run");

        LombokToStringGenerator.Result r =
                LombokGoldenSupport.applyGenerator(dtoFile, "Child", true, PatternType.AUTO);
        assertEquals(LombokToStringGenerator.Result.Status.GENERATED, r.status);

        Path outOurs = work.resolve("out-ours");
        LombokGoldenSupport.compileWithLombok(collectJava(src), outOurs);
        String oursOut = LombokGoldenSupport.invoke(outOurs, "g.Runner", "run");
        assertEquals(lombokOut, oursOut);
        assertTrue(lombokOut.contains("super=Base(id=99)"));
    }

    @Test
    public void arrayFields() throws Exception {
        String dto = "package g;\nimport lombok.ToString;\nimport lombok.AllArgsConstructor;\n"
                + "@ToString @AllArgsConstructor\npublic class Arr {\n"
                + "  private int[] nums;\n"
                + "  private String[] tags;\n"
                + "  private String name;\n}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new Arr(new int[]{1,2,3}, "
                + "new String[]{\"a\",\"b\"}, \"n\").toString(); }\n}\n";
        String modified = assertGoldenEqual("Arr", dto, runner, PatternType.AUTO);
        assertTrue("배열은 Arrays로 래핑", modified.contains("java.util.Arrays.toString")
                || modified.contains("java.util.Arrays.deepToString"));
    }

    @Test
    public void idempotentRegenerate() throws Exception {
        String dto = "package g;\nimport lombok.Data;\nimport lombok.AllArgsConstructor;\n"
                + "@Data @AllArgsConstructor\npublic class Idem {\n"
                + "  private String a; private String b; private int c;\n}\n";
        String runner = "package g;\npublic class Runner {\n"
                + "  public static String run(){ return new Idem(\"a\",\"b\",1).toString(); }\n}\n";
        Path work = tmp.newFolder("idem").toPath();
        Path src = work.resolve("src");
        Path dtoFile = CompilerSupport.writeSource(src, "g.Idem", dto);
        CompilerSupport.writeSource(src, "g.Runner", runner);

        // 1차 생성
        LombokGoldenSupport.applyGenerator(dtoFile, "Idem", true, PatternType.AUTO);
        String after1 = Files.readString(dtoFile, StandardCharsets.UTF_8);
        // 2차 생성(재실행) → 삭제 후 재생성, 결과 동일해야 함
        LombokGoldenSupport.applyGenerator(dtoFile, "Idem", true, PatternType.AUTO);
        String after2 = Files.readString(dtoFile, StandardCharsets.UTF_8);

        assertEquals("멱등: 재생성해도 소스 동일", after1, after2);
        // toString 메서드가 하나만 존재(중복 생성 없음)
        int count = after2.split("public String toString\\(\\)").length - 1;
        assertEquals("toString은 하나만", 1, count);
    }
}
