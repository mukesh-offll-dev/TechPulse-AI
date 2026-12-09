package com.techpulse.app.data

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Firebase is configured by google-services.json at build time. When it is missing the app still runs and
 * explains what is missing instead of crashing.
 */
@Singleton
class FirebaseGate @Inject constructor(@ApplicationContext context: Context) {
    val available: Boolean = runCatching { FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null }
        .getOrDefault(false)

    val auth: FirebaseAuth? = if (available) FirebaseAuth.getInstance() else null
    val messaging: FirebaseMessaging? = if (available) FirebaseMessaging.getInstance() else null
}
