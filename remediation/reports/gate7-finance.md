# Gate 7 — Finance Data Corruption & Input Validation (apps/life-tracker)

**Branch:** `fix/stable-mvp-audit-remediation`
**Scope:** `apps/life-tracker` only. Built/tested offline per Gate rules:
`mvn -pl apps/life-tracker -o -Dspotless.check.skip=true test` → **Tests run: 327, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS**.
No production finance rows were mutated. Changes are left uncommitted for the lead.

---

## 1. Root cause of the mojibake / corruption

Two independent defects, both in the finance write/read boundary — **not** a charset/transcoding bug.

### 1a. Poisoned row `id=8` (`currency:"апр"`, `category:"ые"`)
The write endpoints on `FinanceController` persisted the client-supplied `currency` and
`category` **verbatim, with zero validation**:

- `POST /transaction`, `POST /expenses`, `PUT /transaction/{id}`, `POST /cash-expense`,
  `POST /import-csv` — `currency` was only null-defaulted to `"EUR"`; `category` was stored as-is.
- **ISO-4217 was never enforced.** A client that mis-mapped a field (e.g. a Russian bank/app
  posting a truncated CP1251-origin fragment, or a UI that shifted a word/date into the currency
  slot) could store `currency="апр"` (a 3-char fragment of *апрель*/April — not a currency) and
  `category="ые"` (a Cyrillic word-ending fragment).

These values are **legible Cyrillic**, i.e. the bytes round-tripped correctly as UTF-8. I verified
UTF-8 correctness end-to-end and it is fine:
- HTTP request bodies are decoded as UTF-8 by Jackson (Spring default; no override in
  `application.yaml`).
- JPA/Hibernate `String` columns are Unicode; the PostgreSQL/H2 columns store Unicode.
- A new `@DataJpaTest` round-trips a Cyrillic category (`"Продукты"`) through the DB **unchanged**.

So the "byte-mangling" appearance is a **missing-input-validation** defect: garbage that a client
sent was accepted uncritically. Because `FinanceService.summarizeRange()` (a) picks the report
currency via `findFirst()` over all rows and (b) groups spend by the raw `category` string, a
**single** poisoned row propagates into the whole month summary — reproducing the audit symptom
`byCategory:{"ые":54}` and a bogus report currency.

