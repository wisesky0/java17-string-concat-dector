package com.lguplus.wafful.plugins.concat.migrate;

import java.util.Optional;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.WhileStmt;

import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;

/**
 * §4.2 AUTO 휴리스틱으로 변환 패턴을 추천한다.
 *
 * <pre>
 * if (isInLoop || arity &gt;= 40)                 → BUILDER_STMT
 * else if (literalRatio &gt;= 0.6 &amp;&amp; vars &lt;= 15) → TEXT_BLOCK
 * else                                            → BUILDER_CHAIN
 * </pre>
 */
public final class PatternSelector {

    private static final int VERY_HIGH_ARITY = 40;
    private static final double LITERAL_RATIO_THRESHOLD = 0.6;
    private static final int TEXT_BLOCK_MAX_VARS = 15;

    /** AST 정보를 활용한 정식 추천(§4.2). */
    public PatternType recommend(ConcatChain chain) {
        int arity = chain.dynamicArity();
        boolean inLoop = isInLoop(chain.getRoot());
        if (inLoop || arity >= VERY_HIGH_ARITY) {
            return PatternType.BUILDER_STMT;
        }
        if (chain.literalRatio() >= LITERAL_RATIO_THRESHOLD && arity <= TEXT_BLOCK_MAX_VARS) {
            return PatternType.TEXT_BLOCK;
        }
        return PatternType.BUILDER_CHAIN;
    }

    /**
     * AST 없이 bytecode arity만으로 추천(리포트 표기용). loop/literalRatio를 알 수 없으므로
     * arity만으로 STMT/CHAIN을 구분한다.
     */
    public PatternType recommendFromBytecode(Finding f) {
        return f.getArity() >= VERY_HIGH_ARITY ? PatternType.BUILDER_STMT : PatternType.BUILDER_CHAIN;
    }

    /** 사용자 지정 pattern과 AUTO 추천을 결합해 실제 적용할 패턴을 결정한다. */
    public PatternType resolve(PatternType requested, ConcatChain chain) {
        if (requested == null || requested == PatternType.AUTO) {
            return recommend(chain);
        }
        return requested;
    }

    private static boolean isInLoop(Node node) {
        Optional<Node> p = node.getParentNode();
        while (p.isPresent()) {
            Node n = p.get();
            if (n instanceof ForStmt || n instanceof ForEachStmt
                    || n instanceof WhileStmt || n instanceof DoStmt) {
                return true;
            }
            p = n.getParentNode();
        }
        return false;
    }
}
