package com.ar.dosarcusina.app.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.ar.dosarcusina.app.DosarApplication
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.app.sideeffects.OutsideAppLock
import com.ar.dosarcusina.app.sideeffects.WidgetCompletionQueue
import com.ar.dosarcusina.app.sideeffects.WidgetStateMeta
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.widgets.WidgetContent
import com.ar.dosarcusina.core.widgets.WidgetFeed
import com.ar.dosarcusina.core.widgets.WidgetLayout
import com.ar.dosarcusina.core.widgets.WidgetRow
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.PersistenceLog
import java.io.File

/**
 * Home Screen „Urmează” widget matching iOS `UpcomingWidget`: small (1 row + „Gata” below) and
 * medium (2 rows + „Gata” beside each), respecting section locks and `closesInTheApp`, as the iPhone's widget.
 */
class UpcomingWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateWidgets(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        updateWidgets(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, UpcomingWidgetProvider::class.java))
            if (ids.isEmpty()) return
            updateWidgets(context, manager, ids)
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
        ) {
            val places = (context.applicationContext as? DosarApplication)?.graph?.places
                ?: AppPlaces.under(context.filesDir, context.cacheDir)
            val log = (context.applicationContext as? DosarApplication)?.graph?.log ?: PersistenceLog {}
            val stateMeta = WidgetStateMeta.read(places.widgets, log)
            val feedFile = File(places.widgets, WidgetFeed.FILE_NAME)
            val feed = JsonFileStore.readText(feedFile, log, "Reading widget feed")?.let(WidgetFeed::decode)
            val pending = WidgetCompletionQueue.inFolder(places.widgets, log).all()
            val today = DosarCalendar.today()
            val rows = WidgetContent.rows(
                feed = feed,
                completed = pending,
                today = today,
                limit = WidgetLayout.ROW_LIMIT,
            )

            for (appWidgetId in appWidgetIds) {
                val options = manager.getAppWidgetOptions(appWidgetId)
                val minWidthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110)
                val family = WidgetLayout.familyForWidthDp(minWidthDp)
                // Upright on a phone the widget is its least width and its most height.
                val heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
                val shown = when (family) {
                    WidgetLayout.Family.SMALL -> WidgetLayout.SMALL_ROWS
                    WidgetLayout.Family.MEDIUM ->
                        WidgetLayout.mediumRows(heightDp, context.resources.configuration.fontScale)
                }
                val views = buildViews(context, stateMeta, rows, family, shown)
                manager.updateAppWidget(appWidgetId, views)
            }
        }

        private fun buildViews(
            context: Context,
            meta: WidgetStateMeta,
            rows: List<WidgetRow>,
            family: WidgetLayout.Family,
            shown: Int,
        ): RemoteViews {
            if (OutsideAppLock.protects(meta.appLockOn)) {
                return buildEmptyViews(
                    context = context,
                    title = Word.app("Dosar cu Șină e blocat").written(),
                    subtitle = Word.app(
                        "Dosar cu Șină e protejat cu Face ID. Deschide aplicația ca să vezi termenele.",
                    ).written(),
                    routeUrl = "dosarcusina://upcoming",
                )
            }
            if (!meta.hasOpenedOnce) {
                return buildEmptyViews(
                    context = context,
                    title = Word.widgets("Urmează").written(),
                    subtitle = Word.widgets("Deschide Dosar cu Șină o dată ca să apară aici.").written(),
                    routeUrl = "dosarcusina://upcoming",
                )
            }
            val visible = rows.take(shown)
            if (visible.isEmpty()) {
                return buildEmptyViews(
                    context = context,
                    title = Word.widgets("Nimic de făcut acum").written(),
                    subtitle = Word.widgets("Ce urmează apare aici.").written(),
                    routeUrl = "dosarcusina://upcoming",
                )
            }
            return when (family) {
                WidgetLayout.Family.SMALL -> buildSmallViews(context, visible.first())
                WidgetLayout.Family.MEDIUM -> buildMediumViews(context, visible)
            }
        }

        private fun buildEmptyViews(
            context: Context,
            title: String,
            subtitle: String,
            routeUrl: String,
        ): RemoteViews = RemoteViews(context.packageName, R.layout.widget_upcoming_empty).apply {
            setTextViewText(R.id.widget_empty_title, title)
            setTextViewText(R.id.widget_empty_subtitle, subtitle)
            setOnClickPendingIntent(R.id.widget_root, openRoutePendingIntent(context, routeUrl, title.hashCode()))
        }

        private fun buildSmallViews(context: Context, row: WidgetRow): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_upcoming_small).apply {
                setTextViewText(R.id.widget_small_title, row.title)
                if (row.subtitle.isNullOrBlank()) {
                    setViewVisibility(R.id.widget_small_subtitle, View.GONE)
                } else {
                    setViewVisibility(R.id.widget_small_subtitle, View.VISIBLE)
                    setTextViewText(R.id.widget_small_subtitle, row.subtitle)
                }
                setTextViewText(R.id.widget_small_when, row.whenText)
                setWhenColor(context, R.id.widget_small_when, row)
                setOnClickPendingIntent(
                    R.id.widget_row_link,
                    openRoutePendingIntent(context, row.deepLink, row.id.hashCode()),
                )
                if (row.canComplete) {
                    setViewVisibility(R.id.widget_small_done, View.VISIBLE)
                    setTextViewText(R.id.widget_small_done, Word.widgets("Gata").written())
                    setContentDescription(
                        R.id.widget_small_done,
                        Word.widgets("Marchează %@ ca rezolvat", Word.text(row.title)).written(),
                    )
                    setOnClickPendingIntent(R.id.widget_small_done, doneActionPendingIntent(context, row))
                } else {
                    setViewVisibility(R.id.widget_small_done, View.GONE)
                }
            }

        private fun buildMediumViews(context: Context, rows: List<WidgetRow>): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_upcoming_medium).apply {
                setTextViewText(R.id.widget_medium_header, Word.widgets("Urmează").written())
                bindMediumSlot(
                    context = context,
                    row = rows.getOrNull(0),
                    rowContainerId = R.id.widget_row_0,
                    linkId = R.id.widget_row_0_link,
                    titleId = R.id.widget_row_0_title,
                    whenId = R.id.widget_row_0_when,
                    doneId = R.id.widget_row_0_done,
                )
                bindMediumSlot(
                    context = context,
                    row = rows.getOrNull(1),
                    rowContainerId = R.id.widget_row_1,
                    linkId = R.id.widget_row_1_link,
                    titleId = R.id.widget_row_1_title,
                    whenId = R.id.widget_row_1_when,
                    doneId = R.id.widget_row_1_done,
                )
            }

        @Suppress("LongParameterList")
        private fun RemoteViews.bindMediumSlot(
            context: Context,
            row: WidgetRow?,
            rowContainerId: Int,
            linkId: Int,
            titleId: Int,
            whenId: Int,
            doneId: Int,
        ) {
            if (row == null) {
                setViewVisibility(rowContainerId, View.GONE)
                return
            }
            setViewVisibility(rowContainerId, View.VISIBLE)
            setTextViewText(titleId, row.title)
            val subtitleWithWhen =
                if (row.subtitle.isNullOrBlank()) row.whenText else "${row.subtitle} · ${row.whenText}"
            setTextViewText(whenId, subtitleWithWhen)
            setWhenColor(context, whenId, row)
            setOnClickPendingIntent(linkId, openRoutePendingIntent(context, row.deepLink, row.id.hashCode()))
            if (row.canComplete) {
                setViewVisibility(doneId, View.VISIBLE)
                setTextViewText(doneId, Word.widgets("Gata").written())
                setContentDescription(
                    doneId,
                    Word.widgets("Marchează %@ ca rezolvat", Word.text(row.title)).written(),
                )
                setOnClickPendingIntent(doneId, doneActionPendingIntent(context, row))
            } else {
                setViewVisibility(doneId, View.GONE)
            }
        }

        /**
         * The row's due words in the urgency's colour, given as the colour's resource so the home
         * screen picks its light or dark value whenever the phone switches (Android 12 and later);
         * a colour worked out here would stay the theme's of the moment it was drawn. Android 11
         * has no such call, so there the colour is the one of the latest update.
         */
        private fun RemoteViews.setWhenColor(context: Context, viewId: Int, row: WidgetRow) {
            val color = if (row.urgency.isAlarming) R.color.widget_urgent else R.color.widget_accent
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setColorStateList(viewId, "setTextColor", color)
            } else {
                setTextColor(viewId, ContextCompat.getColor(context, color))
            }
        }

        private fun openRoutePendingIntent(context: Context, url: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = url.toUri()
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun doneActionPendingIntent(context: Context, row: WidgetRow): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                "${row.id}|${row.dueDay.isoString}".hashCode(),
                WidgetActionReceiver.completeIntent(context, row.id, row.dueDay),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}
