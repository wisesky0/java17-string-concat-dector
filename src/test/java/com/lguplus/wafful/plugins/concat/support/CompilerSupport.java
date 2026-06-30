package com.lguplus.wafful.plugins.concat.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * 테스트용 인프로세스 컴파일러/실행기. 외부 빌드(Spring Boot) 없이 fixture 소스를
 * .class로 컴파일하고, jar.original을 합성하며, 메서드를 실행해 골든 결과를 비교한다.
 * (요구 Q3=A: 테스트 픽스처 .class를 빌드로 생성)
 */
public final class CompilerSupport {

    private CompilerSupport() {
    }

    /** 소스 파일들(이미 디스크에 존재)을 outDir로 컴파일한다. release 17 타깃. */
    public static void compileDir(Path srcDir, Path outDir) throws IOException {
        List<Path> javaFiles;
        try (Stream<Path> s = Files.walk(srcDir)) {
            javaFiles = s.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
        Files.createDirectories(outDir);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("시스템 Java 컴파일러를 찾을 수 없습니다 (JDK 필요).");
        }
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            Iterable<? extends javax.tools.JavaFileObject> units =
                    fm.getJavaFileObjectsFromPaths(javaFiles);
            List<String> options = new ArrayList<>(Arrays.asList(
                    "-d", outDir.toString(),
                    "-g",                 // LineNumberTable 포함 (Phase 2 매핑 전제)
                    "--release", "17"));
            boolean ok = compiler.getTask(null, fm, null, options, null, units).call();
            if (!ok) {
                throw new IllegalStateException("컴파일 실패: " + javaFiles);
            }
        }
    }

    /** classesDir의 모든 .class를 표준 JAR로 묶어 jar.original 형태를 만든다(루트에 패키지 경로). */
    public static void jarOf(Path classesDir, Path jarOut) throws IOException {
        if (jarOut.getParent() != null) {
            Files.createDirectories(jarOut.getParent());
        }
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarOut))) {
            List<Path> classes;
            try (Stream<Path> s = Files.walk(classesDir)) {
                classes = s.filter(p -> p.toString().endsWith(".class")).collect(Collectors.toList());
            }
            for (Path c : classes) {
                String name = classesDir.relativize(c).toString().replace('\\', '/');
                zos.putNextEntry(new ZipEntry(name));
                zos.write(Files.readAllBytes(c));
                zos.closeEntry();
            }
        }
    }

    /** classesDir를 로드해 정적 무인자 메서드를 실행하고 결과(String)를 반환한다. */
    public static String invokeNoArgString(Path classesDir, String fqcn, String method) {
        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{classesDir.toUri().toURL()}, CompilerSupport.class.getClassLoader())) {
            Class<?> clazz = Class.forName(fqcn, true, cl);
            Method m = clazz.getDeclaredMethod(method);
            m.setAccessible(true);
            Object r = m.invoke(null);
            return (String) r;
        } catch (Exception e) {
            throw new RuntimeException("메서드 실행 실패: " + fqcn + "#" + method, e);
        }
    }

    /** 소스 문자열을 패키지 구조에 맞춰 srcDir에 기록한다. */
    public static Path writeSource(Path srcDir, String fqcn, String source) {
        try {
            Path p = srcDir.resolve(fqcn.replace('.', '/') + ".java");
            Files.createDirectories(p.getParent());
            Files.writeString(p, source, StandardCharsets.UTF_8);
            return p;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
