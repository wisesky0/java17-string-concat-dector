package com.lguplus.wafful.plugins.concat.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.printer.lexicalpreservation.LexicalPreservingPrinter;

import com.lguplus.wafful.plugins.concat.migrate.lombok.LombokToStringGenerator;
import com.lguplus.wafful.plugins.concat.migrate.patterns.PatternType;

/**
 * 실제 Lombok을 forked javac로 컴파일해 "Lombok 원본 toString" vs "생성기 출력 toString"을
 * 바이트 단위로 비교하는 골든 검증 지원. (Lombok은 javac 내부를 패치하므로 add-opens 필요)
 */
public final class LombokGoldenSupport {

    private static final List<String> ADD_OPENS = Arrays.asList(
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.comp=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.main=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.processing=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED",
            "-J--add-opens=jdk.compiler/com.sun.tools.javac.jvm=ALL-UNNAMED");

    private LombokGoldenSupport() {
    }

    /** 테스트 클래스패스에서 부분 문자열로 jar 경로를 찾는다. */
    private static String findJar(String needle) {
        for (String e : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            String name = Paths.get(e).getFileName().toString();
            if (name.contains(needle) && name.endsWith(".jar")) {
                return e;
            }
        }
        throw new IllegalStateException("클래스패스에서 jar를 찾지 못함: " + needle);
    }

    /** 소스들을 Lombok 프로세서로 forked 컴파일한다. */
    public static void compileWithLombok(List<Path> sources, Path outDir) throws IOException, InterruptedException {
        Files.createDirectories(outDir);
        String javac = Paths.get(System.getProperty("java.home"), "bin", "javac").toString();
        String cp = findJar("lombok") + java.io.File.pathSeparator + findJar("jakarta.annotation-api");

        List<String> cmd = new ArrayList<>();
        cmd.add(javac);
        cmd.add("-cp");
        cmd.add(cp);
        cmd.add("-processorpath");
        cmd.add(findJar("lombok"));
        cmd.addAll(ADD_OPENS);
        cmd.add("--release");
        cmd.add("17");
        cmd.add("-d");
        cmd.add(outDir.toString());
        for (Path s : sources) {
            cmd.add(s.toString());
        }
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            throw new IllegalStateException("Lombok 컴파일 실패(code " + code + "):\n" + out);
        }
    }

    /** 컴파일 산출물에서 정적 무인자 메서드를 실행해 String을 얻는다. */
    public static String invoke(Path classesDir, String fqcn, String method) {
        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{classesDir.toUri().toURL()}, LombokGoldenSupport.class.getClassLoader())) {
            Class<?> c = Class.forName(fqcn, true, cl);
            Method m = c.getDeclaredMethod(method);
            m.setAccessible(true);
            return (String) m.invoke(null);
        } catch (Exception e) {
            throw new RuntimeException("실행 실패: " + fqcn + "#" + method, e);
        }
    }

    /** 소스 파일에 생성기를 적용(클래스의 toString 생성/재생성)하고 결과를 반환·기록한다. */
    public static LombokToStringGenerator.Result applyGenerator(
            Path javaFile, String simpleClassName, boolean withCapacity, PatternType pattern) {
        try {
            String src = Files.readString(javaFile, StandardCharsets.UTF_8);
            JavaParser parser = new JavaParser(new ParserConfiguration()
                    .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17));
            ParseResult<CompilationUnit> pr = parser.parse(src);
            CompilationUnit cu = pr.getResult().orElseThrow();
            LexicalPreservingPrinter.setup(cu);
            ClassOrInterfaceDeclaration cls = cu.findAll(ClassOrInterfaceDeclaration.class).stream()
                    .filter(c -> c.getNameAsString().equals(simpleClassName))
                    .findFirst().orElseThrow();
            LombokToStringGenerator.Result r =
                    new LombokToStringGenerator(withCapacity, pattern).generate(cls);
            Files.writeString(javaFile, LexicalPreservingPrinter.print(cu), StandardCharsets.UTF_8);
            return r;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
