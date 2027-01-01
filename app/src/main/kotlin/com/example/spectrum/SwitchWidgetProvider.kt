package com.example.spectrum

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.spectrum.aurora.gl.AuroraDiagnostics

/**
 * 1x1 home-screen widget. It says which mode a tap switches to ("Switch to / Aurora") and, with the wallpaper
 * applied, flips the running wallpaper to that mode instantly. No picker, and nothing is set for the lock screen.
 */
class SwitchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, build(context))
    }

    companion object {
        private const val COLOR_SPEKTREM = 0xFF38BDF8.toInt()
        private const val COLOR_AURORA = 0xFFFF9F43.toInt()

        private fun build(context: Context): RemoteViews {
            val applied = Wallpapers.isActive(context)
            val now = ModeStore.get(context)
            val next = now.other()
            val views = RemoteViews(context.packageName, R.layout.widget_switch)
            if (applied) {
                views.setTextViewText(R.id.widget_title, "Switch to")
                views.setTextViewText(R.id.widget_next, next.label)
                views.setTextColor(R.id.widget_next, if (next == Wallpapers.Kind.SPECTRUM) COLOR_SPEKTREM else COLOR_AURORA)
                views.setTextViewText(R.id.widget_now, "now: " + now.label)
            } else {
                views.setTextViewText(R.id.widget_title, "Set wallpaper")
                views.setTextViewText(R.id.widget_next, now.label)
                views.setTextColor(R.id.widget_next, if (now == Wallpapers.Kind.SPECTRUM) COLOR_SPEKTREM else COLOR_AURORA)
                views.setTextViewText(R.id.widget_now, "tap to apply")
            }
            val intent = Intent(context, SetupActivity::class.java)
                .putExtra(SetupActivity.EXTRA_TARGET, "toggle")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            return views
        }

        /** Redraws every placed widget (call when the mode or the active wallpaper may have changed). */
        fun refresh(context: Context) {
            try {
                val app = context.applicationContext
                val manager = AppWidgetManager.getInstance(app)
                val ids = manager.getAppWidgetIds(ComponentName(app, SwitchWidgetProvider::class.java))
                if (ids.isNotEmpty()) for (id in ids) manager.updateAppWidget(id, build(app))
            } catch (e: Exception) {
                AuroraDiagnostics.error("widget refresh failed", e)
            }
        }
    }
}
