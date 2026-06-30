package com.lguplus.wafful.plugins.concat.report;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.lguplus.wafful.plugins.concat.detect.Finding;

/**
 * findings를 사람이 보기 좋은 단일 HTML 파일로 출력한다 (FR-D-08, S8 선택 항목).
 * 외부 CSS/JS 없이 인라인 스타일만 사용(폐쇄망 친화).
 */
public final class HtmlReporter {

    public void write(Path output, List<Finding> findings, int threshold) throws IOException {
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        try (Writer w = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            w.write(render(findings, threshold));
        }
    }

    public String render(List<Finding> findings, int threshold) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html>\n<html lang=\"ko\"><head><meta charset=\"UTF-8\">\n");
        sb.append("<title>String-Concat High-Arity 리포트</title>\n");
        sb.append("<style>\n")
          .append("body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;margin:24px;color:#222;}\n")
          .append("h1{font-size:20px;} .meta{color:#666;margin-bottom:16px;}\n")
          .append("table{border-collapse:collapse;width:100%;}\n")
          .append("th,td{border:1px solid #ddd;padding:6px 10px;text-align:left;font-size:13px;}\n")
          .append("th{background:#f4f4f4;} tr:nth-child(even){background:#fafafa;}\n")
          .append(".sev-high{color:#b00020;font-weight:bold;} .sev-mid{color:#c47f00;}\n")
          .append(".empty{color:#2e7d32;font-weight:bold;}\n")
          .append("</style>\n</head>\n<body>\n");
        sb.append("<h1>String-Concat High-Arity 탐지 리포트 (JDK-8327247)</h1>\n");
        sb.append("<div class=\"meta\">threshold = ").append(threshold)
          .append(" &middot; 위반 ").append(findings.size()).append("건</div>\n");

        if (findings.isEmpty()) {
            sb.append("<p class=\"empty\">위반 없음 — high-arity concat이 발견되지 않았습니다.</p>\n");
        } else {
            sb.append("<table>\n<thead><tr>")
              .append("<th>arity</th><th>line</th><th>FQCN</th><th>method</th>")
              .append("<th>추천 패턴</th><th>source</th></tr></thead>\n<tbody>\n");
            for (Finding f : findings) {
                // §1.2 실질 위험: arity 30~40 이상은 강조.
                String sev = f.getArity() >= 40 ? "sev-high" : (f.getArity() >= 30 ? "sev-mid" : "");
                sb.append("<tr>")
                  .append("<td class=\"").append(sev).append("\">").append(f.getArity()).append("</td>")
                  .append("<td>").append(f.getLine()).append("</td>")
                  .append("<td>").append(esc(f.getClassName())).append("</td>")
                  .append("<td>").append(esc(f.getMethodName())).append("</td>")
                  .append("<td>").append(esc(nz(f.getRecommendedPattern()))).append("</td>")
                  .append("<td>").append(esc(f.getSourceRelativePath())).append("</td>")
                  .append("</tr>\n");
            }
            sb.append("</tbody>\n</table>\n");
        }
        sb.append("</body></html>\n");
        return sb.toString();
    }

    private static String nz(String s) {
        return s == null ? "-" : s;
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
