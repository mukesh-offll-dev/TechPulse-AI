package com.techpulse.app.data.remote

import com.google.android.gms.tasks.Tasks
import com.techpulse.app.data.FirebaseGate
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Supplies Firebase ID tokens. Network calls run on OkHttp threads, so blocking on the Task is safe here. */
@Singleton
class IdTokenProvider @Inject constructor(private val firebase: FirebaseGate) {
    fun token(forceRefresh: Boolean): String? {
        val user = firebase.auth?.currentUser ?: return null
        return runCatching { Tasks.await(user.getIdToken(forceRefresh), 20, TimeUnit.SECONDS).token }.getOrNull()
    }
}

class AuthInterceptor(private val tokens: IdTokenProvider) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = tokens.token(forceRefresh = false)
        val req = if (token != null) chain.request().newBuilder().header("Authorization", "Bearer $token").build() else chain.request()
        return chain.proceed(req)
    }
}

/** On 401, retry once with a freshly minted token (handles expiry and revoked sessions). */
class TokenRefreshAuthenticator(private val tokens: IdTokenProvider) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.priorResponse != null) return null
        val fresh = tokens.token(forceRefresh = true) ?: return null
        return response.request.newBuilder().header("Authorization", "Bearer $fresh").build()
    }
}
