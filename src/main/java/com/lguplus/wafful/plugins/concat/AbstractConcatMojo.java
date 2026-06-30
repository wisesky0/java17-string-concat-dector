package com.lguplus.wafful.plugins.concat;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/**
 * detect/migrate/report 3개 Goal이 공유하는 파라미터와 헬퍼.
 *
 * <p>§3.1 파라미터 ↔ 시스템 프로퍼티 매핑을 그대로 반영한다.
 */
public abstract class AbstractConcatMojo extends AbstractMojo {

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    protected MavenProject project;

    /**
     * 입력 jar. 기본값은 Spring Boot repackage 산출물 {@code xxx.jar.original} (FR-IN-02).
     */
    @Parameter(property = "concat.inputJar",
            defaultValue = "${project.build.directory}/${project.build.finalName}.jar.original")
    protected java.io.File inputJar;

    /** arity 임계값 (기본 20). */
    @Parameter(property = "concat.threshold", defaultValue = "20")
    protected int threshold;

    /** 변환 패턴: AUTO|BUILDER_CHAIN|BUILDER_STMT|TEXT_BLOCK. */
    @Parameter(property = "concat.pattern", defaultValue = "AUTO")
    protected String pattern;

    /** StringBuilder 초기 용량 힌트 사용 여부 (R-02). */
    @Parameter(property = "concat.withCapacity", defaultValue = "true")
    protected boolean withCapacity;

    /** detect 시 위반 발견하면 빌드 실패 여부 (FR-D-10). */
    @Parameter(property = "concat.failOnFound", defaultValue = "false")
    protected boolean failOnFound;

    /** includes glob (엔트리 경로 기준). 비면 전체 포함. */
    @Parameter
    protected List<String> includes = new ArrayList<>();

    /** excludes glob (엔트리 경로 기준). */
    @Parameter
    protected List<String> excludes = new ArrayList<>();

    /** 리포트 출력 디렉터리. */
    @Parameter(property = "concat.outputDirectory", defaultValue = "${project.build.directory}")
    protected java.io.File outputDirectory;

    /** HTML 리포트 생성 여부. */
    @Parameter(property = "concat.generateHtml", defaultValue = "true")
    protected boolean generateHtml;

    /** apply 모드에서 원본 백업 디렉터리 (FR-M-07). */
    @Parameter(property = "concat.backupDir", defaultValue = "${project.build.directory}/concat-backup")
    protected java.io.File backupDir;

    protected Path inputJarPath() {
        return inputJar.toPath();
    }

    protected Path findingsJsonPath() {
        return outputDirectory.toPath().resolve("findings.json");
    }

    protected Path findingsHtmlPath() {
        return outputDirectory.toPath().resolve("concat-report.html");
    }

    protected Path manualReviewPath() {
        return outputDirectory.toPath().resolve("manual-review.json");
    }

    /** Phase 2 소스 매칭에 사용할 컴파일 소스 루트 목록 (FR-M-01). */
    protected List<Path> compileSourceRoots() {
        List<Path> roots = new ArrayList<>();
        List<String> raw = project != null ? project.getCompileSourceRoots() : null;
        if (raw != null) {
            for (String r : raw) {
                roots.add(Paths.get(r));
            }
        }
        return roots;
    }
}
