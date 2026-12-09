package com.techpulse.ai

import com.techpulse.db.Tx

data class AiSpend(val today: Double, val month: Double, val callsToday: Int, val failuresToday: Int)

object AiUsageRepo {
    fun record(
        tx: Tx, provider: String, model: String, purpose: String, input: Int, output: Int, cost: Double,
        success: Boolean, error: String?,
    ) {
        tx.exec(
            """
            INSERT INTO ai_usage (provider, model, purpose, input_tokens, output_tokens, cost_usd, success, error)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            provider, model, purpose, input, output, java.math.BigDecimal.valueOf(cost), success, error?.take(500),
        )
    }

    /** Spend in UTC calendar day / month. */
    fun spend(tx: Tx): AiSpend = tx.one(
        """
        SELECT
          COALESCE(SUM(cost_usd) FILTER (WHERE created_at >= date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC'), 0) AS today,
          COALESCE(SUM(cost_usd), 0) AS month,
          COUNT(*) FILTER (WHERE created_at >= date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC') AS calls_today,
          COUNT(*) FILTER (WHERE NOT success AND created_at >= date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC') AS failures_today
        FROM ai_usage
        WHERE created_at >= date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC'
        """.trimIndent(),
    ) { r -> AiSpend(r.double("today"), r.double("month"), r.int("calls_today"), r.int("failures_today")) }!!
}
