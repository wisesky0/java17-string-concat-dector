package com.lguplus.wafful.plugins.concat.migrate.patterns;

import java.util.ArrayList;
import java.util.List;

import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.Statement;

import com.lguplus.wafful.plugins.concat.migrate.ConcatChain;

/**
 * 패턴 2: {@code BUILDER_STMT} — append 분리문(초고 arity / 가독성, §4.1).
 *
 * <pre>
 * StringBuilder sb = new StringBuilder(256);
 * sb.append("SELECT ");
 * sb.append(c1);
 * ...
 * String sql = sb.toString();   // concat 루트는 sb.toString()으로 치환
 * </pre>
 *
 * StringBuilder 선언 + append 문들을 감싸는 문장 앞에 삽입(hoist)하고, concat 루트는
 * {@code sb.toString()} 표현식으로 치환한다. 따라서 위치(대입/리턴/인자)가 보존된다(R-06).
 * 블록 안이 아니어서 hoist가 불가능하면 보류 코드 {@code STMT_NO_BLOCK}를 반환한다.
 */
public final class BuilderStmtPattern implements ConversionPattern {

    @Override
    public PatternType type() {
        return PatternType.BUILDER_STMT;
    }

    @Override
    public ConversionResult convert(ConcatChain chain, ConversionContext ctx) {
        if (!ctx.canHoist()) {
            return ConversionResult.skipped("STMT_NO_BLOCK");
        }
        String sb = ctx.getSbName();
        List<Statement> preceding = new ArrayList<>();

        // StringBuilder sb = new StringBuilder(cap);
        VariableDeclarator decl = new VariableDeclarator(
                Builders.stringBuilderType(), sb, Builders.newStringBuilder(chain, ctx.isWithCapacity()));
        preceding.add(new ExpressionStmt(new VariableDeclarationExpr(decl)));

        // sb.append(op);  (각 피연산자마다 한 문장)
        for (Expression op : chain.getOperands()) {
            MethodCallExpr call = new MethodCallExpr(Builders.name(sb), "append", new NodeList<>(op.clone()));
            preceding.add(new ExpressionStmt(call));
        }

        // 치환 표현식: sb.toString()
        MethodCallExpr toString = new MethodCallExpr(Builders.name(sb), "toString");
        return ConversionResult.withPreceding(PatternType.BUILDER_STMT, preceding, toString);
    }
}
