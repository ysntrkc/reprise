# Reprise — CI/CD

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · **CI/CD** · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- GitHub Actions CI uses path filtering on pull requests; pushes to `main` run `build`, `scan`, `mcp`, and `warm-caches`.
- Required status checks live in the repository's ruleset for `main`, not in `ci.yml`; skipped checks report green via `!= 'false'`.
- Deploys automatically on CI `success` for a push to this repository's `main`, via `workflow_run`, to a single small VM.
- Three multi-stage container images (`api`, `web`, `mcp`) published to `ghcr.io`, tagged with commit SHA and `latest`.
- Production Compose runs four services: `caddy` (public 80/443), `api` (:8080 internal), `mcp` (:8090 internal), `postgres` (127.0.0.1:5432).
- Caddy terminates TLS via Let's Encrypt HTTP-01, reverse-proxies `/api/*` and `/mcp`, and serves PWA static assets with strict caching.
- The Android app (`mobile/android/`) has its own `android` job on pull requests and its own release workflow on `android-v*` tags; it never reaches the deploy.
- Automated database backups, nightly and before every deploy, stream `pg_dump -Fc` over SSH, test restore, encrypt with `age`, and upload to object storage.

## Contents

- [At a glance](#at-a-glance)
- [Pipeline Stages](#pipeline-stages)
- [Main Workflow](#main-workflow)
- [Dockerfile (multi-stage)](#dockerfile-multi-stage)
- [Deployment Layout](#deployment-layout)
- [Secret Management](#secret-management)
- [Android Release](#android-release)
- [Database Backup](#database-backup)
- [Environment Strategy](#environment-strategy)

GitHub Actions, deploying to a single small VM with Docker Compose. Three images are published to GitHub Container Registry (`ghcr.io`):
`ghcr.io/ysntrkc/reprise/api`, `ghcr.io/ysntrkc/reprise/web`, and `ghcr.io/ysntrkc/reprise/mcp`,
each tagged with the commit SHA and `latest`. `web` is a two-stage build — `node:24-alpine` runs the
Vite production build, and `caddy:2-alpine` serves the resulting `dist` and reverse-proxies `/api/*`
to `api:8080` — so the PWA and the API share one origin and the browser never needs a CORS
preflight. `mcp` packages the remote MCP server in HTTP mode. Host preparation
(`deploy/bootstrap.sh`) is a separate, one-time step from deployment itself: [CLAUDE.md —
Infrastructure](../CLAUDE.md#tech-stack). A self-hosted deployment from a fork publishes the images
to its own `ghcr.io/<owner>/<repo>/…` namespace; `deploy/compose.prod.yml` names the images it pulls.

## Pipeline Stages

```mermaid
flowchart TD
    subgraph PR["Pull Request (Path-Filtered CI)"]
        direction TB
        changes["changes (diff classifier)"]
        lint["lint (spotless + checkstyle) *"]
        test["test (unit + slice, JaCoCo) *"]
        web["web (tsc, eslint, vitest, vite build) *"]
        mcp["mcp (tsc, eslint, vitest, build) *"]
        android["android (gradle check, Kover, release build, API-model check)"]
        integration["integration (Testcontainers IT) *"]
        e2e["e2e (Playwright, one job each for Chromium and WebKit iPhone) *"]
        build_pr["build (docker images: api, web, mcp) *"]
        scan_pr["scan (Trivy api image scan) *"]

        changes -->|touches api| lint
        changes -->|touches api| test
        changes -->|touches web| web
        changes -->|touches mcp| mcp
        changes -->|touches android| android
        test --> integration
        test --> e2e
        web --> e2e
        lint --> build_pr
        test --> build_pr
        build_pr --> scan_pr
    end

    subgraph MAIN["Push to main"]
        direction TB
        mcp_main["mcp (save npm cache) *"]
        warm["warm-caches (Maven, web npm, Gradle & Robolectric jars)"]
        build_main["build (push ghcr.io: sha & latest) *"]
        scan_main["scan (Trivy scan pushed image) *"]

        build_main --> scan_main
    end

    subgraph DEPLOY["Deployment Path (workflow_run on CI success)"]
        direction TB
        gha["GitHub Actions (deploy.yml)"]
        host["Production host (SSH /opt/reprise)"]
        compose["Docker Compose Stack"]
        caddy["caddy (80/443, reverse proxy, static)"]
        api["api (Spring Boot :8080)"]
        mcp_svc["mcp (Node HTTP :8090)"]
        postgres["postgres (18-alpine, 127.0.0.1:5432)"]
        smoke["deploy/smoke.sh (health, auth, media, mcp, assetlinks)"]

        gha -->|SSH + rsync compose.prod.yml + .env.prod| host
        host -->|compose pull & up -d| compose
        compose --> caddy
        compose --> api
        compose --> mcp_svc
        compose --> postgres
        caddy -->|/api/*| api
        caddy -->|/mcp, /.well-known/oauth-protected-resource*| mcp_svc
        api -->|jdbc| postgres
        mcp_svc -->|internal REST| api
        host -->|validate| smoke
    end

    MAIN -->|CI concludes success| DEPLOY
```
*(Jobs marked with `*` are the recommended required status checks for the `main` ruleset.)*

**There is no separate `publish` job, and the push to GHCR is not gated on the whole run.**
Pushing is a step inside `build`, guarded by `if: github.ref == 'refs/heads/main'`. On `main`,
`build`, `scan`, `mcp` and `warm-caches` are the only jobs that run (see [Path filters and Actions
minutes](#path-filters-and-actions-minutes)), so a commit whose api image fails `scan` has
already moved `:latest`. What that cannot do is release: `deploy` fires on the `CI` *workflow run*
finishing with `conclusion == 'success'`, so a red run leaves the bad tag sitting in the registry
unpulled. Treat `:latest` as "the last thing `build` produced", not as "the last thing that
passed".
`deploy` is not a stage of `CI` — it is its own workflow that reacts to `CI` finishing, for the
reason the next section explains. Nothing in this repository reacts to a tag: `ci` triggers on
`push` to `main` and on `pull_request`, `deploy` on `ci` finishing, `backup` nightly (and when
`deploy` calls it), `cache-cleanup` on a weekly cron (and by hand). The one tag trigger is
`android-release` on `android-v*`, which builds the signed APK and creates the GitHub Release
([Android Release](#android-release)); the server images are never released from a tag.
Test definitions: [Testing Strategy](reprise-testing-strategy.md).

---

## Main Workflow

`.github/workflows/ci.yml`

**`.github/workflows/ci.yml` is the source of truth; this section explains it rather than
copying it.** A verbatim listing lived here until it had drifted twice in two days — every action
version stale, the whole resilience design missing — and a copy that silently disagrees with the
file it describes is worse than no copy, because nothing fails when it is wrong. What follows is
the part a reader cannot recover by opening the file: why it is shaped this way.

**Twelve jobs.** `lint`, `test`, `web`, `mcp`, `e2e`, `integration`, `build` and `scan` are the
recommended required checks; `changes` only classifies the diff, `warm-caches` only saves
dependency caches on `main`, and `e2e-browser` reports through `e2e`, so none of the three should be. `android` can be required as well — it reports
success when skipped, like the others. Which checks are required is not in `ci.yml` and cannot be
read there — it lives in the repository ruleset for `main`. Reading it takes the ruleset's own id
(list the rulesets first); the collection endpoint returns the ruleset but not its checks:

```bash
gh api repos/{owner}/{repo}/rulesets --jq '.[] | [.id, .name] | @tsv'
gh api repos/{owner}/{repo}/rulesets/<id> \
  --jq '.rules[] | select(.type == "required_status_checks")
        | .parameters.required_status_checks[].context'
```

> [!WARNING]
> A required status check job cannot be renamed or removed without updating the repository ruleset simultaneously. If renamed in `ci.yml` alone, every pull request will block indefinitely waiting for a check that will never report again.

The dependency graph is deliberately shallow. `changes` runs first (pull requests only); `lint`,
`test`, `web` and `mcp` then start together; `integration` waits on `test`; `e2e-browser` waits on
`test` **and** `web`, and `e2e` on it; `build` waits on `lint` and `test`; `scan` waits on `build`. Every job that waits on
another carries `!cancelled()` in its `if:`, so an upstream job *skipped* for lack of changes does
not skip it too; an upstream *failure* still does.

`concurrency` is keyed on the ref. A second push to a pull request cancels the run it replaces; a push to
`main` waits its turn behind every run before it (`queue: max`). Cancelling there loses work: `deploy` diffs
only the merge that triggered it, so a merge of documents that cancelled the run before it would leave that
commit's change undeployed, and an Android tag needs a successful run on exactly the commit it points at.
`deploy` sets `queue: max` for the same reason, so every waiting deploy runs in order rather than being
replaced by a newer one. (`actionlint` up to 1.7.12 does not know `queue` and reports it.)

Every job in every workflow has a `timeout-minutes`, about twice its slowest normal run or more, because
GitHub's default lets a hung step hold a runner for six hours.

`web` is a self-contained job, not steps spliced into `lint`. It owns five web-only gates —
`check:types-current` (which regenerates `src/api/types.ts` from the OpenAPI spec and fails on any
diff, so the client's types cannot drift from the server's contract), eslint, `typecheck`'s three
`tsc` compilations (the app, `sw.ts` under its own worker lib, and the Playwright configs), coverage
and the production build — and it depends on nothing from the API, so a broken backend does not hide
a broken frontend.

`mcp` is a self-contained job like `web`, run in `mcp/` on Node 24 with the npm cache keyed on
`mcp/package-lock.json`. Its steps are `npm ci`, `check:types-current` (regenerate `src/api/types.ts`
from `docs/openapi.json` and fail on any diff), eslint, `typecheck`, `test:coverage` (85 % lines) and
`build`. It depends on nothing else and needs no Postgres or API, because the tests inject a fake
`fetch`. It is a required status check, so renaming it carries the same warning as the other
seven. The lockfile was generated with npm 11 because npm 10.9.7 crashes while resolving the
tree; npm 10 can still `npm ci` from it, but regenerate it with npm 11.

`android` runs `./gradlew check koverVerify assembleRelease` and then the API-model currency check in
`mobile/android/`, on JDK 21. Its Robolectric tests fetch one `android-all-instrumented` jar per SDK
level from Maven Central into `~/.m2/repository/org/robolectric` (about 140–240 MB each, roughly
500 MB for the three levels used today), a directory no setup action caches. A failed download
once failed the job on two runs of one pull request with nothing wrong in the code, so the directory is
cached with `actions/cache`, restored by `android` and saved by `warm-caches` on `main`, the only ref
whose cache pull requests can read. The key comes from
`mobile/android/scripts/robolectric-cache-inputs.sh`, which both jobs run, and has the form
`robolectric-<version>-sdk<levels>`, for example `robolectric-4.17-sdk31-33-36`:

- `<version>` is `robolectric` in `gradle/libs.versions.toml`. A bump changes the key, and with it the
  jar build every level resolves to.
- `<levels>` are the default in `app/src/test/resources/robolectric.properties` plus every
  `@Config(sdk = [...])` in `app/src/test/kotlin`, sorted. A new level, or the default moving up, changes
  the key.

A changed key is a miss: the pull request that changes it downloads once, saves under its own ref, and
`warm-caches` saves the key for everyone else once the change is on `main`. On a miss `warm-caches` runs
`:app:testDebugUnitTest` for only the classes that override the SDK level (the script prints them); the
other tests run on the default level, which those classes' own tests reach as well. The restore is an
exact match, with no `restore-keys`, so a prefix hit never brings back jars no test reads. An old key is
never refreshed and ages out by GitHub's seven-day rule or by `cache-cleanup`.

The Gradle dependencies (`~/.gradle/caches/modules-2`) and the wrapper distribution are cached by
`setup-java`, keyed on the build scripts, the version catalogue and the wrapper properties, saved by
`warm-caches` and restored by `android` and by the release workflow, which once failed on a plugin
download. `setup-gradle` keeps its own cache off (`cache-provider: external`): it saves only from `main`,
where no Gradle job runs, so it never had anything to restore. On a miss `warm-caches` also runs
`spotlessCheck lint :core:koverVerify assembleRelease`, which adds several minutes to that one run on `main`.

The unit tests are most of the job. `maxParallelForks` in `app/build.gradle.kts` runs them in one JVM per
core but one, three at most, because Robolectric runs one test at a time in each. When the job fails it
uploads the HTML test reports as `android-test-reports`, since the log gives only the test and its line.

`e2e-browser` runs every Playwright journey ([Testing Strategy](reprise-testing-strategy.md)) against a
real Postgres service and a real API on the `dev` profile, in two parallel jobs: Chromium, and WebKit with
an iPhone 15 profile. Each has its own database, API and build, so neither sees the other's data. `e2e` is
the required check over both. It runs even when they failed or were cancelled, because a skipped job
reports success, and passes only if they succeeded or were skipped. Locally, WebKit needs system libraries that `install --with-deps`
installs with `sudo`; without it, run the suite in `mcr.microsoft.com/playwright:v<version>-noble`
with `--network host`. Two overrides in it are load-bearing and look
arbitrary without their reason. `APP_CORS_ALLOWED_ORIGINS` points at `:4173`, the preview server the
suite drives, because the dev profile defaults to `:5173` and every request would otherwise be
same-origin-blocked before reaching a handler. `APP_AUTH_CLIENT_ATTEMPTS` is raised to 300 because
the whole job is a single IP address and Playwright's `retries: 2` multiplies registration and
sign-in by three — at the production limit of five per fifteen minutes a retried run would fail on
429, so a flaky test would surface as a rate limit and become unactionable. The limit is real
protection worth keeping; it is simply not aimed at this runner.

`integration` pins `docker.api.version=1.44` in the root POM because Testcontainers' docker-java
client otherwise falls back to Docker API 1.32. If that job ever fails on an API-version mismatch,
the runner's Docker engine dropped below the floor that pin needs.

`build` is where the storage design lives, and the ordering of its steps is the design. It warms the
Maven dependency cache through a `target: deps` build with `outputs: type=cacheonly`. That step and
the web image build are the only two that write the Actions cache, and the web one writes only from
`main` (`cache-to` is an expression that evaluates to the empty string off it), because its bundle
layer changes with every commit and never deduplicates. It then builds and loads the `api` image (with
`no-cache-filters: runtime`), the `web` image, and the `mcp` image (`mcp/Dockerfile`, also with
`no-cache-filters: runtime`, so Alpine security fixes are never cached away). Trivy scans the `mcp`
image inside `build` (`HIGH,CRITICAL` fail the job) before anything is pushed, so an `mcp` finding
holds back all three images. On `main` it **pushes all three images to ghcr.io**, and only afterwards
saves and uploads the api tarball. The upload is
`continue-on-error`. Put the other way round: a refused artifact costs a convenience, never a
release. Why that matters, and what filled the quota, is [Actions storage
budget](#actions-storage-budget) below.

> [!IMPORTANT]
> **Do not delete `no-cache-filters: runtime`**. The runtime stage begins with `apk upgrade`, taking Alpine OS security fixes without waiting for upstream base image releases. A cached runtime layer never re-runs `apk upgrade`, silently expiring security mitigations while logging only `CACHED` (e.g. CVE-2026-14456). Both `api/Dockerfile` and `mcp/Dockerfile` require this exclusion.

```yaml
no-cache-filters: runtime
```


`scan` runs Trivy at `HIGH,CRITICAL` with `exit-code: 1`, and has **three sources for the image**,
tried in order:

1. the `api-image` artifact `build` uploaded — the exact bytes, when the upload succeeded;
2. on `main`, the image already published to ghcr.io — also the exact bytes, since this is that
   push and not a rebuild;
3. on a pull request, a rebuild from the Actions layer cache — a separate allowance from artifact
   storage, so this path stays open when that quota is spent.

Only the third scans an equivalent image rather than an identical one, because a Spring Boot fat jar
is not byte-reproducible. That trade is confined to pull requests, where nothing is deployed and the
question Trivy answers — which OS packages and dependencies the change brings in — has the same
answer in both images. `main` never takes it.

A finding with no fixed release that cannot be reached here can be listed in
`.github/trivyignore.yaml`, which only this scan reads. Each entry names one package version, says
why, and carries an `expired_at` date, after which the scan fails on it again.

Trivy's action is pinned to a release rather than `@master`, which is a mutable ref that could
change what CI runs with no change in this repository. The same reasoning pins every other
third-party action here.
### Actions storage budget

There are **two separate allowances**:
- **Artifact storage is 2 GB** across the account, shared among all repositories. Storage accrues hourly; deleting files stops further accrual but does not refund past usage within the billing cycle.
- **Actions cache is 10 GB per repository**, separate from artifacts. Evictions are LRU and never fail builds or uploads.

To prevent quota exhaustion from blocking releases:
- `build` publishes container images to `ghcr.io` *before* uploading the `api-image` artifact.
- Artifact upload is `continue-on-error`, ensuring a quota limit never blocks a release.
- `scan` provides three fallbacks: the uploaded artifact, the published image on `main`, or a rebuild from Actions layer cache on PRs.

Three rules keep storage bounded:

1. **Never export a layer you have forbidden yourself to import.** `api/Dockerfile` splits dependencies into a `deps` stage (cached) and `build` stage, caching only the offline dependency tree.
2. **Write cache from `main`, read it everywhere.** Web bundle layers change on every commit; PR builds only read cache.
3. **Reclaim an artifact as soon as its reader is done.** `api-image` (~200 MB) is deleted by `scan` immediately after Trivy inspects it.

> [!WARNING]
> Because `scan` deletes the `api-image` artifact immediately after inspection to conserve storage, retrying a failed `scan` job requires re-running the entire workflow (or re-running `build`), not `scan` alone. Retrying `scan` alone will fail with a missing artifact error.

`.github/workflows/cache-cleanup.yml` runs weekly to trim caches to an 8 GB budget (LRU first), drop caches older than 2 days on non-main branches, and prune old `api`, `web` and `mcp` image versions.

`.github/scripts/prune-images.sh` does the image pass. It keeps the newest five versions, `latest`,
the last successfully deployed version and any version a later, failed deploy may have started. The
deployed version needs its own rule because every push to `main` publishes images, while a merge of
documents or of the Android app alone skips the deploy, so the running version can be older than the
newest five. The script takes the deployed commit from the Deploy run titles, and deletes nothing if
it cannot find that commit or its image. A manual run with `dry_run` only lists the
image versions a real run would delete, and skips the cache pass.

Each of the three packages must give this repository the **Admin** role (Package settings → Manage
Actions access). Write is enough to publish, but a delete then fails with "Package not found".


### Path filters and Actions minutes

To keep CI execution efficient and bounded:
1. Pull requests run only the jobs their diff affects.
2. Pushes to `main` run only `build`, `scan`, `mcp`, and `warm-caches`.
3. Cache cleanup runs on a weekly schedule rather than on pull-request close.

**1. A pull request runs only the jobs its diff can affect.** The `changes` job diffs the merge
commit a `pull_request` run checks out against its first parent — what the pull request changes
against `main` as it stands now — with `--no-renames`, so a moved file counts on both sides. It
sorts paths into four groups, and each job's `if:` reads them:

| Group | Paths | Jobs |
|---|---|---|
| `api` | `api/`, `config/`, `.mvn/`, `pom.xml`, `mvnw*`, `.dockerignore`, `docs/openapi.json` | `lint`, `test`, `integration`, `e2e`, `build`, `scan` |
| `web` | `web/`, `contract/`, `docs/openapi.json`, `api/…/analytics/CanonicalMuscles.java` | `web`, `e2e`, `build` |
| `mcp` | `mcp/`, `docs/openapi.json` | `mcp`, `build` |
| `android` | `mobile/android/`, `contract/`, `docs/openapi.json` | `android` |
| everything | `.github/`, `deploy/`, `compose.yml`, and any path no rule names | all of the above |
| nothing | the rest of `docs/`, root `*.md`, `.gitignore`, `.env.example` | none |

The groups are the real input graph, and the place to edit when a job starts reading something new.
`docs/openapi.json` is read by `OpenApiSnapshotIT` and `PlaceControllerTest`, by both
`check:types-current` gates and by mcp's spec tests. `web`'s `parity.test.ts` reads
`CanonicalMuscles.java` from the api sources, the one file outside `web/` it opens. `e2e` builds
the PWA and starts the api, so it runs when either changes. An unrecognised path runs everything,
which keeps a new top-level directory from silently skipping a job. `contract/` holds the rule cases
`web` and the Android `core` both test against, so a change there runs both.

**Why a skipped required check is safe here, and when it would not be.** A job skipped by its own
`if:` reports success and does not block a merge even when it is required; a workflow skipped by a
trigger-level `paths:` filter leaves its checks pending forever (GitHub, *Troubleshooting
required status checks*). Hence job-level `if:` and no `paths:` on the trigger, so the ruleset
needs no change. Two traps sit under that rule. A job whose `needs:` was skipped is skipped too
unless its `if:` calls a status function, so every waiting job carries `!cancelled()`. And a
skipped job reports green whatever the reason, so a `changes` job that failed must not skip
anything: every condition tests `!= 'false'`, never `== 'true'`, and an empty output runs the job.

| Pull request touches | changes | lint | test | integration | web | mcp | e2e | build | scan | Billed |
|---|---|---|---|---|---|---|---|---|---|---|
| `mcp/` only | run | skip | skip | skip | skip | run | skip | run | skip | ~7 min |
| `web/` only | run | skip | skip | skip | run | skip | run | run | skip | ~22 min |
| `api/` only | run | run | run | run | skip | skip | run | run | run | ~30 min |
| `docs/*.md` only | run | skip | skip | skip | skip | skip | skip | skip | skip | ~1 min |
| `docs/openapi.json` | run | run | run | run | run | run | run | run | run | ~36 min |
| `.github/`, `deploy/` | run | run | run | run | run | run | run | run | run | ~36 min |
| `web/` + `mcp/` | run | skip | skip | skip | run | run | run | run | skip | ~23 min |

The repository is public, so GitHub charges nothing for these minutes on its standard runners; the
column is what a private fork would pay. `e2e` counts both engines.

`android` is not a required check, so it has no column. A `mobile/android/`-only diff runs `changes`
and `android` and skips every column above. `android` also runs in the `docs/openapi.json` and
`.github/` rows, on top of their billed minutes.

Every required check resolves in every row: run means it reports its own result, skip means it
reports success.

`scan` runs on a pull request only when the api image's inputs changed. An unchanged api image
can still start failing Trivy when a CVE is published against it; that is caught by `scan` on
`main` before anything deploys, rather than on an unrelated pull request.

**2. `main` runs `build`, `scan`, `mcp` and `warm-caches` (~9 billed minutes, from ~29).** The
required jobs it skips would re-test a tree that has already passed them. The `main` ruleset requires a pull request for every change to `main`, with no bypass actors, and
requires status checks with the strict up-to-date policy, so a pull request can merge only once
its head contains the current `main`. A merge commit or squash of such a head lands the tree its
checks last ran on. `mcp` still runs on `main` (~1 minute) for its cache, not as a re-test: it is
the only job there that saves the mcp npm cache key pull requests restore. `warm-caches` (~1 minute on a hit, `continue-on-error`) exists because pull
requests restore the Maven and web npm caches only from keys `main` saved, and with `lint`, `test`
and `web` gone from `main` nothing else would save a new key after a POM or lockfile change, or
after an eviction. It uses the same setup inputs as those jobs, so the same keys, and runs the slow
command only on a cache miss. It also saves the Gradle and Robolectric caches `android` restores
([above](#main-workflow)); the Robolectric one is the one entry here that no setup action manages. `build` still runs because `deploy` pulls this commit's images by SHA, and
`scan` because it inspects those exact pushed bytes, whose `apk upgrade` layer is new on every
build. `deploy` is unchanged: it fires when `CI` on `main` concludes `success`, and skipped jobs
do not stop that. **If the ruleset ever allows a direct push or a bypass actor, or drops the
strict policy, remove the `github.event_name == 'pull_request'` test from the skipped jobs**,
because the assumption above would no longer hold.

> [!NOTE]
> Rebase merges are disabled in the ruleset because `main` does not re-test commits that already passed PR checks. A rebase merge replays branch commits onto `main` and drops merge commits, which could drop merge conflict resolutions or amended fixes untested. Only merge and squash commits are permitted.

---

`.github/workflows/deploy.yml`

**Triggered by `CI` finishing, not by the push itself.** `deploy.yml` triggers via `workflow_run`
when the `CI` workflow completes on `main`. This prevents race conditions where `docker compose pull`
on the host could execute before `CI` finishes building and pushing image tags to GHCR:


```yaml
on:
  workflow_dispatch:
    inputs:
      skip_backup:
        description: Deploy without the backup first. Only for a host that has no database yet.
        type: boolean
        default: false
  workflow_run:
    workflows: ["CI"]
    types: [completed]
    branches: [main]
```

The `backup` and `deploy` jobs are both gated a second time, on
`github.event.workflow_run.conclusion == 'success'` —
`workflow_run` fires on every conclusion, including a failed or cancelled `CI` run, and only
`workflow_dispatch` (a manual run, with no `workflow_run` context at all) bypasses that check.

**Only a push to this repository's `main` leads to a deploy.** `branches: [main]` matches the
branch name alone, and a fork's pull request from a branch it named `main` completes a `CI` run in
this repository too. So every job that checks code out or reads a secret — `changes`, `backup`,
`deploy` and `notify` — also requires `workflow_run.event == 'push'`,
`workflow_run.head_branch == 'main'` and `workflow_run.head_repository.full_name ==
github.repository`; a manual run is accepted only from `refs/heads/main`. No workflow uses
`pull_request_target`, and `ci.yml` runs with a read-only token by default (`permissions:
contents: read`), widened only on the jobs that publish or clean up.

**Every deploy takes a verified backup first.** The `backup` job calls
`.github/workflows/backup.yml` as a reusable workflow (`workflow_call`, `pre_deploy: true`), and
`deploy` has `needs: backup`. The new `api` container runs its Flyway migrations as it starts and a
migration is not reversible, so the dump a rollback needs is one taken just before the release; the
nightly one is up to a day old by then. It is the same four steps and the same restore drill as the
nightly run ([Database Backup](#database-backup)); the object is named
`reprise-<timestamp>-predeploy.dump.age`. A backup that fails stops the deploy: `deploy` is skipped,
the previous build keeps serving, and `notify` sends one mail whose subject says the backup failed
(the called workflow's own mail job does not run when `pre_deploy` is set, so there is no second
one). It adds the length of a backup run to every deploy. `skip_backup` on a manual run is for a
host that has no database yet, where the dump could only fail; `deploy` then runs with `backup`
skipped.

Moving to `workflow_run` cost the `paths` filter the earlier `push` trigger had, so a `changes`
job puts it back: it diffs the merge commit against its first parent and sets `runtime=false` when
every changed path is under `docs/`, `mobile/` or `contract/`, or ends in `.md`. A root commit (the
first push of a fresh repository) has no parent, so it is diffed against the empty tree and always
deploys. The
Android app ships through a GitHub release, and `contract/` is read only by tests. Then `backup` and `deploy` are
skipped and `notify` sends no mail. A manual run skips `changes` and always deploys. The diff covers
the whole pull request only because `main` takes merges alone (the ruleset requires a pull request,
merged or squashed); a direct push of several commits would be judged by its last commit.

Two consequences of this trigger shift follow through the rest of the workflow. `workflow_run`
checks out the default branch's **current** head by default, not the commit whose `CI` run
triggered it — so the checkout step pins `ref: ${{ github.event.workflow_run.head_sha ||
github.sha }}`, and the same expression sets `IMAGE_TAG` when `.env.prod` is written, so the compose
file, the smoke script and the image tag actually deployed are all the commit `CI` validated, not
whatever later landed on `main` while the job was queued.

The job targets the `reprise` GitHub Environment and consumes fifteen of its secrets:
`SSH_PRIVATE_KEY`, `SSH_KNOWN_HOSTS`, `SSH_USER`, `SSH_HOST`, `DB_PASSWORD`, `JWT_SECRET`,
`FIELD_ENCRYPTION_KEY`, `BOOTSTRAP_INVITE_CODE`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`,
`MAIL_PASSWORD`, `MAIL_FROM`, `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY`. Six more
values the deployed stack needs are **not** secret and are declared instead as the workflow's own
`env:` blocks — `REPRISE_DOMAIN` at workflow level, because `notify` names the domain too, with
`REPRISE_LEGACY_DOMAIN` beside it so the two hostnames read together, and `APP_RESET_URL`, `CORS_ALLOWED_ORIGINS`, `DB_USERNAME` and `APP_FEATURES_MCP_WRITE_TOOLS` on the job — precisely
so a wrong hostname or origin shows up as a readable line in a diff rather than as an opaque secret
that has to be opened to check:

```yaml
    environment: reprise
    permissions:
      contents: read
      packages: read
    env:
      APP_RESET_URL: https://app.reprise.fyi/reset-password
      CORS_ALLOWED_ORIGINS: https://app.reprise.fyi,https://<legacy-host>
      DB_USERNAME: reprise
      APP_FEATURES_MCP_WRITE_TOOLS: "true"
```

The values are the hosted instance's; a fork deploying its own instance changes them here.

The `deploy` job then, in order:

1. checks out the commit `CI` validated (above) and `rsync`s `deploy/compose.prod.yml` to
   `/opt/reprise/` over SSH, using a key loaded from `SSH_PRIVATE_KEY` against a host key pinned in
   `SSH_KNOWN_HOSTS`;
2. writes `/opt/reprise/.env.prod` (created `0600` via `umask 077`, never made readable and then
   narrowed) from the environment's secrets and the plain values above;
3. logs in to `ghcr.io` on the server with the job's own `GITHUB_TOKEN`, runs `docker compose pull`
   and `up -d --remove-orphans`, then logs back out;
4. runs `deploy/smoke.sh` against the public hostname — and, while `REPRISE_LEGACY_DOMAIN` is set,
   checks that the old hostname still serves the app and reaches `/api` — and fails the job if it fails.

**Three points on the two credentials this workflow actually carries.** The SSH key was generated
for this purpose alone and is never anyone's personal key — a GitHub compromise then reaches only
this one host, not everything that key opens. `SSH_KNOWN_HOSTS` is a host key pinned ahead of time,
with **no `ssh-keyscan` fallback**: a fallback that runs when the pin fails is the pin not existing,
and the very next step writes every production secret over that connection. And the registry
credential is the job's own `GITHUB_TOKEN` (declared `packages: read`, above), which is valid only
for the length of the job — the final step runs `docker logout ghcr.io`, guarded `if: always()` so
it runs even after a failed smoke test, and no standing registry credential is ever written to the
host. Restarting the stack later (a reboot, say) needs no credential at all: `restart:
unless-stopped` does not re-pull, so the containers come back from whatever image is already on
disk.

---

## Dockerfile (multi-stage)

`api/Dockerfile`

**Three stages, and the split between the first two is the point:**

```dockerfile
FROM maven:3.9-eclipse-temurin-25 AS deps     # POMs only -> dependency:go-offline
FROM deps AS build                            # + api/src -> mvn package
FROM eclipse-temurin:25-jre-alpine AS runtime # apk upgrade, non-root, the jar
```

`deps` copies the POMs and `config/`, and nothing else, so `dependency:go-offline` is keyed on those
and the layer stays byte-identical until a dependency — or a file under `config/` — actually
changes. `build` adds the sources and runs `mvn package`. Caching the combined stage would store
`mvn package`'s output (~185 MB of non-reproducible jar per commit); CI therefore caches `deps`
alone, which caches the time-consuming dependency downloads while leaving `mvn package` to build
cleanly.

The runtime image is JRE-based, runs as a non-root user, and carries a `HEALTHCHECK` against
`/actuator/health/readiness`. **Production does not use it:** `deploy/compose.prod.yml` declares its
own healthcheck for the `api` service — same probe, but `start_period: 240s` against the image's
`40s`, because the deploy host is a 1 GB instance and a cold JVM start there needs the margin. The
image's own value is what a bare `docker run` gets.

**`apk upgrade` is why the runtime stage is excluded from the build cache.** The base image lags its
own distribution's security updates by however long it is between publishes, so `scan` fails on OS
packages Alpine has already fixed. Upgrading at build time takes those fixes without waiting for a
new base tag — but only if the layer runs. A cached layer keyed on base digest plus command string
would reuse the cached layer indefinitely, silently expiring OS security mitigations.

`no-cache-filters: runtime` in the `build` job rebuilds that stage every run. It names one stage, so
`deps` — the expensive one — is still restored from cache, while `runtime` gets fresh OS packages and
the newly built jar. Any other pipeline that builds `api/Dockerfile` owes the same exclusion.

`mcp/Dockerfile`

**Two stages on `node:24-alpine`, and the runtime stage carries no package manager:**

The build stage copies `mcp/package.json` and `package-lock.json`, runs `npm ci`, copies the
sources, runs `npm run build` and prunes development dependencies with `npm prune --omit=dev`. The
runtime stage runs `apk upgrade --no-cache` for the reason given above, and in the same layer
deletes the npm, npx, corepack and yarn that the base image bundles. The runtime runs `node`
directly and never needs them, and the bundled npm carried seven HIGH CVEs in its own dependencies
(brace-expansion, ip-address, tar, undici) that failed the in-job Trivy scan on the first build.
It then copies `package.json`, the pruned `node_modules` and `dist`, and runs as the non-root `node`
user with `CMD ["node", "dist/http.js"]`, so `npm run start:http` works from a checkout but not
inside the image. CI rebuilds this stage every run with `no-cache-filters: runtime`, as it does for
`api`. Alpine rather than a slim Debian base: the compose healthcheck uses busybox `wget`, which slim
does not have.

`mcp/Dockerfile.dockerignore` keeps the build context small. It excludes `.git`, `target`, `api`,
`web`, `docs`, markdown files, `.env`, and the local `mcp/node_modules`, `dist` and `coverage`. The
root `.dockerignore` excludes `mcp/` entirely, which is why this image needs its own.
---

## Deployment Layout

`compose.yml` serves local development (postgres + mailpit). Production runs from a standalone
`deploy/compose.prod.yml`, `rsync`ed to `/opt/reprise/` by the deploy workflow — standalone rather
than an overlay, because merging would inherit dev-only services and the dev volume. `caddy` is the
only service published on a public interface; `postgres` is also published, but on 127.0.0.1 only;
`api` and `mcp` are reachable solely on the compose network:

```yaml
name: reprise

# Every service logs through json-file with a ceiling; the driver's default has none.
x-logging: &default-logging
  driver: json-file
  options:
    max-size: "10m"
    max-file: "3"

services:
  caddy:
    image: ghcr.io/ysntrkc/reprise/web:${IMAGE_TAG:-latest}
    restart: unless-stopped
    logging: *default-logging
    ports: ["80:80", "443:443"]
    environment:
      REPRISE_DOMAIN: ${REPRISE_DOMAIN}
    volumes:
      # caddy_data holds the issued certificate and the ACME account key. Without a named
      # volume every `down` discards them and the next start re-issues, which reaches Let's
      # Encrypt's duplicate-certificate limit (5/week) and then fails with no cert at all.
      - caddy_data:/data
      - caddy_config:/config
      - exercise_media:/srv/media:ro
    depends_on:
      api: { condition: service_healthy }
    mem_limit: 64m

  api:
    image: ghcr.io/ysntrkc/reprise/api:${IMAGE_TAG:-latest}
    restart: unless-stopped
    logging: *default-logging
    environment:
      SPRING_PROFILES_ACTIVE: prod
      DB_URL: jdbc:postgresql://postgres:5432/reprise
      DB_USERNAME: ${DB_USERNAME}
      DB_PASSWORD: ${DB_PASSWORD}
      JWT_SECRET: ${JWT_SECRET}
      FIELD_ENCRYPTION_KEY: ${FIELD_ENCRYPTION_KEY}
      MAIL_HOST: ${MAIL_HOST}
      MAIL_PORT: ${MAIL_PORT}
      MAIL_USERNAME: ${MAIL_USERNAME}
      MAIL_PASSWORD: ${MAIL_PASSWORD}
      APP_RESET_URL: ${APP_RESET_URL}
      CORS_ALLOWED_ORIGINS: ${CORS_ALLOWED_ORIGINS}
      BOOTSTRAP_INVITE_CODE: ${BOOTSTRAP_INVITE_CODE}
      # 40% of 512 MB, not the Dockerfile's 75%: metaspace needs the room. Production hit
      # `OutOfMemoryError: Metaspace` on 2026-12-09 at the old 128 MB cap — 124 MB was in use
      # before the first PDF export loaded its renderer. The heap still keeps more than twice
      # what it uses, and the cap stays so a class-loading leak exits cleanly.
      # ExitOnOutOfMemoryError: a JVM that has thrown one is half-working; exiting hands the
      # recovery to `restart: unless-stopped`.
      JAVA_TOOL_OPTIONS: >-
        -XX:MaxRAMPercentage=40 -XX:MaxMetaspaceSize=192m -Xss512k -XX:+UseSerialGC
        -XX:+ExitOnOutOfMemoryError
      SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE: "5"
      SERVER_TOMCAT_THREADS_MAX: "20"
    volumes:
      # Catalogue images the api mirrors (sub-project 23). Reproducible from upstream, so outside
      # the database backup; caddy mounts the same volume read-only.
      - exercise_media:/app/data/media
    depends_on:
      postgres: { condition: service_healthy }
    # 240s, not the image's own ~130s window: measured first boot on a 1 GB host — 15
    # Flyway migrations plus seeding the 876-exercise catalogue — took 129.55s and missed the
    # image's default healthcheck window by seconds, so `caddy` (which waits on
    # service_healthy) never started even though the app came up fine moments later.
    healthcheck:
      test: ["CMD-SHELL", "wget -qO- http://localhost:8080/actuator/health/readiness | grep -q UP || exit 1"]
      interval: 15s
      timeout: 5s
      start_period: 240s
      retries: 5
    mem_limit: 512m

  # The MCP server over HTTP (sub-project 28). Holds no token: every request carries its caller's
  # own, which it forwards to the api. Reached only through Caddy's /mcp route; no host port.
  mcp:
    image: ghcr.io/ysntrkc/reprise/mcp:${IMAGE_TAG:-latest}
    restart: unless-stopped
    logging: *default-logging
    environment:
      MCP_API_BASE_URL: http://api:8080/api/v1
      MCP_PUBLIC_URL: https://${REPRISE_DOMAIN}/mcp
      MCP_HTTP_PORT: "8090"
      # Heap well inside the container limit, leaving room for Node's own off-heap use.
      NODE_OPTIONS: --max-old-space-size=48
    depends_on:
      api:
        condition: service_healthy
    healthcheck:
      test: ["CMD-SHELL", "wget -qO- http://127.0.0.1:8090/healthz | grep -q ok || exit 1"]
      interval: 30s
      timeout: 5s
      start_period: 20s
      retries: 3
    # A starting budget, measured after the first deploy (docs/reprise-cicd.md). Caddy does not
    # depend on this service, so the app still serves if it cannot start.
    mem_limit: 96m

  postgres:
    image: postgres:18-alpine
    restart: unless-stopped
    logging: *default-logging
    environment:
      POSTGRES_DB: reprise
      POSTGRES_USER: ${DB_USERNAME}
      POSTGRES_PASSWORD: ${DB_PASSWORD}
    # Mounted at /var/lib/postgresql, NOT .../data. From 18 the image stores data in a
    # major-version subdirectory and refuses to start when it finds a volume at the old
    # path -- before any healthcheck runs. Same reason as commit 153255e.
    volumes:
      - pgdata_prod:/var/lib/postgresql
    command:
      - postgres
      - -c
      - shared_buffers=48MB
      - -c
      - max_connections=20
      - -c
      - work_mem=2MB
      - -c
      - maintenance_work_mem=32MB
    # Published for admin access over an SSH tunnel. Bound to 127.0.0.1 only -- Docker writes
    # its own iptables rules for published ports and bypasses ufw / the host firewall, so a bare
    # 5432:5432 would expose the database to the internet, protected only by the cloud provider's
    # security list. Binding to loopback limits access to whoever can already SSH to the host.
    ports:
      - "127.0.0.1:5432:5432"
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${DB_USERNAME}"]
      interval: 5s
      retries: 10
    mem_limit: 128m

volumes:
  pgdata_prod:
  caddy_data:
  caddy_config:
  exercise_media:
```

The tight `mem_limit`s and pool sizes are load-bearing: they are sized for a host with about 1 GB of
RAM, and all four containers plus swap headroom must fit comfortably inside it at once. The container limits
sum to 800 MiB: `caddy` 64 MiB, `api` 512 MiB, `postgres` 128 MiB, and `mcp` 96 MiB. Caddy does not
depend on `mcp`, so the PWA and API still serve if `mcp` fails to start. Full details:
[MCP Server — Remote Setup](reprise-mcp-server.md#remote-setup--streamable-http).

`web/Caddyfile` (baked into the `web` image, not mounted, since it never needs to change without a
new image):

```
# The domain arrives from the environment so this image is not tied to one hostname.
# Caddy obtains and renews the certificate itself over ACME HTTP-01, which is why port 80
# must stay reachable and not merely redirect.
{$REPRISE_DOMAIN} {$REPRISE_LEGACY_DOMAIN} {
	encode gzip zstd

	# Applied to every response, including the proxied /api/* ones: `header` at site level
	# wraps the handle blocks below rather than competing with them.
	#
	# HSTS matters more here than on an ordinary site. This is an installed PWA on a phone
	# that is carried between untrusted networks, and it holds a JWT: without HSTS, the very
	# first request of a session -- the one typed or tapped before any redirect -- can be
	# answered by an attacker on the network. `includeSubDomains` is safe because nothing is
	# served under this host; `preload` is deliberately NOT set: the preload list is close to
	# irreversible, and the apex (reprise.fyi, the landing page on Cloudflare) would have to
	# carry it too.
	header {
		Strict-Transport-Security "max-age=31536000; includeSubDomains"
		X-Content-Type-Options "nosniff"
		Referrer-Policy "no-referrer"
		# Nothing frames this app, and the OAuth consent page must never be framed: a framed
		# Approve button is a clickjacking target (sub-project 29).
		X-Frame-Options "DENY"
		Content-Security-Policy "frame-ancestors 'none'"
		# The whole policy, reporting only for now: it logs what it would refuse and refuses
		# nothing. script-src names the one inline script, the pre-paint theme script, by the
		# SHA-256 of its text.
		Content-Security-Policy-Report-Only "default-src 'self'; script-src 'self' 'sha256-…'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"
	}

	# OAuth discovery (sub-project 29). The protected-resource metadata belongs to the MCP server
	# (RFC 9728, with and without the /mcp suffix); the authorization-server metadata to the api
	# (RFC 8414). Every other /.well-known path is a 404 rather than the SPA's index.html, so a
	# client probing for, say, openid-configuration gets a clear "not here".
	handle /.well-known/oauth-protected-resource* {
		reverse_proxy mcp:8090
	}
	handle /.well-known/oauth-authorization-server {
		reverse_proxy api:8080
	}
	# Android App Links (sub-project 55c), inline: package fyi.reprise.app, the release key's SHA-256.
	handle /.well-known/assetlinks.json {
		header Content-Type application/json
		respond `[{"relation":["delegate_permission/common.handle_all_urls"],"target":{…}}]` 200
	}
	handle /.well-known/* {
		respond 404
	}

	# The one health signal published to the internet, for an uptime monitor outside the host. The
	# overall health, not the readiness probe the container healthcheck uses: readiness says the
	# app accepts traffic, and stays UP with the database gone, which is exactly the outage a
	# monitor is for. `show-details: never` keeps the body to the status and the group names, and
	# a DOWN answers 503. The rest of /actuator stays unrouted (see below).
	handle /healthz {
		rewrite * /actuator/health
		reverse_proxy api:8080
	}

	# Only /api/* crosses to the application, beside the single /healthz route above. /actuator/*
	# deliberately does NOT: the actuator endpoints (health, info, prometheus) are reachable
	# inside the compose network and from an SSH session, and are not published to the internet.
	handle /api/* {
		# 16 MB: above the 10 MB multipart import and any real sync push, and far below what the
		# api's heap survives. Without it a JSON body has no ceiling at all -- Spring caps only
		# multipart -- and the rate limiter runs after the body has been read, so a few large
		# unauthenticated posts could exhaust a 512 MB container. Refused here with a 413, before
		# it crosses the network.
		request_body {
			max_size 16MB
		}

		# OAuth access tokens are minted for /mcp, and only the mcp container presents them to
		# the api, over the compose network. One arriving here from outside is refused before it
		# reaches the api (the api also checks the token's audience; this is the second line).
		@oauthBearer header_regexp Authorization (?i)^bearer\s+rpr_oat_
		respond @oauthBearer "OAuth tokens are accepted only at /mcp." 403
		reverse_proxy api:8080
	}

	# Exercise images from the exercise_media volume (sub-project 23). Its own handle, so a missing
	# file is a 404 rather than the SPA's index.html. 30 days, not immutable: upstream can replace a
	# picture under the same name.
	handle /media/exercises/* {
		root * /srv
		@exists file
		header @exists Cache-Control "public, max-age=2592000"
		file_server
	}

	# The remote MCP endpoint (sub-project 28): exactly /mcp, proxied to the mcp container with
	# the client's own Host (Caddy's default), which the server checks. 1 MiB matches the server's
	# own maxBodyBytes (1_048_576); Caddy refuses a larger body before it crosses the network.
	handle /mcp {
		request_body {
			max_size 1MiB
		}
		reverse_proxy mcp:8090 {
			# Stays under Node's 5 s keep-alive timeout, so Caddy never reuses a socket Node is closing.
			# A POST is not retried, and reusing such a socket would surface as a 502.
			transport http {
				keepalive 4s
			}
		}
	}

	handle {
		root * /srv

		# Vite emits content-hashed filenames under /assets, so they can never go stale.
		@immutable path /assets/*
		header @immutable Cache-Control "public, max-age=31536000, immutable"

		# Everything that is not a content-hashed asset must revalidate: the shell, the
		# service worker, the manifest, and every client-side route. Cache the service
		# worker and the application permanently loses the ability to update itself --
		# silently, and only fixable from the user's own device.
		#
		# Matched as "not /assets/*" rather than by naming the four files, because this
		# directive runs BEFORE the try_files rewrite below. A browser navigating to / or
		# /routines never asks for /index.html by name, so naming it left exactly the two
		# paths users actually visit with no Cache-Control at all, and therefore subject to
		# the browser's heuristic freshness -- a stale shell pointing at asset hashes that
		# no longer exist.
		@revalidate not path /assets/*
		header @revalidate Cache-Control "no-cache"

		# react-router owns the path. Without this, a cold load of /routines is a 404
		# from the file server -- the service worker's NavigationRoute covers it once
		# installed, but not on the first visit, which is the one that installs it.
		try_files {path} /index.html
		file_server
	}
}
```

Exercise images from the `exercise_media` named volume (mounted read-write in `api` at
`/app/data/media` and read-only in `caddy` at `/srv/media`) are served by `handle /media/exercises/*`
before the SPA handler. A missing image returns 404 rather than the SPA's `index.html`. Responses
carry `Cache-Control: public, max-age=2592000` (30 days, not `immutable`, so updated pictures
refresh) when the file exists; a 404 carries none, so a phone that asked before the mirror fetched
the file asks again next time. Because the images are fully reproducible by re-running the API's upstream mirror, the
`exercise_media` volume is excluded from the nightly database backup (`.github/workflows/backup.yml`).

`deploy/smoke.sh` exercises both conditions: it requests `/media/exercises/Barbell_Squat/0.jpg`,
emitting a `WARN` (not a failure) if it is not yet 200 (since an initial run on a fresh volume may
still be downloading), and requests `/media/exercises/Nope/0.jpg`, asserting HTTP 404 and failing if
it falls through to the SPA fallback.

The `no-cache` rule matches `not path /assets/*` rather than naming individual shell files. Because
`header` runs before `try_files` rewrites the request path, matching `/index.html` explicitly would
fail to match client-side routes like `/` or `/routines`. Inverted matching guarantees that all app
shell entry points receive `Cache-Control: no-cache` without risking browser heuristic caching of stale
asset hashes. `deploy/smoke.sh` explicitly verifies this header on `/` and `/routines`.

`deploy/smoke.sh` also asserts MCP behaviour (`== MCP`): it sends an unauthenticated `POST /mcp` with a
`tools/list` JSON-RPC payload, asserting HTTP 401 and that the response carries a
`WWW-Authenticate: Bearer` challenge. This proves both that Caddy routes `/mcp` to the container and
that unauthenticated callers cannot reach the server's tools.

The `== OAuth` section in `deploy/smoke.sh` (sub-project 29) verifies the remote OAuth surface with six checks:
1. `GET /.well-known/oauth-authorization-server`: issuer metadata equals `https://$DOMAIN` exactly.
2. `GET /.well-known/oauth-protected-resource/mcp`: protected-resource metadata `resource` equals `https://$DOMAIN/mcp`.
3. MCP 401 challenge: `WWW-Authenticate` header contains `resource_metadata="https://$DOMAIN/.well-known/oauth-protected-resource/mcp"`.
4. Edge token guard: `Authorization: Bearer rpr_oat_smoke` on `/api/v1/routines` is refused with `403` at Caddy before reaching the API container.
5. Undefined discovery routes: `GET /.well-known/openid-configuration` returns `404` (not the SPA `index.html`).
6. Clickjacking prevention: `X-Frame-Options` response header equals `DENY`.

The security headers apply at site level, so they cover the proxied `/api/*` responses too.
`X-Frame-Options: DENY` and `Content-Security-Policy: frame-ancestors 'none'` ensure the PWA and the
OAuth consent page can never be framed by an attacker.

**The full Content-Security-Policy is sent as `Content-Security-Policy-Report-Only`, and enforces
nothing yet.** Every source is `'self'`, because the app loads nothing from another origin. Three
directives carry an exception: `script-src` names the one inline script (the pre-paint theme script
in `web/index.html`) by the SHA-256 of its text, `style-src` allows inline styles because React
writes `style` attributes, and `img-src` allows `data:` and `blob:`. `base-uri` and `form-action`
are named because `default-src` is no fallback for them. A policy whose hash no longer
matches the script would launch the app unthemed on every device once it enforces, so two checks
hold the pair together: `web/src/theme/index.css.test.ts` compares the source script with the
Caddyfile, and the `== security headers` section of `deploy/smoke.sh` compares the served page with
the served header after every deploy. Turning it on means renaming the header and removing the
`frame-ancestors`-only line above it; it stays report-only until the reports show no violation.
HSTS earns its place here more than on an ordinary site: this is an installed PWA holding a JWT,
carried between untrusted networks, and without it the first request of a session — the one made
before any redirect to HTTPS — can be answered by whoever controls the network. `preload` is
deliberately not set: the preload list is close to irreversible, and preloading would bind the apex
`reprise.fyi` — the landing page, served by Cloudflare, not by this Caddy — as well.

`REPRISE_DOMAIN` arrives from the environment rather than being written into the file, which is
what keeps this one image usable at any hostname. Caddy obtains and renews the certificate itself
over ACME HTTP-01 against the hostname — a DNS record that points straight at the host (no CDN
proxy in front), so Let's Encrypt and every client reach this Caddy directly — which is why
port 80 has to be genuinely reachable and not merely redirected to 443:
HTTP-01 validation is a plain HTTP request Let's Encrypt makes to port 80 before any certificate
exists to redirect with. Both firewall layers in front of the host — the cloud provider's network security list
and host iptables — have to pass 80 and 443 independently; either one blocking a port fails
issuance the same way.

### Admin access to the production database

For direct administrative access (such as DBeaver over an SSH tunnel), connect to Host `localhost`,
Port `5432`, database `reprise`, user `reprise` through an SSH session to the host. The password
lives in `/opt/reprise/.env.prod` as `DB_PASSWORD` and is never committed.

> [!WARNING]
> Postgres is bound strictly to `127.0.0.1`. Docker writes its own iptables rules for published ports and bypasses `ufw` and host firewalls. A bare `5432:5432` mapping would expose the database port directly to the internet, protected only by the cloud security list. Loopback binding ensures database access requires an authenticated SSH tunnel.

This path uses the existing `reprise` user and password; no user, password or `pg_hba.conf` rule
exists for it alone. Editing `/opt/reprise/compose.prod.yml` on the host is
pointless, because the deploy workflow copies `deploy/compose.prod.yml` over it on every deploy.

### Host patching and reboots

**Security updates install themselves; reboots do not happen by themselves.**
`deploy/bootstrap.sh` turns the resident `unattended-upgrades` service off to save memory, and that
service is not what installs updates. `apt-daily-upgrade.timer` starts a oneshot once a day that
installs from Ubuntu's security origin, as long as `/etc/apt/apt.conf.d/20auto-upgrades` sets
`APT::Periodic::Unattended-Upgrade "1"`. The script writes that file and enables the timer, so the
state does not depend on what the image shipped.

Two things it does not do, and both are left to whoever runs the host, once a month:

1. **Reboot when one is pending.** A new kernel or libc is installed and then waits.

   ```bash
   ssh <SSH_USER>@<SSH_HOST> 'cat /var/run/reboot-required /var/run/reboot-required.pkgs 2>/dev/null; uptime'
   ```

   No output before the uptime line means nothing is waiting. Otherwise `sudo reboot`. The stack
   comes back without a deploy: every service is `restart: unless-stopped`, and the images are
   already on disk. Allow the `api` its start window (a first boot on a 1 GB host measured
   130 s), then check `https://<REPRISE_DOMAIN>/healthz`. The uptime monitor reports the gap; that
   mail is expected.
2. **Upgrade Docker.** Its packages come from Docker's own repository, which the security origin
   does not include: `sudo apt-get update && sudo apt-get install --only-upgrade docker-ce
   docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin`. Restarting the daemon
   restarts the containers, so this is a short outage too; do it in the same sitting as the reboot.

To see what the daily run would install, on the host: `sudo unattended-upgrade --dry-run -d`. Its
output names the allowed origins and the packages it would take from them.

---

## Secret Management

Twenty-three secrets live in the `reprise` GitHub Environment. **Eleven** reach the host, and only by
way of `/opt/reprise/.env.prod` (mode `0600`, written fresh by every deploy, never committed):
`DB_PASSWORD`, `JWT_SECRET`, `FIELD_ENCRYPTION_KEY`, `BOOTSTRAP_INVITE_CODE`, `MAIL_HOST`,
`MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`, `VAPID_PUBLIC_KEY` and
`VAPID_PRIVATE_KEY`. **Twelve** never leave Actions: `SSH_PRIVATE_KEY`, `SSH_KNOWN_HOSTS`,
`SSH_USER` and `SSH_HOST` open the connection rather than travel down it; `DEPLOY_NOTIFY_TO`
addresses the deploy and backup mail; `OCI_BACKUP_PAR_URL` is the write-only upload URL for the
backup bucket (an object-storage pre-authenticated request); `BACKUP_HEARTBEAT_URL` is the ping address of the monitor that notices a backup that
never ran; and `AGE_BACKUP_RECIPIENT` is an `age` public key, stored here so the backup workflow's
configuration sits in one place rather than because disclosing it would cost anything; and the
four `ANDROID_*` secrets (keystore, its password, key alias and key password) reach only the
[Android release](#android-release) workflow. Full trigger and workflow
detail: [above](#main-workflow). Application-level detail
— which variable each one binds to, and the `MAIL_STARTTLS_*` note: [Environment — Production
Variables](reprise-environment-config.md#production-variables).

Values pass to the containers as plain environment variables in `compose.prod.yml`, not as Docker
secrets mounted under `/run/secrets/` — the single-host scale here does not carry the
same argument `docker inspect`-hiding buys on a shared or multi-tenant box, and every value already
lives, in the clear, in the `0600` `.env.prod` file that populates them.

> [!CAUTION]
> **`FIELD_ENCRYPTION_KEY` must have a copy stored outside GitHub** (e.g. in a secure password manager). GitHub Environment secrets are write-only. If this AES-256 key is lost, all encrypted symptom descriptions, custom exercise names, and issue titles are permanently unrecoverable. Unlike `JWT_SECRET` or `DB_PASSWORD`, rotating this key without prior re-encryption destroys existing user data.

The other generated secrets (`JWT_SECRET`, `DB_PASSWORD`, `BOOTSTRAP_INVITE_CODE`) carry no
such hazard — all three can be rotated by setting a new value and redeploying, at the cost of
invalidating sessions or resetting a password, never of destroying data.

The envelope supports multiple key ids, but no rotation job exists. A future rotation adds
a second configured key, re-encrypts `symptom_entries.description_encrypted`,
`symptom_entries.custom_exercise_name_encrypted` and `symptom_issues.title_encrypted`, verifies the
result, then removes the old key. Swapping in a single step makes existing records unreadable.
Encryption design: [Specification §6.3](reprise-specification.md#63-data-protection).

**Recovery from `FIELD_DECRYPTION_FAILED`.** If every symptom row fails after a deploy or restore,
check the configured key id and restore the matching `FIELD_ENCRYPTION_KEY` from the password
manager; do not rotate or overwrite ciphertext. If one logged entity id fails while other rows
decrypt, treat it as a corrupted row: recover that row’s ciphertext from the latest verified backup.
If no backup holds the field, whoever runs the instance may set only the affected encrypted field to `NULL` where
the schema permits, recording the id, field and reason. `symptom_issues.title_encrypted` is `NOT
NULL`, so its row requires restoration or an explicit data-repair decision rather than a null update.
Neither recovery is automated.

---

## Android Release

`.github/workflows/android-release.yml` runs on an `android-vMAJOR.MINOR.PATCH` tag. It builds the
release APK (R8 on), signs it with the keystore from the `reprise` environment, checks the signature
with `apksigner`, and publishes a GitHub Release named `Reprise for Android MAJOR.MINOR.PATCH` with
`reprise-MAJOR.MINOR.PATCH.apk` attached. The body is the tag's message followed by a
`SHA-256: <hex>` line. The app's update check reads that line and refuses an APK that does not
match it. `versionName` is the tag's version, and `versionCode` is
`MAJOR × 1 000 000 + MINOR × 1 000 + PATCH`. The workflow does not re-run the gates; instead, before
it reads any secret, it checks that the tagged commit is an ancestor of `origin/main` and that `CI`
concluded `success` for a `push` run on `main` at that commit (`gh run list`, with `actions: read`).
A tag on any other commit fails there, so nothing unreviewed is ever signed with the release key.
Protect `android-v*` tags with a tag ruleset as well, so only maintainers can create, move or
delete them.

Releasing: tag with a message, which becomes the release notes the update dialog shows, then push:

```bash
git tag -a android-v0.2.0 -m "Log workouts in the app: sessions, rest timer on the lock screen, History."
```

```bash
git push origin android-v0.2.0
```

**The signing key (once).** Losing the key means every user must uninstall to move to a
new one, and an uninstall loses any unsynced outbox. So the key is made once and kept in two
places: an offline copy in a password manager, and the `reprise` environment, as the working copy.
Never keep it as a plain file in a cloud drive. A fork that releases its own APK uses its own key
and application id; Android refuses to update an installed app with an APK signed by another key.

1. Generate the keystore. A PKCS12 keystore has one password: give the same value when asked for
   the store and the key password.

   ```bash
   keytool -genkeypair -v -keystore reprise-release.jks -alias reprise -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Reprise"
   ```

2. Encode it, then save three things in one password-manager entry:
   - the contents of `reprise-release.jks.b64`;
   - the password;
   - the alias, `reprise`.

   ```bash
   base64 -w0 reprise-release.jks > reprise-release.jks.b64
   ```

3. Add the four secrets to the `reprise` environment. Each `gh secret set` without `--body` prompts
   for the value; give the password twice.

   ```bash
   gh secret set ANDROID_KEYSTORE_BASE64 --env reprise < reprise-release.jks.b64
   ```

   ```bash
   gh secret set ANDROID_KEYSTORE_PASSWORD --env reprise
   ```

   ```bash
   gh secret set ANDROID_KEY_PASSWORD --env reprise
   ```

   ```bash
   gh secret set ANDROID_KEY_ALIAS --env reprise --body reprise
   ```

4. Delete `reprise-release.jks` and `reprise-release.jks.b64` from the machine.

**How the app finds an update.** When the app comes to the front, at most once a day, and whenever
the user taps the version line in Settings, it asks
`https://api.github.com/repos/ysntrkc/reprise/releases/latest`, unauthenticated. A newer
`android-v*` release with an `.apk` asset and a `SHA-256:` line in its body is offered; the APK is
downloaded only when the user taps, checked against that digest, and installed through
`PackageInstaller` after Android's own confirmation. A failed request or a non-Android latest
release is "no update known", and the app says nothing. So the newest release of this repository
must stay an Android release marked *Latest*, with exactly one `.apk` asset.

---

## Database Backup

`.github/workflows/backup.yml` takes one every night at 02:17 UTC, can be run by hand from the
Actions tab, and is called by `deploy.yml` before every deploy
([above](#main-workflow)). Four steps, in this order, and the order is the point:

1. **Take it.** `pg_dump -Fc` runs inside the `postgres` container over the deploy SSH connection
   and streams straight into the runner. The dump never lands on the host's disk — not for space,
   but so that an unencrypted copy of every user's data never
   sits at rest on the internet-facing box. `pg_dump` takes an MVCC snapshot, so nothing stops.
2. **Prove it restores.** `deploy/verify-backup.sh` starts a throwaway `postgres:18-alpine`,
   restores the dump into it, and asserts what came back: the Flyway history is complete and has no
   failed rows, the table count is plausible, and `users` and `exercises` actually hold rows. A
   dump that fails any of these fails the run and is never uploaded.
3. **Encrypt it.** `age`, with the public key in `AGE_BACKUP_RECIPIENT`. The runner can encrypt and
   cannot decrypt; the private key is held offline and is never a GitHub secret, so
   read access to this repository does not grant read access to the backups.
4. **Upload it.** `PUT` to a private object-storage bucket (Oracle Cloud Object Storage today),
   through a **pre-authenticated request** rather than an API key. An API key belongs to a *user*,
   and a key in CI would open the whole cloud account to anyone who could read this repository's
   secrets. A pre-authenticated request scoped to writing objects into one bucket can do that and
   nothing else: no read, no list, no delete. Turn on versioning for the bucket for the other half
   of that argument, since write access includes overwriting, so an overwrite hides a backup rather
   than destroying it, and give it a lifecycle rule for retention. Pre-authenticated requests
   expire: when uploads start failing with `401`, `403` or `404`, create a new one and reset
   `OCI_BACKUP_PAR_URL`.

A failed run sends mail to `DEPLOY_NOTIFY_TO`. A successful run mails once a week, on Mondays, and that weekly
mail is load-bearing rather than decorative: GitHub disables scheduled workflows on a repository
with sixty days of no activity, and a backup that stops being scheduled produces exactly the same
silence as a backup that is working. A backup called by a deploy sends neither mail itself: the
deploy's own mail reports it.

**A run that never starts is the case mail cannot report, so something outside GitHub listens for
it.** The schedule is GitHub's: it stops without a word when the Actions budget is spent, and the
weekly mail only turns that into an absence somebody has to notice. The last step of a successful
run therefore pings `BACKUP_HEARTBEAT_URL`, a check at an outside monitor that expects one ping a
day and mails when none arrives. Its grace period has to allow for GitHub starting the 02:17 run
five to eight hours late, which it routinely does. The ping comes after the upload, so it means "a
verified, encrypted dump is in the bucket"; it can never fail the run, and an unset secret is a
warning on the run rather than an error. A backup taken before a deploy does not ping it: the
monitor listens for the nightly schedule, and deploys would keep it green after the schedule stopped.

**The site has one outside monitor as well.** `GET /healthz` is the only health signal Caddy
publishes: the api's overall health, which is `UP` only with the database reachable, and a `503`
otherwise. A monitor outside the host requests it every few minutes. A red check means the app or
its database is down, or the host is unreachable; `deploy/smoke.sh` asserts the same route after
every deploy. Neither monitor is configured in this repository: both live in an account at the
monitoring service.

**Why the drill runs on every backup rather than on its own schedule.** A `pg_dump` that exits 0
and leaves a file proves that `pg_dump` ran, not that the file is a database, and the difference
only ever surfaces on the day someone needs it. A restore drill on its own cadence can be green
while today's dump is garbage. Restoring the dump that was just taken collapses "there is a backup"
and "the backup works" into one verdict. `deploy/verify-backup.sh` also runs by hand against any
dump, which is the other half of the argument: on the day a restore is needed, the command being
reached for is one that has run hundreds of times.

**What is not covered, and it matters.** `FIELD_ENCRYPTION_KEY` is not in the dump. Restored symptom
text remains ciphertext until the matching key id and key value are supplied; the backup drill does
not prove key recovery. A backup of the database is not a backup of that key. See the note in
[Secret Management](#secret-management) above.

**Direct stream to Object Storage.** Backups stream directly from `pg_dump` to the runner, where they
are verified, encrypted, and uploaded to object storage. No intermediate GitHub Actions artifact is
saved, so backups consume none of the account's artifact storage.

**What is still not covered:** the bucket lives in the same cloud account as the server it backs
up. That covers every failure this was built for — the instance destroyed, the disk corrupted, a
migration that ate data, a delete nobody meant — and does not cover losing the cloud account
itself. A periodic copy pulled down by hand is the answer to that one; nothing automates it today.

**Restoring, and the one caution that outlives the mechanism.** Flyway migrations are not
reversible, so rolling back a release that changed the schema means reverting the image *and*
restoring a backup taken before that migration ran. Migrations are therefore written to be
backward-compatible across three separate releases: add the column, deploy the code that uses it,
remove the old column. Schema reference: [Database Schema](reprise-database-schema.md).

---

## Environment Strategy

| Environment | Where | Data | Purpose |
|---|---|---|---|
| `dev` | Developer machine, `compose.yml` | Seeded sample data | Day-to-day development |
| `test` | CI, Testcontainers | Ephemeral | Automated tests |
| `prod` | A single small VM, `deploy/compose.prod.yml` | Real | The single production environment |

There is no separate staging environment: with a small invite-only user base, the cost of keeping two
environments in step exceeds the benefit. Risky changes ship behind feature flags
(`app.features.*`) instead — see [Environment — Feature Flags](reprise-environment-config.md#feature-flags).
