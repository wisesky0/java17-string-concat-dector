package com.lguplus.wafful.plugins.concat.migrate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.CharLiteralExpr;
import com.github.javaparser.ast.expr.DoubleLiteralExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.LongLiteralExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;

/**
 * 좌결합 {@code +} 체인을 평탄화하여 순서 보존된 피연산자 목록으로 다룬다 (R-01).
 *
 * <p>"동적 arity"는 컴파일타임 상수가 아닌 피연산자 수로 정의하며, 이는 bytecode의
 * {@code makeConcatWithConstants} 인자 수와 대응한다(리터럴 상수는 recipe에 인라인되어 제외).
 */
public final class ConcatChain {

    private final BinaryExpr root;
    private final List<Expression> operands;

    private ConcatChain(BinaryExpr root, List<Expression> operands) {
        this.root = root;
        this.operands = operands;
    }

    /** PLUS 체인 루트로부터 평탄화한 체인을 만든다. */
    public static ConcatChain flatten(BinaryExpr root) {
        List<Expression> out = new ArrayList<>();
        collect(root, out);
        return new ConcatChain(root, out);
    }

    private static void collect(Expression e, List<Expression> out) {
        if (e instanceof BinaryExpr) {
            BinaryExpr b = (BinaryExpr) e;
            if (b.getOperator() == BinaryExpr.Operator.PLUS) {
                collect(b.getLeft(), out);
                collect(b.getRight(), out);
                return;
            }
        }
        out.add(e);
    }

    public BinaryExpr getRoot() {
        return root;
    }

    public List<Expression> getOperands() {
        return operands;
    }

    /** 동적(비상수) 피연산자 수 = bytecode arity와 대조할 값 (FR-M-03). */
    public int dynamicArity() {
        int n = 0;
        for (Expression op : operands) {
            if (!isCompileTimeStringConstant(op)) {
                n++;
            }
        }
        return n;
    }

    /** 리터럴(상수) 피연산자가 차지하는 추정 문자 수 — literalRatio 계산용(§4.2). */
    public int literalCharCount() {
        int n = 0;
        for (Expression op : operands) {
            if (op instanceof StringLiteralExpr) {
                n += ((StringLiteralExpr) op).getValue().length();
            } else if (op instanceof CharLiteralExpr) {
                n += 1;
            } else if (op instanceof IntegerLiteralExpr || op instanceof LongLiteralExpr
                    || op instanceof DoubleLiteralExpr || op instanceof BooleanLiteralExpr) {
                n += op.toString().length();
            }
        }
        return n;
    }

    /** literalRatio = 리터럴 문자수 / (리터럴 문자수 + 변수수*16) (R-02 추정과 일치). */
    public double literalRatio() {
        int lit = literalCharCount();
        int est = lit + dynamicArity() * 16;
        return est == 0 ? 0.0 : (double) lit / est;
    }

    /** 체인 안에 문자열/텍스트블록 리터럴이 하나라도 있는지 — string concat 확정 신호. */
    public boolean hasStringLiteral() {
        for (Expression op : operands) {
            if (op instanceof StringLiteralExpr || op instanceof TextBlockLiteralExpr) {
                return true;
            }
        }
        return false;
    }

    /** 텍스트블록 리터럴이 피연산자에 포함되어 있는지 (SK-06). */
    public boolean containsTextBlock() {
        for (Expression op : operands) {
            if (op instanceof TextBlockLiteralExpr) {
                return true;
            }
        }
        return false;
    }

    public Optional<Expression> first() {
        return operands.isEmpty() ? Optional.empty() : Optional.of(operands.get(0));
    }

    /** 컴파일타임 문자열 상수로 폴딩되는 리터럴(=recipe 인라인 대상)인지. */
    public static boolean isCompileTimeStringConstant(Expression e) {
        return e instanceof StringLiteralExpr
                || e instanceof CharLiteralExpr
                || e instanceof IntegerLiteralExpr
                || e instanceof LongLiteralExpr
                || e instanceof DoubleLiteralExpr
                || e instanceof BooleanLiteralExpr;
    }
}
