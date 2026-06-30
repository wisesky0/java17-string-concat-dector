package com.lguplus.wafful.plugins.concat.migrate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.support.CompilerSupport;

/**
 * Lombok @Data/@ToString 등이 컴파일 시 생성한 toString()의 high-arity concat은
 * LineNumberTable이 어노테이션 라인을 가리킨다. 그 라인에는 소스 + 체인이 없으므로
 * 자동 변환되지 않고 NO-SOURCE-MATCH로 보류되어야 한다(잘못된 변환 방지).
 */
public class LombokGeneratedTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** Lombok DTO 모사: 어노테이션 + 필드만 있고 소스에 concat 없음. (Lombok 의존성 불필요 — 구문만 파싱) */
    private static String lombokDtoSource() {
        StringBuilder sb = new StringBuilder();
        sb.append("package com.sample;\n");          // 1
        sb.append("@Data\n");                          // 2  ← finding이 가리키는 라인
        sb.append("@ToString\n");                      // 3
        sb.append("public class UserDto {\n");         // 4
        for (int i = 1; i <= 30; i++) {
            sb.append("  private String f").append(i).append(";\n");
        }
        sb.append("}\n");
        return sb.toString();
    }

    @Test
    public void lombokGeneratedConcatIsHeldNotConverted() throws Exception {
        Path src = tmp.newFolder("src").toPath();
        Path file = CompilerSupport.writeSource(src, "com.sample.UserDto", lombokDtoSource());
        String before = Files.readString(file, StandardCharsets.UTF_8);

        // Lombok 생성 toString()의 finding: 라인은 @Data(2행), arity 30.
        Finding f = new Finding("com.sample.UserDto", "toString",
                "()Ljava/lang/String;", 2, 30, "(30 args)");

        SourceMigrator migrator = new SourceMigrator(PatternType.AUTO, true, false,
                tmp.newFolder("backup").toPath());
        MigrationReport report = migrator.migrate(
                Collections.singletonList(f), Collections.singletonList(src));

        assertEquals("생성 코드는 변환되지 않아야 함", 0, report.getConvertedCount());
        List<MigrationReport.ManualReviewItem> held = report.getManualReviews();
        assertEquals(1, held.size());
        assertEquals("NO-SOURCE-MATCH", held.get(0).reasonCode);

        String after = Files.readString(file, StandardCharsets.UTF_8);
        assertEquals("소스 파일은 변경되지 않아야 함", before, after);
    }
}
