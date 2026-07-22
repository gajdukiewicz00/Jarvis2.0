# Gate 3 — desktop-javafx headless E2E suite: full-suite isolation fix

**Module:** `apps/desktop-javafx`  **Branch:** `fix/stable-mvp-audit-remediation`
**Status:** RESOLVED — two consecutive full-suite runs green.

The headless E2E tests passed individually but failed when the whole module test
suite ran in one JVM. Two independent order-/load-dependent leaks were at play.
Both are fixed inside `apps/desktop-javafx` only; no other module was touched, no
assertion was weakened, nothing was `@Disabled` or merely reordered.

---

## Reproduction (pre-fix, default order)

`mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true test`

```
Tests run: 1379, Failures: 3, Errors: 0, Skipped: 7
[INFO] BUILD FAILURE
```

| Failing test | Assertion | Line |
|---|---|---|
| `media.MediaJobsViewMoreE2eTest` › *failed and created jobs render …* | `mock mode badge rendered ==> expected: <true> but was: <false>` | `MediaJobsViewMoreE2eTest.kt:193` |
| `tabs.AnalyticsTabE2eTest` › *empty month payload …* | `overall status is still success when only one pane is empty ==> expected: <true> but was: <false>` | `AnalyticsTabE2eTest.kt:146` |
| `tabs.AnalyticsTabMoreE2eTest` › *empty time payload …* | `overall status stays success when only the time pane is empty ==> expected: <true> but was: <false>` | `AnalyticsTabMoreE2eTest.kt:87` |

