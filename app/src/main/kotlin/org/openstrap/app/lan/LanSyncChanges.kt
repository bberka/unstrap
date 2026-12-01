package org.openstrap.app.lan

import org.json.JSONArray
import org.json.JSONObject
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.export.CSV_TABLES
import org.openstrap.app.export.CsvTable

/**
 * Incremental pull payload for `GET /v1/sync/changes?since=<epoch>`.
 *
 * Queries every table in [CSV_TABLES] over `[since, now]` and emits rows using the exact canonical column names from
 * the CSV backup format so archive tools (such as ZeppBridge) can share one schema mapper across full backups and
 * incremental pulls.
 */
object LanSyncChanges {
    const val DEFAULT_LIMIT = 25_000
    const val MAX_LIMIT = 100_000

    suspend fun query(
        dao: HealthDao,
        sinceEpochSeconds: Long,
        nowEpochSeconds: Long,
        limit: Int = DEFAULT_LIMIT,
    ): JSONObject {
        val clampedSince = sinceEpochSeconds.coerceAtLeast(0L)
        val clampedTo = maxOf(clampedSince, nowEpochSeconds)
        val maxRows = limit.coerceIn(1, MAX_LIMIT)

        var totalRows = 0
        var hasMore = false
        val tablesJson = JSONObject()

        for (table in CSV_TABLES) {
            if (hasMore) break
            val collected = collectTable(table, dao, clampedSince, clampedTo, maxRows - totalRows)
            if (collected.rows.length() > 0) {
                val entry = JSONObject()
                    .put("columns", JSONArray(table.header.split(",")))
                    .put("rows", collected.rows)
                tablesJson.put(table.file.removeSuffix(".csv"), entry)
                totalRows += collected.rows.length()
            }
            if (collected.truncated) {
                hasMore = true
            }
        }

        return JSONObject()
            .put("apiVersion", 1)
            .put("since", clampedSince)
            .put("nextSince", clampedTo)
            .put("hasMore", hasMore)
            .put("rowCount", totalRows)
            .put("tables", tablesJson)
    }

    private class TableResult(val rows: JSONArray, val truncated: Boolean)

    private suspend fun <T> collectTable(
        table: CsvTable<T>,
        dao: HealthDao,
        from: Long,
        to: Long,
        remaining: Int,
    ): TableResult {
        val rows = JSONArray()
        var truncated = false
        table.forEachPage(dao, from, to) { page ->
            if (truncated) return@forEachPage
            for (item in page) {
                if (rows.length() >= remaining) {
                    truncated = true
                    return@forEachPage
                }
                val values = table.row(item)
                val rowJson = JSONArray()
                for (v in values) {
                    rowJson.put(v ?: JSONObject.NULL)
                }
                rows.put(rowJson)
            }
        }
        return TableResult(rows, truncated)
    }
}
