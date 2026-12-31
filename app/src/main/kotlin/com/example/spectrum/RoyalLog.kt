package com.example.spectrum

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small on-device diagnostics for the Royal wallpaper, readable from the app screen ("Copy log").
 *  - [log] / [error]: lines in royal_log.txt (last ~30 KB kept).
 *  - [stage]: breadcrumb written during start-up and the first few frames. If the process dies (a native
 *    GPU crash leaves no Java exception) the next start finds the breadcrumb, records where it died, and
 *    switches that effect off when it is a skippable one (blur, shape, waves, darken, fixedsize = the system
 *    scaling of the surface, replaced by in-app scaling).
 *  - an uncaught-exception handler that writes the stack trace before the process ends.
 */
object RoyalLog {
    private const val TAG = "RoyalLog"
    private const val PREFS = "royal_diag"
    private val SKIPPABLE = setOf("blur", "shape", "waves", "darken", "fixedsize", "compfx")
    private val lock = Any()
    private var dir: File? = null
    private var prefs: android.content.SharedPreferences? = null
    private val disabled = HashSet<String>()
    private var handlerInstalled = false

    fun init(context: Context) {
        synchronized(lock) {
            if (dir != null) return
            val app = context.applicationContext
            dir = app.filesDir
            prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            disabled.addAll(prefs!!.getStringSet("disabled", emptySet()) ?: emptySet())
            val last = try { File(dir, "royal_stage.txt").readText().trim() } catch (e: Exception) { "" }
            if (last.startsWith("STAGE ")) {
                val name = last.removePrefix("STAGE ").substringBefore(' ')
                append("previous run ended while in stage \"$name\" (crash or kill during start-up)")
                prefs!!.edit().putString("crash_stage", name).apply()
                if (name in SKIPPABLE) {
                    if (disabled.add(name)) {
                        prefs!!.edit().putStringSet("disabled", HashSet(disabled)).apply()
                        append("effect \"$name\" switched off from now on (use Re-enable effects to undo)")
                    }
                } else {
                    prefs!!.edit().putBoolean("crash_pending", true).apply()   // the wallpaper goes back to Spectrum
                }
                try { File(dir, "royal_stage.txt").writeText("OK") } catch (ignored: Exception) {}   // marker handled
            }
            if (!handlerInstalled) {
                handlerInstalled = true
                val previous = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { t, e ->
                    try { error("UNCAUGHT in thread ${t.name}", e) } catch (ignored: Throwable) {}
                    previous?.uncaughtException(t, e)
                }
            }
        }
    }

    fun isDisabled(name: String): Boolean = synchronized(lock) { name in disabled }

    /** True when the app died in Aurora at a stage that cannot be skipped and nobody has tried again since. */
    fun crashPending(): Boolean = synchronized(lock) { prefs?.getBoolean("crash_pending", false) == true }

    /** The stage Aurora was in when the app last died ("" if it never did). */
    fun lastCrashStage(): String = synchronized(lock) { prefs?.getString("crash_stage", "") ?: "" }

    /** Called when the user explicitly picks Aurora again. */
    fun clearCrash() {
        synchronized(lock) { prefs?.edit()?.putBoolean("crash_pending", false)?.apply() }
    }

    fun reenableEffects() {
        synchronized(lock) {
            disabled.clear()
            prefs?.edit()?.putStringSet("disabled", HashSet<String>())?.apply()
            append("all effects re-enabled")
        }
    }

    fun disabledList(): String = synchronized(lock) { if (disabled.isEmpty()) "none" else disabled.sorted().joinToString(", ") }

    /** Breadcrumb: where the wallpaper is right now (only call during start-up / the first frames). */
    fun stage(name: String, frame: Int = 0) {
        val d = dir ?: return
        try { File(d, "royal_stage.txt").writeText("STAGE $name $frame") } catch (ignored: Exception) {}
    }

    fun stageOk() {
        val d = dir ?: return
        try { File(d, "royal_stage.txt").writeText("OK") } catch (ignored: Exception) {}
    }

    fun log(message: String) {
        Log.i(TAG, message)
        synchronized(lock) { append(message) }
    }

    fun error(message: String, t: Throwable? = null) {
        Log.e(TAG, message, t)
        synchronized(lock) {
            append(message + if (t != null) "\n" + Log.getStackTraceString(t).trim() else "")
        }
    }

    fun read(): String = synchronized(lock) {
        val d = dir ?: return "(log not started yet)"
        try { File(d, "royal_log.txt").readText().ifBlank { "(empty)" } } catch (e: Exception) { "(empty)" }
    }

    fun clear() {
        synchronized(lock) {
            val d = dir ?: return
            try { File(d, "royal_log.txt").delete() } catch (ignored: Exception) {}
        }
    }

    private fun append(message: String) {
        val d = dir ?: return
        try {
            val f = File(d, "royal_log.txt")
            if (f.length() > 60_000) { val keep = f.readText().takeLast(30_000); f.writeText(keep) }
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("$stamp $message\n")
        } catch (ignored: Exception) {}
    }
}
