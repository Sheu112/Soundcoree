package com.sheu.soundcoree

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Small setup screen: asks for Bluetooth access and tests the connection. */
class MainActivity : Activity() {

    private lateinit var info: TextView
    private lateinit var permissionButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            setBackgroundColor(Color.parseColor("#161B17"))
        }

        column.addView(TextView(this).apply {
            text = "Soundcoree"
            textSize = 26f
            setTextColor(Color.parseColor("#8FD694"))
        })
        column.addView(TextView(this).apply {
            text = "To add the widget: long-press your home screen → Widgets → Soundcoree."
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, pad / 2, 0, pad)
        })

        permissionButton = Button(this).apply {
            text = "Allow Bluetooth access"
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
            }
        }
        column.addView(permissionButton)

        column.addView(Button(this).apply {
            text = "Test connection"
            setOnClickListener { runTest() }
        })

        if (AppWidgetManager.getInstance(this@MainActivity).isRequestPinAppWidgetSupported) {
            column.addView(Button(this).apply {
                text = "Add widget to home screen"
                setOnClickListener {
                    AppWidgetManager.getInstance(this@MainActivity).requestPinAppWidget(
                        ComponentName(this@MainActivity, EarbudsWidget::class.java), null, null,
                    )
                }
            })
        }

        info = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#DDDDDD"))
            setPadding(0, pad, 0, 0)
            gravity = Gravity.START
        }
        column.addView(info)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#161B17"))
            addView(column)
        })
    }

    override fun onResume() {
        super.onResume()
        val granted = Earbuds.hasPermission(this)
        permissionButton.isEnabled = !granted
        permissionButton.text = if (granted) "Bluetooth access allowed ✓" else "Allow Bluetooth access"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onResume()
        EarbudsWidget.updateAll(this)
    }

    private fun runTest() {
        info.text = "Testing…"
        Thread {
            val d = Earbuds.refresh(this)
            EarbudsWidget.updateAll(this)
            val s = Earbuds.load(this)
            val text = buildString {
                appendLine("Earbuds: ${d.deviceName ?: "not found"}")
                appendLine()
                appendLine("Exact per-bud battery (Fast Pair):")
                appendLine("  ${d.fastPair}")
                appendLine()
                appendLine("Bluetooth settings battery number:")
                appendLine("  ${d.bluetoothLevel}")
                appendLine()
                appendLine("Soundcore connection (modes + 5-step battery):")
                appendLine("  ${d.soundcore}")
                appendLine()
                appendLine("Widget will show: L ${s.left}% R ${s.right}% Case ${s.case}%")
            }
            runOnUiThread { info.text = text }
        }.start()
    }
}
