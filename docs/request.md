# 요구사항 문서 v2.0: String-Concat 고-arity 탐지/마이그레이션 **Maven 플러그인**

> 문서 버전: v2.0 (Maven 플러그인 + 다중 변환 패턴 반영)
> 작성 목적: Claude Code 기반 개발 착수용 요구사항 명세
> 대상 문제: **JDK-8327247** — JEP 280 `invokedynamic` 기반 string concat이 high-arity 표현식에서 C2 JIT 컴파일 시 메모리 과다 사용(극단 케이스 최대 2GB RAM)
> 대상 환경: Java 17 Maven 프로젝트, 폐쇄망(air-gapped) Windows VDI
> v1.0 대비 변경점: **① CLI 도구 → Maven 플러그인(Mojo)** / **② 단일 StringBuilder 변환 → 다중 변환 패턴 + 자동 추천**

---

## 1. 배경 및 문제 정의

### 1.1 문제의 본질

| 구분 | 내용 |
|---|---|
| 발생 단계 | **런타임 C2 JIT 컴파일** (javac 단계 아님, GC 힙 아님) |
| 근본 원인 | JEP 280으로 `+` 연결이 `invokedynamic` → `StringConcatFactory.makeConcatWithConstants`로 변환. 인자(arity)가 많은 단일 concat이 거대한 `MethodHandle` 트리 생성, C2 컴파일 시 메모리 폭증 |
| 트리거 | **단일 statement** 내 `+` 연결의 **변수 피연산자(arity)**가 임계값(기본 20) 초과 |
| JDK 수정 | JDK 23 mainline에서 `-Djava.lang.invoke.StringConcat.highArityThreshold=<N>`(기본 20) 도입. **Java 17 순정 미포함** |

### 1.2 arity별 C2 컴파일 메모리 (OpenJDK 실측, JDK-8327247)

| arity | baseline | threshold=0 | 오버헤드 |
|---|---|---|---|
| 13 | 6.3 MB | 2.11 MB | 약 3배 |
| 23 | 18 MB | 3.67 MB | 약 5배 |
| 123 | **868 MB** | 4.75 MB | **약 180배** |

→ 임계값 20을 1차 필터로, 실질 위험은 arity 30~40 이상.

### 1.3 핵심 개념: ARITY = "변수" 피연산자 수

리터럴 상수(`"SELECT "`, `", "`)는 recipe 문자열에 인라인되어 descriptor 파라미터에서 제외됨. 변수(`c1..cN`)만 카운트. **위험 판정 기준은 변수 개수.**

---

## 2. 도구 형태: Maven 플러그인 (v2 핵심 변경)

### 2.1 왜 Maven 플러그인인가

| 이유 | 효과 |
|---|---|
| 빌드 산출물(`target/classes`)이 이미 존재 | Phase 1(bytecode 분석) 입력이 빌드 라이프사이클에 자연히 존재 |
| `${project.compileSourceRoots}` 자동 주입 | Phase 2(소스 변환)의 source-root를 설정 없이 획득 |
| CI/CD 통합 용이 | `verify` 단계에서 위반 시 빌드 실패 가능 (게이트키핑) |
| 멀티모듈 일괄 적용 | reactor 빌드로 전 모듈 스캔 |
| 폐쇄망 친화 | 사내 Nexus/Artifactory에 플러그인 배포 후 표준 의존성으로 사용 |

### 2.2 Goal 설계

| Goal | 바인딩 페이즈 | 동작 |
|---|---|---|
| `concat:detect` | `verify` (기본) | Phase 1만. 탐지 후 리포트. `failOnFound=true`면 빌드 실패 |
| `concat:migrate` | 수동 실행 (`mvn concat:migrate`) | Phase 1+2. 소스 변환. `dryRun`/`apply` 모드 |
| `concat:report` | 임의 | findings.json/HTML 리포트만 재생성 |

