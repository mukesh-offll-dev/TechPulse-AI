package com.techpulse.auth

import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.techpulse.config.AppConfig
import com.techpulse.db.Db
import com.techpulse.db.UserRepo
import com.techpulse.domain.User
import org.slf4j.LoggerFactory
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

data class VerifiedIdentity(val uid: String, val email: String?, val emailVerified: Boolean, val name: String?)

fun interface TokenVerifier {
    /** Returns the identity for a valid, unexpired token; null otherwise. */
    fun verify(idToken: String): VerifiedIdentity?
}

class FirebaseTokenVerifier(app: FirebaseApp) : TokenVerifier {
    private val auth = FirebaseAuth.getInstance(app)
    private val log = LoggerFactory.getLogger(FirebaseTokenVerifier::class.java)

    override fun verify(idToken: String): VerifiedIdentity? = try {
        val t = auth.verifyIdToken(idToken)
        VerifiedIdentity(t.uid, t.email?.lowercase(), t.isEmailVerified, t.name)
    } catch (e: FirebaseAuthException) {
        log.debug("rejected id token: {}", e.authErrorCode)
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}

object FirebaseInit {
    private val log = LoggerFactory.getLogger(FirebaseInit::class.java)

    /**
     * Initializes Firebase Admin from FIREBASE_SERVICE_ACCOUNT_JSON (raw or base64) or, when absent, from
     * Application Default Credentials (e.g. the Cloud Run service account). Returns null if not configured.
     */
    fun init(cfg: AppConfig): FirebaseApp? {
        FirebaseApp.getApps().firstOrNull()?.let { return it }
        val credentials = cfg.firebaseServiceAccountJson?.let { raw ->
            val json = if (raw.trimStart().startsWith("{")) raw else String(Base64.getDecoder().decode(raw.trim()))
            GoogleCredentials.fromStream(json.byteInputStream())
        } ?: if (cfg.firebaseProjectId != null) {
            runCatching { GoogleCredentials.getApplicationDefault() }.getOrElse {
                log.warn("FIREBASE_PROJECT_ID set but no credentials found: {}", it.message)
                return null
            }
        } else return null

        val options = FirebaseOptions.builder().setCredentials(credentials).apply {
            cfg.firebaseProjectId?.let { setProjectId(it) }
        }.build()
        return FirebaseApp.initializeApp(options)
    }
}

class AuthException(val status: Int, val code: String, message: String) : Exception(message)

/** Verifies bearer tokens, enforces the optional email allowlist and maps identities to users. */
class AuthService(
    private val verifier: TokenVerifier,
    private val db: Db,
    private val allowedEmails: Set<String>,
    private val adminEmails: Set<String>,
) {
    private data class Cached(val user: User, val expiresAt: Long)
    private val cache = ConcurrentHashMap<String, Cached>()

    fun authenticate(authorizationHeader: String?): User {
        val token = authorizationHeader?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
            ?.takeIf { it.isNotEmpty() && it.length < 8192 }
            ?: throw AuthException(401, "unauthenticated", "missing bearer token")
        val id = verifier.verify(token) ?: throw AuthException(401, "unauthenticated", "invalid or expired token")

        val email = id.email
        if (allowedEmails.isNotEmpty() && (email == null || !id.emailVerified || email !in allowedEmails)) {
            throw AuthException(403, "not_allowed", "this account is not allowed to use this server")
        }
        val now = System.currentTimeMillis()
        cache[id.uid]?.takeIf { it.expiresAt > now && it.user.email == email }?.let { return it.user }

        val grantAdmin = email != null && id.emailVerified && email in adminEmails
        val user = db.tx { UserRepo.upsert(this, id.uid, email, id.name, grantAdmin) }
        if (!user.isActive) throw AuthException(403, "disabled", "account disabled")
        cache[id.uid] = Cached(user, now + 5 * 60_000)
        return user
    }
}
