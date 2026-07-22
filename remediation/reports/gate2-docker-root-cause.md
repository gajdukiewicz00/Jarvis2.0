# Gate 2 — docker-java ↔ Docker Engine 29 root cause & container-IT remediation

**Branch:** `fix/stable-mvp-audit-remediation`
**Module under test:** `apps/life-tracker` (`org.jarvis.lifetracker.LifeTrackerIntegrationTest`, real `postgres:16` Testcontainers)
**Date:** 2026-07-22

---

## TL;DR

- **Root cause (one-liner):** Testcontainers 1.20.6 embeds a docker-java that does **not** negotiate the Docker API version; when `api.version` is unset it *hardcodes the client to API 1.32* (`DockerClientProviderStrategy`: `apiVersion == UNKNOWN_VERSION` → `withApiVersion(VERSION_1_32)`), and Docker Engine 29 (min API 1.40) rejects `/v1.32/...` with HTTP 400 "client version 1.32 is too old".
- **Real container IT now runs and passes.** With `-Dapi.version=1.44` injected into the failsafe fork, the client speaks `GET /v1.44/info`, a real `postgres:16` container starts, and `LifeTrackerIntegrationTest` runs **11 tests, 0 failures, 0 errors**. Proof lines below.
- **Two Maven profiles added:** `verify` (runs unit + real container integration; **fails loudly** if Docker is absent/incompatible) and `verify-no-containers` (developer fallback: units only, container coverage skipped, prints a clear banner). Default `mvn test` stays Docker-free.

---

## 1. Root cause — established with real evidence

### 1.1 The failure, on the wire

Baseline reproduction (guard bypassed, docker-java wire logging on). `apps/life-tracker` failsafe run, `run1.log`:

```
15:33:55.824 DEBUG [MainClientExec] ex-00000001: executing GET /v1.32/info HTTP/1.1
15:33:55.826 DEBUG [http.wire] http-outgoing-0 >> "GET /v1.32/info HTTP/1.1[\r][\n]"
15:33:55.827 DEBUG [http.wire] http-outgoing-0 << "{"message":"client version 1.32 is too old.
                 Minimum supported API version is 1.40, please upgrade your client to a newer version"}"
...
UnixSocketClientProviderStrategy: failed with exception BadRequestException (Status 400 ...)
LifeTrackerIntegrationTest » IllegalState Could not find a valid Docker environment.
```

The client literally sends **`/v1.32/info`**. So the docker-java `DockerClientConfig.apiVersion` is `VERSION_1_32` — this is not the daemon defaulting; the version prefix is in the request URL the client built.

### 1.2 Where the 1.32 comes from — bytecode proof

Testcontainers 1.20.6 **shades** docker-java-core into `org.testcontainers.shaded.com.github.dockerjava.core` (only the `api` + `transport-zerodep` 3.4.1 jars are unshaded on the classpath; there is no separate `docker-java-core` dependency). Decompiling `org/testcontainers/dockerclient/DockerClientProviderStrategy.class`:

```
130: invokestatic  DefaultDockerClientConfig.createDefaultConfigBuilder()
135: invokevirtual DefaultDockerClientConfig$Builder.build()
138: invokevirtual DefaultDockerClientConfig.getApiVersion()
141: getstatic     RemoteApiVersion.UNKNOWN_VERSION
144: if_acmpne     155                              // if apiVersion != UNKNOWN, skip the next 3 lines
148: getstatic     RemoteApiVersion.VERSION_1_32
151: invokevirtual DefaultDockerClientConfig$Builder.withApiVersion(VERSION_1_32)   // <-- PIN TO 1.32
155: ...
```

In Java terms Testcontainers does:

```java
DockerClientConfig cfg = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
if (cfg.getApiVersion() == RemoteApiVersion.UNKNOWN_VERSION) {
    builder.withApiVersion(RemoteApiVersion.VERSION_1_32);   // hardcoded fallback
}
```

This docker-java build performs **no runtime negotiation** (no `/version` handshake to pick a mutually-supported API). When `api.version` is unset, `getApiVersion()` returns `UNKNOWN_VERSION`, and Testcontainers pins the client to `VERSION_1_32` for every request. Confirming facts:

- `RemoteApiVersion.UNKNOWN_VERSION.asWebPathPart()` returns `""` (empty) — so an *un-pinned* client would send `/info` with no prefix; the `/v1.32/` prefix only appears **because** of the explicit `withApiVersion(VERSION_1_32)` above.
- No class in the classpath references `VERSION_1_32` except `RemoteApiVersion` itself and this one line in `DockerClientProviderStrategy` (verified by scanning every `.class`). The 1.32 is not a stray literal; it is this deliberate fallback.

