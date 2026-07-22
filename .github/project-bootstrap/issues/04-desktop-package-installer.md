---
title: "Package the desktop app (jpackage / native installer)"
labels: ["type:feature", "area:desktop", "area:infra", "priority:P1", "difficulty:advanced"]
milestone: "v1.0 Daily-use"
---

## Context

The JavaFX desktop shell (`apps/desktop-javafx`) builds to a ~27 MB runnable jar
and is launched today via `scripts/jarvis-oneclick.sh` / a `.desktop` entry,
which assumes a JDK and the repo checkout are present. For "daily-use" the app
should install and launch like a normal desktop application.

## Current behavior

- Built as a jar; launched from the repo with a dev toolchain present.
- No native installer / self-contained runtime image.

## Expected behavior

- A `jpackage`-produced native installer (or a self-contained runtime image) that
  a user can install and launch without a separate JDK, on at least Linux.

## Scope

- `apps/desktop-javafx` packaging (Maven/jlink/jpackage wiring).
- Optional CI job to produce the installer artifact.
- Endpoint auto-detection (`LocalRuntimeEndpointDetector`) must keep working from
  the packaged app.

## Acceptance criteria

- [ ] `jpackage` (or jlink image) produces a launchable app that runs without a
      pre-installed JDK on Linux.
- [ ] The packaged app auto-detects the local runtime endpoint and can log in.
- [ ] Packaging steps are documented and reproducible.
- [ ] (Stretch) CI publishes the installer as a build artifact.

## Testing notes

- `mvn -pl apps/desktop-javafx -am test` still passes (headless unit tests).
- Launch verification needs a display session and is partly operator-run; note
  clearly which steps were verified headlessly vs manually.