> `detect`는 라이프사이클 바인딩(게이트키핑), `migrate`는 개발자가 의도적으로 실행(소스 변경은 명시적이어야 함)하는 분리가 핵심.

### 2.3 2-페이즈 아키텍처 (플러그인 내부)

```
mvn verify
   │
   ▼  concat:detect (verify phase 바인딩)
┌──────────────────────────────────────────────────────────────┐
│ PHASE 1: DETECT (ASM)                                          │
│  xxx.jar.original (Spring Boot repackage 백업, 표준 JAR)       │
│        │ ZipInputStream → ASM ClassReader                      │
│        ▼ visitInvokeDynamicInsn                               │
│  makeConcatWithConstants descriptor → Type.getArgumentTypes() │
│        │ arity > threshold 필터                                │
│        ▼                                                       │
│  findings.json + 콘솔 리포트                                   │
│        │                                                       │
│        ▼ failOnFound 이면 MojoFailureException → 빌드 실패     │
└──────────────────────────────────────────────────────────────┘

mvn concat:migrate -Dconcat.mode=dry-run   (또는 apply)
   │
   ▼
┌──────────────────────────────────────────────────────────────┐
│ PHASE 2: MIGRATE (JavaParser)                                 │
│  findings.json + ${project.compileSourceRoots}/*.java         │
│        │ JavaParser AST                                        │
│        ▼ BinaryExpr(+) 체인 매칭                              │
│  변환 패턴 선택 (§4) → AST 재작성 → LexicalPreservation       │
│        │                                                       │
│        ▼ dry-run: diff 출력 / apply: 파일 수정 + 백업          │
└──────────────────────────────────────────────────────────────┘
```

---

## 2.4 입력 소스: `xxx.jar.original` (Spring Boot 빌드 전제)

### 2.4.1 배경

Spring Boot 프로젝트에서 `mvn package` 실행 시 `spring-boot-maven-plugin:repackage`가 동작하여 두 개의 산출물이 생긴다.

```
mvn package
   │
   ├─ maven-jar-plugin            → 표준 JAR 생성
   │                                 (repackage가 이를 .original 로 백업)
   │
   └─ spring-boot-maven-plugin:repackage
        ├─ 원본 표준 JAR  →  xxx.jar.original   ← ★ 본 플러그인 입력
        └─ 새 fat JAR     →  xxx.jar (executable, nested)
```

### 2.4.2 왜 `.original` 을 입력으로 쓰는가

| 항목 | `xxx.jar.original` (입력) | `xxx.jar` (fat jar, 미사용) |
|---|---|---|
| 구조 | **표준 JAR** | Spring Boot nested (실행형) |
| 내 클래스 경로 | **루트에 `com/lguplus/.../*.class`** | `BOOT-INF/classes/...` (접두사 있음) |
| 의존성 | 없음 (내 코드만) | `BOOT-INF/lib/*.jar` 포함 |
| ASM 읽기 | `ZipInputStream`으로 **직접** 순회 가능 | nested jar → 접근 복잡 |
| 분석 적합성 | ◎ 우리 코드만 깔끔 | △ 분리 필요 + 의존성 노이즈 |

본 도구가 탐지·변환하는 high-arity concat은 **우리가 작성한 코드(`com.lguplus.*`)에만** 존재하고 고칠 수 있다. 의존성 라이브러리의 concat은 분석 대상이 아니다. 따라서 표준 JAR 구조이며 우리 코드만 담긴 `.original` 이 정확한 입력이다.

### 2.4.3 입력 처리 요구사항

