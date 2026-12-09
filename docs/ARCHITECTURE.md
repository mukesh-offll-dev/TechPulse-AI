# Architecture

## Overview

```
                 ┌──────────────────────── Cloud (no dependency on your PC) ─────────────────────────┐
 Official        │  cron-job.org ──every 30 min──▶ Render  POST /internal/cron (cycle)                │
 sources ───────▶│        collect ─▶ normalize ─▶ validate ─▶ dedup ─▶ classify ─▶ summarize (AI)   │
 (RSS, APIs,     │        ─▶ score ─▶ persist ─▶ notification outbox ─▶ FCM delivery ─▶ maintenance  │
 job boards)     │                              │                          │                         │
                 │                        PostgreSQL (Neon)  ◀──────── Render web service (APP_MODE=api)  │
                 └──────────────────────────────▲─────────────────────────────────▲──────────────────┘
                                                │ REST /v1 (Firebase ID token)    │ FCM data message
                                         ┌──────┴─────────────────────────────────┴──────┐
                                         │ Android app: Room cache ◀─ SyncWorker          │
                                         └────────────────────────────────────────────────┘
```

The backend is a **modular monolith**: one codebase and one Docker image. It runs as different processes
selected by `APP_MODE`:

| Mode | Purpose |
|---|---|
| `api` | REST API (plus the `/internal/cron` cycle trigger). Used on Render |
| `cycle` | one collect → process → deliver → maintenance pass, then exit (any external cron / job runner) |
| `scheduler`, `worker` | long-running loops, for a VM or container host |
| `all` | api + scheduler + worker in one JVM (cheapest always-on option, docker-compose) |
| `migrate`, `seed-sources` | operations |

## Backend modules (`backend/src/main/kotlin/com/techpulse`)

| Package | Responsibility |
|---|---|
| `config` | Environment-based configuration (12-factor) |
| `db` | JDBC helper, Flyway migrations, repositories |
| `net` | Shared HTTP client: SSRF guard, size caps, conditional GET, retries, per-host politeness |
| `collect` | Source adapters (`rss`, `github_releases`, `cisa_kev`, `greenhouse`, `lever`, `ashby`, `web_page`) and the `Collector` |
| `pipeline` | Text normalization, `Processor` (the processing pipeline), `Maintenance` (retention) |
| `ai` | Provider-independent AI (`GeminiProvider`, `OpenAiProvider`), prompts, output validation, budget router, extractive fallback |
| `jobs` | Deterministic job-fact extraction and preference matching |
| `notify` | `NotificationPlanner` (relevance, priority, quiet hours, limits), FCM sender, `DeliveryWorker` (outbox) |
| `auth` | Firebase ID-token verification, email allowlist, admin bootstrap |
| `api` | Ktor routes, DTOs, error handling, rate limiting |

## Pipeline

1. **Collect.** Sources are **leased** with `UPDATE … WHERE id = (SELECT … FOR UPDATE SKIP LOCKED)`, so any number of
   scheduler instances never collect the same source at once. Every fetch sends `If-None-Match`/`If-Modified-Since`.
   Failures back off exponentially (`interval × 2^failures`, at most 24h, and honour `Retry-After`). Each fetch writes a
   `fetch_logs` row and updates `sources.health`. Each source runs inside its own try/catch, so one failure never stops the others.
2. **Cheap filters** run before storage: age, per-source include/exclude keywords, max items per fetch.
3. **Normalize / validate.** Clean text, canonical URL (tracking parameters stripped), future dates clamped, stale items rejected.
4. **Deduplicate** in order: exact canonical URL → content hash → (jobs) same official job ID / same reposted
   opening → title similarity (Jaccard ≥ 0.85 marks a duplicate; ≥ 0.55 from another source puts it in the same cluster, and the
   cluster produces only one notification per user).
5. **Classify** with deterministic rules (CVE → security, internships, etc.). AI may refine the category within an allowed set.
6. **Relevance gate before AI.** AI runs only when at least one user could receive the item. For jobs, that means the
   job already matches someone's preferences.
7. **Summarize.** Providers are tried in the configured order. Every call is recorded in `ai_usage`. Daily/monthly
   spending limits and a per-cycle call cap are enforced. If no provider gives a valid result, a deterministic extractive summary is
   used (`ai_generated = false`, `why_it_matters = null`). Nothing is fabricated.