`voicetab.VoiceTabStatusRenderTest` passed in this particular order but is
intrinsically flaky via the same helper that made its sibling
`voicetab.VoiceTabEventSeverityTest` fail on a later run (see Root Cause #2):

```
VoiceTabEventSeverityTest › session transitions map to INFO and SUCCESS event severities
java.lang.AssertionError: Timed out after 10000ms waiting for: cleanup settled the status to a disconnected headline
    at org.jarvis.desktop.e2e.voicetab.VoiceTabEventSeverityTest.quiesce(VoiceTabEventSeverityTest.kt:69)
```

The surefire run order is the default `filesystem` (non-deterministic); the module
runs in a single reused fork (`forkCount=1`, `reuseForks=true`), so all 238 test
classes share one JVM and its process-global state — the exact substrate for
order-dependent leakage. There is no random-order surefire config in the module;
the fixes below are order-independent by construction, so none is needed.

---

## Root cause #1 — process-global HTTP keep-alive frozen ON (the 3 HTTP failures)

**Shared mutable state:** `sun.net.www.http.HttpClient.keepAliveProp` — a
JVM-global `private static boolean`, initialised **once** in the class's static
initializer from the `http.keepAlive` system property. Verified from the JDK 21
bytecode:

```
$ javap -p sun.net.www.http.HttpClient
  private static boolean keepAliveProp;
# static {}:  ldc_w "http.keepAlive" → Boolean.parseBoolean → putstatic keepAliveProp
```

`HttpClient` is class-loaded the first time **any** `HttpURLConnection` is opened
in the JVM. In a full-suite run that first open happens in an early non-E2E HTTP
test (e.g. `org.jarvis.desktop.api.ApiClientTest`), long before any headless-UI
E2E test — while `http.keepAlive` is still unset, so `keepAliveProp` freezes to
the JDK default **ON**.

The harness tries to prevent this at **`E2eFx.kt:73`**
(`System.setProperty("http.keepAlive", "false")` inside `ensureToolkit()`), but
that only runs when the *first E2E test* boots the toolkit — far too late; the
static field is already frozen. The setter is a no-op for the rest of the JVM.

With keep-alive ON, `HttpURLConnection` pools sockets in `KeepAliveCache` keyed by
`host:port`. `MockWebServer` binds ephemeral ports that the OS recycles across
tests, so a later E2E test whose fresh `MockWebServer` lands on a recently-freed
port reuses a **stale pooled socket to the prior, shut-down server**. That
surfaces as a spurious `Connection refused` — captured in the pre-fix log:

```
[jarvis-desktop-analytics-load] ERROR ApiClient - Connection refused: Server at http://localhost:39099/api/v1 is not available
java.net.ConnectException: Connection refused
```

Consequences that match the three assertions:
- **Analytics** (`AnalyticsTab.loadAllAnalytics`, `AnalyticsTab.kt:113`): one of the
  four panes throws `Connection refused`, lands in the `failures` list, so the
  banner reads *"Analytics failed in N pane(s)"* instead of *"loaded successfully"*.
- **Media** (`MediaJobsView.loadModeBadge` → `MediaJobsReadModel.status`): the
  `GET /media/status` probe stalls/refuses on a stale socket, so `renderModeBadge`
  never runs before the (immediate) `assertTrue(hasText("Mode: MOCK"))` — badge
  still reads `Mode: …`.

In **isolation** the first HTTP open in the JVM *is* an E2E test that already ran
`ensureToolkit()`, so `keepAliveProp` freezes OFF → no pooling → pass. Hence
pass-alone / fail-together.

### Fix #1 — set the property at JVM launch (`apps/desktop-javafx/pom.xml`)

Add module-level `maven-surefire-plugin` config so the forked test JVM has the
property set **before any class loads**, guaranteeing the static initializer reads
`false`. Merges with the inherited `excludedGroups`; independent of the JaCoCo
`argLine`, so coverage is unaffected.

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <systemPropertyVariables>
            <http.keepAlive>false</http.keepAlive>
            <http.maxConnections>1</http.maxConnections>
        </systemPropertyVariables>
    </configuration>
</plugin>
```

Test-only (surefire scope); production keep-alive behaviour is unchanged. Order
cannot matter any more because no test can pool a cross-test socket.

---

## Root cause #2 — VoiceTab `quiesce()` races the WS connect-failure (the voicetab flake)

`VoiceTabStatusRenderTest` and `VoiceTabEventSeverityTest` both begin with a
`quiesce()` helper that calls `tab.cleanup()` then waits for the status headline
to settle to a *disconnected* headline before driving their real scenario.

`VoiceTab` construction calls `voiceWebSocketClient.connect()` (`VoiceTab.kt:354`)
against the dead endpoint `ws://127.0.0.1:1`. Each connect failure runs
`dispatchToUi { onStateChange("ERROR …") }` (`VoiceWebSocketClient.kt:674`) which
reaches `VoiceControlService.onConnectionStateChanged`, latching `lastError`.
`cleanup()` → `disconnect()` (`VoiceWebSocketClient.kt:227`) stops future
reconnects and emits `DISCONNECTED`, but **does not clear `lastError`**
(`onConnectionStateChanged` preserves it, `VoiceControlService.kt:187`), and
`VoiceUxStatus.compute` gives a classified error priority over the connection
phase (`VoiceUxStatus.kt:22`). So when a pre-cleanup failure's `runLater` lands on
the FX thread just after cleanup, the headline shows *"Voice backend unavailable"*
instead of *"Voice gateway disconnected"*, and the single wait in `quiesce()`
times out at 10 s. It is load-dependent (a busy FX queue widens the race window),
so it flakes rather than fails deterministically — passing at ~0.06 s, or hanging
the full 10 s.

### Fix #2 — converge `quiesce()` to a clean baseline (both test files)

Re-assert a clean `DISCONNECTED` + `IDLE` baseline on **every poll** of the settle
wait, instead of clearing once. The churn is bounded and terminating —
`disconnect()` cancels all reconnects and `VoiceWebSocketClient.onFailure`'s
stale-socket guard (`this.webSocket !== webSocket`, `VoiceWebSocketClient.kt:655`)
drops every post-disconnect failure callback — so re-driving converges in a couple
of 40 ms polls for any order/load. This hardens the setup barrier only; the tests'
actual assertions (reconnecting/connecting/error headlines; INFO/SUCCESS/WARNING
event severities) are untouched.

```kotlin
E2eFx.waitForFx(description = "cleanup settled the status to a disconnected headline") {
    tab.voiceControlService.onConnectionStateChanged("DISCONNECTED")
    tab.voiceControlService.onSessionStateChanged(VoiceState.IDLE, null)
    E2eFx.hasText(root, "isconnected")
}
```

---

## Files changed (all within `apps/desktop-javafx`)

| File | Change |
|---|---|
| `apps/desktop-javafx/pom.xml` | surefire `systemPropertyVariables`: `http.keepAlive=false`, `http.maxConnections=1` |
| `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/voicetab/VoiceTabStatusRenderTest.kt` | `quiesce()` re-asserts DISCONNECTED+IDLE each poll |
| `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/voicetab/VoiceTabEventSeverityTest.kt` | `quiesce()` re-asserts DISCONNECTED+IDLE each poll |

No production code changed. No other module changed. Changes left uncommitted in
the working tree for the lead to integrate.

---

## Proof — two consecutive full-suite runs, green

`mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true test`

**Run 1**
```
Tests run: 1379, Failures: 0, Errors: 0, Skipped: 7
[INFO] BUILD SUCCESS
```

**Run 2**
```
Tests run: 1379, Failures: 0, Errors: 0, Skipped: 7
[INFO] BUILD SUCCESS
```

All four originally-failing classes plus the sibling flake pass in both runs:

```
Tests run: 6, Failures: 0 -- org.jarvis.desktop.e2e.media.MediaJobsViewMoreE2eTest
Tests run: 4, Failures: 0 -- org.jarvis.desktop.e2e.tabs.AnalyticsTabE2eTest
Tests run: 2, Failures: 0 -- org.jarvis.desktop.e2e.tabs.AnalyticsTabMoreE2eTest
Tests run: 3, Failures: 0 -- org.jarvis.desktop.e2e.voicetab.VoiceTabStatusRenderTest
Tests run: 2, Failures: 0 -- org.jarvis.desktop.e2e.voicetab.VoiceTabEventSeverityTest
```

(`Skipped: 7` is the pre-existing `assumeTrue` environment gating — identical in the
pre-fix run — not related to these changes.)

## Note for the lead

A concurrent reactor build recompiled `apps/desktop-javafx/target/classes` mid-run
on two earlier attempts, producing mass `NoClassDefFoundError`s (e.g.
`org.jarvis.desktop.model.SmartHomeDeviceDto`) and one transient non-parseable
`pom.xml` at the repo root — both artifacts of the shared build, not of these
changes. The two green runs above were captured while that build was idle.