| ID | 요구사항 |
|---|---|
| FR-IN-01 | 입력은 `xxx.jar.original` 파일 하나. `ZipInputStream`(또는 `ZipFile`)으로 엔트리 순회 |
| FR-IN-02 | 입력 경로 기본값: `${project.build.directory}/${project.build.finalName}.jar.original` |
| FR-IN-03 | `inputJar` 파라미터로 경로 오버라이드 가능 (`-Dconcat.inputJar=...`) |
| FR-IN-04 | `.class` 확장자 엔트리만 ASM `ClassReader`로 처리, 그 외 엔트리 무시 |
| FR-IN-05 | `includes`/`excludes` glob은 엔트리 경로(`com/lguplus/...`)에 적용 |
| FR-IN-06 | 입력 파일 부재 시 명확한 메시지로 `MojoExecutionException` (예: "xxx.jar.original 없음 — Spring Boot package 선행 필요") |

> **전제(사용자 책임):** Phase 2 소스 라인 매핑을 위해 `.class`에 `LineNumberTable`(디버그 정보)이 있어야 한다. Spring Boot 기본 빌드는 유지하나, `<debug>false</debug>`로 빌드하면 라인 정보가 사라져 매핑이 깨진다. 이 빌드 설정은 사용자가 보장한다.

### 2.4.4 라이프사이클 바인딩 주의

`.original`은 `package` 페이즈(repackage 실행) **이후**에 생성된다. 따라서 `detect` goal의 기본 바인딩은 **`package` 이후 페이즈(`verify`)** 여야 하며, `package` 이전(`compile`/`process-classes`)에 바인딩하면 입력 파일이 아직 없다.

```
... compile → ... → package(repackage로 .original 생성) → verify(concat:detect) ...
                                                              └─ 이 시점에 .original 존재 보장
```

---

## 3. 플러그인 설정 (pom.xml)

```xml
<plugin>
  <groupId>com.lguplus.maven</groupId>
  <artifactId>concat-migrator-maven-plugin</artifactId>
  <version>1.0.0</version>
  <configuration>
    <!-- 입력: Spring Boot repackage 산출물. 기본값 아래와 동일하면 생략 가능 -->
    <inputJar>${project.build.directory}/${project.build.finalName}.jar.original</inputJar>
    <threshold>20</threshold>                 <!-- arity 임계값 -->
    <failOnFound>false</failOnFound>          <!-- detect 시 위반→빌드실패 여부 -->
    <pattern>AUTO</pattern>                    <!-- 변환 패턴: AUTO|BUILDER_CHAIN|BUILDER_STMT|TEXT_BLOCK -->
    <withCapacity>true</withCapacity>          <!-- StringBuilder 초기용량 힌트 -->
    <includes><include>com/lguplus/**</include></includes>
    <excludes><exclude>**/generated/**</exclude></excludes>
    <backupDir>${project.build.directory}/concat-backup</backupDir>
  </configuration>
  <executions>
    <execution>
      <id>detect-concat</id>
      <phase>verify</phase>
      <goals><goal>detect</goal></goals>
    </execution>
  </executions>
</plugin>
```

### 3.1 파라미터 ↔ 시스템 프로퍼티 매핑

| 설정 | `@Parameter` property | CLI 오버라이드 예 |
|---|---|---|
| 입력 jar | `concat.inputJar` | `-Dconcat.inputJar=target/app.jar.original` |
| threshold | `concat.threshold` | `-Dconcat.threshold=15` |
| 변환 패턴 | `concat.pattern` | `-Dconcat.pattern=TEXT_BLOCK` |
| 모드 | `concat.mode` | `-Dconcat.mode=apply` |
| 빌드실패 | `concat.failOnFound` | `-Dconcat.failOnFound=true` |

---

## 4. 변환 패턴 (v2 핵심 추가)

### 4.1 패턴 카탈로그

#### 패턴 1: `BUILDER_CHAIN` — StringBuilder 메서드 체인 (범용 기본)
```java
// before
String sql = "SELECT " + c1 + ", " + c2 + /* ... */ + cN + " FROM t";
// after
String sql = new StringBuilder()
        .append("SELECT ").append(c1)
        .append(", ").append(c2)
        /* ... */
        .append(cN).append(" FROM t")
        .toString();
```

