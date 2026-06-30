package com.lguplus.wafful.plugins.concat.detect;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;

import com.lguplus.wafful.plugins.concat.util.GlobMatcher;

/**
 * Phase 1 진입점. {@code xxx.jar.original}을 {@link ZipInputStream}으로 스트리밍 순회하며
 * 각 {@code .class} 엔트리를 ASM {@link ClassReader}로 분석한다.
 *
 * <p>FR-D-01/02, FR-IN-01/04/05, NFR-05(스트리밍, 전량 로드 회피) 참조.
 */
public final class BytecodeScanner {

    private final int threshold;
    private final List<String> includes;
    private final List<String> excludes;

    public BytecodeScanner(int threshold, List<String> includes, List<String> excludes) {
        this.threshold = threshold;
        this.includes = includes;
        this.excludes = excludes;
    }

    /**
     * 주어진 jar(보통 {@code .original})를 스캔한다.
     *
     * @param jar 입력 JAR 경로
     * @return arity 내림차순 정렬된 findings (FR-D-09)
     */
    public List<Finding> scan(Path jar) throws IOException {
        List<Finding> findings = new ArrayList<>();
        try (InputStream in = new BufferedInputStream(Files.newInputStream(jar));
             ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String entryName = entry.getName();
                // FR-IN-04: .class 엔트리만 처리
                if (!entryName.endsWith(".class")) {
                    continue;
                }
                // FR-IN-05 / FR-D-11: includes/excludes glob은 엔트리 경로에 적용
                if (!GlobMatcher.matches(entryName, includes, excludes)) {
                    continue;
                }
                scanClass(zis, findings);
            }
        }
        // FR-D-09: arity 내림차순. NFR-06: 결정적 출력을 위해 동률은 클래스/라인으로 안정 정렬.
        findings.sort(Comparator
                .comparingInt(Finding::getArity).reversed()
                .thenComparing(Finding::getClassName)
                .thenComparingInt(Finding::getLine));
        return findings;
    }

    private void scanClass(ZipInputStream zis, List<Finding> sink) throws IOException {
        // ZipInputStream은 닫지 않고 엔트리 바이트만 읽는다(스트리밍).
        ClassReader reader = new ClassReader(zis.readAllBytes());
        ClassVisitor cv = new ScanningClassVisitor(threshold, sink);
        // SKIP_FRAMES만 적용하고 DEBUG는 유지해야 LineNumberTable이 살아 있음 (§5.1).
        reader.accept(cv, ClassReader.SKIP_FRAMES);
    }

    /** 클래스 단위 방문자 — FQCN 추적 후 메서드별 {@link ConcatMethodVisitor} 위임. */
    private static final class ScanningClassVisitor extends ClassVisitor {
        private final int threshold;
        private final List<Finding> sink;
        private String className;

        ScanningClassVisitor(int threshold, List<Finding> sink) {
            super(ConcatMethodVisitor.api());
            this.threshold = threshold;
            this.sink = sink;
        }

        @Override
        public void visit(int version, int access, String name, String signature,
                          String superName, String[] interfaces) {
            this.className = name.replace('/', '.');
            super.visit(version, access, name, signature, superName, interfaces);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            return new ConcatMethodVisitor(api, className, name, descriptor, threshold, sink);
        }
    }
}