### 1.3 Why the previously-tried fixes did nothing — bytecode proof

`DefaultDockerClientConfig.createDefaultConfigBuilder()` reads:

- **Environment variables:** only `DOCKER_HOST`, `DOCKER_TLS_VERIFY`, `DOCKER_CERT_PATH`, `DOCKER_CONFIG`, `DOCKER_CONTEXT` (confirmed in the decompiled method). **`DOCKER_API_VERSION` is never read.** → Setting `DOCKER_API_VERSION=1.44` has zero effect; `getApiVersion()` stays `UNKNOWN` → still pinned to 1.32.
- **`api.version`** is read only from the JVM **system properties** (`System.getProperties()` clone) and from an optional classpath `docker-java.properties` resource.
- `~/.testcontainers.properties` is parsed by Testcontainers' own `TestcontainersConfiguration` for *its* keys (e.g. `docker.client.strategy`); its entries are **not** injected into `System.getProperties()`, so an `api.version=...` line there is invisible to docker-java. → That attempt was also a no-op.

Removing `~/.testcontainers.properties` likewise changes nothing about the version (it only pins the strategy) — the 1.32 pin is independent of that file.

**Net:** the only override docker-java actually honors is the JVM **system property `api.version`**.

---

## 2. The fix that works (proven)

Set the JVM system property **`api.version`** on the process that builds the Testcontainers client. When it is a valid version, `getApiVersion() != UNKNOWN`, the `if_acmpne` branch skips the 1.32 pin, and requests use that version (Docker 29 supports API 1.40–1.54; **1.44** chosen as a safe mid-range value).

Wired in `pom.xml` at the failsafe boundary (where the container-integration client actually runs):

```xml
<properties>
  ...
  <jarvis.docker.api.version>1.44</jarvis.docker.api.version>
</properties>

<!-- maven-failsafe-plugin configuration -->
<systemPropertyVariables>
  <api.version>${jarvis.docker.api.version}</api.version>
</systemPropertyVariables>
```

This is repository-committed and reproducible in CI (no dependency on machine-local files or shell env).

### 2.1 Proof — real Postgres container starts and the IT passes

`-Pverify` run (`run_verify2.log`, guard `disabledWithoutDocker = false`):

```
15:47:56.208 INFO tc.postgres:16 -- Container postgres:16 started in PT0.883259841S
15:47:56.209 INFO tc.postgres:16 -- Container is started (JDBC URL: jdbc:postgresql://localhost:32769/jarvis_db_test?loggerLevel=OFF)
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.172 s -- in org.jarvis.lifetracker.LifeTrackerIntegrationTest
[INFO] BUILD SUCCESS
```

Wire evidence from the first fixed run (`run3.log`, debug logging on): every Docker call is now `GET /v1.44/info` (0 occurrences of `/v1.32/` or "too old"). The `postgres:16` image was pulled and the container reached ready state.

**Command used (single module, offline):**
```
TESTCONTAINERS_RYUK_DISABLED=true \
mvn -pl apps/life-tracker -o verify -Pverify \
    -Dspotless.check.skip=true -Dcheckstyle.skip=true -Dpmd.skip=true -Dspotbugs.skip=true
```

### 2.2 Alternatives considered

- **(a) Configure the version where docker-java reads it — CHOSEN.** System property `api.version`. Proven above.
- **(b) Newer Testcontainers (1.21.x / docker-java 3.5.x that negotiates).** Not validated here: only Testcontainers 1.19.3/1.19.8/1.20.6 and docker-java 3.3.4/3.3.6/3.4.1 are cached, and the environment is offline. A newer docker-java that negotiates would remove the need for the pin, but it is an upgrade that must be fetched and re-tested; the system-property fix is zero-risk and works with the currently-pinned stack.
- **(c) `~/.docker/config.json` / docker context.** Irrelevant — there is no `~/.docker/config.json`, the context is `default` (`unix:///var/run/docker.sock`), and none of these carry an API version docker-java would read.
- **(d) httpclient5 transport instead of zerodep.** Does not help — the version pin happens in `DockerClientProviderStrategy` *before* the transport is chosen; the transport does not set the API version.
- **Machine-level equivalent (not committed):** exporting `MAVEN_OPTS="-Dapi.version=1.44"` or placing a `docker-java.properties` (`api.version=1.44`) on the test classpath would also work, but the build-level `systemPropertyVariables` is preferred for CI reproducibility.

