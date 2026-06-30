package com.lguplus.wafful.plugins.concat.migrate.patterns;

/**
 * 변환 패턴 종류 (§4). {@code AUTO}는 휴리스틱 자동 선택을 의미하며 실제 변환 시에는
 * 구체 패턴(CHAIN/STMT/TEXT_BLOCK) 중 하나로 해소된다.
 */
public enum PatternType {
    AUTO,
    BUILDER_CHAIN,
    BUILDER_STMT,
    TEXT_BLOCK;

    public static PatternType parse(String s) {
        if (s == null || s.isBlank()) {
            return AUTO;
        }
        return PatternType.valueOf(s.trim().toUpperCase());
    }
}