#### 패턴 2: `BUILDER_STMT` — append 분리문 (초고 arity / 가독성)
```java
// after — arity가 매우 클 때 한 줄 한 append로 분리
StringBuilder sb = new StringBuilder(256);
sb.append("SELECT ");
sb.append(c1);
sb.append(", ");
sb.append(c2);
/* ... */
sb.append(cN);
sb.append(" FROM t");
String sql = sb.toString();
```

#### 패턴 3: `TEXT_BLOCK` — 텍스트 블록 + formatted (리터럴 비중 큰 SQL)
```java
// after — 리터럴이 대부분이고 변수가 적당할 때 가독성 우수
String sql = """
        SELECT %s, %s, %s, ... FROM t
        WHERE a = %s AND b = %s
        """.formatted(c1, c2, c3, /* ... */ x, y);
```

> ⚠️ TEXT_BLOCK 주의: `formatted`(=`String.format`)는 런타임 포맷 파싱 비용이 있어 **hot path 반복 호출에는 부적합**. indy도 완전히 제거되지 않음(formatted 호출 자체는 일반 invokevirtual이나, 포맷 문자열 처리 오버헤드 존재). "한 번 생성되는 SQL 빌더"처럼 호출 빈도 낮고 리터럴 많은 곳에만 권장.

### 4.2 `AUTO` 패턴 추천 휴리스틱

`pattern=AUTO`(기본)일 때 다음 규칙으로 패턴 자동 선택:

```
입력: arity(변수 수), literalRatio(리터럴 문자수 / 전체 추정 길이),
      isInLoop(루프/반복 호출 추정 여부)

if (isInLoop || arity 가 매우 큼[>=40])      → BUILDER_STMT   // 성능/가독성
else if (literalRatio >= 0.6 && !isInLoop)    → TEXT_BLOCK 후보 // 리터럴 多, 비-hot
                                                → 단, 변수 수 <= 15 일 때만
else                                          → BUILDER_CHAIN  // 안전 기본값
```

| 조건 | 추천 패턴 | 근거 |
|---|---|---|
| 루프 내부 또는 arity ≥ 40 | BUILDER_STMT | 성능 중요·줄 수 많음 → 분리문이 명확 |
| 리터럴 비중 ≥ 60% & 변수 ≤ 15 & 비-hot | TEXT_BLOCK | SQL류, 가독성·유지보수 우수 |
| 그 외 전부 | BUILDER_CHAIN | 가장 안전한 범용 변환 |

> AUTO 추천 결과는 강제가 아니라 **리포트에 "추천 패턴"으로 표기**하고, 개발자가 `pattern`을 명시하면 그것을 우선. 보수적으로 가려면 BUILDER_CHAIN 고정 권장.

### 4.3 패턴별 변환 규칙

| 규칙 | 적용 패턴 | 내용 |
|---|---|---|
| R-01 | 전체 | 좌결합 `+` 체인 평탄화 후 순서 보존 |
| R-02 | CHAIN/STMT | `--withCapacity` 시 `new StringBuilder(리터럴길이합 + 변수수*16)` |
| R-03 | CHAIN/STMT | 프리미티브 피연산자는 `.append(primitive)` 오버로드 사용(의미 보존) |
| R-04 | TEXT_BLOCK | 변수는 `%s`로, 리터럴은 블록에 그대로. `formatted` 인자 순서 = 평탄화 순서 |
| R-05 | TEXT_BLOCK | 변수 안에 `%` 문자 리터럴 존재 시 → 변환 보류(SK-07) |
| R-06 | 전체 | 결과 expression의 위치(대입/리턴/인자) 보존 |

---

## 5. 기능 요구사항

### 5.1 Phase 1 — ASM 탐지 (FR-D)

