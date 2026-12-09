# Testing

## Backend: `cd backend && ./gradlew test`
61 automated tests. They run on a **real embedded PostgreSQL 17**, with no Docker needed. HTTP sources are served by
MockWebServer, and AI providers, FCM and Firebase Auth are fakes, so nothing external is called.

| Area | Tests |
|---|---|
| Source collection | RSS, Atom, GitHub releases (drafts/prereleases), Greenhouse, Lever, Ashby, CISA KEV parsing; ETag → 304 conditional requests; keyword filters |
| Failed-source isolation, retry and recovery | a 500 source does not affect others; failure count, health and exponential backoff; fetch logs |
| Concurrency | 8 parallel schedulers never lease the same source twice |
| Duplicate detection | canonical URLs, content hash, cross-source URL duplicates, title similarity, idempotent re-processing |
| AI validation | schema, missing fields, URL/injection-echo rejection, category fallback, job-skill grounding, delimiter spoofing, provider fallback, per-cycle cap, Gemini schema conversion, outage → extractive fallback |
| Job intelligence | nulls for unknown facts, level/experience/eligibility/deadline extraction, fresher/India/remote/work-mode/role/keyword matching, closed-job detection |
| Notifications | end-to-end persistence before push, quiet-hours deferral, daily limit, category/mute/relevance filters, delivery success, invalid-token cleanup, retry → dead after 8, already-read skip, device ack |
| API, auth and authz | 401/403, allowlist, user isolation (404 on others' data), pagination/filter/search/unread counts, incremental sync, LWW reconciliation, preference validation, device token refresh/ownership transfer, admin-only + SSRF-rejected sources, malformed JSON |
| Security | SSRF address/URL policy, XXE rejection, robots.txt |

`./gradlew liveSmoke` (manual) collects every registry source from the real internet into an embedded database.

## Android
* `./gradlew :app:testDebugUnitTest`: deep-link parsing, push payload parsing, channel mapping, DTO→entity mapping
  (null job fields preserved), offline-reconciliation rule, time formatting.
* `./gradlew :app:connectedDebugAndroidTest` (emulator/device): Room offline storage (filters, search, ordering,
  outbox), POST_NOTIFICATIONS permission, deep-link intent resolution.

## Manual end-to-end checklist (emulator and physical device)
1. Sign in (Google and email). An unverified email shows the "verify" screen; after verifying, "I've verified" lets you in.
2. Allow notifications. Run `POST /v1/admin/test-push`: the notification appears.
3. `POST /v1/admin/sources/{id}/run`, then `POST /v1/admin/pipeline/run`: a real notification arrives. Tap it and
   the detail screen opens (deep link). Its delivery row becomes `delivered` (ack).
4. Use **Mark read** / **Bookmark** from the notification shade, then check that the inbox state matches.
5. Turn on airplane mode: the inbox, detail and bookmarks still work. Read/bookmark while offline. Turn airplane mode
   off and the changes upload (Settings shows 0 pending).
6. Swipe the app away from recents, then send a push. It still arrives. Force-stop the app and send a push: Android blocks it
   (expected). Open the app and it syncs.
7. Reboot the device, wait, and send a push: it arrives, and the periodic sync is still scheduled.
8. Uninstall, reinstall and sign in: the full history and bookmarks are restored.
9. Revoke the notification permission in system settings: updates still land in the inbox, and Settings shows the "turn on" prompt.
10. Set quiet hours to include now: a normal update is delivered after quiet hours end, while a critical one arrives immediately.
