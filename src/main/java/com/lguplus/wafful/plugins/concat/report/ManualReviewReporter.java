package com.lguplus.wafful.plugins.concat.report;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.lguplus.wafful.plugins.concat.migrate.MigrationReport;
import com.lguplus.wafful.plugins.concat.util.Json;

/**
 * 변환 보류 내역을 {@code manual-review.json}으로 기록한다 (§6, FR-M-08).
 * (위치, 사유코드, 스니펫, AUTO추천패턴)
 */
public final class ManualReviewReporter {

    public void write(Path output, List<MigrationReport.ManualReviewItem> items) throws IOException {
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        try (Writer w = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            w.write(render(items));
        }
    }

    public String render(List<MigrationReport.ManualReviewItem> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"manualReviewCount\": ").append(items.size()).append(",\n");
        sb.append("  \"items\": [");
        for (int i = 0; i < items.size(); i++) {
            MigrationReport.ManualReviewItem it = items.get(i);
            sb.append(i == 0 ? "\n" : ",\n");
            sb.append("    {\n");
            sb.append("      \"class\": ").append(Json.str(it.finding.getClassName())).append(",\n");
            sb.append("      \"method\": ").append(Json.str(it.finding.getMethodName())).append(",\n");
            sb.append("      \"line\": ").append(it.finding.getLine()).append(",\n");
            sb.append("      \"arity\": ").append(it.finding.getArity()).append(",\n");
            sb.append("      \"reasonCode\": ").append(Json.str(it.reasonCode)).append(",\n");
            sb.append("      \"recommendedPattern\": ").append(Json.str(it.recommendedPattern)).append(",\n");
            sb.append("      \"snippet\": ").append(Json.str(it.snippet)).append("\n");
            sb.append("    }");
        }
        sb.append(items.isEmpty() ? "]\n" : "\n  ]\n");
        sb.append("}\n");
        return sb.toString();
    }
}
