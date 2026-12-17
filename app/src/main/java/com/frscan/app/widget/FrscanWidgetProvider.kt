package com.frscan.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.frscan.app.FrscanApp
import com.frscan.app.MainActivity
import com.frscan.app.R
import com.frscan.app.data.db.DocumentEntity
import com.frscan.app.data.prefs.LocaleHelper
import com.frscan.app.data.prefs.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Home screen widget: Scan and ID card buttons plus the three most recent documents. Titles are
 * hidden while the app lock is on, so the home screen never shows what the lock protects.
 */
class FrscanWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val MAX_RECENT = 3
        private const val BROADCAST_TIMEOUT_MS = 8_000L
        private val rowIds = intArrayOf(R.id.widget_doc_0, R.id.widget_doc_1, R.id.widget_doc_2)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        /** Serializes widget refreshes so a slow unlocked DB read can never overwrite a locked state. */
        private val updateMutex = Mutex()

        /** Redraws every placed widget (no-op when none is placed). */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, FrscanWidgetProvider::class.java))
            }.getOrNull() ?: return
            if (ids.isEmpty()) return
            scope.launch { update(context.applicationContext, manager, ids) }
        }

        private suspend fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            updateMutex.withLock {
                val locked = UserPreferences.isBiometricLockEnabledSync(context)
                val recent: List<DocumentEntity> = if (locked) {
                    emptyList()
                } else {
                    runCatching {
                        (context as FrscanApp).container.database.documentDao().getRecent(MAX_RECENT)
                    }.getOrDefault(emptyList())
                }
                val localized = runCatching { LocaleHelper.wrapContext(context) }.getOrDefault(context)
                val views = buildViews(context, localized, recent, locked)
                runCatching { manager.updateAppWidget(ids, views) }
            }
        }

        private fun buildViews(
            appContext: Context,
            localizedContext: Context,
            recent: List<DocumentEntity>,
            locked: Boolean
        ): RemoteViews {
            val views = RemoteViews(appContext.packageName, R.layout.widget_frscan)
            views.setTextViewText(R.id.widget_recent_label, localizedContext.getString(R.string.widget_recent))
            views.setTextViewText(R.id.widget_empty, localizedContext.getString(R.string.widget_empty))
            views.setTextViewText(R.id.widget_id_card, localizedContext.getString(R.string.id_card_mode))
            views.setOnClickPendingIntent(R.id.widget_scan, activityIntent(appContext, 1, MainActivity.ACTION_QUICK_SCAN))
            views.setOnClickPendingIntent(R.id.widget_id_card, activityIntent(appContext, 2, MainActivity.ACTION_QUICK_ID_CARD))

            views.setViewVisibility(R.id.widget_recent_label, if (locked) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_empty, if (!locked && recent.isEmpty()) View.VISIBLE else View.GONE)
            for (i in rowIds.indices) {
                val doc = recent.getOrNull(i)
                if (doc == null) {
                    views.setViewVisibility(rowIds[i], View.GONE)
                    views.setTextViewText(rowIds[i], "")
                    cancelRowIntent(appContext, 100 + i)
                    continue
                }
                views.setViewVisibility(rowIds[i], View.VISIBLE)
                views.setTextViewText(rowIds[i], doc.title)
                val open = Intent(appContext, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_OPEN_DOCUMENT
                    // A distinct data URI keeps each row's PendingIntent separate
                    data = Uri.parse("frscan://document/${doc.id}")
                    putExtra(MainActivity.EXTRA_DOCUMENT_ID, doc.id)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                views.setOnClickPendingIntent(
                    rowIds[i],
                    PendingIntent.getActivity(
                        appContext,
                        100 + i,
                        open,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            return views
        }

        private fun cancelRowIntent(context: Context, requestCode: Int) {
            val placeholder = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_DOCUMENT
            }
            PendingIntent.getActivity(
                context,
                requestCode,
                placeholder,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )?.cancel()
        }

        private fun activityIntent(context: Context, requestCode: Int, action: String): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                this.action = action
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(BROADCAST_TIMEOUT_MS) {
                    update(context.applicationContext, appWidgetManager, appWidgetIds)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
