# concat-migrator-maven-plugin

JDK-8327247 대응 **Maven 플러그인**. JEP 280(`invokedynamic` 기반 string concat)이 **high-arity**
표현식에서 C2 JIT 컴파일 시 메모리를 과다 사용(극단 케이스 최대 2GB RAM)하는 문제를
**탐지(detect)** 하고 **StringBuilder/Text-Block 패턴으로 소스를 변환(migrate)** 한다.

- 대상 환경: **Java 17** Maven 프로젝트, 폐쇄망(air-gapped)
- 입력: Spring Boot `repackage` 산출물 **`xxx.jar.original`** (표준 JAR)
- 요구사항 명세: [`docs/request.md`](docs/request.md)

---

## 1. 동작 개요 (2-페이즈)

```
mvn verify           → concat:detect  (Phase 1: ASM 바이트코드 탐지)
                         └ xxx.jar.original 의 makeConcatWithConstants indy를 스캔
                         └ arity > threshold 위반을 findings.json/HTML/콘솔로 리포트
                         └ failOnFound=true 면 빌드 실패(게이트키핑)

mvn concat:migrate   → Phase 1 + Phase 2 (JavaParser 소스 변환)
   -Dconcat.mode=dry-run   # diff만 (기본, 파일 변경 없음)
   -Dconcat.mode=apply     # 백업 후 소스 수정
```

> **핵심 개념 — ARITY = "변수" 피연산자 수**: 리터럴 상수(`"SELECT "`, `", "`)는 recipe에
> 인라인되어 descriptor 파라미터에서 제외된다. 위험 판정 기준은 **변수 개수**다.

---

## 2. Goal

| Goal | 기본 바인딩 | 동작 |
|---|---|---|
| `concat:detect` | `verify` | Phase 1만. 탐지·리포트. `failOnFound=true`면 빌드 실패 |
| `concat:migrate` | 수동 실행 | Phase 1+2. 소스 변환. `dry-run`/`apply` |
| `concat:report` | 임의 | findings.json/HTML 재생성 (AUTO 추천 패턴 표기) |

`detect`는 라이프사이클 바인딩(게이트키핑), `migrate`는 개발자가 의도적으로 실행(소스 변경은
명시적이어야 함)하도록 분리되어 있다. `.original`은 `package`(repackage) 이후 생성되므로
`detect`의 기본 바인딩은 **`verify`** 다.

### 2.1 이미 빌드된 `xxx.jar.original`로 detect만 단독 실행

`mvn package`로 이미 `.original`이 생성되어 있다면, 빌드 라이프사이클을 다시 돌리지 않고
`detect` goal만 직접 호출해 탐지·리포트할 수 있다. `-Dconcat.inputJar`로 대상 jar를 지정한다.

```bash
# 풀 좌표로 detect goal 단독 실행 (pluginGroup 등록 불필요)
mvn com.lguplus.wafful.plugins:concat-migrator-maven-plugin:1.0.0:detect \
    -Dconcat.inputJar=target/myapp-1.0.0.jar.original

# settings.xml에 pluginGroup(com.lguplus.wafful.plugins) 등록 시 단축 호출
mvn concat:detect -Dconcat.inputJar=target/myapp-1.0.0.jar.original
```

자주 쓰는 옵션을 함께 줄 수 있다.

```bash
mvn concat:detect \
    -Dconcat.inputJar=target/myapp-1.0.0.jar.original \
    -Dconcat.threshold=20 \          # arity 임계값
    -Dconcat.failOnFound=true \      # 위반 시 빌드 실패(게이트키핑)
    -Dconcat.generateHtml=true       # HTML 리포트 동시 생성
```

> 산출물은 `${project.build.directory}`(기본 `target/`)에 `findings.json`,
> `concat-report.html`로 생성된다. 출력 위치는 `-Dconcat.outputDirectory=...`로 바꿀 수 있다.
> `detect`는 소스를 절대 변경하지 않는다(NFR-04).

---

## 3. 설정 (pom.xml)

