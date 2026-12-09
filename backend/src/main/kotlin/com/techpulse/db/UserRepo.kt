package com.techpulse.db

import com.techpulse.domain.Device
import com.techpulse.domain.Preferences
import com.techpulse.domain.User

object UserRepo {
    private fun map(r: Row) = User(
        r.long("id"), r.str("firebase_uid"), r.strN("email"), r.strN("display_name"), r.bool("is_admin"), r.bool("is_active"),
    )

    /** Creates or refreshes the user for a verified Firebase identity. Admin is only ever granted, never revoked here. */
    fun upsert(tx: Tx, uid: String, email: String?, name: String?, grantAdmin: Boolean): User {
        val user = tx.one(
            """
            INSERT INTO users (firebase_uid, email, display_name, is_admin, last_login_at)
            VALUES (?, ?, ?, ?, now())
            ON CONFLICT (firebase_uid) DO UPDATE SET email = EXCLUDED.email,
                display_name = COALESCE(EXCLUDED.display_name, users.display_name),
                is_admin = users.is_admin OR EXCLUDED.is_admin, last_login_at = now()
            RETURNING *
            """.trimIndent(),
            uid, email, name, grantAdmin, map = ::map,
        )!!
        tx.exec(
            "INSERT INTO user_preferences (user_id, data) VALUES (?, ?) ON CONFLICT (user_id) DO NOTHING",
            user.id, Jsonb(DbJson.encodeToString(Preferences())),
        )
        return user
    }

    fun byId(tx: Tx, id: Long): User? = tx.one("SELECT * FROM users WHERE id = ?", id, map = ::map)

    fun activeUsersWithPrefs(tx: Tx): List<Pair<User, Preferences>> = tx.list(
        // LEFT JOIN: a user who has not saved preferences yet still gets the defaults.
        "SELECT u.*, p.data FROM users u LEFT JOIN user_preferences p ON p.user_id = u.id WHERE u.is_active",
    ) { r -> map(r) to (r.strN("data")?.let { DbJson.decodeFromString<Preferences>(it) } ?: Preferences()) }

    fun preferences(tx: Tx, userId: Long): Preferences =
        tx.one("SELECT data FROM user_preferences WHERE user_id = ?", userId) { DbJson.decodeFromString<Preferences>(it.str("data")) }
            ?: Preferences()

    fun savePreferences(tx: Tx, userId: Long, prefs: Preferences) {
        tx.exec(
            """
            INSERT INTO user_preferences (user_id, data, updated_at) VALUES (?, ?, now())
            ON CONFLICT (user_id) DO UPDATE SET data = EXCLUDED.data, updated_at = now()
            """.trimIndent(),
            userId, Jsonb(DbJson.encodeToString(prefs)),
        )
    }
}

object DeviceRepo {
    private fun map(r: Row) = Device(r.long("id"), r.long("user_id"), r.str("fcm_token"), r.instantN("invalidated_at"))

    /**
     * Registers or refreshes an FCM token. A token is unique per app install; if it moves to another account
     * (sign-out/sign-in), ownership moves with it so pushes never go to the previous user.
     */
    fun register(tx: Tx, userId: Long, token: String, appVersion: String?, deviceName: String?): Device = tx.one(
        """
        INSERT INTO devices (user_id, fcm_token, app_version, device_name, last_seen_at)
        VALUES (?, ?, ?, ?, now())
        ON CONFLICT (fcm_token) DO UPDATE SET user_id = EXCLUDED.user_id, app_version = EXCLUDED.app_version,
            device_name = EXCLUDED.device_name, last_seen_at = now(), invalidated_at = NULL, invalid_reason = NULL
        RETURNING *
        """.trimIndent(),
        userId, token, appVersion, deviceName, map = ::map,
    )!!

    fun unregister(tx: Tx, userId: Long, token: String): Boolean =
        tx.exec("DELETE FROM devices WHERE user_id = ? AND fcm_token = ?", userId, token) == 1

    fun active(tx: Tx, userId: Long): List<Device> =
        tx.list("SELECT * FROM devices WHERE user_id = ? AND invalidated_at IS NULL", userId, map = ::map)

    fun invalidate(tx: Tx, deviceId: Long, reason: String) {
        tx.exec("UPDATE devices SET invalidated_at = now(), invalid_reason = ? WHERE id = ?", reason.take(200), deviceId)
        // Stop retrying anything else queued for this token.
        tx.exec(
            "UPDATE notification_deliveries SET status = 'cancelled', updated_at = now(), last_error = 'device token invalid' WHERE device_id = ? AND status = 'pending'",
            deviceId,
        )
    }
}
