# Firebase setup (Authentication + Cloud Messaging)

1. Go to <https://console.firebase.google.com>, **Add project**, and pick the Google Cloud project you will deploy to (or
   create one). Analytics is optional.
2. **Authentication → Sign-in method**: enable **Email/Password** and **Google**.
3. **Project settings → Your apps → Add app → Android**:
   * Package name `com.techpulse.app`. Debug and release builds use this same package, so one Firebase Android
     app is enough. Register the SHA-1 of **both** the debug key and the release key on it.
   * Add your **SHA-1 and SHA-256** fingerprints (required for Google sign-in):
     `cd android && ./gradlew signingReport` (debug key). For release, use your upload keystore. For Play, use the
     Play App Signing certificate.
   * Download `google-services.json` to `android/app/google-services.json`. It is git-ignored, and CI reads it from the
     `GOOGLE_SERVICES_JSON` secret.
4. **Google sign-in web client ID**: *Authentication → Sign-in method → Google → Web SDK configuration → Web client
   ID* (or `client_type: 3` in `google-services.json`). Put it in `android/local.properties`:
   `techpulse.googleWebClientId=1234-abc.apps.googleusercontent.com`
   Check everything at once: `techpulse check-firebase` (backend). It verifies the Admin credentials against Auth and
   FCM (dry run, no message sent) and prints which sign-in providers are enabled, along with the Google web client ID.
5. **Cloud Messaging**: the FCM HTTP v1 API is enabled with the project. No server key is needed: the backend uses
   OAuth through the service account.
6. **Backend credentials**
   * On Google Cloud (same project) you could rely on the runtime service account, which needs
     `roles/firebasecloudmessaging.admin`.
   * Elsewhere: *Project settings → Service accounts → Generate new private key*. Base64 it into
     `FIREBASE_SERVICE_ACCOUNT_JSON` (keep it in a secret store, never in git or the APK).
7. Set `ALLOWED_EMAILS` / `ADMIN_EMAILS` to your Google/email address. Email/password accounts must verify their
   email before the server accepts them.

Without `google-services.json` the app still builds and opens. It then shows a "Firebase is not configured" message
instead of crashing.
