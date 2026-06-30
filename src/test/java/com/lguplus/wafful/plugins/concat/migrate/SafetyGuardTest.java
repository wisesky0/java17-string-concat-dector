package com.lguplus.wafful.plugins.concat.migrate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Optional;

import org.junit.Test;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;

/**
 * T-06: 자동 변환 보류 케이스(SK-01~06)를 SafetyGuard가 정확히 판정한다.
 * (SK-07은 TEXT_BLOCK 전용으로 MigrationSkipTest에서 종단 검증)
 */
public class SafetyGuardTest {

    private final SafetyGuard guard = new SafetyGuard();
    private final JavaParser parser = new JavaParser(
            new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17));

    private ConcatChain chainOfExpr(String expr) {
        Expression e = parser.parseExpression(expr).getResult().orElseThrow();
        BinaryExpr root = firstPlusRoot(e.findCompilationUnit().orElse(null), e);
        return ConcatChain.flatten(root);
    }

    private ConcatChain chainInClass(String classSource) {
        CompilationUnit cu = parser.parse(classSource).getResult().orElseThrow();
        BinaryExpr root = cu.findAll(BinaryExpr.class).stream()
                .filter(b -> b.getOperator() == BinaryExpr.Operator.PLUS)
                .filter(b -> !(b.getParentNode().orElse(null) instanceof BinaryExpr))
                .findFirst().orElseThrow();
        return ConcatChain.flatten(root);
    }

    private static BinaryExpr firstPlusRoot(CompilationUnit cu, Expression e) {
        if (e instanceof BinaryExpr && ((BinaryExpr) e).getOperator() == BinaryExpr.Operator.PLUS) {
            return (BinaryExpr) e;
        }
        throw new IllegalArgumentException("not a plus chain: " + e);
    }

    @Test
    public void sk01_firstTwoNumericLiterals() {
        ConcatChain c = chainOfExpr("1 + 2 + \"x\" + c");
        Optional<String> r = guard.check(c, c.dynamicArity());
        assertEquals(Optional.of("SK-01"), r);
    }

    @Test
    public void sk02_methodCallOperand() {
        ConcatChain c = chainOfExpr("\"a\" + foo() + b");
        Optional<String> r = guard.check(c, c.dynamicArity());
        assertEquals(Optional.of("SK-02"), r);
    }

    @Test
    public void sk03_allConstantsFolded() {
        ConcatChain c = chainOfExpr("\"a\" + \"b\" + \"c\"");
        Optional<String> r = guard.check(c, 0);
        assertEquals(Optional.of("SK-03"), r);
    }

    @Test
    public void sk05_arityMismatch() {
        ConcatChain c = chainOfExpr("\"a\" + b + c");
        // bytecode arity를 일부러 불일치(3)로 → SK-05
        Optional<String> r = guard.check(c, 3);
        assertEquals(Optional.of("SK-05"), r);
    }

    @Test
    public void sk06_textBlockInInput() {
        ConcatChain c = chainOfExpr("\"\"\"\nhead\"\"\" + b + c");
        Optional<String> r = guard.check(c, c.dynamicArity());
        assertEquals(Optional.of("SK-06"), r);
    }

    @Test
    public void sk04_annotationContext() {
        ConcatChain c = chainInClass("@Ann(\"a\" + x + y) class C {}");
        Optional<String> r = guard.check(c, c.dynamicArity());
        assertEquals(Optional.of("SK-04"), r);
    }

    @Test
    public void safeChainPasses() {
        ConcatChain c = chainOfExpr("\"SELECT \" + a + \", \" + b + \" FROM t\"");
        Optional<String> r = guard.check(c, c.dynamicArity());
        assertFalse("안전한 체인은 보류되지 않아야 함", r.isPresent());
        assertTrue(c.dynamicArity() == 2);
    }
}
