# FinRecon — Financial Reconciliation Platform

FinRecon is a reconciliation platform for company finance teams. It takes in transaction records from any source
(bank statements, ledger/ERP exports, payment-gateway settlements, card statements, invoices), normalizes them into
one standard format, detects duplicates, matches records across sources, flags every discrepancy for a human
decision, and reports whether each month **tallies**. Every decision is recorded in a tamper-evident audit trail.

**Stack:** Java 21 · Spring Boot 3.4 · Spring Security (JWT) · JPA/Hibernate · Flyway · MySQL 8 · React 18 + TypeScript (Vite, Recharts) · Docker · AWS (ECS Fargate, RDS, S3, Secrets Manager)

## Run locally

**Prerequisites:** [Docker Desktop](https://www.docker.com/products/docker-desktop/) (running). Nothing else needs installing.

```bash
git clone https://github.com/SrishtiAthreya/FinRecon.git
cd FinRecon
cp .env.example .env            # Windows: copy .env.example .env  (the defaults work for local use)
docker compose up --build
```

Open **<http://localhost:3000>** and register an organization to sign in. API docs: <http://localhost:8080/swagger-ui.html>.
The first build takes a few minutes. Stop with `docker compose down`. To try it with realistic data, see [Try the demo dataset](#try-the-demo-dataset).

---

## What it does

| # | Capability | How |
|---|-----------|-----|
| 1 | **Accepts many input types** | CSV, TSV, TXT, Excel (xlsx/xls), JSON (nested arrays found automatically), XML, and text-based PDF (single invoices or statement lines). The format comes from the file's bytes, not its extension. |
| 2 | **Identifies and normalizes** | Finds the header row even under a bank preamble. Detects the document type (bank / ledger / gateway / card / invoice). Maps columns to a standard schema, reads Indian, US and European number formats (`₹1,00,000.50`, `(1,234.56)`, `1.234,56`, `500 Dr`). Infers day/month order per column. Turns every row into one **direction-explicit** record (money in / money out). |
| 3 | **Detects duplicates on several fields together** | Identity combines source, date, direction, amount, currency, account and either a strong reference (UTR, transaction id) or the normalized counterparty and narration. An **occurrence index** keeps two identical coffees in one statement while skipping the same rows when an overlapping statement is uploaded again. Near-duplicates (narration re-formatted, date shifted a day) are scored and **flagged for review, never silently dropped**. Uploading the same file twice is a no-op (SHA-256). |
| 4 | **Records transactions by period** | Every transaction belongs to a month. Months can be **closed** (frozen for imports and decisions) and reopened by an admin. |
| 5 | **Reliable, easy dashboard** | Exact DECIMAL sums computed in SQL. Spend is counted from **cash sources only by default**, so a payment that appears in both bank and books isn't counted twice. Suspected duplicates are excluded and shown separately. Includes month-over-month trends, category and payee breakdowns, reconciliation status, exception aging and data-quality counts, each with the row count behind it. |
| 6 | **Tally / not-tally reports** | Per source pair and month: totals, match rate, unmatched items, explained reconciling items (timing differences, write-offs, cross-month matches), and the concrete reasons for **NOT_TALLIED**. Exports to Excel (multi-sheet) and CSV (formula-injection safe). |
| 7 | **Learns from inputs** | Three loops, each explainable and reversible: (a) confirmed column mappings become **layout templates** and **header synonyms**; (b) manual and imported categories train **counterparty rules plus a Naive Bayes classifier**; (c) confirmed matches between differently named parties become **name aliases** that auto-match next time. |
| 8 | **Also included** | Multi-pass scored matching (1:1, 1:N, N:1) with explanations; ambiguity guard; exception workflow (assign, resolve with required note); manual matching; configurable business rules (tolerances, thresholds) snapshotted per run; idempotent runs (`Idempotency-Key`); optimistic locking; RBAC (Admin / Analyst / Viewer) with tenant isolation; **hash-chained audit log** with a verify endpoint; S3 raw-file storage; OpenAPI docs. |

## Architecture

```
React (Vite, TS) ──/api──►  Spring Boot
                              ├─ web/        REST controllers, DTOs, RFC-7807 errors, @PreAuthorize
                              ├─ security/   JWT filter, roles, tenant-scoped principal
                              ├─ service/    ingestion, reconciliation, tally, exceptions, reports, dashboard, learning, audit
                              ├─ core/       ◄── framework-free engine (pure Java, unit-tested)
                              │    ├─ ingest/     format & document detection, CSV/XML readers, header detection,
                              │    │              column mapping, PDF text extraction, record normalization
                              │    ├─ normalize/  amounts, dates, names, references, string similarity
                              │    ├─ dedup/      fingerprints (occurrence-indexed), fuzzy duplicate scorer
                              │    ├─ match/      scored matching engine (1:1, 1:N, N:1), explanations
                              │    ├─ learn/      Naive Bayes category classifier
                              │    └─ report/     tally rules
                              ├─ domain/ repo/   JPA entities & repositories
                              └─ storage/    local disk or S3 for raw files
                           MySQL 8 (Flyway migrations)
```

The reconciliation logic lives in `core/` with **no Spring dependencies**, so it is fast to test, easy to reason
about, and reusable (batch jobs, a CLI, a Kafka consumer later).

### The matching engine, in one paragraph
For each item in source A, candidates in source B come from a sorted amount index (within tolerance and date
window), plus any record that shares a reference token (invoice number, UTR) even if the amount drifted. Each pair
gets a weighted score: amount 40%, date 20%, reference 25%, counterparty 15%. When neither side has a shared
reference, that weight is dropped rather than scored as zero. Pairs are then assigned **globally by score**, not
first-come-first-served. A match is **auto-accepted** only when the score clears the threshold, the amounts and dates
are within tolerance, there is identity evidence (a shared reference or a matching party), and no near-equal
competitor exists. Everything else becomes a **suggestion** with its factor breakdown. Leftover items are tried as
groups (one bank payment settling several invoices) with a bounded subset-sum search over same-party candidates.

### Reliability choices
- **Money** is `DECIMAL(19,4)` / `BigDecimal` end to end; floating point is never used for amounts.
- **Idempotency** works at three levels: file hash, row fingerprint (DB unique constraint), and the run `Idempotency-Key`.
- **Atomic imports**: a batch commits completely or not at all, and failures are recorded on the batch.
- **No silent data loss**: every rejected row and skipped duplicate is stored with its line number and reason.
- **Re-runs are safe**: machine suggestions are replaced, while human decisions (confirmed and manual matches, explanations) carry over.
- **Concurrency**: optimistic locking (`@Version`) on mutable records; audit appends are serialized per organization with a row lock.
- **Explainability**: each match stores its factors and reasons, and each run stores the exact rules it used.

## Running it

### Option A — Docker (everything)
See [Run locally](#run-locally) at the top: copy `.env.example` to `.env`, then `docker compose up --build`.

### Option B — Local development
Prerequisites: Java 21, Maven 3.9+, Node 20+, MySQL 8 (or just `docker compose up mysql`).
```bash
# API (http://localhost:8080) — Flyway creates the schema on first start
cd backend && mvn spring-boot:run

# UI (http://localhost:5173) — proxies /api to :8080
cd frontend && npm install && npm run dev
```
Tests: `cd backend && mvn verify` runs the core engine unit tests and an end-to-end API test on in-memory H2.

### Try the demo dataset
`samples/data/` contains a realistic January 2026 data set for a fictional company. `samples/README.md` walks
through it step by step: auto-import, mapping a new layout once, overlapping-statement dedup, 1:N gateway matching,
alias learning, explaining timing differences, and reaching **TALLIED**.

## API overview

| Area | Endpoints |
|------|-----------|
| Auth & users | `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me`, `GET/POST/PATCH /api/users` |
| Sources | `GET/POST /api/sources`, `PUT /api/sources/{id}` |
| Ingestion | `POST /api/ingestion/upload` (multipart), `GET /api/ingestion/batches[/{id}]`, `POST …/{id}/preview`, `POST …/{id}/process`, `GET …/{id}/issues`, `GET /api/ingestion/fields` |
| Transactions | `GET /api/transactions` (filters), `GET /{id}`, `PATCH /{id}/category`, `POST /{id}/exclude`, `POST /{id}/restore` |
| Reconciliation | `POST /api/recon/runs` (`Idempotency-Key`), `GET /api/recon/runs[/{id}]`, `POST /runs/{id}/manual-match`, `POST /matches/{id}/confirm`, `POST /matches/{id}/reject` |
| Exceptions | `GET /api/exceptions`, `POST /{id}/assign`, `POST /{id}/resolve` |
| Reports | `GET /api/reports/runs/{id}/tally`, `GET /api/reports/runs/{id}/export?format=xlsx\|csv`, `GET /api/reports/periods/{yyyy-MM}`, `GET /api/dashboard` |
| Control | `GET/PUT /api/rules`, `GET /api/periods`, `POST /api/periods/{key}/close\|reopen`, `GET /api/learning`, `DELETE /api/learning/{kind}/{id}`, `GET /api/audit`, `GET /api/audit/verify` |

## Deployment
See [`infra/aws/README.md`](infra/aws/README.md): ECS Fargate behind an ALB, RDS for MySQL, S3 for raw files,
Secrets Manager, CloudWatch, plus a `deploy.sh` that builds, pushes to ECR and rolls the service.
CI (`.github/workflows/ci.yml`) builds and tests the backend and frontend and builds both images.

## Known limits (v1) and next steps
- Scanned (image-only) PDFs need OCR (planned: AWS Textract) and are rejected with a clear message for now.
- Files are processed synchronously, up to 50,000 rows per file. Next step: an async job queue (SQS) with progress polling.
- Multi-currency matching requires the same currency on both sides. Next step: FX-rate tables.
- The categorization model is per-organization Naive Bayes, which is intentionally simple and explainable.
