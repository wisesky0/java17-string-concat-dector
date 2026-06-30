package com.lguplus.wafful.plugins.concat.migrate.lombok;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.MarkerAnnotationExpr;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.SuperExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.Type;

import com.lguplus.wafful.plugins.concat.migrate.ConcatChain;
import com.lguplus.wafful.plugins.concat.migrate.PatternSelector;
import com.lguplus.wafful.plugins.concat.migrate.patterns.BuilderChainPattern;
import com.lguplus.wafful.plugins.concat.migrate.patterns.BuilderStmtPattern;
import com.lguplus.wafful.plugins.concat.migrate.patterns.ConversionContext;
import com.lguplus.wafful.plugins.concat.migrate.patterns.ConversionResult;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;

/**
 * Lombok {@code @ToString}/{@code @Data}/{@code @Value}가 생성하는 {@code toString()}을
 * 명시적 소스 메서드로 생성한다. 생성 메서드는 StringBuilder 패턴(Q3=B AUTO)을 사용하므로
 * high-arity indy 위험이 제거되며, 출력 문자열은 Lombok과 동일하게 재현한다(골든 검증).
 *
 * <p>지원: 선언순 필드, static/{@code $} 제외, {@code includeFieldNames}, {@code callSuper},
 * {@code @ToString.Exclude}/{@code @ToString.Include}(name/rank), {@code of}/{@code exclude},
 * {@code onlyExplicitlyIncluded}, 배열({@code Arrays.toString}/{@code deepToString}),
 * 소스 선언 getter 사용({@code doNotUseGetters=false} 시).
 * 그 외 불확실한 구성은 보류한다.
 */
public final class LombokToStringGenerator {

    /** 생성 결과. */
    public static final class Result {
        public enum Status { GENERATED, HELD, NOT_LOMBOK, USER_TOSTRING }
        public final Status status;
        public final String reason;          // HELD 사유
        public final PatternType pattern;    // GENERATED 시 사용 패턴
        public final int arity;

        Result(Status status, String reason, PatternType pattern, int arity) {
            this.status = status;
            this.reason = reason;
            this.pattern = pattern;
            this.arity = arity;
        }
    }

    private final boolean withCapacity;
    private final PatternType requestedPattern;
    private final boolean safeToString;
    private final PatternSelector selector = new PatternSelector();

    /** safeToString=true (기본): 생성 toString을 try/catch로 감싸 오류 시 Object 기본 표현 반환. */
    public LombokToStringGenerator(boolean withCapacity, PatternType requestedPattern) {
        this(withCapacity, requestedPattern, true);
    }

    public LombokToStringGenerator(boolean withCapacity, PatternType requestedPattern, boolean safeToString) {
        this.withCapacity = withCapacity;
        this.requestedPattern = requestedPattern == null ? PatternType.AUTO : requestedPattern;
        this.safeToString = safeToString;
    }

    /** 단일 컴포넌트(필드/메서드/super). */
    private static final class Component {
        final String label;      // 표시 이름
        final Expression value;  // 문자열화할 표현식
        final int rank;
        final int order;

        Component(String label, Expression value, int rank, int order) {
            this.label = label;
            this.value = value;
            this.rank = rank;
            this.order = order;
        }
    }

    /**
     * 클래스에 toString을 생성/재생성한다. 이미 우리 마커 toString이 있으면 삭제 후 재생성(멱등).
     */
    public Result generate(ClassOrInterfaceDeclaration cls) {
        if (!isLombokToStringClass(cls)) {
            return new Result(Result.Status.NOT_LOMBOK, null, null, 0);
        }
        // 사용자가 손수 작성한 toString(마커 없음)이 있으면 건드리지 않는다.
        Optional<MethodDeclaration> existing = cls.getMethods().stream()
                .filter(m -> "toString".equals(m.getNameAsString()) && m.getParameters().isEmpty())
                .findFirst();
        if (existing.isPresent() && !GeneratedMarker.isOwnGeneratedToString(existing.get())) {
            return new Result(Result.Status.USER_TOSTRING, null, null, 0);
        }

        Optional<AnnotationExpr> toStringAnno = findAnnotation(cls, "ToString");
        boolean includeFieldNames = boolMember(toStringAnno, "includeFieldNames", true);
        boolean callSuper = boolMember(toStringAnno, "callSuper", false);
        boolean doNotUseGetters = boolMember(toStringAnno, "doNotUseGetters", false);
        boolean onlyExplicit = boolMember(toStringAnno, "onlyExplicitlyIncluded", false);
        List<String> ofNames = arrayMember(toStringAnno, "of");
        List<String> excludeNames = arrayMember(toStringAnno, "exclude");

        List<Component> comps;
        try {
            comps = collectComponents(cls, doNotUseGetters, onlyExplicit, ofNames, excludeNames);
        } catch (UnsupportedConfig u) {
            return new Result(Result.Status.HELD, u.getMessage(), null, 0);
        }

        // rank desc, then source order
        comps.sort(Comparator.<Component>comparingInt(c -> -c.rank).thenComparingInt(c -> c.order));

        List<Component> all = new ArrayList<>();
        if (callSuper) {
            all.add(new Component("super",
                    new MethodCallExpr(new SuperExpr(), "toString"), Integer.MAX_VALUE, -1));
        }
        all.addAll(comps);

        if (all.isEmpty()) {
            return new Result(Result.Status.HELD, "LOMBOK-NO-COMPONENTS", null, 0);
        }

        Expression concat = buildConcat(cls.getNameAsString(), all, includeFieldNames);
        MethodDeclaration method = buildMethod(concat);
        int arity = all.size();

        // 멱등(NFR-03): 기존 마커 toString이 새 생성물과 구조적으로 동일하면 무변경.
        // 다르면 제자리에서 교체(remove+add 대신 replace → 주변 공백 보존).
        if (existing.isPresent()) {
            if (existing.get().equals(method)) {
                return new Result(Result.Status.GENERATED, null, lastUsedPattern, arity);
            }
            existing.get().replace(method);
        } else {
            cls.addMember(method);
        }
        return new Result(Result.Status.GENERATED, null, lastUsedPattern, arity);
    }

