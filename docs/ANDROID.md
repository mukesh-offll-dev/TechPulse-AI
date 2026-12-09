# Android app: build and APK

Requirements: Android Studio (2026.x) or the command-line SDK with platform `android-37.2`, JDK 17+.
Min SDK 26, target SDK 36, compile SDK 37.2. Built with AGP 9.5, Kotlin 2.5, Compose BOM 2026.12, Hilt 2.61, Room 2.8.

## Configure
`android/local.properties` (git-ignored):
```properties
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
techpulse.apiBaseUrl=https://techpulse-api.onrender.com/
techpulse.googleWebClientId=1234-abc.apps.googleusercontent.com
# optional, debug builds only (emulator -> backend on your PC):
techpulse.debugApiBaseUrl=http://10.0.2.2:8080/
```
Also add `app/google-services.json` (see [FIREBASE.md](FIREBASE.md)).

## Build
```bash
cd android
./gradlew :app:testDebugUnitTest            # JVM unit tests
./gradlew :app:assembleDebug                # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:connectedDebugAndroidTest    # Room, permission and deep-link tests on a device/emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Release APK
```bash
keytool -genkeypair -v -keystore techpulse-release.jks -alias techpulse -keyalg RSA -keysize 4096 -validity 10000
```
Then add to `local.properties` (or pass with `-P`):
```properties
techpulse.keystore=C:/keys/techpulse-release.jks
techpulse.keystorePassword=...
techpulse.keyAlias=techpulse
techpulse.keyPassword=...
```
`./gradlew :app:assembleRelease` produces `app/build/outputs/apk/release/app-release.apk` (minified, resources shrunk).
Back up the keystore: without it you cannot ship updates. In CI, the *Android CI* workflow (manual run with
`release: true`) builds a signed APK from the `ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASSWORD` /
`ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD` secrets.

## Behaviour notes
* **Notifications permission** (Android 13+) is requested once from the inbox. When denied, everything still lands in the
  inbox, and Settings links to the system page.
* **Background limits:** pushes are high-priority FCM data messages for critical/high, normal otherwise. If the user
  force-stops the app, Android blocks FCM delivery until it is opened again. The hourly WorkManager sync and the
  server-side inbox mean nothing is lost. Aggressive OEM battery savers (Xiaomi, Oppo, Vivo, etc.) may need
  "no restrictions" for TechPulse.
* **Offline:** all synced notifications are in Room. Read/bookmark actions work offline and upload later.
* **Reinstall / new phone:** sign in and the full history syncs back from the server.
