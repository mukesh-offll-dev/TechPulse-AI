package com.techpulse.pipeline

import com.techpulse.db.Db
import org.slf4j.LoggerFactory

/**
 * Retention so a personal deployment fits comfortably in a free-tier PostgreSQL (Neon: 0.5 GB).
 * Anything a user has in their inbox is kept; raw collected text is dropped once processed.
 */
object Maintenance {
    private val log = LoggerFactory.getLogger(Maintenance::class.java)

    fun runOnce(db: Db) {
        val counts = db.tx {
            linkedMapOf(
                "rawContentCleared" to exec(
                    "UPDATE raw_items SET content = NULL, payload = NULL WHERE status <> 'pending' AND content IS NOT NULL AND fetched_at < now() - interval '3 days'",
                ),
                "rawDeleted" to exec(
                    "DELETE FROM raw_items WHERE status IN ('duplicate', 'rejected', 'failed') AND fetched_at < now() - interval '60 days'",
                ),
                "itemsDeleted" to exec(
                    """
                    DELETE FROM items i WHERE i.created_at < now() - interval '90 days'
                      AND NOT EXISTS (SELECT 1 FROM notifications n WHERE n.item_id = i.id)
                      AND NOT EXISTS (SELECT 1 FROM jobs j WHERE j.item_id = i.id AND j.status = 'open')
                    """.trimIndent(),
                ),
                "fetchLogsDeleted" to exec("DELETE FROM fetch_logs WHERE started_at < now() - interval '30 days'"),
                "attemptsDeleted" to exec("DELETE FROM delivery_attempts WHERE attempted_at < now() - interval '30 days'"),
                "aiUsageDeleted" to exec("DELETE FROM ai_usage WHERE created_at < now() - interval '400 days'"),
                // Leases left behind by a crashed process.
                "leasesReleased" to exec("UPDATE sources SET lease_owner = NULL, lease_until = NULL WHERE lease_until < now() - interval '1 hour'"),
            )
        }
        log.info("maintenance: {}", counts)
    }
}
