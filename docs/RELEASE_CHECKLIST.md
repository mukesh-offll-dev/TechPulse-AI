# Release checklist

## Secrets and security
- [ ] `.env`, `google-services.json`, keystores and service-account keys are **not** in git (`git status` is clean of them)
- [ ] Database password rotated if it was ever shared in chat, email or screenshots
- [ ] `ALLOWED_EMAILS` and `ADMIN_EMAILS` set to your addresses only
- [ ] AI keys restricted (Gemini: API restriction to the Generative Language API; OpenAI: project key with a usage limit)
- [ ] `AI_DAILY_BUDGET_USD` / `AI_MONTHLY_BUDGET_USD` set; provider-side billing alerts set
- [ ] Neon *Usage → Compute* well under 100 CU-hours/month after the first week

## Backend
- [ ] `./gradlew test` passes in CI
- [ ] Deploy workflow green; `/healthz` and `/readyz` return 200
- [ ] `POST /internal/cron` returns 202; Render logs show sources collected and no stage errors
- [ ] `GET /v1/admin/sources`: every source `healthy` (or a known, documented failure)
- [ ] `GET /v1/admin/ai-usage`: provider listed as configured, spend within budget
- [ ] Both cron-job.org jobs enabled (keep-awake every 10 min, cycle every 30 min)

## Android
- [ ] `techpulse.apiBaseUrl` points to the production HTTPS URL
- [ ] Release SHA-1/SHA-256 added in Firebase; Google sign-in works on the **release** build
- [ ] `versionCode` / `versionName` bumped
- [ ] `./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest` pass
- [ ] Signed release APK installs on a physical device; manual checklist in TESTING.md done
- [ ] Keystore backed up in two places
