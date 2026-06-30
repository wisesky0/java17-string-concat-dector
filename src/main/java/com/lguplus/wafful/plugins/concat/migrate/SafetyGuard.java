package com.lguplus.wafful.plugins.concat.migrate;

import java.util.List;
import java.util.Optional;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.DoubleLiteralExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.LongLiteralExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;

/**
 * §6 자동 변환 보류 판정. 보류 시 사유코드(SK-xx)를 반환하고, 안전하면 빈 Optional을 반환한다.
 * 보수적으로 동작하여 의심스러우면 변환하지 않는다(NFR-04 무손실 원칙과 정합).
 */
public final class SafetyGuard {

    /**
     * @param chain        평탄화된 concat 체인
     * @param bytecodeArity Phase 1에서 확정한 동적 arity (교차검증용)
     * @return 보류 사유코드(SK-xx) 또는 빈 값(안전)
     */
    public Optional<String> check(ConcatChain chain, int bytecodeArity) {
        List<Expression> ops = chain.getOperands();

        // SK-03: 전부 컴파일타임 상수면 indy 미생성(폴딩). 변환 대상 아님.
        boolean allConst = ops.stream().allMatch(ConcatChain::isCompileTimeStringConstant);
        if (allConst) {
            return Optional.of("SK-03");
        }

        // SK-06: 입력측에 텍스트블록 포함 — 포맷 보존 난이도.
        if (chain.containsTextBlock()) {
            return Optional.of("SK-06");
        }

        // SK-01: 첫 두 피연산자가 모두 숫자형 리터럴 → 산술 vs concat 모호.
        if (ops.size() >= 2 && isNumericLiteral(ops.get(0)) && isNumericLiteral(ops.get(1))) {
            return Optional.of("SK-01");
        }

        // SK-02: 부수효과 가능 메서드 호출 포함 → 평가 순서/시점 검증 필요(보수적 보류).
        for (Expression op : ops) {
            if (op.findFirst(MethodCallExpr.class).isPresent()
                    || op.findFirst(ObjectCreationExpr.class).isPresent()) {
                return Optional.of("SK-02");
            }
        }

        // SK-04: 어노테이션 값/상수식 컨텍스트 → StringBuilder 사용 불가.
        if (inAnnotationContext(chain.getRoot())) {
            return Optional.of("SK-04");
        }

        // SK-05: bytecode arity ↔ AST 동적 피연산자 수 불일치 → 자동분할/상수폴딩 의심.
        if (chain.dynamicArity() != bytecodeArity) {
            return Optional.of("SK-05");
        }

        return Optional.empty();
    }

    private static boolean isNumericLiteral(Expression e) {
        return e instanceof IntegerLiteralExpr
                || e instanceof LongLiteralExpr
                || e instanceof DoubleLiteralExpr;
    }

    private static boolean inAnnotationContext(Node node) {
        Optional<Node> p = node.getParentNode();
        while (p.isPresent()) {
            if (p.get() instanceof AnnotationExpr) {
                return true;
            }
            p = p.get().getParentNode();
        }
        return false;
    }
}
