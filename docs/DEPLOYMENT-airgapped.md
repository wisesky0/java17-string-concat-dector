# 폐쇄망(air-gapped) Nexus/Artifactory 배포 가이드

본 플러그인은 외부 네트워크가 차단된 사내 환경(Windows VDI 등)에서 사용하는 것을 전제로 한다
(NFR-02). 인터넷 연결된 빌드 환경에서 플러그인 + 의존성을 사내 저장소에 한 번 배포해 두면,
이후 개발자는 표준 의존성처럼 사용할 수 있다.

---

## 1. 의존성 좌표 (오프라인 미러링 대상)

플러그인 빌드/실행에 필요한 핵심 의존성:

| 의존성 | 버전 | 비고 |
|---|---|---|
| `org.ow2.asm:asm` | 9.7 | 런타임 의존(플러그인 jar에 동반 배포 필요) |
| `com.github.javaparser:javaparser-core` | 3.26.2 | 런타임 의존 |
| `org.apache.maven:maven-plugin-api` | 3.9.6 | provided(런타임은 Maven이 제공) |
| `org.apache.maven:maven-core` | 3.9.6 | provided |
| `org.apache.maven.plugin-tools:maven-plugin-annotations` | 3.13.1 | provided(빌드시) |

> `asm`, `javaparser-core`는 **런타임 의존성**이므로 플러그인을 사용할 개발자 환경(또는 Nexus)에
> 반드시 존재해야 한다. provided 범위는 Maven 런타임이 제공하므로 미러링 우선순위가 낮다.

---

## 2. 인터넷 빌드 환경에서 산출물 준비

```bash
# 2-1. 플러그인 빌드 + 로컬 저장소 설치
mvn clean install

# 2-2. 플러그인이 의존하는 아티팩트를 한 폴더로 수집(오프라인 번들)
mvn dependency:copy-dependencies -DoutputDirectory=offline-bundle -DincludeScope=runtime

# 2-3. 플러그인 jar + pom도 번들에 포함
cp target/concat-migrator-maven-plugin-1.0.0.jar offline-bundle/
cp pom.xml offline-bundle/concat-migrator-maven-plugin-1.0.0.pom
```

`offline-bundle/` 디렉터리를 폐쇄망으로 반입(USB/승인된 전송 채널)한다.

---

## 3. 사내 Nexus에 배포

### 3-1. Nexus 웹 UI 업로드
`Repository → Upload → maven2(hosted)`에서 각 jar를 GAV(groupId/artifactId/version)와 함께 업로드.

### 3-2. CLI(`mvn deploy:deploy-file`) — 플러그인 본체

```bash
mvn deploy:deploy-file \
  -DgroupId=com.lguplus.wafful.plugins \
  -DartifactId=concat-migrator-maven-plugin \
  -Dversion=1.0.0 \
  -Dpackaging=maven-plugin \
  -Dfile=concat-migrator-maven-plugin-1.0.0.jar \
  -DpomFile=concat-migrator-maven-plugin-1.0.0.pom \
  -DrepositoryId=nexus-releases \
  -Durl=https://nexus.사내.도메인/repository/maven-releases/
```

런타임 의존성(asm, javaparser-core)이 사내 Nexus에 없다면 동일 방식으로 각각 업로드한다.

---

## 4. 개발자 환경 설정 (`settings.xml`)

폐쇄망 개발자는 사내 Nexus만 바라보도록 `~/.m2/settings.xml`을 구성한다.

```xml
<settings>
  <mirrors>
    <mirror>
      <id>nexus</id>
      <mirrorOf>*</mirrorOf>
      <url>https://nexus.사내.도메인/repository/maven-public/</url>
    </mirror>
  </mirrors>
  <servers>
    <server>
      <id>nexus-releases</id>
      <username>배포계정</username>
      <password>비밀번호</password>
    </server>
  </servers>
  <!-- concat:detect 처럼 짧은 goalPrefix 사용 시 플러그인 그룹 등록 -->
  <pluginGroups>
    <pluginGroup>com.lguplus.wafful.plugins</pluginGroup>
  </pluginGroups>
</settings>
```

---

## 5. 사용 확인

```bash
# 도움말
mvn com.lguplus.wafful.plugins:concat-migrator-maven-plugin:1.0.0:help

# pluginGroup 등록 시 단축 호출
mvn concat:detect
mvn concat:migrate -Dconcat.mode=dry-run
```

---

## 6. 라인 정보 전제 (중요)

Phase 2 소스 라인 매핑을 위해 `.class`에 **`LineNumberTable`(디버그 정보)** 이 있어야 한다.
Spring Boot 기본 빌드는 이를 유지하지만, `<debug>false</debug>`로 빌드하면 라인 정보가 사라져
매핑이 깨진다. 이 빌드 설정은 **사용자가 보장**한다.
