package com.example.spectrum.aurora.gl

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent crash-stage breadcrumb safety & diagnostic ring log for the Aurora OpenGL engine.
 * If a device GPU driver dies natively during a skippable pass (e.g. half-float FBO or blur),
 * the next launch automatically disables that specific stage or safely falls back to Spektrem.
 */
object AuroraDiagnostics {
    private const val TAG = "AuroraEngine"
    private const val PREFS = "aurora_diag_v3"
    private val SKIPPABLE = setOf("halffloat", "blur", "veil", "ribbons", "anchor")

    private val lock = Any()
    private var dir: File? = null
    private var prefs: SharedPreferences? = null
    private val disabled = HashSet<String>()
    private var handlerInstalled = false

    fun init(context: Context) {
        synchronized(lock) {
            if (dir != null) return
            val app = context.applicationContext
            dir = app.filesDir
            val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = sp
            disabled.addAll(sp.getStringSet("disabled", emptySet()) ?: emptySet())

            val stageFile = File(dir, "aurora_stage.txt")
            val last = try { stageFile.readText().trim() } catch (_: Exception) { "" }
            if (last.startsWith("STAGE ")) {
                val stage = last.removePrefix("STAGE ").substringBefore(' ')
                append("previous session ended during stage \"$stage\"")
                sp.edit().putString("crash_stage", stage).apply()
                if (stage in SKIPPABLE) {
                    if (disabled.add(stage)) {
                        sp.edit().putStringSet("disabled", HashSet(disabled)).apply()
                        append("auto-disabled stage \"$stage\" for safety")
                    }
                } else {
                    sp.edit().putBoolean("crash_pending", true).apply()
                }
                try { stageFile.writeText("OK") } catch (_: Exception) {}
            }

            if (!handlerInstalled) {
                handlerInstalled = true
                val prev = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { t, e ->
                    try { error("UNCAUGHT in ${t.name}", e) } catch (_: Throwable) {}
                    prev?.uncaughtException(t, e)
                }
            }
        }
    }

    fun isStageDisabled(name: String): Boolean = synchronized(lock) { name in disabled }

    fun crashPending(): Boolean = synchronized(lock) { prefs?.getBoolean("crash_pending", false) == true }

    fun lastCrashStage(): String = synchronized(lock) { prefs?.getString("crash_stage", "") ?: "" }

    fun clearCrashPending() {
        synchronized(lock) { prefs?.edit()?.putBoolean("crash_pending", false)?.apply() }
    }

    fun reenableAllStages() {
        synchronized(lock) {
            disabled.clear()
            prefs?.edit()?.putStringSet("disabled", emptySet())?.putBoolean("crash_pending", false)?.apply()
            append("all rendering stages re-enabled")
        }
    }

    fun disabledSummary(): String = synchronized(lock) {
        if (disabled.isEmpty()) "none" else disabled.sorted().joinToString(", ")
    }

    fun markStage(name: String, frame: Int = 0) {
        val d = dir ?: return
        try { File(d, "aurora_stage.txt").writeText("STAGE $name $frame") } catch (_: Exception) {}
    }

    fun markStageOk() {
        val d = dir ?: return
        try { File(d, "aurora_stage.txt").writeText("OK") } catch (_: Exception) {}
    }

    fun log(message: String) {
        Log.i(TAG, message)
        synchronized(lock) { append(message) }
    }

    fun error(message: String, t: Throwable? = null) {
        Log.e(TAG, message, t)
        synchronized(lock) {
            val trace = if (t != null) "\n" + Log.getStackTraceString(t).trim() else ""
            append("$message$trace")
        }
    }

    fun readLog(): String = synchronized(lock) {
        val d = dir ?: return "(diagnostics not initialized)"
        try { File(d, "aurora_log.txt").readText().ifBlank { "(empty)" } } catch (_: Exception) { "(empty)" }
    }

    fun clearLog() {
        synchronized(lock) {
            val d = dir ?: return
            try { File(d, "aurora_log.txt").delete() } catch (_: Exception) {}
        }
    }

    private fun append(message: String) {
        val d = dir ?: return
        try {
            val f = File(d, "aurora_log.txt")
            if (f.length() > 60_000) {
                f.writeText(f.readText().takeLast(30_000))
            }
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("$stamp $message\n")
        } catch (_: Exception) {}
    }
}
