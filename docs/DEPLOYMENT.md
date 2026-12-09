# Cloud deployment (free tier)

| Piece | Service | Free tier used |
|---|---|---|
| Database | **Neon** PostgreSQL | 100 CU-hours/month, 0.5–1 GB storage, scales to zero after 5 min idle |
| Backend (API + collection + push) | **Render** free web service (Docker), `render.yaml` blueprint | 750 instance-hours/month, sleeps after 15 min without traffic |
| Scheduler | **cron-job.org** (free) | wakes Render and triggers collection |
| Auth + push | **Firebase** Authentication + Cloud Messaging | free |
| AI | **Gemini** API (`gemini-flash-lite-latest`) | pennies, capped by `AI_*_BUDGET_USD` |

```
cron-job.org ──GET /healthz every 10 min──────────▶ Render (keeps the instance awake; no DB access)
cron-job.org ──POST /internal/cron every 30 min───▶ Render ─ collect → process → AI → push (FCM) ─▶ phone
Android app ──HTTPS /v1 (sync, read, bookmark)────▶ Render ──▶ Neon PostgreSQL
```
Render runs `APP_MODE=api`, which has no polling loops. The database is only touched by app requests and by the
cron-triggered cycle, so Neon can scale to zero between cycles. That keeps compute at roughly 40–60 CU-hours a month,
inside the 100 free hours. Push notifications are sent at the end of each cycle.

## 1. Neon (done)
Migrations run automatically at startup. Use the **pooled** host (`-pooler`) in JDBC form:
`DATABASE_URL=jdbc:postgresql://<host>/neondb?sslmode=require&channelBinding=require`, plus `DATABASE_USER` and
`DATABASE_PASSWORD`.

## 2. Render
1. Sign up at <https://render.com> with GitHub (no card needed for free services), and allow access to the
   `TechPulse-AI` repository.
2. **New → Blueprint**, pick the repo. Render reads `render.yaml` and creates `techpulse-api` (free, Singapore).
3. Fill in the secret values it asks for:

   | Key | Value |
   |---|---|
   | `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` | from Neon. Either the JDBC form (without the quotes used in `.env`), or simply Neon's own `postgresql://user:pass@host/db?sslmode=require` string, in which case the user and password can be left empty |
   | `FIREBASE_PROJECT_ID` | `techpulse-ai-fc1d5` |
   | `FIREBASE_SERVICE_ACCOUNT_JSON` | base64 of the Admin SDK key: in PowerShell, `[Convert]::ToBase64String([IO.File]::ReadAllBytes("secrets\firebase-service-account.json"))` |
   | `ALLOWED_EMAILS`, `ADMIN_EMAILS` | your sign-in email |
   | `GEMINI_API_KEY` | Gemini key (`OPENAI_API_KEY` and `GITHUB_TOKEN` optional; leave empty) |

   `CRON_SECRET` is generated automatically. Copy it from *Environment* for step 3.
4. Deploy. The first Docker build takes about 5–8 minutes. Check `https://techpulse-api.onrender.com/healthz` (your
   service URL is shown in the dashboard). Every push to `main` that changes `backend/` redeploys automatically.

## 3. cron-job.org
Sign up at <https://cron-job.org> (free) and create two jobs:

| Title | URL | Schedule | Advanced |
|---|---|---|---|
| techpulse keep-awake | `GET https://<service>.onrender.com/healthz` | every 10 minutes | timeout 30 s |
| techpulse cycle | `POST https://<service>.onrender.com/internal/cron` | every 30 minutes | header `X-Cron-Secret: <CRON_SECRET>`; timeout 30 s |

`/internal/cron` returns `202` right away and runs the cycle in the background. Only one cycle runs at a time.
If the instance was asleep, the first call may time out while it wakes (up to about 1 minute). The next run works.

**Tuning:** for faster alerts, run the cycle every 15–20 minutes, but watch Neon's *Usage → Compute* stay under
100 CU-hours. Each source still respects its own `fetchIntervalMinutes`.

## 4. Point the app at it
`android/local.properties`: `techpulse.apiBaseUrl=https://<service>.onrender.com/`, then rebuild the APK.

## 5. Verify
```bash
curl https://<service>.onrender.com/healthz                       # {"status":"ok"}
curl https://<service>.onrender.com/readyz                        # database reachable
curl -X POST -H "X-Cron-Secret: <secret>" https://<service>.onrender.com/internal/cron   # 202 started
```
Render → Logs shows `cycle collect: N sources` and the processing stats. In the app, sign in and allow notifications. The next cycle
delivers pushes for new items that match your preferences. Admins can also call `POST /v1/admin/test-push` with
their Firebase ID token.

## Limits and notes
* **Render free:** 512 MB RAM and shared CPU. The JVM is tuned (`JAVA_TOOL_OPTIONS`, one source at a time). The instance may be
  restarted at any time; nothing is lost, because all state is in Neon. A cold start takes up to 1 minute. The app shows cached data
  meanwhile and syncs when the server answers.
* **Other hosts:** the same Docker image runs anywhere with `APP_MODE=all`, for example an Oracle Cloud Always Free VM or a
  home server, with no cron service needed because the scheduler and worker loops run inside the process. Avoid `all` on Neon's free
  tier from an always-on host, because its once-a-minute polling keeps the database awake (about 180 CU-hours a month).
* **CI:** GitHub Actions runs backend tests and builds the Android APK. On a private repo, that uses part of the 2,000 free
  minutes a month.

## Estimated monthly cost
| Item | Cost |
|---|---|
| Neon, Render, cron-job.org, Firebase | $0 |
| Gemini Flash-Lite (≈30–80 summaries/day, capped at 40 AI calls per cycle) | ≈ $0.02–0.20 |
| **Total** | **≈ $0** |
