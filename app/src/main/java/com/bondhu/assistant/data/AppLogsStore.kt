package com.bondhu.assistant.data

import android.content.Context
import com.bondhu.assistant.model.ActivityLogItem
import com.bondhu.assistant.model.NetworkAuditItem
import com.bondhu.assistant.model.ReminderItem
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Lightweight JSON-backed local store for reminders, family activity log,
 * and the transparent "What Went Online?" audit log.
 * Bounded to recent entries so memory and storage stay tiny on 4 GB phones.
 */
class AppLogsStore(context: Context) {
    private val prefs = context.getSharedPreferences("bondhu_logs", Context.MODE_PRIVATE)

    // ----- Reminders -----
    fun loadReminders(): List<ReminderItem> {
        val raw = prefs.getString(KEY_REMINDERS, "") ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        ReminderItem(
                            id = obj.getString("id"),
                            title = obj.getString("title"),
                            hour = obj.getInt("hour"),
                            minute = obj.getInt("minute"),
                            category = obj.optString("category", "MEDICINE"),
                            repeatDaily = obj.optBoolean("repeatDaily", true),
                            enabled = obj.optBoolean("enabled", true),
                            lastTakenDate = obj.optString("lastTakenDate", "")
                        )
                    )
                }
            }.sortedWith(compareBy({ it.hour }, { it.minute }))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveReminders(list: List<ReminderItem>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("hour", item.hour)
                    put("minute", item.minute)
                    put("category", item.category)
                    put("repeatDaily", item.repeatDaily)
                    put("enabled", item.enabled)
                    put("lastTakenDate", item.lastTakenDate)
                }
            )
        }
        prefs.edit().putString(KEY_REMINDERS, arr.toString()).apply()
    }

    fun addReminder(title: String, hour: Int, minute: Int, category: String = "MEDICINE"): ReminderItem {
        val item = ReminderItem(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            category = category
        )
        saveReminders(loadReminders() + item)
        return item
    }

    fun deleteReminder(id: String) {
        saveReminders(loadReminders().filterNot { it.id == id })
    }

    fun markReminderTaken(id: String, dateKey: String) {
        val updated = loadReminders().map {
            if (it.id == id) it.copy(lastTakenDate = dateKey) else it
        }
        saveReminders(updated)
    }

    // ----- Activity History -----
    fun loadActivity(): List<ActivityLogItem> {
        val raw = prefs.getString(KEY_ACTIVITY, "") ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        ActivityLogItem(
                            id = obj.getString("id"),
                            timestampMs = obj.getLong("timestampMs"),
                            summary = obj.getString("summary"),
                            source = obj.optString("source", "OFFLINE")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun logActivity(summary: String, source: String) {
        val next = listOf(
            ActivityLogItem(
                id = UUID.randomUUID().toString(),
                timestampMs = System.currentTimeMillis(),
                summary = summary,
                source = source
            )
        ) + loadActivity()
        val trimmed = next.take(MAX_LOG_ITEMS)
        val arr = JSONArray()
        trimmed.forEach {
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("timestampMs", it.timestampMs)
                    put("summary", it.summary)
                    put("source", it.source)
                }
            )
        }
        prefs.edit().putString(KEY_ACTIVITY, arr.toString()).apply()
    }

    fun clearActivity() {
        prefs.edit().remove(KEY_ACTIVITY).apply()
    }

    // ----- "What Went Online?" Privacy Audit Log -----
    fun loadNetworkAudit(): List<NetworkAuditItem> {
        val raw = prefs.getString(KEY_NETWORK_AUDIT, "") ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        NetworkAuditItem(
                            id = obj.getString("id"),
                            timestampMs = obj.getLong("timestampMs"),
                            provider = obj.getString("provider"),
                            model = obj.optString("model", ""),
                            sanitizedPayload = obj.getString("sanitizedPayload"),
                            redactionCount = obj.optInt("redactionCount", 0),
                            status = obj.optString("status", "OK")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun logNetworkAudit(
        provider: String,
        model: String,
        sanitizedPayload: String,
        redactionCount: Int,
        status: String
    ) {
        val next = listOf(
            NetworkAuditItem(
                id = UUID.randomUUID().toString(),
                timestampMs = System.currentTimeMillis(),
                provider = provider,
                model = model,
                sanitizedPayload = sanitizedPayload.take(3500),
                redactionCount = redactionCount,
                status = status
            )
        ) + loadNetworkAudit()
        val trimmed = next.take(MAX_LOG_ITEMS)
        val arr = JSONArray()
        trimmed.forEach {
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("timestampMs", it.timestampMs)
                    put("provider", it.provider)
                    put("model", it.model)
                    put("sanitizedPayload", it.sanitizedPayload)
                    put("redactionCount", it.redactionCount)
                    put("status", it.status)
                }
            )
        }
        prefs.edit().putString(KEY_NETWORK_AUDIT, arr.toString()).apply()
    }

    fun clearNetworkAudit() {
        prefs.edit().remove(KEY_NETWORK_AUDIT).apply()
    }

    companion object {
        private const val KEY_REMINDERS = "reminders_v1"
        private const val KEY_ACTIVITY = "activity_v1"
        private const val KEY_NETWORK_AUDIT = "network_audit_v1"
        private const val MAX_LOG_ITEMS = 100
    }
}
