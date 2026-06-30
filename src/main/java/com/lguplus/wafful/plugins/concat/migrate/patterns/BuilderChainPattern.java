package com.lguplus.wafful.plugins.concat.migrate.patterns;

import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;

import com.lguplus.wafful.plugins.concat.migrate.ConcatChain;

/**
 * 패턴 1: {@code BUILDER_CHAIN} — StringBuilder 메서드 체인(범용 기본, §4.1).
 *
 * <pre>
 * new StringBuilder().append("SELECT ").append(c1)...append(cN).append(" FROM t").toString()
 * </pre>
 *
 * 표현식 하나로 치환되므로 대입/리턴/인자 어느 위치든 자연히 보존된다(R-06).
 */
public final class BuilderChainPattern implements ConversionPattern {

    @Override
    public PatternType type() {
        return PatternType.BUILDER_CHAIN;
    }

    @Override
    public ConversionResult convert(ConcatChain chain, ConversionContext ctx) {
        Expression expr = Builders.newStringBuilder(chain, ctx.isWithCapacity());
        for (Expression op : chain.getOperands()) {
            expr = Builders.append(expr, op);
        }
        MethodCallExpr toString = new MethodCallExpr(expr, "toString");
        return ConversionResult.expression(PatternType.BUILDER_CHAIN, toString);
    }
}
