# Actual GitHub Actions evidence

**PASS:** [Diploma Stage 3 run 45920598730](https://github.com/gajdukiewicz00/Jarvis2.0/actions/runs/45920598730).

- Branch: `diploma/stage3-semantic-classification-hybrid`.
- Tested code commit: `5efb68dd0127ce4038eef5a2918a1419036da182`.
- Workflow: `.github/workflows/stage3.yml`.
- Job: `Three-mode API, pgvector, specification and coverage`, conclusion `success`.
- Actual metadata: [ci-run.json](ci-run.json); downloaded artifact summary: [ci-summary.json](ci-summary.json).
- Artifact: `stage3-test-and-coverage-evidence`, ID `15164197352`, 1,761,704 bytes; [artifact metadata](ci-artifacts.json).
- Artifact SHA-256: `e35b3796cef44f23ebf002185364c3f58b9d092051347ed5a5f66d35780ab210`.
- Artifact expires 27 December 2026; permanent report copies are in `submission/stage3/COVERAGE_REPORT` and `TEST_RESULTS`.

The actual job performed a clean affected-backend build, unit tests, 30 real PostgreSQL integration tests, the existing Java research bridge, 57 Python tests, OpenAPI validation, independent Java/Python 70% gates and artifact upload. The downloaded XML-derived summary agrees with the local scoped result: 313 memory-service unit tests, 30 integration tests, 57 Python tests, all passed; Java diploma 98.6531986532%, Python 85.3685368537%.

The earlier [run 45919510368](https://github.com/gajdukiewicz00/Jarvis2.0/actions/runs/45919510368) also passed for implementation commit `9d96dfe0009135051a62fd6a438392826440e439`, before the six existing DB regression tests were added to the Stage 3 profile. Its metadata is retained as `ci-run-initial.json` / `ci-summary-initial.json`.

This workflow runs on push to `main`, `master`, `diploma/**`, pull requests to `main`, and manual dispatch. Required failures fail the job; artifacts upload even on failure. It verifies the diploma scope and required dependencies, not all Jarvis subsystems. The broader local reactor failures are in [reactor-summary.json](reactor-summary.json).

Subsequent documentation/evidence commits can be checked through the branch's Actions history. A recorded passing run is associated with its exact commit, never inferred from the YAML file alone.
