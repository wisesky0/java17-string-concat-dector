package com.lguplus.wafful.plugins.concat.migrate.patterns;

import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;

import com.lguplus.wafful.plugins.concat.migrate.ConcatChain;

/**
 * StringBuilder 생성/append 표현식 조립 헬퍼. (R-02 용량 힌트, R-03 오버로드 보존)
 */
final class Builders {

    private Builders() {
    }

    static ClassOrInterfaceType stringBuilderType() {
        return new ClassOrInterfaceType(null, "StringBuilder");
    }

    /** {@code new StringBuilder()} 또는 용량 힌트 포함 {@code new StringBuilder(cap)}. */
    static ObjectCreationExpr newStringBuilder(ConcatChain chain, boolean withCapacity) {
        ObjectCreationExpr oce = new ObjectCreationExpr();
        oce.setType(stringBuilderType());
        if (withCapacity) {
            int cap = capacity(chain);
            oce.setArguments(new NodeList<>(new IntegerLiteralExpr(Integer.toString(cap))));
        }
        return oce;
    }

    /** R-02: new StringBuilder(리터럴길이합 + 변수수*16). */
    static int capacity(ConcatChain chain) {
        return chain.literalCharCount() + chain.dynamicArity() * 16;
    }

    /** base에 {@code .append(operand)}를 붙인 새 표현식. operand는 복제하여 원본 트리와 분리. */
    static MethodCallExpr append(Expression base, Expression operand) {
        return new MethodCallExpr(base, "append", new NodeList<>(operand.clone()));
    }

    static NameExpr name(String n) {
        return new NameExpr(n);
    }
}
