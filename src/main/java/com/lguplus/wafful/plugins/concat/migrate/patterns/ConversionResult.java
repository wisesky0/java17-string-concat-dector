package com.lguplus.wafful.plugins.concat.migrate.patterns;

import java.util.ArrayList;
import java.util.List;

import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.stmt.Statement;

/**
 * 패턴 변환 결과(통합 모델).
 *
 * <p>모든 패턴은 "concat 루트 표현식을 {@code replacementExpr}로 치환"하는 형태로 표현된다.
 * BUILDER_STMT는 추가로 {@code precedingStatements}(StringBuilder 선언 + append 문)를
 * 감싸는 문장 앞에 삽입한 뒤, 루트를 {@code sb.toString()}으로 치환한다.
 * 이렇게 하면 대입/리턴/인자 등 어떤 위치든 R-06(위치 보존)을 만족한다.
 */
public final class ConversionResult {

    private final PatternType usedPattern;
    private final Expression replacementExpr;
    private final List<Statement> precedingStatements;
    private final String skipReason;

    private ConversionResult(PatternType usedPattern, Expression replacementExpr,
                             List<Statement> precedingStatements, String skipReason) {
        this.usedPattern = usedPattern;
        this.replacementExpr = replacementExpr;
        this.precedingStatements = precedingStatements;
        this.skipReason = skipReason;
    }

    /** 표현식 한 개로 치환(CHAIN/TEXT_BLOCK). */
    public static ConversionResult expression(PatternType type, Expression expr) {
        return new ConversionResult(type, expr, new ArrayList<>(), null);
    }

    /** 선행 문장 삽입 + 표현식 치환(BUILDER_STMT). */
    public static ConversionResult withPreceding(PatternType type, List<Statement> preceding, Expression expr) {
        return new ConversionResult(type, expr, preceding, null);
    }

    /** 변환 보류. */
    public static ConversionResult skipped(String reason) {
        return new ConversionResult(null, null, new ArrayList<>(), reason);
    }

    public boolean isSkipped() {
        return skipReason != null;
    }

    public boolean hasPrecedingStatements() {
        return precedingStatements != null && !precedingStatements.isEmpty();
    }

    public PatternType getUsedPattern() {
        return usedPattern;
    }

    public Expression getReplacementExpr() {
        return replacementExpr;
    }

    public List<Statement> getPrecedingStatements() {
        return precedingStatements;
    }

    public String getSkipReason() {
        return skipReason;
    }
}
