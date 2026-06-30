package com.lguplus.wafful.plugins.concat.report;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.util.Json;

/**
 * findings를 {@code findings.json}으로 직렬화한다 (FR-D-08).
 * 결정적 출력(NFR-06): 입력이 같으면 바이트까지 동일.
 */
public final class JsonReporter {

    /** findings를 지정 경로에 기록한다. 상위 디렉터리는 자동 생성. */
    public void write(Path output, List<Finding> findings, int threshold) throws IOException {
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        try (Writer w = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            w.write(render(findings, threshold));
        }
    }

    /** 직렬화 문자열을 만든다(테스트 편의를 위해 분리). */
    public String render(List<Finding> findings, int threshold) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"threshold\": ").append(threshold).append(",\n");
        sb.append("  \"findingCount\": ").append(findings.size()).append(",\n");
        sb.append("  \"findings\": [");
        for (int i = 0; i < findings.size(); i++) {
            Finding f = findings.get(i);
            sb.append(i == 0 ? "\n" : ",\n");
            sb.append("    {\n");
            sb.append("      \"class\": ").append(Json.str(f.getClassName())).append(",\n");
            sb.append("      \"method\": ").append(Json.str(f.getMethodName())).append(",\n");
            sb.append("      \"methodDescriptor\": ").append(Json.str(f.getMethodDescriptor())).append(",\n");
            sb.append("      \"line\": ").append(f.getLine()).append(",\n");
            sb.append("      \"arity\": ").append(f.getArity()).append(",\n");
            sb.append("      \"concatDescriptor\": ").append(Json.str(f.getConcatDescriptor())).append(",\n");
            sb.append("      \"sourceFile\": ").append(Json.str(f.getSourceRelativePath())).append(",\n");
            sb.append("      \"recommendedPattern\": ").append(Json.str(f.getRecommendedPattern())).append("\n");
            sb.append("    }");
        }
        sb.append(findings.isEmpty() ? "]\n" : "\n  ]\n");
        sb.append("}\n");
        return sb.toString();
    }
}
