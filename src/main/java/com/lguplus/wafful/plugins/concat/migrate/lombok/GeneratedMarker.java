package com.lguplus.wafful.plugins.concat.migrate.lombok;

import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.type.Type;

/**
 * 생성한 {@code toString()}을 식별하기 위한 {@code @jakarta.annotation.Generated} 마커 헬퍼.
 *
 * <p>이 마커가 붙은 메서드만 "우리 생성물"로 간주하여 재실행 시 삭제 후 재생성(멱등, NFR-03)한다.
 * 사용자가 손수 작성한 {@code toString()}(마커 없음)은 절대 변경하지 않는다.
 * 결정성을 위해 타임스탬프({@code date})는 넣지 않는다(NFR-06).
 */
public final class GeneratedMarker {

    /** 마커 식별자. {@code @Generated(value=...)} 에 기록되어 우리 생성물임을 표시. */
    public static final String GENERATOR_ID = "com.lguplus.wafful.plugins:concat-migrator";
    /** 용도 구분자. {@code comments=...} 에 기록. */
    public static final String COMMENTS = "lombok-toString";

    private static final String ANNOTATION_FQN = "jakarta.annotation.Generated";

    private GeneratedMarker() {
    }

    /** {@code @jakarta.annotation.Generated(value="...", comments="lombok-toString")} 생성(FQN → import 불필요). */
    public static AnnotationExpr build() {
        NodeList<MemberValuePair> pairs = new NodeList<>();
        pairs.add(new MemberValuePair("value", new StringLiteralExpr(GENERATOR_ID)));
        pairs.add(new MemberValuePair("comments", new StringLiteralExpr(COMMENTS)));
        return new NormalAnnotationExpr(
                com.github.javaparser.StaticJavaParser.parseName(ANNOTATION_FQN), pairs);
    }

    /** 메서드가 "우리가 생성한 toString"인지 판정. */
    public static boolean isOwnGeneratedToString(MethodDeclaration m) {
        if (!"toString".equals(m.getNameAsString()) || !m.getParameters().isEmpty()) {
            return false;
        }
        return m.getAnnotations().stream().anyMatch(GeneratedMarker::isOurMarker);
    }

    private static boolean isOurMarker(AnnotationExpr a) {
        String name = a.getNameAsString();
        if (!name.equals(ANNOTATION_FQN) && !name.endsWith("Generated")) {
            return false;
        }
        if (a instanceof NormalAnnotationExpr) {
            for (MemberValuePair p : ((NormalAnnotationExpr) a).getPairs()) {
                if ("value".equals(p.getNameAsString())
                        && p.getValue() instanceof StringLiteralExpr
                        && GENERATOR_ID.equals(((StringLiteralExpr) p.getValue()).getValue())) {
                    return true;
                }
            }
        }
        return false;
    }

    static Type stringType() {
        return com.github.javaparser.StaticJavaParser.parseType("String");
    }
}