---

## 3. Maven profiles (Gate 2)

Both profiles are wired through the existing `jarvis.failsafe.groups` / `jarvis.surefire.excludedGroups` properties. Failsafe's `integration-test`+`verify` goals are already bound in the default lifecycle (root pom declares `maven-failsafe-plugin` in `<build><plugins>`; Spring Boot's parent `pluginManagement` supplies the executions), so the profiles work by steering the **failsafe group** rather than re-inventing bindings.

### `verify` — full verification INCLUDING real containers
- Sets `jarvis.failsafe.groups=integration` and (explicitly) binds failsafe `integration-test`+`verify`.
- Inherits the `api.version` system property from the root failsafe config.
- `LifeTrackerIntegrationTest` is `@Testcontainers(disabledWithoutDocker = false)`, so if no compatible Docker Engine is reachable the container tests **ERROR and fail the build** — container coverage is never silently skipped.
- Usage: `mvn -Pverify verify`.
- **Proof:** `Tests run: 11, Failures: 0, Errors: 0`, `Container postgres:16 started`, `BUILD SUCCESS` (§2.1).

### `verify-no-containers` — developer fallback (no Docker)
- Sets `jarvis.failsafe.groups=__no_containers__` (a tag nothing carries) so the parent-bound failsafe run matches **0** integration tests — the Postgres container is never started.
- Prints a loud warning banner at the `verify` phase via `maven-antrun-plugin` (Ant pinned to the cached `1.10.15` for offline builds).
- Usage: `mvn -Pverify-no-containers verify`.
- **Proof (`run_nocontainers2.log`):**
  ```
  [INFO] Tests run: 327, Failures: 0, Errors: 0, Skipped: 0        (surefire units)
  [INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0          (failsafe, IT filtered out)
  [WARNING] [echo]   container integration coverage NOT executed (-Pverify-no-containers)
  [WARNING] [echo]   Run 'mvn -Pverify verify' on a host with a compatible Docker Engine
  [INFO] BUILD SUCCESS
  ```
  0 occurrences of `Container postgres:16 started` — confirmed no container.

### Default `mvn test` stays Docker-free (unchanged)
`jarvis.surefire.excludedGroups=integration,microk8s` keeps the `integration`-tagged IT out of the surefire (unit) phase; `mvn test` never reaches failsafe.
- **Proof (`run_test.log`):** `Tests run: 327, Failures: 0, Errors: 0`; 0 docker references; `BUILD SUCCESS`.

---

## 4. Files changed (left uncommitted for the lead)

- **`pom.xml`** (root):
  - Added property `jarvis.docker.api.version` (= `1.44`) with a root-cause comment.
  - Added `<systemPropertyVariables><api.version>${jarvis.docker.api.version}</api.version></systemPropertyVariables>` to the `maven-failsafe-plugin` configuration.
  - Added profiles `verify` and `verify-no-containers` (the latter uses `maven-antrun-plugin` 3.1.0 with Ant pinned to `1.10.15`).
- **`apps/life-tracker/src/test/java/org/jarvis/lifetracker/LifeTrackerIntegrationTest.java`:**
  - `@Testcontainers(disabledWithoutDocker = true → false)` so missing/incompatible Docker fails loudly under `-Pverify` instead of silently skipping (Gate 2 policy).
  - Updated class Javadoc to describe the new policy and the `api.version` fix.

**Not changed:** `~/.testcontainers.properties` (still pins `docker.client.strategy=UnixSocketClientProviderStrategy`, as required). Temporary debug logging (`logback-test.xml`) used during investigation was removed; net-zero footprint.

---

## 5. Residual notes / recommendations

- The `verify` profile is largely a documented alias of the default failsafe binding (both run the `integration` group). It is kept explicit so the Gate-2 intent is self-evident and robust to future default changes. The pre-existing `integration` profile behaves the same and now also benefits from the `api.version` fix.
- Because `disabledWithoutDocker=false`, the default `mvn verify`/`install` reactor now **requires** a compatible Docker Engine for `apps/life-tracker` (it fails loudly otherwise). CI hosts without Docker should use `-Pverify-no-containers`. This is the intended Gate-2 behavior (execute, don't silently skip), but it is a deliberate policy change from the previous "skip to avoid fail-fast" stance — flagged here for the lead.
- Longer-term, upgrading Testcontainers to a release whose docker-java negotiates the API version (candidate **b**) would let the `api.version` pin be dropped; validate that upgrade online before removing the pin.