| ID | 요구사항 |
|---|---|
| FR-D-01 | 입력 `xxx.jar.original` 의 `.class` 엔트리를 `ZipInputStream`으로 순회 (§2.4) |
| FR-D-02 | 멀티모듈 reactor에서 각 모듈의 `.original` 을 개별 처리 |
| FR-D-03 | `visitInvokeDynamicInsn`에서 bootstrap owner=`java/lang/invoke/StringConcatFactory`, name=`makeConcatWithConstants`만 식별 |
| FR-D-04 | arity = `Type.getArgumentTypes(descriptor).length` (프리미티브·배열 정확) |
| FR-D-05 | `threshold` 초과만 보고 |
| FR-D-06 | FQCN, 메서드+descriptor, **소스 라인번호**(LineNumberTable), arity 기록 |
| FR-D-07 | 한 라인 다중 indy 각각 별도 finding |
| FR-D-08 | `findings.json` + 콘솔 표 + (선택) HTML 리포트 |
| FR-D-09 | arity 내림차순 정렬 |
| FR-D-10 | `failOnFound=true` 시 `MojoFailureException`으로 빌드 실패 |
| FR-D-11 | `includes`/`excludes` glob 필터 |

**ASM 핵심 구현**
```java
@Override
public void visitInvokeDynamicInsn(String name, String descriptor,
        Handle bsm, Object... bsmArgs) {
    if ("makeConcatWithConstants".equals(name)
            && "java/lang/invoke/StringConcatFactory".equals(bsm.getOwner())) {
        int arity = Type.getArgumentTypes(descriptor).length;
        if (arity > threshold) record(currentClass, currentMethod, currentLine, arity, descriptor);
    }
    super.visitInvokeDynamicInsn(name, descriptor, bsm, bsmArgs);
}
// 라인: visitLineNumber 로 추적, ClassReader.accept 시 SKIP_DEBUG 끄기
```

### 5.2 Phase 2 — JavaParser 변환 (FR-M)

| ID | 요구사항 |
|---|---|
| FR-M-01 | findings의 (FQCN,라인)으로 `${project.compileSourceRoots}` 내 `.java`·statement 매칭 |
| FR-M-02 | 해당 라인 `BinaryExpr(PLUS, String)` 체인 평탄화 |
| FR-M-03 | bytecode arity ↔ AST 피연산자 수 교차검증 (불일치 시 보류 SK-05) |
| FR-M-04 | `pattern`(또는 AUTO 추천)에 따라 §4 패턴으로 AST 재작성 |
| FR-M-05 | `LexicalPreservingPrinter`로 포맷·주석 보존 |
| FR-M-06 | TEXT_BLOCK 변환 시 Java 17 text block 문법 유효성 보장 |
| FR-M-07 | `dryRun`: unified diff / `apply`: 파일 수정 + `backupDir` 백업 |
| FR-M-08 | 보류 케이스(§6) → `manual-review.json` 기록 후 건너뜀 |
| FR-M-09 | 변환 요약(변환 N건, 보류 M건, 패턴 분포) 출력 |

---

## 6. 자동 변환 보류 케이스 (SafetyGuard)

| ID | 케이스 | 이유 |
|---|---|---|
| SK-01 | 첫 두 피연산자가 모두 숫자형 | 산술 vs concat 모호 |
| SK-02 | 부수효과 있는 메서드 호출 포함 | 평가 순서·시점 검증 필요 |
| SK-03 | `final` 상수만의 연결(컴파일타임 폴딩) | indy 미생성 → arity 불일치 |
| SK-04 | 어노테이션 값/상수식 컨텍스트 | 상수식 위치엔 StringBuilder 불가 |
| SK-05 | bytecode arity ↔ AST 피연산자 불일치 | javac 자동분할/최적화 → 오변환 방지 |
| SK-06 | 텍스트블록 포함 복합식(입력측) | 포맷 보존 난이도 |
| SK-07 | (TEXT_BLOCK 전용) 변수에 `%` 포함 가능 | format 지정자 충돌 위험 |

보류 시 `manual-review.json`에 (위치, 사유코드, 스니펫, AUTO추천패턴) 기록.

---

## 7. 비기능 요구사항 (NFR)