    // ---- 컴포넌트 수집 ----

    private static final class UnsupportedConfig extends RuntimeException {
        UnsupportedConfig(String reason) {
            super(reason);
        }
    }

    private List<Component> collectComponents(ClassOrInterfaceDeclaration cls, boolean doNotUseGetters,
                                              boolean onlyExplicit, List<String> ofNames,
                                              List<String> excludeNames) {
        List<Component> out = new ArrayList<>();
        int order = 0;
        for (FieldDeclaration fd : cls.getFields()) {
            if (fd.isStatic()) {
                continue;
            }
            boolean fieldExcluded = hasAnnotation(fd, "Exclude") || hasAnnotation(fd, "ToString.Exclude");
            Optional<AnnotationExpr> incl = annotationOf(fd, "Include");
            boolean fieldIncluded = incl.isPresent();

            for (VariableDeclarator v : fd.getVariables()) {
                String name = v.getNameAsString();
                if (name.startsWith("$")) {
                    continue;
                }
                boolean explicitlyIncluded = fieldIncluded
                        || (ofNames != null && ofNames.contains(name));
                boolean explicitlyExcluded = fieldExcluded
                        || (excludeNames != null && excludeNames.contains(name));

                if (onlyExplicit || (ofNames != null && !ofNames.isEmpty())) {
                    if (!explicitlyIncluded) {
                        continue;
                    }
                } else if (explicitlyExcluded) {
                    continue;
                }

                String label = name;
                int rank = 0;
                if (incl.isPresent()) {
                    label = stringMember(incl, "name", name);
                    rank = intMember(incl, "rank", 0);
                }
                Expression value = fieldValueExpr(cls, name, v.getType(), doNotUseGetters);
                out.add(new Component(label, value, rank, order++));
            }
        }

        // @ToString.Include 가 붙은 no-arg 메서드 지원
        for (MethodDeclaration m : cls.getMethods()) {
            Optional<AnnotationExpr> incl = annotationOf(m, "Include");
            if (incl.isEmpty()) {
                continue;
            }
            if (!m.getParameters().isEmpty()) {
                throw new UnsupportedConfig("LOMBOK-INCLUDE-METHOD-ARGS");
            }
            String label = stringMember(incl, "name", m.getNameAsString());
            int rank = intMember(incl, "rank", 0);
            Expression value = wrapIfArray(new MethodCallExpr(new ThisExpr(), m.getNameAsString()),
                    m.getType());
            out.add(new Component(label, value, rank, order++));
        }
        return out;
    }

    /** 필드 값 표현식: 소스 선언 getter가 있고 doNotUseGetters=false면 getter 호출, 아니면 this.field. 배열은 Arrays로 래핑. */
    private Expression fieldValueExpr(ClassOrInterfaceDeclaration cls, String name, Type type,
                                      boolean doNotUseGetters) {
        Expression base;
        Optional<String> getter = doNotUseGetters ? Optional.empty() : findGetter(cls, name, type);
        if (getter.isPresent()) {
            base = new MethodCallExpr(new ThisExpr(), getter.get());
        } else {
            base = new FieldAccessExpr(new ThisExpr(), name);
        }
        return wrapIfArray(base, type);
    }

