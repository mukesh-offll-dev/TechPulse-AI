# TechPulse AI

A personal, notification-first technology intelligence system. A Kotlin backend continuously watches official
sources — AI labs, big-tech and cloud blogs, release feeds, security advisories, research feeds and company job
boards — then deduplicates, summarizes (Gemini/OpenAI, with strict validation), scores relevance against your
preferences and pushes what matters to a native Android app.

```
backend/   Kotlin · Ktor · PostgreSQL (Neon) · Flyway · Firebase Admin · OkHttp/ROME/jsoup
android/   Kotlin · Jetpack Compose · Material 3 · Hilt · Room · Paging · WorkManager · Retrofit · FCM
docs/      Architecture, API, deployment, Firebase, Android/APK, testing, sources, release checklist
```

The backend runs on its own in the cloud (Render free tier + cron-job.org + Neon). It does not need your PC or the
phone to be online.

## Quick start (local)

```bash
cp .env.example .env          # fill in DATABASE_*, FIREBASE_*, ALLOWED_EMAILS, AI keys
cd backend
./gradlew test                # 61 tests on embedded PostgreSQL, all external services mocked
./gradlew liveSmoke           # optional: collects every registry source from the real internet
./gradlew installDist
set -a; . ../.env; set +a
./build/install/techpulse/bin/techpulse all     # API on :8080 + scheduler + worker
```

Android: open `android/` in Android Studio, add `app/google-services.json`, and set `techpulse.apiBaseUrl` in
`android/local.properties`. Then run the app. See [docs/ANDROID.md](docs/ANDROID.md).

## Documentation

| Topic | File |
|---|---|
| Architecture, pipeline, data model, security | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| REST API | [docs/API.md](docs/API.md) |
| Cloud deployment and operating costs | [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) |
| Firebase setup (Auth + FCM) | [docs/FIREBASE.md](docs/FIREBASE.md) |
| Android build, APK, signing | [docs/ANDROID.md](docs/ANDROID.md) |
| Source registry, verified endpoints, limitations | [docs/SOURCES.md](docs/SOURCES.md) |
| Testing | [docs/TESTING.md](docs/TESTING.md) |
| Release checklist | [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md) |

## Screenshots

| Inbox | Detail | Job | Preferences |
|---|---|---|---|
| ![Inbox](docs/screenshots/inbox-dark.png) | ![Detail](docs/screenshots/detail-dark.png) | ![Job](docs/screenshots/job-dark.png) | ![Preferences](docs/screenshots/preferences-dark.png) |
| ![Inbox light](docs/screenshots/inbox-light.png) | ![Settings](docs/screenshots/settings-dark.png) | ![Onboarding](docs/screenshots/onboarding-dark.png) | ![Sign in](docs/screenshots/auth-dark.png) |

Screenshots are produced by `ScreenshotTest` (`./gradlew :app:connectedDebugAndroidTest`) on an emulator.
