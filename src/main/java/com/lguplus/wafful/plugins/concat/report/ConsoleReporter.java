package com.lguplus.wafful.plugins.concat.report;

import java.util.List;

import org.apache.maven.plugin.logging.Log;

import com.lguplus.wafful.plugins.concat.detect.Finding;

/**
 * findings를 Maven {@link Log}로 표 형태 출력한다 (FR-D-08, NFR-08).
 */
public final class ConsoleReporter {

    public void report(Log log, List<Finding> findings, int threshold) {
        log.info("================ String-Concat High-Arity 탐지 결과 ================");
        log.info(String.format("threshold=%d, 위반 %d건 (arity 내림차순)", threshold, findings.size()));
        if (findings.isEmpty()) {
            log.info("위반 없음 — high-arity concat이 발견되지 않았습니다.");
            log.info("====================================================================");
            return;
        }
        log.info(String.format("%-6s | %-7s | %s", "arity", "line", "위치 (FQCN#method)"));
        log.info("-------+---------+-------------------------------------------------");
        for (Finding f : findings) {
            String pattern = f.getRecommendedPattern() == null ? "" : "  [추천:" + f.getRecommendedPattern() + "]";
            log.info(String.format("%-6d | %-7d | %s#%s%s",
                    f.getArity(), f.getLine(), f.getClassName(), f.getMethodName(), pattern));
        }
        log.info("====================================================================");
    }
}
