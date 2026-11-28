package com.example.abx.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class AuditLogger(context: Context) {
    private val logFile = File(context.filesDir, "abx_audit_log.jsonl")
    private val seq = AtomicLong(System.currentTimeMillis())
    private val lock = Any()

    private val _entries = MutableStateFlow<List<AuditLogEntry>>(emptyList())
    val entries: StateFlow<List<AuditLogEntry>> = _entries.asStateFlow()

    init {
        loadExisting()
    }

    fun record(
        category: String,
        tier: PrivilegeTier,
        target: String,
        summary: String,
        success: Boolean
    ) {
        val entry = AuditLogEntry(
            id = seq.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            category = category,
            tier = tier,
            target = target,
            summary = summary,
            success = success
        )
        synchronized(lock) {
            val updated = (listOf(entry) + _entries.value).take(250)
            _entries.value = updated
            runCatching {
                val json = JSONObject().apply {
                    put("id", entry.id)
                    put("ts", entry.timestampMs)
                    put("cat", entry.category)
                    put("tier", entry.tier.name)
                    put("target", entry.target)
                    put("summary", entry.summary)
                    put("ok", entry.success)
                }
                logFile.appendText(json.toString() + "\n")
                if (logFile.length() > 256 * 1024) {
                    val trimmed = updated.reversed().joinToString("\n") { e ->
                        JSONObject().apply {
                            put("id", e.id)
                            put("ts", e.timestampMs)
                            put("cat", e.category)
                            put("tier", e.tier.name)
                            put("target", e.target)
                            put("summary", e.summary)
                            put("ok", e.success)
                        }.toString()
                    }
                    logFile.writeText(if (trimmed.isEmpty()) "" else "$trimmed\n")
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
            runCatching { logFile.writeText("") }
        }
    }

    private fun loadExisting() {
        synchronized(lock) {
            if (!logFile.exists()) return
            val parsed = runCatching {
                logFile.readLines()
                    .filter { it.isNotBlank() }
                    .mapNotNull { line ->
                        runCatching {
                            val obj = JSONObject(line)
                            AuditLogEntry(
                                id = obj.optLong("id", 0L),
                                timestampMs = obj.optLong("ts", 0L),
                                category = obj.optString("cat", "GENERAL"),
                                tier = runCatching {
                                    PrivilegeTier.valueOf(obj.optString("tier", PrivilegeTier.APP_USER.name))
                                }.getOrDefault(PrivilegeTier.APP_USER),
                                target = obj.optString("target", "local"),
                                summary = obj.optString("summary", ""),
                                success = obj.optBoolean("ok", true)
                            )
                        }.getOrNull()
                    }
                    .reversed()
                    .take(250)
            }.getOrDefault(emptyList())
            _entries.value = parsed
        }
    }
}
