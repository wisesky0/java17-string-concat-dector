package com.lguplus.wafful.plugins.concat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import com.lguplus.wafful.plugins.concat.detect.BytecodeScanner;
import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.MigrationReport;
import com.lguplus.wafful.plugins.concat.migrate.SourceMigrator;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.report.ManualReviewReporter;

/**
 * Phase 1+2 Goal. 탐지 결과를 바탕으로 소스를 §4 패턴으로 변환한다.
 * 수동 실행 전용({@code mvn concat:migrate}). 기본은 dry-run(무손실, NFR-04).
 *
 * <pre>
 *   mvn concat:migrate -Dconcat.mode=dry-run   # diff만
 *   mvn concat:migrate -Dconcat.mode=apply     # 파일 수정 + 백업
 * </pre>
 */
@Mojo(name = "migrate", threadSafe = true)
public class MigrateMojo extends AbstractConcatMojo {

    /** 실행 모드: dry-run | apply (§3.1). */
    @Parameter(property = "concat.mode", defaultValue = "dry-run")
    private String mode;

    /** Lombok @ToString/@Data/@Value 생성 toString을 명시적 소스로 생성할지 (Q2=B 기본 동작). */
    @Parameter(property = "concat.lombokToString", defaultValue = "true")
    private boolean lombokToString;

    /** 생성한 toString을 try/catch로 감싸 오류 시 Object 기본 표현 반환할지. */
    @Parameter(property = "concat.lombokSafeToString", defaultValue = "true")
    private boolean lombokSafeToString;

    @Override
    public void execute() throws MojoExecutionException {
        if (!Files.exists(inputJarPath())) {
            throw new MojoExecutionException(
                    "입력 파일이 없습니다: " + inputJar
                    + " — xxx.jar.original 없음. Spring Boot package(repackage) 선행이 필요합니다.");
        }
        boolean dryRun = !"apply".equalsIgnoreCase(mode);
        getLog().info("concat:migrate 모드 = " + (dryRun ? "dry-run (파일 변경 없음)" : "apply (파일 수정)"));

        // Phase 1 재탐지(최신 bytecode 기준)
        List<Finding> findings;
        try {
            findings = new BytecodeScanner(threshold, includes, excludes).scan(inputJarPath());
        } catch (IOException e) {
            throw new MojoExecutionException("바이트코드 스캔 실패: " + inputJar, e);
        }
        getLog().info("탐지된 high-arity concat: " + findings.size() + "건 (threshold=" + threshold + ")");
        if (findings.isEmpty()) {
            getLog().info("변환 대상이 없습니다.");
            return;
        }

        PatternType requested = PatternType.parse(pattern);
        SourceMigrator migrator = new SourceMigrator(
                requested, withCapacity, dryRun, backupDir.toPath(), lombokToString, lombokSafeToString);

        MigrationReport report;
        try {
            report = migrator.migrate(findings, compileSourceRoots());
        } catch (IOException e) {
            throw new MojoExecutionException("소스 변환 실패", e);
        }

        // FR-M-08: 보류 케이스 → manual-review.json
        try {
            new ManualReviewReporter().write(manualReviewPath(), report.getManualReviews());
        } catch (IOException e) {
            throw new MojoExecutionException("manual-review.json 작성 실패", e);
        }

        printSummary(report, dryRun);
    }

    /** FR-M-09: 변환 요약(변환 N건, 보류 M건, 패턴 분포) 출력. */
    private void printSummary(MigrationReport report, boolean dryRun) {
        getLog().info("================ concat:migrate 요약 ================");
        getLog().info("변환: " + report.getConvertedCount() + "건, 보류: "
                + report.getManualReviews().size() + "건");
        for (Map.Entry<PatternType, Integer> e : report.getPatternDistribution().entrySet()) {
            getLog().info("  패턴 " + e.getKey() + ": " + e.getValue() + "건");
        }
        if (dryRun) {
            getLog().info("---- dry-run diff ----");
            for (Map.Entry<String, String> e : report.getDiffs().entrySet()) {
                getLog().info("\n" + e.getValue());
            }
            getLog().info("apply 하려면: mvn concat:migrate -Dconcat.mode=apply");
        } else {
            for (String f : report.getWrittenFiles()) {
                getLog().info("  수정됨: " + f);
            }
            getLog().info("백업 위치: " + backupDir);
        }
        if (!report.getManualReviews().isEmpty()) {
            getLog().warn("보류 " + report.getManualReviews().size() + "건 → " + manualReviewPath());
        }
        getLog().info("=====================================================");
    }
}