| ID | 요구사항 |
|---|---|
| NFR-01 | **Java 17 빌드·실행** (플러그인 자체 `maven.compiler.release=17`) |
| NFR-02 | **폐쇄망**: 외부 네트워크 불필요. 사내 Nexus에 플러그인+의존성 배포로 사용 |
| NFR-03 | **멱등성**: 변환 결과 재실행 시 중복변환 없음(StringBuilder는 indy 미생성→Phase1에서 자연 제외) |
| NFR-04 | **무손실 미적용**: detect/dry-run은 파일 변경 절대 없음 |
| NFR-05 | **스트리밍 처리**: 수천 클래스도 합리적 시간(ASM 스트리밍, 전량 로드 회피) |
| NFR-06 | **결정적 출력**: 동일 입력→동일 findings.json |
| NFR-07 | **Maven 3.6+ / 표준 Mojo 어노테이션**(`maven-plugin-annotations`) |
| NFR-08 | **로깅**: Maven `Log` 사용(`getLog().info/warn/error`) |

---

## 8. 모듈/클래스 구조 (제안)

```
concat-migrator-maven-plugin/
├── pom.xml                              # packaging=maven-plugin
│                                        # deps: maven-plugin-api, maven-plugin-annotations,
│                                        #       maven-project, asm, javaparser-core
├── src/main/java/com/lguplus/maven/concat/
│   ├── DetectMojo.java                  # @Mojo(name="detect", defaultPhase=VERIFY)
│   ├── MigrateMojo.java                 # @Mojo(name="migrate")  수동 실행
│   ├── ReportMojo.java                  # @Mojo(name="report")
│   ├── config/
│   │   └── PluginConfig.java            # threshold/pattern/mode 등 공통 파라미터
│   ├── detect/
│   │   ├── BytecodeScanner.java         # ASM 구동, xxx.jar.original ZipInputStream 순회
│   │   ├── ConcatMethodVisitor.java     # visitInvokeDynamicInsn + visitLineNumber
│   │   └── Finding.java
│   ├── migrate/
│   │   ├── SourceMigrator.java          # JavaParser 구동, finding→소스 매칭
│   │   ├── patterns/
│   │   │   ├── ConversionPattern.java   # 인터페이스
│   │   │   ├── BuilderChainPattern.java
│   │   │   ├── BuilderStmtPattern.java
│   │   │   └── TextBlockPattern.java
│   │   ├── PatternSelector.java         # AUTO 휴리스틱(§4.2)
│   │   └── SafetyGuard.java             # §6 보류 판정
│   └── report/
│       ├── JsonReporter.java
│       ├── HtmlReporter.java            # (선택) 시각 리포트
│       └── DiffReporter.java
├── src/main/resources/META-INF/maven/   # plugin.xml (자동생성)
└── src/test/java/...                    # §10 테스트 + maven-plugin-testing-harness
```

### 8.1 핵심 의존성 좌표 (참고)

| 의존성 | 권장 버전대 | 용도 |
|---|---|---|
| `org.apache.maven:maven-plugin-api` | 3.6+ | Mojo 기반 |
| `org.apache.maven.plugin-tools:maven-plugin-annotations` | 3.x (provided) | `@Mojo`/`@Parameter` |
| `org.apache.maven:maven-project` | 2.x/3.x | 프로젝트 모델 접근 |
| `org.ow2.asm:asm` | 9.x | bytecode 분석 |
| `com.github.javaparser:javaparser-core` | 3.25.x | AST 변환 |
| `org.apache.maven.plugin-testing:maven-plugin-testing-harness` | 3.x (test) | Mojo 테스트 |

---

## 9. CI/CD 통합 시나리오

```
[게이트키핑]  mvn verify
   → concat:detect 자동 실행, failOnFound=true 면 arity 초과 코드 머지 차단

[일괄 변환]   mvn concat:migrate -Dconcat.mode=dry-run    # 먼저 diff 검토
              mvn concat:migrate -Dconcat.mode=apply       # 승인 후 적용
              git diff 검토 → 컴파일 → 테스트 → 커밋

[리포트]      mvn concat:report   # findings.json/HTML 재생성
```

