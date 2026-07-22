---
title: "Android pairing end-to-end verification"
labels: ["type:feature", "area:android", "area:sync", "priority:P2", "difficulty:advanced"]
milestone: "Later"
---

## Context

`apps/android-app` is a beta Gradle client (excluded from the Maven reactor) with
privacy-safe defaults (bank capture OFF, empty whitelist, 0-day raw-text
retention). Pairing and E2E device sync route through `sync-service` (+
`cloud-relay`), and `scripts/jarvis-android-setup.sh` prints the manual
NodePort/NetworkPolicy steps. The Sync/Pairing tile is honestly marked
`UNAVAILABLE` because pairing has never been verified end-to-end on a physical
phone.

## Current behavior

- Server-side sync inbox + pairing endpoints exist; a dry-run server-side smoke
  passes (health 200, `pairing/init` reachable behind auth).
- Full pairing (phone ↔ sync-service, E2E-encrypted inbox) is unverified — it
  needs a real Android device.

## Expected behavior

- A documented, repeatable pairing flow verified on a physical phone: pair the
  device, push an E2E-encrypted item through the sync inbox, and consume it —
  moving the Sync/Pairing tile off `UNAVAILABLE`.

## Scope

- `apps/android-app` pairing UI/flow + `apps/sync-service` / `apps/cloud-relay`
  as needed.
- `scripts/jarvis-android-setup.sh` exposure steps.
- Docs: ADR-0013, README "What Needs Hardware", maturity matrix.

## Acceptance criteria

- [ ] A documented pairing procedure is verified on a real Android device.
- [ ] An E2E-encrypted item round-trips through the sync inbox (push → consume).
- [ ] Privacy-safe defaults are preserved (capture OFF, empty whitelist, 0-day
      retention).
- [ ] The maturity matrix + README hardware section are updated honestly.

## Testing notes

- Server-side (no phone): `scripts/jarvis-android-setup.sh --dry-run` and
  `mvn -pl apps/sync-service -am test`.
- The phone leg is hardware-gated and operator-run; report clearly which parts
  were verified live vs server-side only.