8. **Score and persist.** Item, job facts, notifications and delivery rows are written in **one transaction**.
9. **Deliver.** `DeliveryWorker` drains `notification_deliveries` (the outbox) with leases, exponential backoff, a
   maximum of 8 attempts, and a `delivery_attempts` audit row per try. `UNREGISTERED`/`SENDER_ID_MISMATCH` invalidate the device and
   cancel its queued deliveries. The app **acknowledges** receipt (`POST /notifications/{id}/ack` sets status `delivered`).
   FCM acceptance alone only means `sent`.

### Fields never taken from AI
Title, company, source URL, publication time, job ID, location, apply URL and job status always come from the
source. AI may only produce summary, highlights, why-it-matters, skills, recommended action, category (from an allowed
set) and importance.

### Prompt-injection defences
* Untrusted text is fenced in `<untrusted_item_{random nonce}>` tags. Spoofed tags are removed, and invisible/control characters are stripped.
* The system prompt states the rules, and provider-side JSON-schema output is requested.
* Strict validation: exact schema (unknown keys are rejected), length limits, category allow-list. Outputs that contain URLs or
  echo injection phrases are rejected. For jobs, every AI-listed skill must literally appear in the posting.

## Job intelligence
`JobExtractor` reads structured fields from the official API (ID, title, location, work mode, apply URL). It quotes stated
experience/eligibility sentences verbatim and parses an explicit deadline only when one is written. **Unknown stays null.**
`JobMatcher` filters on roles (title keywords), level (intern / new-grad / entry / senior from the title), stated
minimum years, region (India or remote-worldwide), work mode (unknown modes are not excluded), keywords and companies.
Job boards are complete snapshots: openings that disappear are marked `closed`. Their notifications get a new sync
cursor so the app shows "closed".

## Notification policy (per user)
Category enabled and company not muted → relevance = importance + followed company (+12) + interest hits
(+5 each, max +15) + source trust (±3) − 30 if the item is not substantive. Below `minRelevance` → no notification.
Priority: security & importance ≥ 90, or score ≥ 92 → critical; ≥ 80 → high; jobs ≥ normal; ≥ 60 → normal; else low.
Push only if priority ≥ `pushMinPriority` and the daily limit is not reached (critical is exempt). During quiet hours the delivery
is scheduled for the end of quiet hours (critical is exempt). Every notification is stored before any push is attempted.

## Data model (PostgreSQL)
`users`, `user_preferences` (JSONB, validated), `devices`, `categories`, `companies`, `sources` (registry + runtime
state + lease), `fetch_logs`, `raw_items` (collected, unique per source+external id), `items` (processed),
`jobs`, `notifications` (per user, `change_seq` for incremental sync, LWW timestamps), `notification_deliveries`
(outbox), `delivery_attempts`, `ai_usage`. See `backend/src/main/resources/db/migration/V1__init.sql`.

## Android
Single activity, Compose Navigation (type-safe routes), MVVM + repositories + Hilt.

* **Offline-first.** Room stores every synchronized notification. Paging 3 reads from Room (filters, search, unread).
  Read/bookmark actions update Room immediately and go into a `pending_actions` outbox.
* **Sync** (`SyncWorker`): flush the outbox (`POST /notifications/state`; the server applies last-writer-wins on the client
  timestamp), then pull `GET /sync?cursor=` until `hasMore = false`. It runs hourly (fallback), on pull-to-refresh, on push, on
  token refresh, and when connectivity returns.
* **Reinstall / new device**: cursor 0 restores the full history from PostgreSQL (authoritative).
* **Push**: data-only FCM. The app builds the notification itself (4 channels by priority, grouping per category with a
  summary, deep link `techpulse://notification/{id}`, Mark read / Bookmark actions), then enqueues a sync that also acks.
* **Process death**: all state is in Room/DataStore/WorkManager, so nothing is lost. Pending actions survive restarts.

## Security summary
* All `/v1` endpoints require a Firebase ID token verified server-side. Optional email allowlist (`ALLOWED_EMAILS`,
  verified email required). Admin endpoints require `is_admin`, which is granted only to verified `ADMIN_EMAILS`.
* Every query is scoped by `user_id`, so other users' notifications return 404.
* SSRF: only http(s) on ports 80/443/8080/8443. DNS results and the actual connected address are checked on every hop;
  private, loopback, link-local (metadata), CGNAT and ULA ranges are blocked, as are credentials in URLs and https→http
  redirects. Responses are capped (8 MB, 32 MB for job boards). XML DOCTYPEs are rejected (prevents XXE). Web-page monitoring honours robots.txt.
* Rate limiting (per token/IP), security headers, structured logs without tokens or bodies, and no stack traces in responses.
* Secrets come only from environment variables (Render dashboard, local `.env`). The APK contains no AI keys, service accounts or DB credentials.