```xml
<plugin>
  <groupId>com.lguplus.wafful.plugins</groupId>
  <artifactId>concat-migrator-maven-plugin</artifactId>
  <version>1.0.0</version>
  <configuration>
    <!-- 기본값과 같으면 생략 가능 -->
    <inputJar>${project.build.directory}/${project.build.finalName}.jar.original</inputJar>
    <threshold>20</threshold>                  <!-- arity 임계값 -->
    <failOnFound>false</failOnFound>           <!-- detect 위반 → 빌드 실패 여부 -->
    <pattern>AUTO</pattern>                     <!-- AUTO|BUILDER_CHAIN|BUILDER_STMT|TEXT_BLOCK -->
    <withCapacity>true</withCapacity>           <!-- StringBuilder 초기 용량 힌트 -->
    <generateHtml>true</generateHtml>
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

### 파라미터 ↔ 시스템 프로퍼티

| 설정 | property | CLI 오버라이드 예 |
|---|---|---|
| 입력 jar | `concat.inputJar` | `-Dconcat.inputJar=target/app.jar.original` |
| threshold | `concat.threshold` | `-Dconcat.threshold=15` |
| 변환 패턴 | `concat.pattern` | `-Dconcat.pattern=TEXT_BLOCK` |
| 모드 | `concat.mode` | `-Dconcat.mode=apply` |
| 빌드 실패 | `concat.failOnFound` | `-Dconcat.failOnFound=true` |

---

## 4. 변환 패턴

| 패턴 | 설명 | 권장 상황 |
|---|---|---|
| `BUILDER_CHAIN` | `new StringBuilder().append(...).append(...).toString()` | **안전한 범용 기본값** |
| `BUILDER_STMT` | `StringBuilder sb=...; sb.append(...); ...` 분리문 | 초고 arity(≥40) / 루프 내부 |
| `TEXT_BLOCK` | `"""..."""` + `formatted(...)` | 리터럴 비중 큰 SQL, 변수 ≤15, 비-hot |

`pattern=AUTO`(기본) 휴리스틱(§4.2):

```
if (isInLoop || arity >= 40)                  → BUILDER_STMT
else if (literalRatio >= 0.6 && vars <= 15)   → TEXT_BLOCK
else                                          → BUILDER_CHAIN
```

AUTO 추천은 강제가 아니라 리포트에 "추천 패턴"으로 표기되며, `pattern`을 명시하면 그것을 우선한다.

> ⚠️ `TEXT_BLOCK`은 정확한 런타임 문자열 재현(골든 회귀)을 위해 텍스트 블록 내용을 단일
> 콘텐츠 라인으로 인코딩한다(개행/따옴표/가장자리 공백 escape). 인라인 리터럴에 `%`가 있으면
> 포맷 지정자 충돌 위험으로 변환을 보류한다(SK-07).

---

## 5. 자동 변환 보류(SafetyGuard)

의심스러우면 변환하지 않고 `manual-review.json`에 (위치, 사유코드, 스니펫, 추천패턴)을 기록한다.

| 코드 | 케이스 |
|---|---|
| SK-01 | 첫 두 피연산자가 모두 숫자형(산술 vs concat 모호) |
| SK-02 | 부수효과 가능 메서드 호출 포함 |
| SK-03 | 컴파일타임 상수만(폴딩 → indy 미생성) |
| SK-04 | 어노테이션/상수식 컨텍스트 |
| SK-05 | bytecode arity ↔ AST 피연산자 수 불일치 |
| SK-06 | 입력측 텍스트블록 포함 |
| SK-07 | (TEXT_BLOCK) 인라인 리터럴에 `%` 포함 |
| NO-SOURCE-MATCH | finding 라인에 소스 `+` 체인 없음 — 생성 코드(Lombok 등) 추정 |

### 5.1 Lombok `@Data` / `@ToString` 등 생성 코드

Lombok `@Data`·`@ToString`은 컴파일 시 `toString()`을 **자동 생성**한다. 필드가 많으면 이
생성된 `toString()`이 high-arity concat을 포함하므로 **Phase 1(detect)에서 정상적으로
탐지된다** — 실제 런타임 위험이 맞다. 단, Lombok이 생성 바이트코드의 `LineNumberTable`을
**어노테이션 라인**(예: `@Data` 줄)에 귀속시키므로 finding의 라인이 그 어노테이션을 가리킨다.

**Phase 2(migrate) 동작**: 해당 라인의 소스에는 `+` 체인이 존재하지 않는다(코드는 컴파일러가
생성). 따라서 자동 변환되지 **않고**, `manual-review.json`에 `NO-SOURCE-MATCH`로 기록된다.
즉 잘못된 변환은 일어나지 않으며, 소스도 변경되지 않는다(NFR-04).

생성 코드의 concat은 소스 `+` 재작성으로 고칠 수 없으므로 다음 중 하나로 대응한다.

- **탐지 제외**: DTO/엔티티 패키지를 `excludes`로 제외 — 예: `<exclude>com/lguplus/**/dto/**</exclude>`
- **빌드 옵션**: `javac -XDstringConcat=inline` 으로 모듈 빌드 → JEP 280 이전 StringBuilder
  바이트코드 생성(소스·Lombok 수정 없이 회피)
- **JDK 업그레이드**: JDK 23+/백포트로 올려 `-Djava.lang.invoke.StringConcat.highArityThreshold` 사용
- **필드 수 축소 / 커스텀 `toString`**: `@ToString.Exclude` 또는 직접 작성한 `toString()`으로 arity 감소
  (직접 작성한 concat이라면 본 플러그인이 정상 변환)

---

## 6. CI/CD 시나리오

```bash
# 게이트키핑 — 위반 머지 차단
mvn verify -Dconcat.failOnFound=true

# 일괄 변환
mvn concat:migrate -Dconcat.mode=dry-run    # diff 검토
mvn concat:migrate -Dconcat.mode=apply      # 승인 후 적용
git diff 검토 → 컴파일 → 테스트 → 커밋

# 리포트 재생성
mvn concat:report
```

산출물(기본 `${project.build.directory}`): `findings.json`, `concat-report.html`,
`manual-review.json`, `concat-backup/`(apply 백업).

---

## 7. 빌드 / 폐쇄망 배포

```bash
mvn clean install          # 빌드·테스트·로컬 설치
```

폐쇄망(사내 Nexus/Artifactory) 배포 절차는 [`docs/DEPLOYMENT-airgapped.md`](docs/DEPLOYMENT-airgapped.md) 참조.

---

## 8. 대체 노선 (도구가 대체하지 못하는 부분)

- **빌드 옵션**: `javac -XDstringConcat=inline` 으로 모듈 빌드 → JEP 280 이전 StringBuilder
  바이트코드 생성(소스 수정 없이 회피).
- **JDK 업그레이드**: JDK 23+/백포트로 올리면 `-Djava.lang.invoke.StringConcat.highArityThreshold`
  로 런타임 완화.
- **소스 사전탐지**: 소스의 `+` 개수만 보는 도구는 자동분할·상수폴딩을 반영하지 못한다.
  **최종 위험 확정은 본 플러그인의 bytecode arity가 정확**하다.
