package com.stealthtranslate.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.stealthtranslate.R
import com.stealthtranslate.app.MainActivity

/**
 * Home-screen widget showing the last translation produced in the app.
 * Tapping it opens the translator. Updates are pushed by the app after each
 * successful translation ([updateAll]); the system period is disabled so the
 * widget never wakes up on its own.
 */
class TranslateWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (id in appWidgetIds) {
            render(context, manager, id)
        }
    }

    companion object {
        const val PREFS = "widget_prefs"
        const val KEY_INPUT = "last_input"
        const val KEY_OUTPUT = "last_output"

        fun saveLast(context: Context, input: String, output: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_INPUT, input)
                .putString(KEY_OUTPUT, output)
                .apply()
            updateAll(context)
        }

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                Intent(context, TranslateWidget::class.java),
            )
            if (ids.isEmpty()) return
            val provider = TranslateWidget()
            for (id in ids) {
                provider.render(context, manager, id)
            }
        }

        private fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val input = prefs.getString(KEY_INPUT, "") ?: ""
            val output = prefs.getString(KEY_OUTPUT, "") ?: ""
            val views = RemoteViews(context.packageName, R.layout.widget_translate)
            views.setTextViewText(
                R.id.widget_input,
                if (input.isBlank()) "Sin traducciones todavía" else input,
            )
            views.setTextViewText(R.id.widget_output, output)
            val open = PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_output, open)
            views.setOnClickPendingIntent(R.id.widget_input, open)
            manager.updateAppWidget(id, views)
        }
    }
}
