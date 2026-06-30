package com.lguplus.wafful.plugins.concat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;

import com.lguplus.wafful.plugins.concat.detect.BytecodeScanner;
import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.PatternSelector;
import com.lguplus.wafful.plugins.concat.report.ConsoleReporter;
import com.lguplus.wafful.plugins.concat.report.HtmlReporter;
import com.lguplus.wafful.plugins.concat.report.JsonReporter;

/**
 * findings.json/HTML 리포트만 (재)생성하는 Goal (§2.2 concat:report).
 * 빌드 실패를 일으키지 않으며 소스도 건드리지 않는다 (NFR-04).
 */
@Mojo(name = "report", threadSafe = true)
public class ReportMojo extends AbstractConcatMojo {

    @Override
    public void execute() throws MojoExecutionException {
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

        // 리포트에 AUTO 추천 패턴을 표기(§4.2). 바이트코드만으로 추정 가능한 범위.
        PatternSelector selector = new PatternSelector();
        for (Finding f : findings) {
            f.setRecommendedPattern(selector.recommendFromBytecode(f).name());
        }

        new ConsoleReporter().report(getLog(), findings, threshold);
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
    }
}
