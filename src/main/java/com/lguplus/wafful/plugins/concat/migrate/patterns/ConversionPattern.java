package com.lguplus.wafful.plugins.concat.migrate.patterns;

import com.lguplus.wafful.plugins.concat.migrate.ConcatChain;

/**
 * 변환 패턴 공통 인터페이스 (§8 patterns/ConversionPattern).
 */
public interface ConversionPattern {

    PatternType type();

    /**
     * 평탄화된 concat 체인을 해당 패턴으로 변환한다.
     *
     * @param chain 평탄화된 체인(좌→우 순서 보존)
     * @param ctx   부가 정보(용량 힌트, 감싸는 문장 종류 등)
     * @return 변환 결과(표현식/문장 치환) 또는 보류
     */
    ConversionResult convert(ConcatChain chain, ConversionContext ctx);
}
