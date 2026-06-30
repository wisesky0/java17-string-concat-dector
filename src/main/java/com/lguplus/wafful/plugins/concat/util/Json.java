package com.lguplus.wafful.plugins.concat.util;

/**
 * 외부 의존성 없이 결정적(NFR-06) JSON 문자열을 만들기 위한 최소 유틸.
 * 폐쇄망(NFR-02)에서 추가 라이브러리 도입을 피하기 위해 직접 구현한다.
 */
public final class Json {

    private Json() {
    }

    /** JSON 문자열 리터럴로 이스케이프(따옴표 포함). null은 {@code null} 리터럴. */
    public static String str(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n");  break;
                case '\r': sb.append("\\r");  break;
                case '\t': sb.append("\\t");  break;
                case '\b': sb.append("\\b");  break;
                case '\f': sb.append("\\f");  break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
