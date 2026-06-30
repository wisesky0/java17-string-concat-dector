package com.lguplus.wafful.plugins.concat.detect;

import java.util.Objects;

/**
 * Phase 1(ASM 탐지)에서 발견된 단일 high-arity {@code makeConcatWithConstants} indy 호출 기록.
 *
 * <p>FR-D-06: FQCN, 메서드+descriptor, 소스 라인번호(LineNumberTable), arity 기록.
 */
public final class Finding {

    /** FQCN (예: {@code com.lguplus.sample.SqlBuilder}). */
    private final String className;
    /** 메서드 이름. */
    private final String methodName;
    /** 메서드 descriptor (예: {@code (Ljava/lang/String;)Ljava/lang/String;}). */
    private final String methodDescriptor;
    /** 소스 라인번호. LineNumberTable 부재 시 -1. */
    private final int line;
    /** 변수(동적) 피연산자 수 = {@code Type.getArgumentTypes(descriptor).length}. */
    private final int arity;
    /** indy invokedynamic descriptor. */
    private final String concatDescriptor;
    /** AUTO 추천 패턴(없으면 null). detect 단계에서는 미설정. */
    private String recommendedPattern;

    public Finding(String className, String methodName, String methodDescriptor,
                   int line, int arity, String concatDescriptor) {
        this.className = className;
        this.methodName = methodName;
        this.methodDescriptor = methodDescriptor;
        this.line = line;
        this.arity = arity;
        this.concatDescriptor = concatDescriptor;
    }

    public String getClassName() {
        return className;
    }

    public String getMethodName() {
        return methodName;
    }

    public String getMethodDescriptor() {
        return methodDescriptor;
    }

    public int getLine() {
        return line;
    }

    public int getArity() {
        return arity;
    }

    public String getConcatDescriptor() {
        return concatDescriptor;
    }

    public String getRecommendedPattern() {
        return recommendedPattern;
    }

    public void setRecommendedPattern(String recommendedPattern) {
        this.recommendedPattern = recommendedPattern;
    }

    /** {@code com.foo.Bar} → {@code com/foo/Bar.java} 형태의 소스 상대경로(중첩클래스는 최상위로 정규화). */
    public String getSourceRelativePath() {
        String top = className;
        int dollar = top.indexOf('$');
        if (dollar >= 0) {
            top = top.substring(0, dollar);
        }
        return top.replace('.', '/') + ".java";
    }

    /** 단순 클래스명(패키지 제외). */
    public String getSimpleClassName() {
        String n = className;
        int dot = n.lastIndexOf('.');
        return dot >= 0 ? n.substring(dot + 1) : n;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Finding)) {
            return false;
        }
        Finding f = (Finding) o;
        return line == f.line && arity == f.arity
                && Objects.equals(className, f.className)
                && Objects.equals(methodName, f.methodName)
                && Objects.equals(methodDescriptor, f.methodDescriptor)
                && Objects.equals(concatDescriptor, f.concatDescriptor);
    }

    @Override
    public int hashCode() {
        return Objects.hash(className, methodName, methodDescriptor, line, arity, concatDescriptor);
    }

    @Override
    public String toString() {
        return className + "#" + methodName + " (line " + line + ", arity " + arity + ")";
    }
}
