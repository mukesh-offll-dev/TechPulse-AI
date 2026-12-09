# REST API (v1)

Base URL: your Render service URL (for example `https://techpulse-api.onrender.com`). All `/v1` endpoints require `Authorization: Bearer <Firebase ID token>`.
Errors look like `{"error": "code", "message": "...", "details": []}`. Timestamps are ISO-8601 UTC.

| Status | Meaning |
|---|---|
| 401 `unauthenticated` | missing, invalid or expired token |
| 403 `not_allowed` | email not in `ALLOWED_EMAILS` or not verified |
| 403 `forbidden` | admin endpoint |
| 404 `not_found` | does not exist **or belongs to another user** |
| 400 `bad_request` / `invalid_preferences` / `invalid_source` | validation failed (`details` lists problems) |
| 429 | rate limited |

## Health
* `GET /healthz` → `{"status":"ok"}` (no auth)
* `GET /readyz` → 200 when the database is reachable

## Session and user
* `POST /v1/auth/session` → `{user, preferences}`. Creates the user on first sign-in.
* `GET /v1/me` → `UserDto`
* `GET /v1/meta` → categories, enabled companies, job role keys, job levels

## Preferences
* `GET /v1/preferences`
* `PUT /v1/preferences` with the full document:

```json
{
  "categories": ["ai","cloud","security","jobs","internships","open_source","software_dev"],
  "followedCompanies": ["openai","anthropic"], "mutedCompanies": [],
  "interests": ["kotlin","android","llm"],
  "minRelevance": 55, "pushMinPriority": "normal",
  "quietHours": {"enabled": true, "start": "22:30", "end": "07:00"},
  "timezone": "Asia/Kolkata", "dailyPushLimit": 25,
  "jobs": {"enabled": true, "roles": ["software_engineering","android"], "levels": ["internship","fresher","entry"],
           "regions": ["india"], "workModes": ["remote","hybrid","onsite"], "maxExperienceYears": 1,
           "includeUnknownLevel": false, "includeKeywords": [], "excludeKeywords": [], "companies": []}
}
```

## Devices (FCM tokens)
* `POST /v1/devices` `{"token","appVersion","deviceName"}`: registers or refreshes a token. A token moves to the
  current account if it was registered by another one.
* `POST /v1/devices/unregister` `{"token"}`

## Notifications
* `GET /v1/notifications?limit=30&cursor=<id>&category=ai&unread=true&bookmarked=true&q=text` → `{items, nextCursor}`
  (keyset pagination, newest first)
* `GET /v1/notifications/unread-count` → `{unread, byCategory}`
* `GET /v1/notifications/{id}` → `NotificationDto` (summary, highlights, whyItMatters, skills, recommendedAction,
  sourceUrl, priority, relevance, job details…)
* `PATCH /v1/notifications/{id}` `{"read":true,"bookmarked":false,"at":"<client time>"}`
* `POST /v1/notifications/state` `{"changes":[{"id":1,"read":true,"at":"..."}]}` → `{applied, notFound}`.
  Offline batch with last-writer-wins on `at`.
* `POST /v1/notifications/mark-all-read` `{"category":null}`
* `POST /v1/notifications/{id}/ack` `{"token"}`: device confirms the push arrived

## Sync
* `GET /v1/sync?cursor=0&limit=200` → `{changes, cursor, hasMore, serverTime}`. Returns every notification whose
  `changeSeq` is greater than `cursor`: new ones, read/bookmark changes made elsewhere, and job openings that closed.

## Admin (`is_admin`)
* `GET /v1/admin/sources`: registry with health, failures, last error, next fetch
* `POST /v1/admin/sources`: create/update by slug
  `{"slug","name","company","category","kind","url","config":"{...}","fetchIntervalMinutes","trustLevel","enabled"}`.
  URLs are validated against the SSRF policy. `kind` must be one of `rss`, `github_releases`, `cisa_kev`, `greenhouse`, `lever`, `ashby`, `web_page`.
* `PATCH /v1/admin/sources/{id}` `{"enabled":false}` · `DELETE /v1/admin/sources/{id}`
* `GET /v1/admin/sources/{id}/logs`: last 50 fetch logs
* `POST /v1/admin/sources/{id}/run`: collect now
* `GET|POST /v1/admin/companies`
* `GET /v1/admin/ai-usage`: spend today and this month, calls, failures, budgets
* `POST /v1/admin/pipeline/run`: process and deliver now
* `POST /v1/admin/test-push`: diagnostic push to your devices

### Source `config` keys
| Key | Applies to | Meaning |
|---|---|---|
| `include_keywords` / `exclude_keywords` | all | word-boundary keyword filters (jobs only if `filter_jobs: true`) |
| `max_items_per_fetch` | feeds | cap per fetch (default 100) |
| `use_ai` | all | `false` = always use the extractive summary |
| `max_body_mb` | all | response size cap (default 8, job boards 32) |
| `include_prereleases` | github_releases | default false |
| `recent_days` | cisa_kev | default 14 |
| `selector` | web_page | CSS selector of the monitored region |
