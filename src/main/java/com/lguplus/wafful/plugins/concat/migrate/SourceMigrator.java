package com.lguplus.wafful.plugins.concat.migrate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.printer.lexicalpreservation.LexicalPreservingPrinter;

import com.lguplus.wafful.plugins.concat.detect.Finding;
import com.lguplus.wafful.plugins.concat.migrate.patterns.BuilderChainPattern;
import com.lguplus.wafful.plugins.concat.migrate.patterns.BuilderStmtPattern;
import com.lguplus.wafful.plugins.concat.migrate.patterns.ConversionContext;
import com.lguplus.wafful.plugins.concat.migrate.patterns.ConversionPattern;
import com.lguplus.wafful.plugins.concat.migrate.patterns.ConversionResult;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;
import com.lguplus.wafful.plugins.concat.migrate.patterns.TextBlockPattern;
import com.lguplus.wafful.plugins.concat.report.DiffReporter;

/**
 * Phase 2 오케스트레이터. findings의 (FQCN, 라인)으로 소스를 찾아 concat 체인을 평탄화하고,
 * SafetyGuard 통과 시 선택된 패턴으로 AST를 재작성한다. dry-run은 diff만, apply는 백업 후 파일 수정.
 *
 * <p>FR-M-01~09, NFR-03(멱등성), NFR-04(무손실 미적용) 반영.
 */
public final class SourceMigrator {

    private final PatternType requestedPattern;
    private final boolean withCapacity;
    private final boolean dryRun;
    private final Path backupDir;
    private final boolean generateLombok;

    private final SafetyGuard guard = new SafetyGuard();
    private final PatternSelector selector = new PatternSelector();
    private final DiffReporter diffReporter = new DiffReporter();
    private final com.lguplus.wafful.plugins.concat.migrate.lombok.LombokToStringGenerator lombokGenerator;
    private final JavaParser parser;

    /** Lombok 생성 비활성(기존 동작). */
    public SourceMigrator(PatternType requestedPattern, boolean withCapacity, boolean dryRun, Path backupDir) {
        this(requestedPattern, withCapacity, dryRun, backupDir, false, true);
    }