    /** 배열 타입이면 java.util.Arrays.toString/deepToString 으로 래핑(Lombok 동작 재현). */
    private Expression wrapIfArray(Expression access, Type type) {
        if (!(type instanceof ArrayType)) {
            return access;
        }
        ArrayType at = (ArrayType) type;
        boolean primitive1d = at.getComponentType() instanceof PrimitiveType;
        String fn = primitive1d ? "toString" : "deepToString";
        Expression arraysRef = com.github.javaparser.StaticJavaParser.parseExpression("java.util.Arrays");
        return new MethodCallExpr(arraysRef, fn, new NodeList<>(access));
    }

    private Optional<String> findGetter(ClassOrInterfaceDeclaration cls, String name, Type type) {
        String cap = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        boolean isBoolean = type instanceof PrimitiveType
                && ((PrimitiveType) type).getType() == PrimitiveType.Primitive.BOOLEAN;
        String getName = "get" + cap;
        String isName = "is" + cap;
        for (MethodDeclaration m : cls.getMethods()) {
            if (!m.getParameters().isEmpty()) {
                continue;
            }
            String mn = m.getNameAsString();
            if (mn.equals(getName) || (isBoolean && mn.equals(isName))) {
                return Optional.of(mn);
            }
        }
        return Optional.empty();
    }

    // ---- concat / method 조립 ----

    private Expression buildConcat(String className, List<Component> comps, boolean includeFieldNames) {
        // "ClassName(" [label=] value0 (", " [label=] valueK)... ")"
        StringBuilder lead = new StringBuilder(className).append("(");
        if (includeFieldNames) {
            lead.append(comps.get(0).label).append("=");
        }
        Expression expr = new StringLiteralExpr(lead.toString());
        expr = plus(expr, comps.get(0).value.clone());

        for (int i = 1; i < comps.size(); i++) {
            StringBuilder sep = new StringBuilder(", ");
            if (includeFieldNames) {
                sep.append(comps.get(i).label).append("=");
            }
            expr = plus(expr, new StringLiteralExpr(sep.toString()));
            expr = plus(expr, comps.get(i).value.clone());
        }
        expr = plus(expr, new StringLiteralExpr(")"));
        return expr;
    }

    private static BinaryExpr plus(Expression l, Expression r) {
        return new BinaryExpr(l, r, BinaryExpr.Operator.PLUS);
    }

    private PatternType lastUsedPattern;

    private MethodDeclaration buildMethod(Expression concat) {
        ConcatChain chain = ConcatChain.flatten((BinaryExpr) concat);
        PatternType resolved = selector.resolve(requestedPattern, chain);
        if (resolved == PatternType.TEXT_BLOCK) {
            resolved = PatternType.BUILDER_CHAIN; // toString 생성엔 TEXT_BLOCK 부적합 → CHAIN
        }
        lastUsedPattern = resolved;

        ConversionContext ctx = new ConversionContext(withCapacity, true, "sb");
        ConversionResult res = (resolved == PatternType.BUILDER_STMT)
                ? new BuilderStmtPattern().convert(chain, ctx)
                : new BuilderChainPattern().convert(chain, ctx);
        if (res.isSkipped()) {
            res = new BuilderChainPattern().convert(chain, ctx);
            lastUsedPattern = PatternType.BUILDER_CHAIN;
        }

        BlockStmt happyPath = new BlockStmt();
        for (Statement s : res.getPrecedingStatements()) {
            happyPath.addStatement(s);
        }
        happyPath.addStatement(new ReturnStmt(res.getReplacementExpr()));

        BlockStmt body;
        if (safeToString) {
            // toString 실행 중 오류 발생 시 무시하고 Object 기본 표현(ClassName@hex)을 반환.
            // identityHashCode 사용으로 (오버라이드된 hashCode 등으로 인한) 2차 예외를 회피.
            BlockStmt catchBody = new BlockStmt();
            catchBody.addStatement(new ReturnStmt(com.github.javaparser.StaticJavaParser.parseExpression(
                    "getClass().getName() + \"@\" + Integer.toHexString(System.identityHashCode(this))")));
            com.github.javaparser.ast.stmt.CatchClause cc = new com.github.javaparser.ast.stmt.CatchClause(
                    new com.github.javaparser.ast.body.Parameter(
                            com.github.javaparser.StaticJavaParser.parseType("Throwable"), "ignored"),
                    catchBody);
            com.github.javaparser.ast.stmt.TryStmt tryStmt = new com.github.javaparser.ast.stmt.TryStmt();
            tryStmt.setTryBlock(happyPath);
            tryStmt.setCatchClauses(new NodeList<>(cc));
            body = new BlockStmt();
            body.addStatement(tryStmt);
        } else {
            body = happyPath;
        }

        MethodDeclaration m = new MethodDeclaration();
        m.setName("toString");
        m.setType(GeneratedMarker.stringType());
        m.setModifiers(Modifier.Keyword.PUBLIC);
        m.addAnnotation(new MarkerAnnotationExpr("Override"));
        m.addAnnotation(GeneratedMarker.build());
        m.setBody(body);
        return m;
    }

