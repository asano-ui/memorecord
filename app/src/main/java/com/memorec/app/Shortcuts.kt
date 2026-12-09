package com.memorec.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** Home-screen widget: Voice, Job, Text, Photo buttons. */
class MemoWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_memo)
            v.setOnClickPendingIntent(R.id.wVoice, open(ctx, QuickVoiceActivity::class.java, 1))
            v.setOnClickPendingIntent(R.id.wJob, open(ctx, QuickJobActivity::class.java, 2))
            v.setViewVisibility(R.id.wJob, if (Prefs.driver(ctx)) android.view.View.VISIBLE else android.view.View.GONE)
            v.setOnClickPendingIntent(R.id.wText, open(ctx, QuickTextActivity::class.java, 3))
            v.setOnClickPendingIntent(R.id.wPhoto, open(ctx, QuickCameraActivity::class.java, 4))
            mgr.updateAppWidget(id, v)
        }
    }

    private fun open(ctx: Context, cls: Class<*>, code: Int): PendingIntent =
        PendingIntent.getActivity(
            ctx, code,
            Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
}

/** Quick Settings tile: pull down the notification shade and tap to record a voice memo. */
class RecordTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val i = Intent(this, QuickVoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 9, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            legacyStart(i)
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyStart(i: Intent) = startActivityAndCollapse(i)
}