    public SourceMigrator(PatternType requestedPattern, boolean withCapacity, boolean dryRun,
                          Path backupDir, boolean generateLombok, boolean safeToString) {
        this.requestedPattern = requestedPattern == null ? PatternType.AUTO : requestedPattern;
        this.withCapacity = withCapacity;
        this.dryRun = dryRun;
        this.backupDir = backupDir;
        this.generateLombok = generateLombok;
        this.lombokGenerator = new com.lguplus.wafful.plugins.concat.migrate.lombok.LombokToStringGenerator(
                withCapacity, this.requestedPattern == null ? PatternType.AUTO : this.requestedPattern,
                safeToString);

        ParserConfiguration cfg = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17);
        this.parser = new JavaParser(cfg);
        // TextBlockPattern이 StaticJavaParser.parseExpression으로 텍스트블록을 만든다 → JAVA_17 설정.
        StaticJavaParser.setConfiguration(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17));
    }

    /**
     * @param findings    Phase 1 결과
     * @param sourceRoots compileSourceRoots
     */
    public MigrationReport migrate(List<Finding> findings, List<Path> sourceRoots) throws IOException {
        MigrationReport report = new MigrationReport();

        // 파일 단위로 묶어 같은 CU에 모든 변환을 적용한다.
        Map<Path, List<Finding>> byFile = new LinkedHashMap<>();
        for (Finding f : findings) {
            Path src = resolveSource(f, sourceRoots);
            if (src == null) {
                report.recordManualReview(new MigrationReport.ManualReviewItem(
                        f, "SRC-NOT-FOUND", "(소스 파일을 찾지 못함)", recommendName(f)));
                continue;
            }
            byFile.computeIfAbsent(src, k -> new ArrayList<>()).add(f);
        }

        for (Map.Entry<Path, List<Finding>> e : byFile.entrySet()) {
            migrateFile(e.getKey(), e.getValue(), sourceRoots, report);
        }
        return report;
    }

    private void migrateFile(Path file, List<Finding> findings, List<Path> sourceRoots,
                             MigrationReport report) throws IOException {
        String original = Files.readString(file, StandardCharsets.UTF_8);
        ParseResult<CompilationUnit> pr = parser.parse(original);
        if (!pr.isSuccessful() || pr.getResult().isEmpty()) {
            for (Finding f : findings) {
                report.recordManualReview(new MigrationReport.ManualReviewItem(
                        f, "PARSE-FAIL", "(파싱 실패)", recommendName(f)));
            }
            return;
        }
        CompilationUnit cu = pr.getResult().get();
        LexicalPreservingPrinter.setup(cu);

        // 라인 오름차순으로 처리(결정성).
        findings.sort(Comparator.comparingInt(Finding::getLine).thenComparingInt(Finding::getArity));
        boolean anyChange = false;

        for (Finding f : findings) {
            BinaryExpr root = locateChainRoot(cu, f);
            if (root == null) {
                // 소스 해당 라인에 + 체인이 없음. 대표 사례: Lombok @Data/@ToString 등이
                // 컴파일 시 생성한 toString()의 concat (LineNumberTable이 어노테이션 라인을 가리킴).
                if (generateLombok && "toString".equals(f.getMethodName())
                        && tryGenerateLombokToString(cu, f, report)) {
                    anyChange = true;
                    continue;
                }
                // 생성 코드인데 생성 비활성/대상 아님 → 보류.
                report.recordManualReview(new MigrationReport.ManualReviewItem(
                        f, "NO-SOURCE-MATCH",
                        snippet("(라인 " + f.getLine() + "에 + 체인 없음 — 생성 코드(Lombok 등) 추정. "
                                + "lombok toString 생성 비활성 또는 대상 아님)"),
                        recommendName(f)));
                continue;
            }
            ConcatChain chain = ConcatChain.flatten(root);

            Optional<String> skip = guard.check(chain, f.getArity());
            if (skip.isPresent()) {
                report.recordManualReview(new MigrationReport.ManualReviewItem(
                        f, skip.get(), snippet(root.toString()), selector.recommend(chain).name()));
                continue;
            }

            // 감싸는 블록 직속 문장(hoist 대상) 탐색
            Statement directChild = directChildStatement(root);
            boolean canHoist = directChild != null;
            String sbName = freshName(cu, "sb");

            PatternType resolved = selector.resolve(requestedPattern, chain);
            ConversionContext ctx = new ConversionContext(withCapacity, canHoist, sbName);
            ConversionResult res = patternFor(resolved).convert(chain, ctx);

            // STMT가 hoist 불가/TEXT_BLOCK이 SK-07 등으로 보류된 경우: AUTO면 CHAIN으로 폴백.
            if (res.isSkipped()) {
                boolean wasAuto = requestedPattern == PatternType.AUTO;
                if (wasAuto) {
                    res = new BuilderChainPattern().convert(chain, ctx);
                } else {
                    report.recordManualReview(new MigrationReport.ManualReviewItem(
                            f, res.getSkipReason(), snippet(root.toString()), selector.recommend(chain).name()));
                    continue;
                }
            }

            applyResult(directChild, root, res);
            f.setRecommendedPattern(selector.recommend(chain).name());
            report.recordConverted(res.getUsedPattern());
            anyChange = true;
        }

        if (!anyChange) {
            return;
        }

        String modified = LexicalPreservingPrinter.print(cu);
        String relPath = relativize(file, sourceRoots);

        if (dryRun) {
            report.recordDiff(relPath, diffReporter.unifiedDiff(relPath, original, modified));
        } else {
            // FR-M-07: 원본 백업 후 파일 수정.
            backup(file, sourceRoots);
            Files.writeString(file, modified, StandardCharsets.UTF_8);
            report.recordWritten(relPath);
        }
    }

    /**
     * Lombok 생성 toString을 명시적 소스로 생성한다. 성공 시 true.
     * finding의 클래스(중첩 포함)를 CU에서 찾아 LombokToStringGenerator에 위임한다.
     */
    private boolean tryGenerateLombokToString(com.github.javaparser.ast.CompilationUnit cu,
                                              Finding f, MigrationReport report) {
        com.github.javaparser.ast.body.ClassOrInterfaceDeclaration cls = findClassDecl(cu, f);
        if (cls == null) {
            return false;
        }
        com.lguplus.wafful.plugins.concat.migrate.lombok.LombokToStringGenerator.Result r =
                lombokGenerator.generate(cls);
        switch (r.status) {
            case GENERATED:
                report.recordConverted(r.pattern);
                return true;
            case HELD:
                report.recordManualReview(new MigrationReport.ManualReviewItem(
                        f, r.reason, snippet("(Lombok toString 생성 보류: " + r.reason + ")"),
                        recommendName(f)));
                return false;
            case USER_TOSTRING:
                report.recordManualReview(new MigrationReport.ManualReviewItem(
                        f, "USER-TOSTRING",
                        snippet("(사용자 작성 toString 존재 — 변경하지 않음)"), recommendName(f)));
                return false;
            case NOT_LOMBOK:
            default:
                return false; // Lombok 클래스가 아님 → 호출측에서 NO-SOURCE-MATCH 처리
        }
    }

    /** finding.getClassName()(예: pkg.Outer$Inner)에 대응하는 타입 선언을 CU에서 찾는다. */
    private com.github.javaparser.ast.body.ClassOrInterfaceDeclaration findClassDecl(
            com.github.javaparser.ast.CompilationUnit cu, Finding f) {
        String fq = f.getClassName();
        String last = fq;
        int dot = last.lastIndexOf('.');
        if (dot >= 0) {
            last = last.substring(dot + 1);
        }
        int dollar = last.lastIndexOf('$');
        if (dollar >= 0) {
            last = last.substring(dollar + 1);
        }
        final String simple = last;
        return cu.findAll(com.github.javaparser.ast.body.ClassOrInterfaceDeclaration.class).stream()
                .filter(c -> c.getNameAsString().equals(simple))
                .findFirst().orElse(null);
    }

    /** root 표현식을 res로 치환하고, 선행 문장이 있으면 감싸는 블록에 삽입한다. */
    private void applyResult(Statement directChild, BinaryExpr root, ConversionResult res) {
        if (res.hasPrecedingStatements() && directChild != null) {
            BlockStmt block = (BlockStmt) directChild.getParentNode().orElseThrow();
            int idx = block.getStatements().indexOf(directChild);
            List<Statement> pre = res.getPrecedingStatements();
            for (int i = 0; i < pre.size(); i++) {
                block.getStatements().add(idx + i, pre.get(i));
            }
        }
        root.replace(res.getReplacementExpr());
    }

    /**
     * finding 라인을 포함하는 PLUS 체인 루트 중 동적 arity가 가장 잘 맞는 것을 고른다.
     * 매칭 실패 시 null.
     */
    private BinaryExpr locateChainRoot(CompilationUnit cu, Finding f) {
        List<BinaryExpr> candidates = new ArrayList<>();
        for (BinaryExpr b : cu.findAll(BinaryExpr.class)) {
            if (b.getOperator() != BinaryExpr.Operator.PLUS) {
                continue;
            }
            if (isPlusChild(b)) {
                continue; // 체인 루트만
            }
            if (!b.getRange().isPresent()) {
                continue; // 새로 생성된 노드 제외
            }
            int begin = b.getRange().get().begin.line;
            int end = b.getRange().get().end.line;
            if (f.getLine() >= begin && f.getLine() <= end) {
                candidates.add(b);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        // 동적 arity가 정확히 일치하는 것을 최우선, 그다음 피연산자 많은 순.
        candidates.sort(Comparator
                .comparing((BinaryExpr b) -> ConcatChain.flatten(b).dynamicArity() == f.getArity() ? 0 : 1)
                .thenComparing(b -> -ConcatChain.flatten(b).getOperands().size()));
        return candidates.get(0);
    }

    private static boolean isPlusChild(BinaryExpr b) {
        Optional<Node> p = b.getParentNode();
        return p.isPresent() && p.get() instanceof BinaryExpr
                && ((BinaryExpr) p.get()).getOperator() == BinaryExpr.Operator.PLUS;
    }

    /** root를 포함하면서 BlockStmt의 직속 자식인 Statement를 찾는다(hoist 위치). */
    private static Statement directChildStatement(Node root) {
        Node cur = root;
        while (cur.getParentNode().isPresent()) {
            Node parent = cur.getParentNode().get();
            if (parent instanceof BlockStmt && cur instanceof Statement) {
                return (Statement) cur;
            }
            cur = parent;
        }
        return null;
    }

    private ConversionPattern patternFor(PatternType type) {
        switch (type) {
            case BUILDER_STMT:
                return new BuilderStmtPattern();
            case TEXT_BLOCK:
                return new TextBlockPattern();
            case BUILDER_CHAIN:
            default:
                return new BuilderChainPattern();
        }
    }

    private String freshName(CompilationUnit cu, String base) {
        Set<String> used = new HashSet<>();
        cu.findAll(VariableDeclarator.class).forEach(v -> used.add(v.getNameAsString()));
        cu.findAll(Parameter.class).forEach(p -> used.add(p.getNameAsString()));
        if (!used.contains(base)) {
            return base;
        }
        int i = 2;
        while (used.contains(base + i)) {
            i++;
        }
        return base + i;
    }

    private Path resolveSource(Finding f, List<Path> roots) {
        for (Path r : roots) {
            Path p = r.resolve(f.getSourceRelativePath());
            if (Files.exists(p)) {
                return p;
            }
        }
        return null;
    }

    private String relativize(Path file, List<Path> roots) {
        for (Path r : roots) {
            if (file.startsWith(r)) {
                return r.relativize(file).toString().replace('\\', '/');
            }
        }
        return file.getFileName().toString();
    }

    private void backup(Path file, List<Path> roots) throws IOException {
        if (backupDir == null) {
            return;
        }
        String rel = relativize(file, roots);
        Path target = backupDir.resolve(rel);
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Files.copy(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private String recommendName(Finding f) {
        return selector.recommendFromBytecode(f).name();
    }

    private static String snippet(String s) {
        String oneLine = s.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 200 ? oneLine.substring(0, 197) + "..." : oneLine;
    }
}
