package com.lguplus.wafful.plugins.concat.report;

/**
 * 지역적 변경에 대한 간결한 unified-style diff 생성기.
 * LexicalPreservingPrinter가 미변경 라인을 그대로 보존하므로, 공통 접두/접미를 제외한
 * 변경 구간만 컨텍스트와 함께 출력한다 (FR-M-07 dry-run).
 */
public final class DiffReporter {

    private static final int CONTEXT = 3;

    public String unifiedDiff(String path, String before, String after) {
        if (before.equals(after)) {
            return "";
        }
        String[] a = before.split("\n", -1);
        String[] b = after.split("\n", -1);

        int prefix = 0;
        while (prefix < a.length && prefix < b.length && a[prefix].equals(b[prefix])) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < (a.length - prefix) && suffix < (b.length - prefix)
                && a[a.length - 1 - suffix].equals(b[b.length - 1 - suffix])) {
            suffix++;
        }

        int aStart = Math.max(0, prefix - CONTEXT);
        int aEnd = a.length - suffix;
        int bEnd = b.length - suffix;

        StringBuilder sb = new StringBuilder();
        sb.append("--- a/").append(path).append('\n');
        sb.append("+++ b/").append(path).append('\n');
        sb.append("@@ -").append(prefix + 1).append(" +").append(prefix + 1).append(" @@\n");

        // 앞쪽 컨텍스트
        for (int i = aStart; i < prefix; i++) {
            sb.append(' ').append(a[i]).append('\n');
        }
        // 삭제 라인
        for (int i = prefix; i < aEnd; i++) {
            sb.append('-').append(a[i]).append('\n');
        }
        // 추가 라인
        for (int i = prefix; i < bEnd; i++) {
            sb.append('+').append(b[i]).append('\n');
        }
        // 뒤쪽 컨텍스트
        int ctxEnd = Math.min(a.length, aEnd + CONTEXT);
        for (int i = aEnd; i < ctxEnd; i++) {
            sb.append(' ').append(a[i]).append('\n');
        }
        return sb.toString();
    }
}
