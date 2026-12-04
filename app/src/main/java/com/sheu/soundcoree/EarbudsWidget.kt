package com.sheu.soundcoree

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.widget.RemoteViews
import java.util.Date

class EarbudsWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_SET_MODE = "com.sheu.soundcoree.SET_MODE"
        const val ACTION_REFRESH = "com.sheu.soundcoree.REFRESH"
        const val EXTRA_MODE = "mode"

        private const val GREEN = 0xFF8FD694.toInt()
        private const val ON_TEXT = 0xFF0F2410.toInt()
        private const val OFF_TEXT = 0xE6FFFFFF.toInt()
        private const val LOW = 0xFFFF8A80.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()

        /** Runs [work] off the main thread, keeping the receiver alive until done. */
        fun runAsync(receiver: BroadcastReceiver, work: () -> Unit) {
            val pending = receiver.goAsync()
            Thread {
                try { work() } finally { pending.finish() }
            }.start()
        }

        fun updateAll(context: Context, statusOverride: String? = null) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, EarbudsWidget::class.java))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, buildViews(context, Earbuds.load(context), statusOverride))
        }

        private fun pending(context: Context, action: String, mode: Int = -1): PendingIntent {
            val intent = Intent(context, EarbudsWidget::class.java).setAction(action)
            if (mode >= 0) intent.putExtra(EXTRA_MODE, mode)
            return PendingIntent.getBroadcast(
                context,
                if (mode >= 0) 10 + mode else 1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun batteryText(value: Int, exact: Boolean, charging: Boolean): String {
            if (value < 0) return "--"
            val base = (if (exact) "" else "~") + "$value%"
            return if (charging) "$base ⚡" else base
        }

        fun buildViews(context: Context, s: Snapshot, statusOverride: String?): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget)

            v.setTextViewText(R.id.bat_left, batteryText(s.left, s.leftExact, s.leftCharging))
            v.setTextViewText(R.id.bat_right, batteryText(s.right, s.rightExact, s.rightCharging))
            v.setTextViewText(R.id.bat_case, batteryText(s.case, s.caseExact, false))
            v.setTextColor(R.id.bat_left, if (s.left in 0..20) LOW else WHITE)
            v.setTextColor(R.id.bat_right, if (s.right in 0..20) LOW else WHITE)
            v.setTextColor(R.id.bat_case, if (s.case in 0..20) LOW else WHITE)

            val status = statusOverride ?: when {
                s.error != null -> s.error
                !s.connected -> "Not connected"
                s.bluetoothLevel >= 0 && !(s.leftExact && s.rightExact) -> "Bluetooth ${s.bluetoothLevel}%"
                s.updatedAt > 0 -> DateFormat.getTimeFormat(context).format(Date(s.updatedAt))
                else -> "Tap to refresh"
            }
            v.setTextViewText(R.id.status, status)

            val buttons = listOf(
                Triple(Mode.NOISE_CANCELLING, R.id.btn_nc, Pair(R.id.icon_nc, R.id.label_nc)),
                Triple(Mode.NORMAL, R.id.btn_normal, Pair(R.id.icon_normal, R.id.label_normal)),
                Triple(Mode.TRANSPARENCY, R.id.btn_trans, Pair(R.id.icon_trans, R.id.label_trans)),
            )
            for ((mode, button, parts) in buttons) {
                val active = s.connected && s.mode == mode
                v.setInt(button, "setBackgroundResource", if (active) R.drawable.btn_on else R.drawable.btn_off)
                v.setInt(parts.first, "setColorFilter", if (active) ON_TEXT else OFF_TEXT)
                v.setTextColor(parts.second, if (active) ON_TEXT else OFF_TEXT)
                v.setOnClickPendingIntent(button, pending(context, ACTION_SET_MODE, mode))
            }

            val refresh = pending(context, ACTION_REFRESH)
            v.setOnClickPendingIntent(R.id.battery_row, refresh)
            v.setOnClickPendingIntent(R.id.header, refresh)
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
        when (intent.action) {
            ACTION_SET_MODE -> {
                val mode = intent.getIntExtra(EXTRA_MODE, -1)
                if (mode !in 0..2) return
                // Show the tap right away, then confirm with the earbuds.
                Earbuds.save(context, Earbuds.load(context).copy(mode = mode))
                updateAll(context, "Switching…")
                runAsync(this) {
                    Earbuds.refresh(context, setMode = mode)
                    updateAll(context)
                }
            }
            ACTION_REFRESH -> {
                updateAll(context, "Refreshing…")
                runAsync(this) {
                    Earbuds.refresh(context)
                    updateAll(context)
                }
            }
            else -> super.onReceive(context, intent)
        }
    }
}

/** Refreshes the widget when the earbuds connect or disconnect. */
class ConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = intent.action == "android.bluetooth.device.action.ACL_CONNECTED"
        EarbudsWidget.runAsync(this) {
            if (connected) {
                Thread.sleep(4000) // give the earbuds a moment to finish connecting
                Earbuds.refresh(context)
            } else {
                Thread.sleep(1500)
                Earbuds.refresh(context)
            }
            EarbudsWidget.updateAll(context)
        }
    }
}