---

## 10. 테스트 요구사항

| ID | 테스트 | 검증 |
|---|---|---|
| T-01 | arity 카운트 | String/프리미티브/배열 혼합 descriptor 정확 |
| T-02 | indy 식별 | StringConcatFactory만, 람다 등 무시 |
| T-03 | 라인번호 매핑 | 멀티라인 concat 시작 라인 |
| T-04 | 임계값 경계 | arity==threshold 미보고, +1 보고 |
| T-05 | **변환 정확성(골든)** | 패턴별 변환 전후 **런타임 결과 문자열 동일** |
| T-06 | 보류 케이스 | SK-01~07 각각 변환 안 됨 + manual-review 기록 |
| T-07 | AUTO 추천 | §4.2 규칙대로 패턴 선택 |
| T-08 | 멱등성 | 변환 후 재스캔 finding 0 |
| T-09 | 포맷 보존 | 주석·들여쓰기 유지 |
| T-12 | `.original` 입력 처리 | jar.original 엔트리 순회·`com/lguplus` 필터·입력부재 예외 |
| T-10 | Mojo 통합 | `maven-plugin-testing-harness`로 detect/migrate goal 동작 |
| T-11 | failOnFound | 위반 시 빌드 실패 / 정상 시 통과 |

> **T-05가 최우선.** 각 변환 패턴(CHAIN/STMT/TEXT_BLOCK)마다 변환 전·후 소스를 컴파일·실행해 동일 입력→동일 출력 문자열 회귀 검증. TEXT_BLOCK은 `%` 이스케이프, 줄바꿈 보존까지 검증.

---

## 11. 개발 단계 (Claude Code 작업 분해)

| 단계 | 작업 | 산출물 |
|---|---|---|
| S1 | `packaging=maven-plugin` pom + Mojo 골격(detect/migrate/report) | `mvn` 인식되는 빈 플러그인 |
| S2 | Phase 1 ASM 스캐너 + DetectMojo (FR-D 전체) | `mvn concat:detect` 동작, findings.json |
| S3 | T-01~T-04, T-10, T-11 테스트 통과 | 탐지·게이트키핑 보장 |
| S4 | Phase 2 매칭·추출 (FR-M-01~03) + SafetyGuard(§6) | finding→소스 매핑, 보류 판정 |
| S5 | BUILDER_CHAIN 패턴 + dry-run diff | 기본 변환 동작 |
| S6 | BUILDER_STMT / TEXT_BLOCK 패턴 + PatternSelector(AUTO) | 다중 패턴 + 추천 |
| S7 | T-05~T-09 골든·멱등·포맷 테스트 + apply/백업 | 변환 신뢰성 |
| S8 | HTML 리포트(선택) + 사내 Nexus 배포 가이드(폐쇄망) | 배포 산출물 |

---

## 12. 참고: 도구가 대체하지 못하는 부분

- **빌드 옵션 대안**: `javac -XDstringConcat=inline`로 모듈 빌드 시 JEP 280 이전 StringBuilder 바이트코드 생성. 소스 수정 없이 회피하는 별도 노선(본 플러그인은 소스 변환 노선).
- **JDK 업그레이드**: JDK 23+/백포트 빌드로 올리면 `-Djava.lang.invoke.StringConcat.highArityThreshold`로 런타임 완화. 마이그레이션 일정과 별개 트랙.
- **소스 사전탐지(기존 JavaParser+SymbolSolver 도구)**: 소스의 `+` 개수만 봄(자동분할·상수폴딩 미반영). **최종 위험 확정은 본 플러그인의 bytecode arity가 정확**. 역할 분담: 소스 스캔=수정위치 발견, bytecode 스캔=위험 확정.