    // ---- 어노테이션 헬퍼 ----

    private static boolean isLombokToStringClass(ClassOrInterfaceDeclaration cls) {
        return findAnnotation(cls, "ToString").isPresent()
                || findAnnotation(cls, "Data").isPresent()
                || findAnnotation(cls, "Value").isPresent();
    }

    private static Optional<AnnotationExpr> findAnnotation(ClassOrInterfaceDeclaration cls, String simple) {
        return cls.getAnnotations().stream().filter(a -> simpleName(a).equals(simple)).findFirst();
    }

    private static Optional<AnnotationExpr> annotationOf(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> n,
                                                         String simple) {
        for (AnnotationExpr a : n.getAnnotations()) {
            String sn = simpleName(a);
            if (sn.equals(simple) || a.getNameAsString().endsWith("." + simple)) {
                return Optional.of(a);
            }
        }
        return Optional.empty();
    }

    private static boolean hasAnnotation(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> n, String simple) {
        return annotationOf(n, simple).isPresent();
    }

    /** 어노테이션의 마지막 식별자(예: {@code lombok.ToString} → {@code ToString}, {@code ToString.Include} → {@code Include}). */
    private static String simpleName(AnnotationExpr a) {
        String name = a.getNameAsString();
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : name;
    }

    private static boolean boolMember(Optional<AnnotationExpr> anno, String member, boolean def) {
        if (anno.isEmpty() || !(anno.get() instanceof NormalAnnotationExpr)) {
            return def;
        }
        for (MemberValuePair p : ((NormalAnnotationExpr) anno.get()).getPairs()) {
            if (p.getNameAsString().equals(member) && p.getValue() instanceof BooleanLiteralExpr) {
                return ((BooleanLiteralExpr) p.getValue()).getValue();
            }
        }
        return def;
    }

    private static String stringMember(Optional<AnnotationExpr> anno, String member, String def) {
        if (anno.isEmpty()) {
            return def;
        }
        if (anno.get() instanceof NormalAnnotationExpr) {
            for (MemberValuePair p : ((NormalAnnotationExpr) anno.get()).getPairs()) {
                if (p.getNameAsString().equals(member) && p.getValue() instanceof StringLiteralExpr) {
                    return ((StringLiteralExpr) p.getValue()).getValue();
                }
            }
        }
        return def;
    }

    private static int intMember(Optional<AnnotationExpr> anno, String member, int def) {
        if (anno.isEmpty() || !(anno.get() instanceof NormalAnnotationExpr)) {
            return def;
        }
        for (MemberValuePair p : ((NormalAnnotationExpr) anno.get()).getPairs()) {
            if (p.getNameAsString().equals(member) && p.getValue() instanceof IntegerLiteralExpr) {
                return ((IntegerLiteralExpr) p.getValue()).asNumber().intValue();
            }
        }
        return def;
    }

    /** 배열형 멤버(of/exclude={"a","b"}) 또는 단일값을 이름 리스트로. */
    private static List<String> arrayMember(Optional<AnnotationExpr> anno, String member) {
        List<String> names = new ArrayList<>();
        if (anno.isEmpty() || !(anno.get() instanceof NormalAnnotationExpr)) {
            return names;
        }
        for (MemberValuePair p : ((NormalAnnotationExpr) anno.get()).getPairs()) {
            if (!p.getNameAsString().equals(member)) {
                continue;
            }
            Expression v = p.getValue();
            if (v instanceof com.github.javaparser.ast.expr.ArrayInitializerExpr) {
                for (Expression e : ((com.github.javaparser.ast.expr.ArrayInitializerExpr) v).getValues()) {
                    if (e instanceof StringLiteralExpr) {
                        names.add(((StringLiteralExpr) e).getValue());
                    }
                }
            } else if (v instanceof StringLiteralExpr) {
                names.add(((StringLiteralExpr) v).getValue());
            }
        }
        return names;
    }

    // SingleMemberAnnotationExpr (@ToString.Include("x")) 대비 보조 — 현재 미사용이지만 확장 여지
    @SuppressWarnings("unused")
    private static String singleMember(AnnotationExpr a) {
        if (a instanceof SingleMemberAnnotationExpr) {
            Expression v = ((SingleMemberAnnotationExpr) a).getMemberValue();
            if (v instanceof StringLiteralExpr) {
                return ((StringLiteralExpr) v).getValue();
            }
        }
        return null;
    }
}
