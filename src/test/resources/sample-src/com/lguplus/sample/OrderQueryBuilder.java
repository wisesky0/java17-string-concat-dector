package com.lguplus.sample;

/**
 * 체크인 샘플(Q3=C): high-arity string concat 보유. Spring Boot xxx.jar.original 구조를 모사한
 * 표준 JAR(루트에 com/lguplus/... 경로)로 패키징된다.
 */
public class OrderQueryBuilder {

    /** arity 30짜리 위험한 SQL concat. */
    public String build(String c1, String c2, String c3, String c4, String c5,
                        String c6, String c7, String c8, String c9, String c10,
                        String c11, String c12, String c13, String c14, String c15,
                        String c16, String c17, String c18, String c19, String c20,
                        String c21, String c22, String c23, String c24, String c25,
                        String c26, String c27, String c28, String c29, String c30) {
        return "SELECT " + c1 + ", " + c2 + ", " + c3 + ", " + c4 + ", " + c5
                + ", " + c6 + ", " + c7 + ", " + c8 + ", " + c9 + ", " + c10
                + ", " + c11 + ", " + c12 + ", " + c13 + ", " + c14 + ", " + c15
                + ", " + c16 + ", " + c17 + ", " + c18 + ", " + c19 + ", " + c20
                + ", " + c21 + ", " + c22 + ", " + c23 + ", " + c24 + ", " + c25
                + ", " + c26 + ", " + c27 + ", " + c28 + ", " + c29 + ", " + c30
                + " FROM orders";
    }

    /** 안전한 저-arity concat (보고되지 않아야 함). */
    public String greet(String name) {
        return "Hello, " + name + "!";
    }

    /** 람다 indy 포함 — StringConcatFactory가 아니므로 무시되어야 함. */
    public Runnable noop() {
        return () -> { int x = 1; };
    }
}
