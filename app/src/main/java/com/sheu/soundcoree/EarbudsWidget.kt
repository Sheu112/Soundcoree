package com.sheu.soundcoree

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class EarbudsWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_SET_MODE = "com.sheu.soundcoree.SET_MODE"
        const val EXTRA_MODE = "mode"

        private const val ON_TEXT = 0xFF0F2410.toInt()
        private const val OFF_TEXT = 0xE6FFFFFF.toInt()
        private const val PENDING_TEXT = 0xFF8FD694.toInt()

        /** Runs [work] off the main thread, keeping the receiver alive until done. */
        fun runAsync(receiver: BroadcastReceiver, work: () -> Unit) {
            val pending = receiver.goAsync()
            Thread {
                try { work() } finally { pending.finish() }
            }.start()
        }

        /** Redraws every widget. [pendingMode] gets an outline while it's switching. */
        fun updateAll(context: Context, pendingMode: Int? = null) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, EarbudsWidget::class.java))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, buildViews(context, Earbuds.load(context), pendingMode))
        }

        private fun pending(context: Context, mode: Int): PendingIntent {
            val intent = Intent(context, EarbudsWidget::class.java)
                .setAction(ACTION_SET_MODE)
                .putExtra(EXTRA_MODE, mode)
            return PendingIntent.getBroadcast(
                context,
                10 + mode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun buildViews(context: Context, s: Snapshot, pendingMode: Int?): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget)
            val buttons = listOf(
                Triple(Mode.NOISE_CANCELLING, R.id.btn_nc, Pair(R.id.icon_nc, R.id.label_nc)),
                Triple(Mode.NORMAL, R.id.btn_normal, Pair(R.id.icon_normal, R.id.label_normal)),
                Triple(Mode.TRANSPARENCY, R.id.btn_trans, Pair(R.id.icon_trans, R.id.label_trans)),
            )
            for ((mode, button, parts) in buttons) {
                // Green only once the earbuds have confirmed this mode.
                val active = s.connected && s.mode == mode
                val waiting = !active && pendingMode == mode
                val background = when {
                    active -> R.drawable.btn_on
                    waiting -> R.drawable.btn_pending
                    else -> R.drawable.btn_off
                }
                val color = when {
                    active -> ON_TEXT
                    waiting -> PENDING_TEXT
                    else -> OFF_TEXT
                }
                v.setInt(button, "setBackgroundResource", background)
                v.setInt(parts.first, "setColorFilter", color)
                v.setTextColor(parts.second, color)
                v.setOnClickPendingIntent(button, pending(context, mode))
            }
            return v
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, buildViews(context, Earbuds.load(context), null))
        runAsync(this) {
            Earbuds.refresh(context)
            updateAll(context)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_SET_MODE) {
            val mode = intent.getIntExtra(EXTRA_MODE, -1)
            if (mode !in 0..2) return
            // Outline the tapped button; it only turns green once the earbuds confirm.
            updateAll(context, pendingMode = mode)
            runAsync(this) {
                Earbuds.refresh(context, setMode = mode)
                updateAll(context)
            }
        } else {
            super.onReceive(context, intent)
        }
    }
}

/** Refreshes the widget when the earbuds connect or disconnect. */
class ConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = intent.action == "android.bluetooth.device.action.ACL_CONNECTED"
        EarbudsWidget.runAsync(this) {
            Thread.sleep(if (connected) 4000 else 1500)
            Earbuds.refresh(context)
            EarbudsWidget.updateAll(context)
        }
    }
}
