package com.lguplus.wafful.plugins.concat.util;

import java.util.List;

/**
 * Ant 스타일 glob({@code **}, {@code *})을 엔트리 경로에 적용하는 경량 매처.
 *
 * <p>{@code **}는 슬래시를 포함한 임의 경로, {@code *}는 슬래시를 제외한 임의 문자열,
 * {@code ?}는 단일 문자(슬래시 제외)에 대응한다. includes가 비어 있으면 전부 포함으로 본다.
 */
public final class GlobMatcher {

    private GlobMatcher() {
    }

    /**
     * @param path     검사 대상 경로 (예: {@code com/lguplus/sample/Foo.class})
     * @param includes 포함 패턴(비면 전체 포함)
     * @param excludes 제외 패턴(우선 적용)
     */
    public static boolean matches(String path, List<String> includes, List<String> excludes) {
        String normalized = path.replace('\\', '/');
        if (excludes != null) {
            for (String ex : excludes) {
                if (matchOne(normalized, ex)) {
                    return false;
                }
            }
        }
        if (includes == null || includes.isEmpty()) {
            return true;
        }
        for (String in : includes) {
            if (matchOne(normalized, in)) {
                return true;
            }
        }
        return false;
    }

    /** 단일 glob 패턴 매칭. */
    public static boolean matchOne(String path, String glob) {
        if (glob == null || glob.isEmpty()) {
            return false;
        }
        return path.matches(toRegex(glob.replace('\\', '/')));
    }

    private static String toRegex(String glob) {
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*':
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                        // ** : 슬래시 포함 임의 경로. 뒤따르는 '/'는 선택적으로 흡수.
                        sb.append(".*");
                        i++;
                        if (i + 1 < glob.length() && glob.charAt(i + 1) == '/') {
                            i++;
                        }
                    } else {
                        // * : 슬래시 제외
                        sb.append("[^/]*");
                    }
                    break;
                case '?':
                    sb.append("[^/]");
                    break;
                case '.': case '(': case ')': case '+': case '|': case '^':
                case '$': case '@': case '%': case '{': case '}': case '[':
                case ']': case '\\':
                    sb.append('\\').append(c);
                    break;
                default:
                    sb.append(c);
            }
        }
        sb.append('$');
        return sb.toString();
    }
}
