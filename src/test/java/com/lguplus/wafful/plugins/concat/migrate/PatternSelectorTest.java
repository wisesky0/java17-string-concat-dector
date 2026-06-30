package com.lguplus.wafful.plugins.concat.migrate;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.BinaryExpr;

import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;

/**
 * T-07: §4.2 AUTO 휴리스틱대로 패턴이 선택된다.
 */
public class PatternSelectorTest {

    private final PatternSelector selector = new PatternSelector();
    private final JavaParser parser = new JavaParser(
            new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17));

    private ConcatChain rootIn(String classSource) {
        CompilationUnit cu = parser.parse(classSource).getResult().orElseThrow();
        BinaryExpr root = cu.findAll(BinaryExpr.class).stream()
                .filter(b -> b.getOperator() == BinaryExpr.Operator.PLUS)
                .filter(b -> !(b.getParentNode().orElse(null) instanceof BinaryExpr))
                .findFirst().orElseThrow();
        return ConcatChain.flatten(root);
    }

    private static String manyVars(int n) {
        StringBuilder sb = new StringBuilder("\"x\"");
        for (int i = 0; i < n; i++) {
            sb.append(" + c").append(i);
        }
        return sb.toString();
    }

    @Test
    public void veryHighArityChoosesBuilderStmt() {
        ConcatChain c = rootIn("class C { String m(){ return " + manyVars(42) + "; } }");
        assertEquals(PatternType.BUILDER_STMT, selector.recommend(c));
    }

    @Test
    public void inLoopChoosesBuilderStmt() {
        ConcatChain c = rootIn(
                "class C { void m(String a, String b, String d){ "
                + "for(int i=0;i<3;i++){ String s = \"x\" + a + b + d; } } }");
        assertEquals(PatternType.BUILDER_STMT, selector.recommend(c));
    }

    @Test
    public void literalHeavyFewVarsChoosesTextBlock() {
        // 50자 리터럴 + 변수 2개 → literalRatio ≈ 0.61 (>=0.6), vars<=15, 비루프
        String lit = "\"0123456789012345678901234567890123456789012345678\"";
        ConcatChain c = rootIn("class C { String m(String a, String b){ return " + lit + " + a + b; } }");
        assertEquals(PatternType.TEXT_BLOCK, selector.recommend(c));
    }

    @Test
    public void defaultChoosesBuilderChain() {
        ConcatChain c = rootIn("class C { String m(String a, String b, String d, String e, String f){ "
                + "return \"x\" + a + b + d + e + f; } }");
        assertEquals(PatternType.BUILDER_CHAIN, selector.recommend(c));
    }

    @Test
    public void bytecodeOnlyRecommendation() {
        Finding low = new Finding("C", "m", "()V", 1, 25, "()Ljava/lang/String;");
        Finding high = new Finding("C", "m", "()V", 1, 41, "()Ljava/lang/String;");
        assertEquals(PatternType.BUILDER_CHAIN, selector.recommendFromBytecode(low));
        assertEquals(PatternType.BUILDER_STMT, selector.recommendFromBytecode(high));
    }
}
