---
title: "Release-artifact signing (cosign) + SBOM in CI"
labels: ["type:security", "area:security", "area:ci", "priority:P2", "difficulty:advanced"]
milestone: "v1.1 AI + memory"
---

## Context

Image signing (cosign) and SBOM generation (cdxgen) are tracked in
`docs/security/SECURITY_HARDENING_PLAN.md` and marked `⏳ v1.1` in
`docs/CAPABILITIES.md` — not yet in CI. A `prod-image-sign.yml` workflow exists as
scaffolding, but signing and SBOM are not part of the release path today. For a
portfolio-grade release, published artifacts should be signed and accompanied by
an SBOM.

## Current behavior

- `prod-image-sign.yml` exists but signing/SBOM are not gating or attached to
  releases.
- No SBOM is produced or published.

## Expected behavior

- Release images are signed with cosign, an SBOM (CycloneDX) is generated and
  published as a release artifact, and verification steps are documented.

## Scope

- `.github/workflows/prod-image-sign.yml` (and/or a release workflow).
- SBOM generation (cdxgen/CycloneDX) + attaching it to the release.
- Docs: `docs/security/SECURITY_HARDENING_PLAN.md`, `docs/CAPABILITIES.md`.

## Acceptance criteria

- [ ] Release images are cosign-signed and the signature is verifiable with a
      documented command.
- [ ] A CycloneDX SBOM is generated in CI and attached to the release.
- [ ] `docs/CAPABILITIES.md` rows for image signing / SBOM move from `⏳` to done.
- [ ] Signing keys/secrets are handled via CI secrets, never committed.

## Testing notes

- Verify signature + SBOM on a test tag before wiring into the real release.
- This touches CI secrets — follow the repo's secret-management rules; no keys in
  the repo.
