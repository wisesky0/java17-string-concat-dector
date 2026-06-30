package com.lguplus.wafful.plugins.concat.migrate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;

/**
 * Phase 2 변환 실행 요약 (FR-M-09). 변환/보류 내역, 패턴 분포, 파일별 diff를 담는다.
 */
public final class MigrationReport {

    /** 변환 보류 1건 기록(§6 manual-review.json 소스). */
    public static final class ManualReviewItem {
        public final Finding finding;
        public final String reasonCode;
        public final String snippet;
        public final String recommendedPattern;

        public ManualReviewItem(Finding finding, String reasonCode, String snippet, String recommendedPattern) {
            this.finding = finding;
            this.reasonCode = reasonCode;
            this.snippet = snippet;
            this.recommendedPattern = recommendedPattern;
        }
    }

    private int convertedCount;
    private final Map<PatternType, Integer> patternDistribution = new TreeMap<>();
    private final List<ManualReviewItem> manualReviews = new ArrayList<>();
    /** 파일별 unified diff(dry-run). */
    private final Map<String, String> diffs = new LinkedHashMap<>();
    /** apply 모드에서 실제 기록된 파일 경로. */
    private final List<String> writtenFiles = new ArrayList<>();

    public void recordConverted(PatternType pattern) {
        convertedCount++;
        patternDistribution.merge(pattern, 1, Integer::sum);
    }

    public void recordManualReview(ManualReviewItem item) {
        manualReviews.add(item);
    }

    public void recordDiff(String file, String diff) {
        diffs.put(file, diff);
    }

    public void recordWritten(String file) {
        writtenFiles.add(file);
    }

    public int getConvertedCount() {
        return convertedCount;
    }

    public Map<PatternType, Integer> getPatternDistribution() {
        return patternDistribution;
    }

    public List<ManualReviewItem> getManualReviews() {
        return manualReviews;
    }

    public Map<String, String> getDiffs() {
        return diffs;
    }

    public List<String> getWrittenFiles() {
        return writtenFiles;
    }
}
