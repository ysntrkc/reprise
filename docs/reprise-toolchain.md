# Toolchain — what the IDE reports, and the upgrade the build owed

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · **Toolchain** · [Docs index](README.md)

## At a glance

- Use JDK 25; Maven enforces the major and runs the quality gate.
- The Boot parent is 4.1.1, with explicit Jackson and Tomcat security patch overrides.
- Boot 4 auto-configuration needs the right modular dependency even when compilation succeeds.
- Application Jackson imports use tools.jackson; jjwt still requires Jackson 2 at runtime.
- PostgreSQL 18 volumes mount at /var/lib/postgresql; keys are generated outside the database.
- The IDE does not auto-build; its committed JDK path needs a local override.
- Both TypeScript projects expect Node 24; CI checks generated OpenAPI clients for drift.

## Contents

- [Settled — the language server had bound the project to JDK 21](#settled--the-language-server-had-bound-the-project-to-jdk-21)
- [Settled — `LIKE ... ESCAPE` uses `!`, not a backslash](#settled--like--escape-uses--not-a-backslash)
- [Settled — checkstyle's `validate` binding is not a lifecycle error](#settled--checkstyles-validate-binding-is-not-a-lifecycle-error)
- [Settled — the build is on Spring Boot 4.1.1](#settled--the-build-is-on-spring-boot-411)
- [Settled — twenty-three null-analysis entries the upgrade switched on](#settled--twenty-three-null-analysis-entries-the-upgrade-switched-on)
- [Settled — the database is on PostgreSQL 18](#settled--the-database-is-on-postgresql-18)
- [Settled — the Android toolchain lives under `~/Android/Sdk`](#settled--the-android-toolchain-lives-under-androidsdk)
- [References](#references)

Reprise builds with JDK 25 and Spring Boot 4.1.1. Maven runs the quality gate; the Java language
server supplies editor diagnostics. Use this document when an IDE warning or a missing
Boot auto-configuration needs checking.

## Settled — the language server had bound the project to JDK 21

The root POM requires JDK 25, with an enforcer range of `[25,26)`. JDT resolves `--release 25`
against the project JDK's `lib/ct.sym`, independently of `JAVA_HOME` and the language server's own
runtime. Release 25 needs the `P` entry; a JDK 21 archive ends at `L`.

No editor settings are committed. In VS Code, point `java.configuration.runtimes` at a JDK 25 as
`JavaSE-25` in your own (user or untracked workspace) settings, and consider turning automatic builds
off — Maven is the build. Use **Java: Clean Java Language Server Workspace** to clear stale
diagnostics after fixing a runtime or build model. Leave build configuration updates automatic so
annotation-processor output stays aligned with Maven.

> [!WARNING]
> A JDK path in editor settings is machine-local and version-exact; update it after a JDK patch
> upgrade.

## Settled — `LIKE ... ESCAPE` uses `!`, not a backslash

`ExerciseRepository` uses `ESCAPE '!'`. `ExerciseSearchCriteria.toLikePattern` doubles `!` before
escaping `%` and `_`; typed backslashes pass through unchanged. This avoids the Spring extension's
SQL grammar treating a backslash literal as unterminated. The trigram operator `<%`, array
containment, row-constructor keysets and named parameters are valid parts of this query.

`ExerciseSearchCriteriaTest` checks escaping; `ExerciseSearchIT` checks its PostgreSQL meaning.
Keep the escaping order: escaping the escape character last would escape the generated escapes.

## Settled — checkstyle's `validate` binding is not a lifecycle error

Checkstyle runs at Maven's `validate` phase. m2e has no mapping for that execution, and the IDE
intentionally does not build the project. Setting
`java.configuration.maven.notCoveredPluginExecutionSeverity` to `ignore` in your editor settings
silences the marker.

> [!NOTE]
> This suppresses unmapped executions for every plugin, including future ones. Maven's
> `./mvnw verify` remains the gate. Clean the Java language-server workspace to clear old markers.

## Settled — the build is on Spring Boot 4.1.1

The root POM pins Spring Boot 4.1.1, springdoc 3.1.0, MapStruct 1.6.3 and jjwt 0.13.0.
Jackson overrides pin 3.1.7 and 2.21.7; Tomcat is overridden to 11.0.25. These security patch
pins must be reviewed when moving the Boot parent. Hibernate, Flyway, Testcontainers and the
PostgreSQL driver use the parent BOM rather than separate project pins.

### How it was done, and why in that order

Use the declared modular dependencies in `api/pom.xml` as the current build inventory.

### What actually changed, and what the plan got wrong

The current compatibility constraints are:

- Bind date serialization through `spring.jackson.datatype.datetime.write-dates-as-timestamps`.
- Catch `JacksonException | IllegalArgumentException` when binding sync payloads, preserving
  `MALFORMED` rather than turning invalid payloads into a 500.
- Filter absent specifications before `Specification.allOf(...)`; optional session filters return null.
- Construct standalone test mappers with `JsonMapper.builder().findAndAddModules().build()`.
- Import auto-configuration types from their technology modules, including `boot.security.autoconfigure`
  and `boot.hibernate.autoconfigure`.
- Keep `flyway-database-postgresql` beside the Flyway starter.
- Lock-order tests recognize both `FOR UPDATE` and `FOR NO KEY UPDATE`.
- Keep `org.hibernate.orm.core` and `org.hibernate.orm.jdbc.bind` at INFO or above: entity state and
  bound parameters can disclose email addresses and password hashes even in development.

### 1. Jackson 2 → 3

Application imports use `tools.jackson`; annotations retain `com.fasterxml.jackson.annotation`.
`JacksonException` is unchecked. Catalogue clients turn feed parse failures into their own safe
messages. Boot injects the application mapper; this project defines no replacement mapper bean.

Both Jackson generations are intentional: jjwt 0.13.0 still uses Jackson 2 at runtime, while
application code uses Jackson 3. Both generations have BOM-managed dependencies, with the
security patch overrides above.

### 2. Starters and dependencies

Boot 4 has a module, starter and test starter per technology. A missing dependency can remove
an auto-configuration without causing compilation to fail.

| Declared dependency | Purpose |
|---|---|
| `spring-boot-starter-webmvc` | MVC REST endpoints |
| `spring-boot-restclient` | Production `RestClient.Builder` for catalogue feeds; not test-scoped |
| `spring-boot-starter-data-jpa` | Hibernate persistence and Spring Data repositories |
| `spring-boot-starter-security`, `spring-boot-starter-validation` | Authentication and DTO validation |
| `spring-boot-starter-flyway` + `flyway-database-postgresql` | Migration auto-configuration and PostgreSQL support |
| `springdoc-openapi-starter-webmvc-ui` | OpenAPI and development Swagger UI |
| `spring-boot-starter-actuator` + `micrometer-registry-prometheus` | Metrics; the actuator starter carries the metrics starter |
| `spring-boot-starter-cache` + `caffeine` | Catalogue filter cache and direct expiring counters |
| `spring-boot-starter-mail` | SMTP mail; every active profile needs a mail host |
| `spring-boot-starter-thymeleaf` + `openhtmltopdf-pdfbox` | HTML templates rendered to PDF, with no server-rendered web UI |
| `spring-boot-starter-test`, `spring-boot-starter-webmvc-test` | Unit tests, `@WebMvcTest`, `@AutoConfigureMockMvc` |
| `spring-boot-starter-security-test` | Security test integration and `@WithMockUser` |
| `spring-boot-starter-micrometer-metrics-test` | `@AutoConfigureMetrics` |
| `spring-boot-resttestclient` | `TestRestTemplate` for real-socket integration tests |
| `spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-postgresql` | PostgreSQL integration fixtures |

> [!IMPORTANT]
> `spring-boot-restclient` is a production dependency. Test scope alone makes integration
> contexts pass while the packaged API fails to obtain `RestClient.Builder`.

### 3. Test infrastructure

`ActuatorExposureIT` uses `@AutoConfigureMetrics` from
`org.springframework.boot.micrometer.metrics.test.autoconfigure`. MockMvc tests use
`@AutoConfigureMockMvc` from `boot.webmvc.test.autoconfigure`; `@WebMvcTest` and
`MockMvcBuilderCustomizer` live in that module too.

`ForwardedClientIpIT` uses `TestRestTemplate` with `@AutoConfigureTestRestTemplate` to observe a
real socket's peer address. Keep that distinction when changing its HTTP client. `SpringBootTest`,
`TestConfiguration`, `ConfigDataApplicationContextInitializer`, `ApplicationContextRunner` and
`ServiceConnection` retain their established packages.

Testcontainers uses `org.testcontainers.postgresql.PostgreSQLContainer`, without the old self-typed
`<?>`. Run `./mvnw verify` for unit tests, PostgreSQL integration tests, formatting and coverage.

### 4. Spring Security 7

`SecurityConfig` uses the current filter-chain DSL. It defines JWT and API-token handling and a
fail-closed route-scope policy. Security behavior is checked by `SecurityChainIT`,
`SecurityErrorsIT`, `CorsIT` and the authentication integration tests.

### 5. What did not change

Java remains 25. Mockito collaborators use `@MockitoBean`. MapStruct and Lombok remain explicit
annotation processors, with `lombok-mapstruct-binding`. This project uses no JPA metamodel
processor, Querydsl, WebClient, Undertow, MongoDB, Spring Batch, Kafka, Pulsar or Spring Session.

## Settled — twenty-three null-analysis entries the upgrade switched on

Set `java.compile.nullAnalysis.mode` to `disabled` in your editor settings to silence them.
JSpecify is available transitively, but the application declares no nullness annotations. Enabling
JDT analysis without a source annotation policy produces receiver warnings for stream method
references which javac does not check.

A source-wide `@NullMarked` policy needs its own measured change; JDT's support must be checked
before promising that it clears these warnings. `SessionPageReader` keeps string property names
for sorting: wrong names fail loudly, and PostgreSQL listing tests exercise them.

## Settled — the database is on PostgreSQL 18

Local Compose, production Compose and `AbstractIntegrationTest` use `postgres:18-alpine`.
Flyway owns the migrations in `api/src/main/resources/db/migration/` (append-only; existing files
are immutable).

> [!WARNING]
> Mount the official image at `/var/lib/postgresql`, not `/var/lib/postgresql/data`. An old
> development volume holding data at the old path makes the container exit. Recreate only a
> disposable development volume; production major upgrades need a rehearsed migration and backup.

UUIDv7 keys are generated where a row is created, including offline on the client. The database
has no UUID-generating default. `ExerciseSearchIT` pins trigram similarity behavior;
`ExerciseFiltersIT` depends on Alpine's byte ordering, so changing libc needs an explicit check.

## Settled — the Android toolchain lives under `~/Android/Sdk`

The Android app (`mobile/android/`) is a Gradle build. The repo's JDK 25 runs
Gradle; the Kotlin and Java toolchain is JDK 21 (on Debian or Ubuntu, for example, the apt
`openjdk-21-jdk`, found in `/usr/lib/jvm`). Nothing here is checked in: the SDK is per machine, and `ANDROID_HOME` points at it.
`./gradlew` downloads Gradle 9.9.1 itself, and `gradle-wrapper.properties` pins its checksum.

One-time install on Linux, using `~/Android/Sdk` as the example location (you accept the licences
yourself; no script does it for you):

```bash
mkdir -p ~/Android/Sdk/cmdline-tools
curl -LO https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip
unzip commandlinetools-linux-15859902_latest.zip -d ~/Android/Sdk/cmdline-tools
mv ~/Android/Sdk/cmdline-tools/cmdline-tools ~/Android/Sdk/cmdline-tools/latest
export ANDROID_HOME=~/Android/Sdk          # also put this in ~/.bashrc
~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --licenses
~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager "platform-tools" "emulator" \
  "platforms;android-37.0" "build-tools;37.0.0" "system-images;android-37.0;google_apis;x86_64"
```

The emulator needs `/dev/kvm`: the user must be in the `kvm` group (`sudo usermod -aG kvm $USER`,
then a new login). Dependency versions live in `mobile/android/gradle/libs.versions.toml`, each the
newest stable release on the day it was pinned. One exception is held back on purpose:
`espresso-core` is pinned to 3.7.0 for `androidTest`, because Compose UI test pulls in 3.5, which
crashes on API 37 (`InputManager.getInstance` is gone).

The device tests run on one emulator, a Pixel 6 profile on the API 37 image. Create it once:

```bash
~/Android/Sdk/cmdline-tools/latest/bin/avdmanager create avd -n reprise-api37 -d pixel_6 -k "system-images;android-37.0;google_apis;x86_64"
```

Boot it headless (about 30 s), and stop it with `adb emu kill`:

```bash
~/Android/Sdk/emulator/emulator -avd reprise-api37 -no-window -no-audio -gpu swiftshader_indirect -no-snapshot &
```

Two traps on this toolchain:
- Robolectric 4.17 cannot run Compose tests on API 37, so the JVM tests run on SDK 36
  (`app/src/test/resources/robolectric.properties`). Its file-descriptor shadow also needs
  `--add-exports=java.base/jdk.internal.access=ALL-UNNAMED`, which `app/build.gradle.kts` sets.
- `connectedDebugAndroidTest` can report BUILD SUCCESSFUL after the run crashed. Read the result
  from `app/build/outputs/androidTest-results/connected/debug/*.xml`.

## References

- [Spring Boot 4.0 Migration Guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)
- [Spring Boot 4.1 Release Notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.1-Release-Notes)
- [Modularizing Spring Boot](https://spring.io/blog/2025/10/28/modularizing-spring-boot/)
- [Jackson 3.0 major changes](https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.0#major-changesfeatures-in-30)
- [Spring Security 7 migration](https://docs.spring.io/spring-security/reference/7.0/migration/)
- [Testcontainers 2.0 upgrade guide](https://java.testcontainers.org/)
- [JSpecify](https://jspecify.dev/)
- [Spring Boot support policy](https://github.com/spring-projects/spring-boot/wiki/Supported-Versions)
- [PostgreSQL 18 release notes](https://www.postgresql.org/docs/18/release-18.html)
- [PostgreSQL versioning policy](https://www.postgresql.org/support/versioning/)
- [jjwt 0.13.0 release](https://github.com/jwtk/jjwt/releases/tag/0.13.0)
