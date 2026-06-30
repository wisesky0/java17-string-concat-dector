package com.lguplus.wafful.plugins.concat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

import com.lguplus.wafful.plugins.concat.detect.BytecodeScanner;
import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.report.ConsoleReporter;
import com.lguplus.wafful.plugins.concat.report.HtmlReporter;
import com.lguplus.wafful.plugins.concat.report.JsonReporter;

/**
 * Phase 1 Goal. {@code xxx.jar.original}을 ASM으로 스캔하여 high-arity concat을 탐지하고
 * findings.json/콘솔/HTML 리포트를 생성한다. {@code failOnFound=true}면 빌드를 실패시킨다.
 *
 * <p>기본 바인딩: {@code verify} (§2.4.4 — .original은 package 이후 생성).
 */
@Mojo(name = "detect", defaultPhase = LifecyclePhase.VERIFY,
        requiresDependencyResolution = ResolutionScope.NONE, threadSafe = true)
public class DetectMojo extends AbstractConcatMojo {

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        // FR-IN-06: 입력 파일 부재 시 명확한 메시지로 실패.
        if (!Files.exists(inputJarPath())) {
            throw new MojoExecutionException(
                    "입력 파일이 없습니다: " + inputJar
                    + " — xxx.jar.original 없음. Spring Boot package(repackage) 선행이 필요합니다.");
        }

        List<Finding> findings;
        try {
            findings = new BytecodeScanner(threshold, includes, excludes).scan(inputJarPath());
        } catch (IOException e) {
            throw new MojoExecutionException("바이트코드 스캔 실패: " + inputJar, e);
        }

        // 콘솔 표
        new ConsoleReporter().report(getLog(), findings, threshold);

        // findings.json + (선택) HTML
        try {
            new JsonReporter().write(findingsJsonPath(), findings, threshold);
            getLog().info("findings.json → " + findingsJsonPath());
            if (generateHtml) {
                new HtmlReporter().write(findingsHtmlPath(), findings, threshold);
                getLog().info("HTML 리포트 → " + findingsHtmlPath());
            }
        } catch (IOException e) {
            throw new MojoExecutionException("리포트 작성 실패", e);
        }

        // FR-D-10: failOnFound 이면 빌드 실패.
        if (failOnFound && !findings.isEmpty()) {
            throw new MojoFailureException(
                    "high-arity string concat " + findings.size() + "건 발견 (threshold=" + threshold + "). "
                    + "mvn concat:migrate 로 변환하거나 threshold/예외를 조정하세요.");
        }
    }
}
