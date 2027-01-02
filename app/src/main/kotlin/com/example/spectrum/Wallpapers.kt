package com.example.spectrum

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * The app (Prysm) is ONE live wallpaper engine with two modes (Spektrem and Aurora), listed as two entries in the
 * system picker so each shows its own name and thumbnail. Switching mode never needs the system wallpaper picker: the
 * running wallpaper just starts drawing the other mode. The picker is only needed once, to apply it to the home screen.
 */
object Wallpapers {
    enum class Kind(val key: String, val label: String) {
        SPECTRUM("spectrum", "Spectrum"),
        AURORA("aurora", "Aurora");

        fun other() = if (this == SPECTRUM) AURORA else SPECTRUM

        companion object {
            /** "spectrum" / "afterglow" / "royal" are kept so saved settings and old shortcuts still work. */
            fun fromKey(key: String?): Kind? = when (key) {
                "spektrem", "spectrum" -> SPECTRUM
                "aurora", "afterglow", "royal" -> AURORA
                else -> null
            }
        }
    }

    /** The picker entry for a look: "Spektrem" or "Aurora" (both run the same engine). */
    fun component(context: Context, kind: Kind): ComponentName = ComponentName(
        context, if (kind == Kind.AURORA) AuroraWallpaperService::class.java else SpectrumWallpaperService::class.java
    )

    /** True when this app's wallpaper is the current HOME screen live wallpaper. */
    fun isActive(context: Context): Boolean {
        return try {
            val info = WallpaperManager.getInstance(context).wallpaperInfo ?: return false
            info.packageName == context.packageName &&
                (info.serviceName == SpectrumWallpaperService::class.java.name || info.serviceName == AuroraWallpaperService::class.java.name)
        } catch (e: Exception) { false }
    }

    /** Opens the system preview of the wallpaper; the user confirms with "Set wallpaper" (needed once). */
    fun openPreview(activity: Activity, kind: Kind) {
        try {
            activity.startActivity(
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component(activity, kind))
            )
        } catch (e: Exception) {
            activity.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        }
    }
}

/** Which mode the wallpaper draws. Changing it is picked up immediately by the running wallpaper. */
object ModeStore {
    const val FILE = "wallpaper_mode"
    const val KEY = "mode"

    fun get(context: Context): Wallpapers.Kind =
        Wallpapers.Kind.fromKey(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))
            ?: Wallpapers.Kind.SPECTRUM

    fun set(context: Context, kind: Wallpapers.Kind) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, kind.key).apply()
    }
}
