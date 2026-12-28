# Reprise — Environment and Configuration

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · **Environment** · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- Three Spring profiles: `dev` (local), `test` (CI / Testcontainers), `prod` (the production host).
- Self-hosting: [Production Variables](#production-variables) and [CI/CD](reprise-cicd.md); local development: [Local development stack](#local-development-stack).
- A profile must be active (usually through `SPRING_PROFILES_ACTIVE`); there is no default, and startup fails without one.
- Eight type-safe `@ConfigurationProperties` records (`app.jwt`, `app.auth`, `app.catalog`, `app.catalog.images`, `app.oauth`, `app.features`, `app.encryption`, `app.push`).
- `BooleanPropertyGuard` strictly validates 19 production booleans to literal `"true"` or `"false"` (case-insensitive).
- Single-instance deployment constraint: in-process credentials change tracking and rate limiting forbid multi-replica scaling without distributed state.
- AES-256 field encryption (`FIELD_ENCRYPTION_KEY`) protects symptom free-text, issue titles, and custom exercise names at rest.
- Production environment variables populated via `deploy.yml` from GitHub Environment secrets into `0600` `/opt/reprise/.env.prod`.

## Contents

- [At a glance](#at-a-glance)
- [Profiles](#profiles)
- [application.yml (shared)](#applicationyml-shared)
- [application-dev.yml](#application-devyml)
- [application-test.yml](#application-testyml)
- [application-prod.yml](#application-prodyml)
- [Configuration Properties](#configuration-properties)
- [Environment Variables](#environment-variables)
- [Secret Management Rules](#secret-management-rules)
- [Production Variables](#production-variables)
- [Local Development Stack](#local-development-stack)
- [Feature Flags](#feature-flags)

## Profiles

| Profile | Use | Database | Logging | Swagger |
|---|---|---|---|---|
| `dev` | Local development | Compose postgres | `DEBUG`, readable text | On |
| `test` | Automated tests | Testcontainers | `WARN` | Off |
| `prod` | Production host | Compose postgres with secrets | `INFO`, JSON | Off |

> [!IMPORTANT]
> A profile must be set explicitly — normally `SPRING_PROFILES_ACTIVE`, though any Spring source of `spring.profiles.active` (a `--spring.profiles.active` argument, `-Dspring.profiles.active`) counts. There is deliberately no default: the application fails to start without one, preventing production from accidentally launching with insecure `dev` defaults.


---

## application.yml (shared)

```yaml
spring:
  application:
    name: reprise
  config:
    import: optional:file:/run/secrets/
  datasource:
    hikari:
      data-source-properties:
        logServerErrorDetail: false
  jpa:
    hibernate:
      ddl-auto: validate
    open-in-view: false
    properties:
      hibernate:
        jdbc:
          time_zone: UTC
          batch_size: 50
        order_inserts: true
        order_updates: true
  flyway:
    enabled: true
    baseline-on-migrate: false
    validate-on-migrate: true
  servlet:
    multipart:
      max-file-size: 8MB
      max-request-size: 10MB
  jackson:
    default-property-inclusion: non_null
    datatype:
      datetime:
        write-dates-as-timestamps: false
  threads:
    virtual:
      enabled: true

server:
  compression:
    enabled: true
    mime-types: application/json
  error:
    include-message: never
    include-stacktrace: never
  shutdown: graceful

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health:
    probes.enabled: true
    show-details: never
  health.mail.enabled: false
  metrics.tags.application: reprise
  otlp.metrics.export.enabled: false   # defaults to true; only prod pushes

logging:
  level:
    org.hibernate.internal.util.EntityPrinter: INFO

springdoc:
  api-docs.enabled: true
  swagger-ui.enabled: false     # off unless a profile says otherwise; only `dev` does

app:
  oauth:
    issuer: http://localhost:8080
    resource: http://localhost:8090/mcp
    access-ttl: PT1H
    refresh-ttl: P30D
    clients:
      - client-id: https://chatgpt.com/oauth/client.json
        name: ChatGPT
      - client-id: https://claude.ai/oauth/mcp-oauth-client-metadata
        name: Claude
      - client-id: https://claude.ai/oauth/claude-code-client-metadata
        name: Claude Code
  features:
    mcp-write-tools: false
  cors:
    allowed-origins: ""
  jwt:
    access-ttl: PT15M
    refresh-ttl: P30D
    issuer: https://api.reprise.io
    secret: ${JWT_SECRET}       # no default anywhere: a deployment that forgets it must not start
  encryption:
    active-key-id: 1
    keys:
      1: ${FIELD_ENCRYPTION_KEY}
  push:
    public-key: ${VAPID_PUBLIC_KEY:}
    private-key: ${VAPID_PRIVATE_KEY:}
    subject: ${VAPID_SUBJECT:}
  notifications:
    reminder-cron: 0 * * * * *
  auth:
    bootstrap-invite-code: ${BOOTSTRAP_INVITE_CODE:}   # blank means "no bootstrap", never "any code"
    password-reset-ttl: PT30M
    reset-url: ${APP_RESET_URL:http://localhost:5173/reset-password}
    client-attempts: 5
    client-window: PT15M
    account-attempts: 20        # per submitted email address, wherever the request came from
    account-window: PT15M
    password-change-attempts: 5 # PUT /users/me/password, per authenticated caller
    password-change-window: PT15M
    refresh-token-retention: P30D
    reset-token-retention: P7D
    token-cleanup-cron: 0 15 3 * * *
  account:
    purge-cron: 0 30 3 * * *
  catalog:
    url: ${EXERCISE_CATALOGUE_URL:https://raw.githubusercontent.com/yuhonas/free-exercise-db/main/dist/exercises.json}
    wger-url: ${WGER_CATALOGUE_URL:https://wger.de/api/v2/exerciseinfo/?limit=100}
    refresh-cron: ${EXERCISE_CATALOGUE_REFRESH_CRON:0 0 4 * * SUN}   # UTC, pinned in the annotation
    seed-on-startup: true       # import once at startup when the catalogue is empty
    images:
      enabled: false
      base-url: https://raw.githubusercontent.com/yuhonas/free-exercise-db/main/exercises/
      dir: /app/data/media/exercises
      max-file-bytes: 2097152
```

Configuration blocks under `app.*` bind to type-safe `@ConfigurationProperties` or are read
directly by components. Which prefixes bind and which do not:
[Configuration Properties](#configuration-properties).

The access and refresh lifetimes are set here, and no `JWT_ACCESS_TTL` or `JWT_REFRESH_TTL`
variable is read. They are not immutable: `JwtProperties` binds through `@ConfigurationProperties`, so
`APP_JWT_ACCESS_TTL` in the environment outranks this file by relaxed binding.


That variable is not the only spelling that reaches the property, and it would be a false comfort
to say so. Relaxed binding drops the dash when it matches an environment variable name against a
property name, so `APP_JWT_ACCESSTTL` binds identically; the value can equally arrive as
`-Dapp.jwt.access-ttl=PT5M`, as `-Dapp.jwt.accessTtl=PT5M`, or inside `SPRING_APPLICATION_JSON`.
What survives is the point the "canonical name" was standing in for: none of those is a *short*
knob. Every one of them names `app.jwt.access-ttl` itself, so widening how long a stolen token
stays usable stays a deliberate act against the property rather than something set in passing next
to `DB_URL`.

`open-in-view: false` is deliberate: lazy-loading control stays in the service layer, so
serialisation cannot open surprise queries in the controller.

`ddl-auto: validate` — the schema changes only through Flyway. Hibernate is never permitted to
generate schema in any profile. See [Database Schema](reprise-database-schema.md).

## application-dev.yml

```yaml
spring:
  config:
    # .env is read in dev and only in dev; the file is optional and these defaults apply
    # without one. Both paths are tried because spring-boot:run resolves relative to api/.
    import: optional:file:.env[.properties], optional:file:../.env[.properties]
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/reprise}
    username: ${DB_USERNAME:reprise}
    password: ${DB_PASSWORD:reprise}
  jpa:
    show-sql: true
    properties.hibernate.format_sql: true
  mail:
    # mailpit, from compose.yml: it accepts everything and delivers nothing, so a local
    # password reset is read at http://localhost:8025 instead of in somebody's inbox.
    host: ${MAIL_HOST:localhost}
    port: ${MAIL_PORT:1025}

logging:
  level:
    com.reprise: DEBUG
    org.hibernate.SQL: DEBUG
    # org.hibernate.orm.jdbc.bind: TRACE — removed; see below

springdoc:
  swagger-ui.enabled: true

app:
  cors.allowed-origins: http://localhost:5173
  jwt:
    secret: ${JWT_SECRET:<95 committed bytes of 'a'>}   # worthless precisely because it is public
  auth:
    # Safe to commit: it works only against an empty users table, so it opens a freshly
    # created local database exactly once and is inert from the first account onward.
    bootstrap-invite-code: ${BOOTSTRAP_INVITE_CODE:dev-bootstrap}
```

**Parameter logging (`org.hibernate.orm.jdbc.bind: TRACE`) is forbidden across all profiles.** Logging
bound parameters outputs submitted emails on `findByEmail` and raw bcrypt password hashes on
registrations and password changes, violating Requirements 4.4 and constraint 17. `show-sql: true`
safely prints formatted SQL statements without inlining parameter values.


`app.catalog.images.enabled` remains `false` in this profile (inherited from the base profile), so
local development downloads no images. Vite (`npm run dev`) has no `/media` proxy configured, so
images are not served in dev and the exercise detail screen hides them.

## application-test.yml

```yaml
spring:
  datasource:
    hikari:
      # One container serves the whole suite, but not one application context: every test class
      # that overrides a bean or a property gets its own, Spring caches all of them, and each
      # cached context keeps a pool. Hikari defaults minimum-idle to maximum-pool-size, so eight
      # such contexts eagerly hold eighty connections against a default max_connections of 100
      # and the ninth fails the build with "sorry, too many clients already" — in whichever
      # class loads last rather than in the one that added the context.
      minimum-idle: 1
  mail:
    # Nothing listens on this port and nothing needs to — the tests that care replace either the
    # mail port or the JavaMailSender. The host is set because the JavaMailSender bean, and so
    # every bean that depends on it, exists only when it is.
    host: localhost
    port: 1025

logging:
  level:
    root: WARN
    com.reprise: WARN

app:
  jwt:
    secret: ${JWT_SECRET:<the same throwaway key as dev>}
```

The profile table's "Swagger: Off" row for `test` is inherited from the base profile; only `dev`
turns it on. `minimum-idle` is the only setting
here that is about the *suite* rather than about one test; everything a single test needs it sets
for itself with `@TestPropertySource`. The throwaway `JWT_SECRET` default is here because the suite
must start on a bare checkout and on CI, neither of which has one.

## application-prod.yml

```yaml
server:
  # Caddy terminates TLS and forwards, so without this every request arrives with the proxy's
  # address: the rate limiter sees one client for the whole internet and a single attacker locks
  # every user out. `native` (Tomcat's RemoteIpValve) and not `framework` — the valve walks
  # X-Forwarded-For right to left, discarding trusted proxies, and so lands on the real caller
  # whether the proxy replaces the header or appends to it. Prod only: nothing forwards in dev
  # or test, and honouring the header there would hand any local caller the same bypass.
  forward-headers-strategy: native

spring:
  datasource:
    url: ${DB_URL}
    username: ${DB_USERNAME}
    password: ${DB_PASSWORD}
    hikari:
      # maximum-pool-size: 5, from deploy/compose.prod.yml
      minimum-idle: 2
      connection-timeout: 20000
      leak-detection-threshold: 60000
  mail:
    # No default, like DB_URL and JWT_SECRET: a deployment with no relay must fail to start
    # rather than accept recovery requests it can never deliver. The caller is told nothing
    # either way by design, so a silent 204 would be the only trace.
    host: ${MAIL_HOST}
    port: ${MAIL_PORT:587}
    username: ${MAIL_USERNAME:}
    password: ${MAIL_PASSWORD:}
    properties.mail.smtp.starttls.enable: ${MAIL_STARTTLS_ENABLE:true}
    properties.mail.smtp.starttls.required: ${MAIL_STARTTLS_REQUIRED:true}

management:
  otlp.metrics.export:
    # Off until the deploy has the Grafana Cloud secrets; deploy.yml derives the flag from the URL.
    enabled: ${OTLP_METRICS_ENABLED:false}
    url: ${OTLP_METRICS_URL:}
    step: 1m
    headers.Authorization: Basic ${OTLP_METRICS_AUTH:}
  opentelemetry.resource-attributes.deployment.environment: prod

logging:
  level:
    root: INFO
    com.reprise: INFO
  structured.format.console: ecs   # one JSON object per line; `traceId` stays a top-level field

springdoc:
  swagger-ui.enabled: false     # restated, not changed: the base says false too; `dev` says true

app:
  cors.allowed-origins: ${CORS_ALLOWED_ORIGINS}
  auth:
    # Re-declared without the base profile's localhost default, which inherited into production
    # would mail every user a link to their own machine.
    reset-url: ${APP_RESET_URL}
```

Two of those production values fail closed, by two different mechanisms, and the difference
matters when adding a third. `MAIL_HOST` is read through `@ConditionalOnProperty`, i.e.
`Environment.getProperty`, which resolves placeholders **strictly** and throws when the variable is
unset.

> [!NOTE]
> `@ConfigurationProperties` resolves placeholders leniently: an unset `${APP_RESET_URL}` binds as the literal text `"${APP_RESET_URL}"`, which is non-blank and passes `@NotBlank`. Startup validation relies on `@Pattern` and `@ParseableUrl` on `AuthProperties.resetUrl` requiring a valid http(s) URL. Any new mandatory `@ConfigurationProperties` string needs explicit format constraints rather than `@NotBlank` alone.

`APP_RESET_URL` carries a second constraint, `@ParseableUrl`, and the pair is not belt and braces.
The reset link is *built* rather than pasted together, so the value is parsed on every
`POST /auth/password/forgot` — and only on the branch reached when the submitted address has an
account. A value the pattern admits and `UriComponentsBuilder` refuses (an internationalised host,
a stray `|`, a bad `%`-escape, an unclosed IPv6 literal, a non-numeric port) therefore answers `500`
to a member and `204` to a stranger, which is the membership oracle that endpoint exists to deny.
Neither constraint implies the other: `${APP_RESET_URL}` parses perfectly well and is caught by the
pattern, while `https://çalışma.example/x` matches the pattern and is caught by the parse.

Two notes on the value itself. Its **scheme may be written in any case** — RFC 3986 makes it
case-insensitive, so `HTTPS://…` is accepted. And **the token always lands in the query, ahead of
any fragment**, because that is where a URI's query belongs: a value of
`https://app.reprise.fyi/#/reset-password` yields `https://app.reprise.fyi/?token=…#/reset-password`,
not `…#/reset-password?token=…`. Both values this repository ships — the `application.yml` default
and the production example in the table below — are path-shaped, so nothing here is affected. It is
a constraint on the page that redeems the link, whenever that is written: read the token from the
query string. Give `APP_RESET_URL` a path-shaped value and the question does not arise.

The STARTTLS pair is the third mechanism, and it is the reason to state the second one so plainly.
`spring.mail.properties.*` is bound leniently like `app.auth.reset-url`, but the value is never
validated by anything: it lands in the `Properties` JavaMail reads, and `SMTPTransport` reads it as
`PropUtil.getBooleanProperty(props, key, false)` — anything that is not the word `true` is `false`,
including the literal text `${MAIL_STARTTLS_REQUIRED}`. A presence check would have passed on it
while the setting meant "no". What makes it fail closed is that neither placeholder is bare: both
carry an explicit `true` default, so an unset variable resolves to `true` rather than to its own
name. `required` and not merely `enable`, because `enable` alone is opportunistic — an attacker who
strips STARTTLS from the relay's EHLO response gets the single-use reset link in cleartext, and
`required` fails the session instead. `ProdProfileDefaultsTest` reads the declarations out of the
profile and asserts the resolved values through `PropUtil` itself.

That default answers the variable being **unset**. It does nothing about the variable being
**mistyped**, which is the fourth mechanism and the one that now applies to every boolean in this
configuration rather than to these two keys. `MAIL_STARTTLS_REQUIRED=yes` is present, non-blank,
resolves without the default and is read by JavaMail as `false` — the requirement silently switches
off.

> [!IMPORTANT]
> `BooleanPropertyGuard` refuses, in a `@PostConstruct` on a `prod`-profile bean, **any value
> that is not the literal `true` or `false`** (case-insensitive), for all nineteen booleans the prod
> configuration declares. A misconfigured relay stops the container instead of surfacing on somebody's
> password reset.

The predicate is deliberately not Spring's own. Four readers are in play here and no two of them
share a vocabulary:

| value | JavaMail `def=false` | JavaMail `def=true` | Hibernate / pgjdbc | Spring `Boolean.class` | `@ConditionalOnProperty` |
|---|---|---|---|---|---|
| `true` | `true` | `true` | `true` | `true` | on |
| `false` | `false` | `false` | `false` | `false` | off |
| `yes` / `on` / `1` | **`false`** | `true` | **`false`** | **`true`** | **on** |
| `no` / `off` / `0` | `false` | `true` | `false` | `false` | **on** |
| `y` / `enabled` | `false` | `true` | `false` | throws | on |

Read out of the jars this project builds with (Angus Mail 2.0.3, spring-core 6.2.7). Two
consequences worth keeping. `PropUtil.getBoolean(Object, boolean)` is **not** `Boolean.parseBoolean`
— it branches on the default the *caller* passed, so under `def == true` only the literal `false` is
false and `yes` reads true, the opposite of the STARTTLS case. And a guard must **not** be written
as `Environment.getRequiredProperty(key, Boolean.class)`: that column returns `true` for exactly the
values JavaMail reads as `false`, so it would assert the hop is protected precisely where it is not.
`true` and `false` are the only two values every column agrees on, which is why they are the only
two accepted — the rule then holds for a key whoever ends up reading it, and survives a dependency
upgrade changing a reader underneath us.

Every value this repository ships already satisfies it, so nothing needs changing to deploy;
`BooleanPropertyGuardTest` loads the real profiles, asserts they pass, and re-reads the guarded set
back out of the yml so that adding a boolean without guarding it fails the build.

A pool size of 5 (set by `deploy/compose.prod.yml`) is generous for a single-digit user base and
stays well inside the production server's `max_connections` of 20. Because virtual threads are enabled, pool size is bounded by what the database
can handle rather than by thread count. Performance targets:
[Requirements §4.1](reprise-requirements.md#41-performance-and-scalability).

### Running exactly one instance

> [!WARNING]
> **Run exactly one `api` container. Scaling to two silently weakens a security property**, so this is a
> constraint on the deployment and not a capacity preference. It is easy to reach for — the container
> holds no user session, restarts are harmless, and nothing about running a second one fails or warns —
> which is exactly why it is stated here rather than only in the code.

The half people expect to break does not. **Every lock this application takes lives in PostgreSQL** —
all three are `pg_advisory_xact_lock`, two in `RefreshTokenRepository` (per user, per token family)
and one in `UserRepository` (the first-administrator bootstrap) — so refresh-token rotation, the
password-change sweep and the bootstrap stay correct across any number of instances. The two
structures that break are the in-process ones:

| Structure | What a second instance does to it |
|---|---|
| `CachingCredentialsChangeTracker` | Instance B never sees instance A's invalidation, so a password change made on A leaves B accepting the retired access token until B's entry expires — up to one minute (`MAX_STALENESS`). "A password change ends every session" quietly becomes "…within a minute", which is not what [Requirements §4.2](reprise-requirements.md#42-security-and-authentication) promises |
| `AuthRateLimiter` | Every budget multiplies by the instance count: `app.auth.client-attempts` 5 becomes 5 × N, `app.auth.account-attempts` 20 becomes 20 × N, and the same for `password-change-attempts` |

Neither failure is visible in a log or a health check. Before adding a replica, the invalidation has
to become a shared channel and the counters a shared store, and both changes arrive together.
Growing the single instance needs none of that.

---

## Configuration Properties

Eight `app.*` prefixes bind to a type-safe class via `@ConfigurationProperties`, discovered by
`@ConfigurationPropertiesScan`:
- `app.jwt` to `JwtProperties` (`com.reprise.security`)
- `app.auth` to `AuthProperties` (`com.reprise.security`)
- `app.catalog` to `CatalogProperties` (`com.reprise.exercise.catalog`)
- `app.catalog.images` to `ExerciseImageProperties` (`com.reprise.exercise.catalog`)
- `app.oauth` to `OAuthProperties` (`com.reprise.oauth`)
- `app.features` to `FeatureProperties` (`com.reprise.security`)
- `app.encryption` to `EncryptionProperties` (`com.reprise.security.crypto`)
- `app.push` to `VapidProperties` (`com.reprise.notification`)

Under those records, missing or invalid values fail startup instead of the first request — but only
where a constraint says so. That is why `app.auth.reset-url` carries `@Pattern` and `@ParseableUrl` (the
binder's placeholder resolver is lenient, as above), why `app.catalog.url` is bound as a `URI` rather
than a `String` — caught by type conversion rather than by a constraint — and why
`app.auth.bootstrap-invite-code` deliberately carries nothing: blank is a valid answer for it.

Properties read outside `@ConfigurationProperties`:

- **`app.cors.allowed-origins` is read with `@Value`**, in `WebConfig`'s constructor, which splits
  it on commas. It is not bound to a record and not validated — a malformed entry is rejected
  nowhere, it simply never matches an `Origin` header. `@Value` does resolve strictly and recurse
  into the value it resolved, so the bare `${CORS_ALLOWED_ORIGINS}` in `application-prod.yml` still
  fails startup when the variable is unset; `ProdProfileDefaultsTest` asserts exactly that.
- **`app.auth.token-cleanup-cron` is read by `@Scheduled`** from an annotation attribute, through
  the context's embedded value resolver. It is the one `app.auth` key with no component on
  `AuthProperties` — see its row below for why, and for what an unset or malformed value does.
- **`app.catalog.refresh-cron` is read by `@Scheduled`**, not `CatalogProperties`, for the same
  reason: `@Scheduled` reads its expression from an annotation attribute through the context's
  embedded value resolver.
- **`app.account.purge-cron` is read by `@Scheduled`** in `AccountPurgeJob` (daily 03:30 UTC),
  following `AuthTokenCleanupJob` at 03:15 UTC. `app.account.deletion-grace-period` (30 days) is
  used by `AccountDeletionService`.
- **`app.notifications.reminder-cron` is read by `@Scheduled`** in `ReminderJob` (every minute in
  UTC, `0 * * * * *`).
- **`app.sync.*` and `app.export.*`** define expected shapes for synchronization and file retention.

```java
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        @NotNull Duration accessTtl,
        @NotNull Duration refreshTtl,
        @NotBlank String issuer,
        @NotBlank String secret) { }
```

| Property | Type | Default | Description |
|---|---|---|---|
| `app.jwt.access-ttl` | Duration | `PT15M` | Access token lifetime |
| `app.jwt.refresh-ttl` | Duration | `P30D` | Refresh token lifetime |
| `app.jwt.issuer` | String | — | Token `iss` claim |
| `app.jwt.secret` | String | — | HMAC key; must decode from base64 to ≥ 512 bits or the context fails to start |
| `app.auth.bootstrap-invite-code` | String | *(blank)* | Accepted only while `users` is empty; creates the first `ADMIN`. Blank means "no bootstrap" |
| `app.auth.password-reset-ttl` | Duration | `PT30M` | Reset-token lifetime, single use |
| `app.auth.reset-url` | String | dev server | Page the emailed reset link points at; must be an absolute http(s) URL |
| `app.auth.client-attempts` | int | `5` | Attempts per window, per client IP, on `/auth/login`, `/auth/register` and `/auth/password/*` |
| `app.auth.client-window` | Duration | `PT15M` | Window for the per-IP counter |
| `app.auth.account-attempts` | int | `20` | Attempts per window against one **submitted** email address, from any IP |
| `app.auth.account-window` | Duration | `PT15M` | Window for the per-account counter |
| `app.auth.password-change-attempts` | int | `5` | `PUT /users/me/password` attempts per window, per authenticated caller |
| `app.auth.password-change-window` | Duration | `PT15M` | Window for the per-caller counter |
| `app.auth.refresh-token-retention` | Duration | `P30D` | How long a `refresh_tokens` row survives its own expiry |
| `app.auth.reset-token-retention` | Duration | `P7D` | How long a `password_reset_tokens` row survives its own expiry |
| `app.auth.token-cleanup-cron` | Cron | Daily 03:15 UTC | `AuthTokenCleanupJob` schedule |
| `app.oauth.issuer` | String | `http://localhost:8080` | Authorization server issuer URI; required in prod |
| `app.oauth.resource` | String | `http://localhost:8090/mcp` | MCP protected resource URI; required in prod |
| `app.oauth.access-ttl` | Duration | `PT1H` | OAuth access token lifetime |
| `app.oauth.refresh-ttl` | Duration | `P30D` | OAuth refresh token lifetime |
| `app.encryption.active-key-id` | int | `1` | Key ID used for new encrypt operations |
| `app.encryption.keys.1` | String | — | Base64-encoded 256-bit AES key for field-level encryption |
| `app.push.public-key` | String | `""` | Base64url-encoded 65-byte uncompressed P-256 VAPID public key (`VAPID_PUBLIC_KEY`). Blank (with `private-key` blank) disables Web Push reminders |
| `app.push.private-key` | String | `""` | Base64url-encoded 32-byte P-256 scalar (`VAPID_PRIVATE_KEY`), paired with `app.push.public-key` |
| `app.push.subject` | String | `""` | VAPID `sub` claim (`https:` or `mailto:` URI, `VAPID_SUBJECT`); required when keys are set |
| `app.notifications.reminder-cron` | Cron | `0 * * * * *` | `ReminderJob.sweep` schedule (every minute, UTC) |
| `app.account.purge-cron` | Cron | Daily 03:30 UTC | `AccountPurgeJob` schedule for purging deleted accounts |
| `app.account.deletion-grace-period` | Duration | `P30D` | Account-deletion waiting period (BR-12) |
| `app.sync.tombstone-retention` | Duration | `P90D` | Tombstone retention window |
| `app.sync.max-mutations-per-push` | int | `500` | Upper bound per sync push (BR-09) |
| `app.catalog.url` | URI | the free-exercise-db URL | Where `FreeExerciseDbClient` fetches the exercise feed |
| `app.catalog.wger-url` | URI | wger exerciseinfo URL | Where `WgerClient` fetches the wger exercise feed |
| `app.catalog.refresh-cron` | Cron | Sunday 04:00 UTC | `CatalogImportJob.sweep` schedule |
| `app.catalog.seed-on-startup` | boolean | `true` | Whether an empty catalogue is imported once at startup |
| `app.catalog.images.enabled` | boolean | `false` (`true` in `prod`) | Whether catalogue exercise image mirror runs. Guarded by `BooleanPropertyGuard` |
| `app.catalog.images.base-url` | URI | free-exercise-db raw URL | Base URL for exercise images; must end with `/` |
| `app.catalog.images.dir` | Path | `/app/data/media/exercises` | Directory or volume for downloaded exercise images |
| `app.catalog.images.max-file-bytes` | long | `2097152` | Maximum accepted image size in bytes (2 MiB) |
| `app.export.directory` | Path | `/app/data/exports` | Generated export files directory |
| `app.export.retention` | Duration | `P7D` | Export file retention |
| `app.cors.allowed-origins` | String | `""` | Permitted origins, comma-separated. Read with `@Value` |
| `app.features.mcp-write-tools` | boolean | `false` | Gates token writes. Guarded by `BooleanPropertyGuard` in `prod` |

Cleanup jobs driven by these values: [Database Schema — Cleanup Jobs](reprise-database-schema.md#retention-and-cleanup-jobs).


---

## Environment Variables

| Variable | Required | Profile | Example |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | Yes | all | `prod` |
| `DB_URL` | prod | prod | `jdbc:postgresql://postgres:5432/reprise` |
| `DB_USERNAME` | prod | prod | `reprise` |
| `DB_PASSWORD` | prod | prod | *(secret file)* |
| `JWT_SECRET` | Yes | all | base64, ≥ 512 bits |
| `BOOTSTRAP_INVITE_CODE` | Once, on a fresh database | all | any hard-to-guess string |
| `MAIL_HOST` | **prod** | dev, prod | `smtp.example.com` (dev defaults to mailpit) |
| `MAIL_PORT` | No | dev, prod | `587` (dev defaults to `1025`) |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | If the relay requires them | prod | *(secret file)* |
| `MAIL_STARTTLS_ENABLE` | No | prod | `true` (the default). Only `true`/`false` — see above |
| `MAIL_STARTTLS_REQUIRED` | No | prod | `true` (the default); `false` only for a relay that offers no TLS. Only `true`/`false` — `yes` is refused at startup, and would have meant `false` |
| `APP_RESET_URL` | **prod** | all | `https://app.reprise.fyi/reset-password` |
| `FIELD_ENCRYPTION_KEY` | prod | all | base64, exactly 32 decoded bytes; keep an off-host password-manager copy |
| `CORS_ALLOWED_ORIGINS` | prod | prod | `https://app.reprise.fyi` |
| `EXERCISE_CATALOGUE_URL` | No | all | `https://raw.githubusercontent.com/yuhonas/free-exercise-db/main/dist/exercises.json` (the default; set it only to point at a mirror) |
| `WGER_CATALOGUE_URL` | No | all | `https://wger.de/api/v2/exerciseinfo/?limit=100` (the default; set it only to point at a mirror) |
| `EXERCISE_CATALOGUE_REFRESH_CRON` | No | all | `0 0 4 * * SUN` (the default; six fields, UTC) |
| `VAPID_PUBLIC_KEY` | If notifications enabled | all | base64url, 65-byte P-256 point (`app.push.public-key`) |
| `VAPID_PRIVATE_KEY` | If notifications enabled | all | base64url, 32-byte scalar (`app.push.private-key`; secret in `.env.prod`) |
| `VAPID_SUBJECT` | If notifications enabled | all | `https://app.reprise.fyi` (`app.push.subject`; set to `https://${REPRISE_DOMAIN}` in `deploy/compose.prod.yml`) |
| `OTLP_METRICS_ENABLED` | No | prod | `true` pushes metrics over OTLP (`management.otlp.metrics.export.enabled`); `deploy.yml` writes `true` only while `OTLP_METRICS_URL` is set. Off in every other profile |
| `OTLP_METRICS_URL` | If metrics enabled | prod | Grafana Cloud OTLP endpoint plus `/v1/metrics`, e.g. `https://otlp-gateway-prod-eu-west-2.grafana.net/otlp/v1/metrics` |
| `OTLP_METRICS_AUTH` | If metrics enabled | prod | base64 of `<instance id>:<access-policy token with metrics:write>`, sent as `Authorization: Basic …` (secret in `.env.prod`) |
| `MCP_API_BASE_URL` | MCP | — | `https://app.reprise.fyi/api/v1` (stdio accepts loopback `http`; HTTP mode also accepts a single-label internal `http` host) |
| `MCP_PUBLIC_URL` | MCP (HTTP mode) | — | `https://app.reprise.fyi/mcp` (absolute https, no credentials/query/fragment, path not `/`) |
| `MCP_AUTHORIZATION_SERVER` | MCP (HTTP mode) | — | `https://app.reprise.fyi` (https origin, no path; protected-resource metadata names it) |
| `MCP_HTTP_PORT` | No | — | `8090` (default port the MCP HTTP server listens on) |
| `REPRISE_API_TOKEN` | MCP (stdio only) | — | `rpr_live_…` (stdio only; refused in HTTP mode) |
| `APP_OAUTH_ISSUER` | **prod** | prod | `https://app.reprise.fyi` (no default in `prod`; absolute https origin, no trailing slash) |
| `APP_OAUTH_RESOURCE` | **prod** | prod | `https://app.reprise.fyi/mcp` (no default in `prod`; must equal `MCP_PUBLIC_URL` character for character) |
| `APP_FEATURES_MCP_WRITE_TOOLS` | No | all | `true` or `false` (default `false`). Set to `"true"` in production via `deploy.yml`. Binds to `app.features.mcp-write-tools` by relaxed binding; literal `true`/`false` only; changing needs restart |

**Required** describes the deployment whose feature reads the variable. A `prod` context refuses
to start without `MAIL_HOST`, `APP_RESET_URL`, `FIELD_ENCRYPTION_KEY`, `APP_OAUTH_ISSUER` or
`APP_OAUTH_RESOURCE`. `APP_OAUTH_ISSUER` and `APP_OAUTH_RESOURCE` have no defaults in `prod`
(`application.yml` defaults for local dev are `http://localhost:8080` and `http://localhost:8090/mcp`),
and an unresolved placeholder is refused at startup by `OAuthProperties` validation. `APP_OAUTH_RESOURCE`
must match the MCP container's `MCP_PUBLIC_URL` character for character, as tokens are bound to it.
In HTTP mode, the MCP server requires `MCP_AUTHORIZATION_SERVER`, which must be an absolute HTTPS origin
with no path. `FIELD_ENCRYPTION_KEY` is
read by the 12b encryption properties (`app.encryption.keys.1`): production fails to start if key
id `1` is missing, invalid base64, or not 32 bytes (`dev` and `test` use committed throwaway keys).
`VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` and `VAPID_SUBJECT` are bound by `VapidProperties` (`app.push.*`)
and validated at startup by `VapidKeys`: leaving both keys blank disables Web Push reminders (`403
FEATURE_DISABLED`), while supplying only one key, a malformed or mismatched key pair, or a blank
`VAPID_SUBJECT` when keys are set fails startup. The two
`EXERCISE_CATALOGUE_*` variables are read today by the catalogue importer and are `No` because both
carry a default in `application.yml`.

On the frontend only `VITE_`-prefixed variables reach the bundle:

| Variable | Description |
|---|---|
| `VITE_API_BASE_URL` | API base address |
| `VITE_APP_VERSION` | Commit SHA injected at build time |

Never put a secret in the frontend — Vite inlines these values into the bundle, where any browser can
read them.

Dev (`npm run dev`) shows no images: Vite has no `/media` proxy. In production, exercise images are
served statically by Caddy from the `exercise_media` named volume under `/media/exercises/*`.

---

## Secret Management Rules

| Value type | Where it lives |
|---|---|
| Hosts, ports, feature flags | `application-*.yml`, in the repository |
| Environment-varying but non-secret | Environment variable |
| Production passwords, keys, tokens | GitHub Environment secrets → mode-0600 /opt/reprise/.env.prod → container environment via deploy/compose.prod.yml |
| Values CI needs | GitHub Environment secrets |

The `.env` file is for local development only and is git-ignored. It is read twice: `docker
compose` substitutes `${DB_USERNAME}`/`${DB_PASSWORD}` into the postgres service, and the `dev`
profile imports it via `spring.config.import`, so both sides of the connection change together.
`SPRING_PROFILES_ACTIVE` inside the file is documentation only — the profile must come from the
environment or the command line, because relaxed binding does not apply to keys in imported files.
`.env.example` is committed with placeholders instead of real values:

```bash
# .env.example — the committed file is authoritative; this is its shape
SPRING_PROFILES_ACTIVE=dev
DB_URL=jdbc:postgresql://localhost:5432/reprise
DB_USERNAME=reprise
DB_PASSWORD=reprise
BOOTSTRAP_INVITE_CODE=dev-bootstrap          # a VALUE, not blank — see below
JWT_SECRET=<openssl rand -base64 64>
FIELD_ENCRYPTION_KEY=<openssl rand -base64 32>
MAIL_HOST=localhost                          # mailpit; read the "sent" mail at :8025
MAIL_PORT=1025
APP_RESET_URL=http://localhost:5173/reset-password
CORS_ALLOWED_ORIGINS=http://localhost:5173
EXERCISE_CATALOGUE_URL=https://raw.githubusercontent.com/yuhonas/free-exercise-db/main/dist/exercises.json
WGER_CATALOGUE_URL=https://wger.de/api/v2/exerciseinfo/?limit=100
EXERCISE_CATALOGUE_REFRESH_CRON=0 0 4 * * SUN
VITE_API_BASE_URL=http://localhost:8080/api/v1
```

> [!WARNING]
> **An empty value in `.env` is not the same as an absent one.** `${VAR:default}` falls back to its
> default only when the property is missing entirely; a key present with an empty value resolves to
> the empty string and the default never applies. `BOOTSTRAP_INVITE_CODE=` therefore does not mean
> "use `dev-bootstrap`", it means "no bootstrap code" — and on an empty `users` table that means
> nobody can register at all. Delete the line to get the default, or give it a value.


Production secret handling and key rotation: [CI/CD — Secret Management](reprise-cicd.md#secret-management).

---

## Production Variables

The deploy workflow writes these into `/opt/reprise/.env.prod` on the host (mode `0600`, never
committed) for every deploy. `deploy/.env.prod.example` is committed as the template, in the same
manner as `.env.example` above — same shape, no real values. Domain values below are the hosted
instance's (`app.reprise.fyi`); a self-hosted deployment uses its own, and the mail rows show one
working relay (Gmail), not a requirement:

| variable | value | note |
|---|---|---|
| `IMAGE_TAG` | the deployed commit SHA | both images are pulled at this tag; `compose.prod.yml` falls back to `latest` if it is unset |
| `DB_USERNAME` / `DB_PASSWORD` | `reprise` / generated | `DB_USERNAME` is not secret and lives as a plain workflow `env:` value; `DB_PASSWORD` is |
| `JWT_SECRET` | `openssl rand -base64 64` | ≥ 512 bits |
| `FIELD_ENCRYPTION_KEY` | `openssl rand -base64 32` | **losing this makes every existing symptom entry permanently unreadable** — see below |
| `MAIL_HOST` / `MAIL_PORT` | `smtp.gmail.com` / `587` | no default in `prod`; the context refuses to start without a host |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | Gmail address + **app password** | not the account password — Google rejects that for SMTP |
| `MAIL_FROM` | the From address, or empty | falls back to `MAIL_USERNAME`; nothing in the application calls `setFrom`, so without this JavaMail derives a local address the relay will not accept |
| `APP_RESET_URL` | `https://app.reprise.fyi/reset-password` | `@Pattern` on `AuthProperties.resetUrl` rejects an unresolved placeholder |
| `CORS_ALLOWED_ORIGINS` | `https://app.reprise.fyi,https://legacy.example.com` | the PWA and the API are served from one origin together; the optional second is a legacy hostname, dropped once it redirects — [CI/CD](reprise-cicd.md) |
| `BOOTSTRAP_INVITE_CODE` | generated | admits the first administrator; inert from the first account onward |
| `REPRISE_DOMAIN` | `app.reprise.fyi` | read by `web/Caddyfile` to request and renew the certificate; also names the OAuth issuer and the MCP resource |
| `REPRISE_LEGACY_DOMAIN` | `legacy.example.com`, or empty | a hostname the app moved away from, still serving the same app so installed PWAs can push their outbox; empty serves `REPRISE_DOMAIN` alone |
| `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` | generated P-256 key pair (base64url) or empty | optional; blank disables Web Push reminders (`403 FEATURE_DISABLED` on the push routes). `deploy/compose.prod.yml` derives `VAPID_SUBJECT: https://${REPRISE_DOMAIN}` |
| `OTLP_METRICS_URL` / `OTLP_METRICS_AUTH` | Grafana Cloud OTLP endpoint and base64 `<instance id>:<token>`, or empty | optional; empty keeps metrics export off (`OTLP_METRICS_ENABLED=false`) |
| `APP_FEATURES_MCP_WRITE_TOOLS` | `"true"` | the operator's switch for every token write; set to `"false"` and merge to turn it off |

**Two variables the `api` container needs are deliberately not in that file.**
`SPRING_PROFILES_ACTIVE=prod` and `DB_URL=jdbc:postgresql://postgres:5432/reprise` are written
literally into the `api` service's `environment:` block in `deploy/compose.prod.yml` instead. Both
are facts about the compose topology rather than about this deployment — the database is reachable
at the service name `postgres`, not `localhost`, because the two containers share a network, and
the profile is the one `ProfileGuard` requires and is never anything else in production. Putting
them in `.env.prod` would invite them to be changed per-host, and neither can be: a `DB_URL`
pointing anywhere but the sibling container, or any profile but `prod`, is a broken stack rather
than a configured one.

**`MAIL_STARTTLS_ENABLE` and `MAIL_STARTTLS_REQUIRED` are deliberately absent from this list and
from `.env.prod`.** Both already default to `true` in the `application-prod.yml` block above, and
`smtp.gmail.com:587` satisfies both, so there is nothing to set. That is the point of stating a
secure default rather than a value here: the escape hatch (`MAIL_STARTTLS_REQUIRED=false`, for a
relay with no TLS) exists in the profile but stays unused, and an operator who never touches it
never has the chance to mistype it — `BooleanPropertyGuard`, described above, would refuse a
mistyped value at startup in any case, but not setting the variable at all is simpler than trusting
that guard to catch a typo.

`DB_USERNAME`, `APP_RESET_URL`, `CORS_ALLOWED_ORIGINS`, `REPRISE_DOMAIN` and `APP_FEATURES_MCP_WRITE_TOOLS`
are not secret and are declared as plain `env:` values on the deploy workflow itself rather than as GitHub
Environment secrets, deliberately: a wrong hostname is then readable in a diff instead of hidden behind a
secret's opaque name. Every other value above is one of the secrets held in the `reprise`
GitHub Environment — full inventory and how each reaches the host:
[CI/CD — Secret Management](reprise-cicd.md#secret-management).

---

## Local Development Stack

`compose.yml`:

```yaml
services:
  postgres:
    image: postgres:18-alpine
    environment:
      POSTGRES_DB: reprise
      POSTGRES_USER: ${DB_USERNAME:-reprise}     # substituted from .env
      POSTGRES_PASSWORD: ${DB_PASSWORD:-reprise}
    ports: ["5432:5432"]
    volumes: [pgdata_dev:/var/lib/postgresql]   # not .../data: 18 refuses the old path
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${DB_USERNAME:-reprise}"]
      interval: 5s
      retries: 10

  mailpit:
    image: axllent/mailpit
    ports: ["1025:1025", "8025:8025"]   # captures password-reset emails

volumes: { pgdata_dev: }
```

From scratch:

```bash
cp .env.example .env
docker compose up -d
./mvnw -pl api spring-boot:run -Dspring-boot.run.profiles=dev
npm ci --prefix web && npm run dev --prefix web
```


---

## Feature Flags

Because there is no separate staging environment, risky features ship behind flags — see
[Requirements §6.2](reprise-requirements.md#62-constraints).

```yaml
app:
  features:
    mcp-write-tools: false
```

`app.features.mcp-write-tools` was introduced in sub-project 18 and binds to `FeatureProperties`
(`com.reprise.security.FeatureProperties`), defaulting to `false`. In `prod`, it is also listed in
`BooleanPropertyGuard.GUARDED_PROPERTIES`, so it must be written literally as `true` or `false`.
It is overridden via relaxed environment binding as `APP_FEATURES_MCP_WRITE_TOOLS`. In production,
it is enabled (`APP_FEATURES_MCP_WRITE_TOOLS: "true"` in `.github/workflows/deploy.yml` and passed to
`compose.prod.yml`, sub-project 35). To turn it off, set `APP_FEATURES_MCP_WRITE_TOOLS: "false"` in
`deploy.yml` and merge. Changing the flag requires a container restart. Web Push reminders
(`com.reprise.notification`) are gated by `VapidKeys.enabled()` (`app.push.public-key` and
`app.push.private-key`) rather than a boolean under `app.features`, and answer the same `403
FEATURE_DISABLED` when the keys are blank.

`@ConditionalOnProperty` is not used at the controller level, because a disabled feature should
return a meaningful `403 FEATURE_DISABLED` rather than a 404. Changing a flag requires a restart;
runtime-mutable flag infrastructure is unnecessary complexity at this scale.

`mcp-write-tools` is a special case: it disables the MCP server's write capability from the server
side. Even when a token carries sufficient scope, write endpoints matching any `*:write` scope are
refused for API tokens while the flag is off (`403 FEATURE_DISABLED`). It exists so that an assistant
behaving unexpectedly can be stopped with a single switch, without waiting to revoke a token —
[MCP Server](reprise-mcp-server.md#authentication-and-authorisation).
