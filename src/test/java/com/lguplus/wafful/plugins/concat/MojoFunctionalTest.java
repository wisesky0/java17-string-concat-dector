package com.lguplus.wafful.plugins.concat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.MavenProject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.support.CompilerSupport;
import com.lguplus.wafful.plugins.concat.support.FixtureBuilder;

/**
 * T-10: detect/migrate goal 동작. T-11: failOnFound 게이트키핑.
 * Mojo를 직접 구성·실행하여 라이프사이클 비의존적으로 검증한다.
 */
public class MojoFunctionalTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static void set(Object target, String field, Object value) throws Exception {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(field);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(field);
    }

    private void configureCommon(AbstractConcatMojo mojo, File jar, File outDir, int threshold) throws Exception {
        set(mojo, "inputJar", jar);
        set(mojo, "threshold", threshold);
        set(mojo, "includes", new ArrayList<>());
        set(mojo, "excludes", new ArrayList<>());
        set(mojo, "pattern", "AUTO");
        set(mojo, "withCapacity", true);
        set(mojo, "outputDirectory", outDir);
        set(mojo, "backupDir", new File(outDir, "concat-backup"));
        set(mojo, "generateHtml", true);
        set(mojo, "failOnFound", false);
    }

    private Path highArityJar(Path work) throws Exception {
        Map<String, String> src = new LinkedHashMap<>();
        StringBuilder concat = new StringBuilder("\"SELECT \"");
        StringBuilder params = new StringBuilder();
        for (int i = 1; i <= 25; i++) {
            params.append(i > 1 ? ", " : "").append("String c").append(i);
            concat.append(" + c").append(i);
        }
        src.put("com.lguplus.app.Sql",
                "package com.lguplus.app;\n"
                + "public class Sql {\n"
                + "  public static String q(" + params + ") { return " + concat + "; }\n"
                + "}\n");
        return FixtureBuilder.buildJar(work, src);
    }

    /** T-10: detect goal이 findings.json/HTML을 생성한다. */
    @Test
    public void detectProducesReports() throws Exception {
        Path work = tmp.newFolder("detect").toPath();
        File jar = highArityJar(work).toFile();
        File out = tmp.newFolder("detect-out");

        DetectMojo mojo = new DetectMojo();
        configureCommon(mojo, jar, out, 20);
        mojo.execute();

        Path json = out.toPath().resolve("findings.json");
        Path html = out.toPath().resolve("concat-report.html");
        assertTrue("findings.json 생성", Files.exists(json));
        assertTrue("HTML 생성", Files.exists(html));
        String body = Files.readString(json, StandardCharsets.UTF_8);
        assertTrue(body.contains("\"arity\": 25"));
        assertTrue(body.contains("com.lguplus.app.Sql"));
    }

    /** T-11: failOnFound=true → MojoFailureException, 위반 없으면 통과. */
    @Test
    public void failOnFoundGatekeeping() throws Exception {
        Path work = tmp.newFolder("gate").toPath();
        File jar = highArityJar(work).toFile();
        File out = tmp.newFolder("gate-out");

        DetectMojo failing = new DetectMojo();
        configureCommon(failing, jar, out, 20);
        set(failing, "failOnFound", true);
        try {
            failing.execute();
            fail("위반이 있으므로 MojoFailureException이 발생해야 함");
        } catch (MojoFailureException expected) {
            assertTrue(expected.getMessage().contains("high-arity"));
        }

        // threshold를 매우 높여 위반 0 → 통과
        DetectMojo passing = new DetectMojo();
        configureCommon(passing, jar, out, 1000);
        set(passing, "failOnFound", true);
        passing.execute(); // 예외 없어야 함
    }

    /** FR-IN-06: 입력 파일 부재 시 MojoExecutionException. */
    @Test
    public void missingInputThrows() throws Exception {
        File out = tmp.newFolder("missing-out");
        DetectMojo mojo = new DetectMojo();
        configureCommon(mojo, new File(out, "no-such.jar.original"), out, 20);
        try {
            mojo.execute();
            fail("입력 부재 시 예외가 발생해야 함");
        } catch (MojoExecutionException expected) {
            assertTrue(expected.getMessage().contains("xxx.jar.original"));
        }
    }

    /** T-10: migrate goal(dry-run)이 소스를 변경하지 않고 manual-review.json을 만든다(NFR-04). */
    @Test
    public void migrateDryRunIsLossless() throws Exception {
        Path work = tmp.newFolder("migrate").toPath();
        Path srcDir = work.resolve("src");
        CompilerSupport.writeSource(srcDir, "com.lguplus.app.Sql", sqlSource());
        Path classes = work.resolve("classes");
        CompilerSupport.compileDir(srcDir, classes);
        Path jar = work.resolve("app.jar.original");
        CompilerSupport.jarOf(classes, jar);

        File out = tmp.newFolder("migrate-out");
        MigrateMojo mojo = new MigrateMojo();
        configureCommon(mojo, jar.toFile(), out, 20);
        set(mojo, "mode", "dry-run");
        MavenProject project = new MavenProject();
        project.addCompileSourceRoot(srcDir.toString());
        set(mojo, "project", project);

        String before = Files.readString(srcDir.resolve("com/lguplus/app/Sql.java"), StandardCharsets.UTF_8);
        mojo.execute();
        String after = Files.readString(srcDir.resolve("com/lguplus/app/Sql.java"), StandardCharsets.UTF_8);

        assertEquals("dry-run은 소스를 변경하지 않아야 함", before, after);
        assertTrue("manual-review.json 생성", Files.exists(out.toPath().resolve("manual-review.json")));
    }

    /** migrate apply 모드: 소스 수정 + 백업 생성. */
    @Test
    public void migrateApplyModifiesAndBacksUp() throws Exception {
        Path work = tmp.newFolder("apply").toPath();
        Path srcDir = work.resolve("src");
        CompilerSupport.writeSource(srcDir, "com.lguplus.app.Sql", sqlSource());
        Path classes = work.resolve("classes");
        CompilerSupport.compileDir(srcDir, classes);
        Path jar = work.resolve("app.jar.original");
        CompilerSupport.jarOf(classes, jar);

        File out = tmp.newFolder("apply-out");
        MigrateMojo mojo = new MigrateMojo();
        configureCommon(mojo, jar.toFile(), out, 20);
        set(mojo, "mode", "apply");
        MavenProject project = new MavenProject();
        project.addCompileSourceRoot(srcDir.toString());
        set(mojo, "project", project);

        mojo.execute();
        String after = Files.readString(srcDir.resolve("com/lguplus/app/Sql.java"), StandardCharsets.UTF_8);
        assertTrue("apply는 StringBuilder로 변환", after.contains("new StringBuilder"));
        assertFalse(after.contains("\"SELECT \" + c1 + c2"));
        // 백업 존재
        Path backup = out.toPath().resolve("concat-backup/com/lguplus/app/Sql.java");
        assertTrue("백업 생성", Files.exists(backup));
    }

    private static String sqlSource() {
        StringBuilder concat = new StringBuilder("\"SELECT \"");
        StringBuilder body = new StringBuilder();
        for (int i = 1; i <= 25; i++) {
            body.append("    String c").append(i).append(" = \"v").append(i).append("\";\n");
            concat.append(" + c").append(i);
        }
        return "package com.lguplus.app;\n"
                + "public class Sql {\n"
                + "  public static String build() {\n"
                + body
                + "    String sql = " + concat + ";\n"
                + "    return sql;\n"
                + "  }\n}\n";
    }
}