### 1b. `GET /summary/month` bad param → HTTP 500
`FinanceController.summarizeMonth` (and `/budget/status`, `/budget/alerts`, plus the tool
controller's `/summary` and `/budget-status`) passed the raw `month` string straight into
`YearMonth.parse(month)`. Any non-`YYYY-MM` value threw an unhandled `DateTimeParseException`,
which fell through to the catch-all handler as **HTTP 500** instead of a client 400.

---

## 2. Validation added

New central, dependency-free helper `util/FinanceValidation` so every entry point enforces the
same rules (DRY) instead of each call site re-implementing (or skipping) them:

| Concern | Rule |
|---|---|
| **month** | `parseMonth()` — strict `^\d{4}-(0[1-9]\|1[0-2])$`. Invalid/null throws `IllegalArgumentException` → structured **400** (not a raw `DateTimeParseException`/500). |
| **currency** | `normalizeCurrency()` — strict **ISO-4217** via the JDK `java.util.Currency` table (battle-tested, no hand-rolled list); uppercases/trims; rejects non-codes like `"апр"` with a **400**. `normalizeCurrencyOrDefault()` applies `EUR` only when absent. |
| **category** | `sanitizeCategory()` — non-throwing: Unicode **NFC**, strips C0/C1 **control** chars + the **U+FFFD replacement** char (the classic mojibake signal), collapses whitespace, trims, truncates to the 100-char column, coerces blank → `"Uncategorized"`. **Preserves legitimate Unicode** (Cyrillic, accents) so international categories round-trip. |

Wired into the boundary:
- `FinanceController` — `parseMonth` at all 3 month sites; `normalizeCurrency*` + `sanitizeCategory`
  in `addTransaction`, `updateTransaction`, `addCashExpense`, `importCsv`.
- `ToolFinanceController` — `parseMonth` at both month sites (same 500 risk).

Structured error body is the module's existing envelope: invalid input returns **400** with
`{"error":"invalid_payload","message": "...ISO-4217..."/"...YYYY-MM..."}` — routed through the
existing `ToolExceptionHandler` (extends `jarvis-common` `BaseToolExceptionHandler`), matching the
convention already asserted by the other services' negative web-slice tests. No raw 500s.

> Note: `category="ые"` on its own is **valid Cyrillic** and is intentionally NOT rejected by
> `sanitizeCategory` (that would also reject legitimate Russian categories, and a required test
> pins Cyrillic round-tripping). The audit's poisoned row is instead caught by its **invalid
> currency** (`"апр"`), which the repair flags.

---

## 3. Repair approach (safe, idempotent, dry-run, audited)

A Flyway migration is intentionally **not** used for data repair (risky, unauditable, hard to
dry-run). Instead:

- `service/FinanceRepairService.repair(boolean dryRun)` scans expenses and flags rows where
  **currency is not a valid ISO-4217 code** or **category carries control/replacement chars**.
- **Dry-run (default): reports only, mutates nothing.** Returns `FinanceRepairReportDTO`
  (`scannedRows`, `flaggedRows`, `appliedChanges`, `changes[]`).
- **Apply:** normalizes invalid currency → `EUR` (its true value is unknowable, so the original is
  **preserved in the audit trail** `FinanceRepairChangeDTO{expenseId,userId,field,oldValue,newValue}`
  for operator review) and rewrites corrupt category via `sanitizeCategory`. **Rows are never
  hard-deleted.** Valid data (e.g. the Cyrillic `"ые"` category, other users' rows) is preserved.
- **Idempotent:** re-running after an apply is a no-op (fixed values are already valid).
- Guarded admin endpoint `controller/AdminFinanceController` → `POST /api/v1/life/finance/admin/repair-corruption`,
  role-gated by `X-User-Role: ADMIN` (403 otherwise), `dryRun` **defaults to `true`** so an
  accidental call cannot mutate data. Every invocation is logged.

### How to run the repair

**Dry-run (report only — safe, this is the default):**

```bash
# Through the gateway (requires an ADMIN-role JWT):
curl -sk -X POST 'https://api.jarvis.local/api/v1/life/finance/admin/repair-corruption?dryRun=true' \
  -H 'Authorization: Bearer <ADMIN_JWT>'

# Direct to the service in-cluster (gateway-style headers, no body):
curl -s -X POST 'http://localhost:8085/api/v1/life/finance/admin/repair-corruption?dryRun=true' \
  -H 'X-User-Id: admin' -H 'X-User-Role: ADMIN'
```

Inspect the returned `changes[]` (old→new per row). **Only when satisfied**, apply:

```bash
curl -s -X POST 'http://localhost:8085/api/v1/life/finance/admin/repair-corruption?dryRun=false' \
  -H 'X-User-Id: admin' -H 'X-User-Role: ADMIN'
```

---

## 4. Files changed

**New (main):**
- `util/FinanceValidation.java` — month/currency/category validation + normalization.
- `service/FinanceRepairService.java` — dry-run, idempotent, audited repair.
- `controller/AdminFinanceController.java` — admin-guarded repair endpoint (dry-run default).
- `dto/FinanceRepairReportDTO.java`, `dto/FinanceRepairChangeDTO.java` — report + audit records.

**Modified (main):**
- `controller/FinanceController.java` — strict `parseMonth` (3 sites) + currency/category
  validation on all write paths.
- `controller/ToolFinanceController.java` — strict `parseMonth` (2 sites).

**New (test):**
- `util/FinanceValidationTest.java`
- `service/FinanceRepairServiceTest.java` (`@DataJpaTest`)
- `service/FinanceSummaryDataJpaTest.java` (`@DataJpaTest`)
- `controller/AdminFinanceControllerTest.java` (`@WebMvcTest`)

**Modified (test):**
- `controller/FinanceControllerTest.java` — +3 tests.

---

## 5. Tests (added, all run offline with H2 — no Testcontainers/Docker)

| Class | Tests | Result | Covers (Gate 7 task 4) |
|---|---|---|---|
| `FinanceValidationTest` | 11 | 0 fail | invalid currency rejected; Cyrillic preserved; month rules; mojibake stripped |
| `FinanceControllerTest` (new: `summarizeMonthWithInvalidMonthReturnsStructured400NotRaw500`, `addTransactionWithInvalidCurrencyReturnsBadRequest`, `addTransactionSanitizesMojibakeCategoryBeforeSaving`) | 26 | 0 fail | invalid month → 400 (not 500); invalid currency → 400; category sanitized before save |
| `FinanceSummaryDataJpaTest` | 5 | 0 fail | valid month → correct summary; empty month → empty (not 500); Cyrillic category UTF-8 round-trip; BigDecimal precision (no float rounding); duplicate bank-notification rejected by dedup constraint |
| `FinanceRepairServiceTest` | 4 | 0 fail | dry-run reports without mutating; apply normalizes + preserves valid data; audit trail; idempotent |
| `AdminFinanceControllerTest` | 3 | 0 fail | non-admin → 403; admin dry-run default; `dryRun=false` applies |

New test names:
- `FinanceValidationTest`: `parsesValidMonth`, `rejectsInvalidMonth`, `normalizesValidCurrency`,
  `nullForBlank`, `rejectsInvalidCurrency`, `isValidCurrency`, `preservesCyrillic`, `defaultsBlank`,
  `stripsControlAndReplacement`, `truncatesToColumnLength`, `hasCorruptCategory`
- `FinanceControllerTest`: `summarizeMonthWithInvalidMonthReturnsStructured400NotRaw500`,
  `addTransactionWithInvalidCurrencyReturnsBadRequest`, `addTransactionSanitizesMojibakeCategoryBeforeSaving`
- `FinanceSummaryDataJpaTest`: `validMonthReturnsCorrectSummary`, `emptyMonthReturnsEmptySummary`,
  `cyrillicCategoryRoundTrips`, `summaryUsesBigDecimalPrecision`, `duplicateBankNotificationRejected`
- `FinanceRepairServiceTest`: `dryRunReportsWithoutMutating`, `applyNormalizesCorruptRows`,
  `auditTrailPreservesOriginalValues`, `repairIsIdempotent`
- `AdminFinanceControllerTest`: `repairWithoutAdminRoleReturnsForbidden`,
  `repairWithAdminRoleDefaultsToDryRun`, `repairWithDryRunFalseApplies`

**Module suite:** `Tests run: 327, Failures: 0, Errors: 0, Skipped: 0` (offline, H2).

---

## 6. Follow-ups for the lead (out of scope here)
- Consider a `@PrePersist/@PreUpdate` sanitizer on `Expense` as defense-in-depth for any future
  non-controller write path (kept out for now to avoid HTTP-status wrapping surprises and to keep
  repair fixtures insertable).
- After applying the repair in prod, spot-check flagged `currency` rows: `EUR` is a safe default,
  but the true currency of `id=8` is unknowable from the data and may warrant manual correction.
