package com.sheu.soundcoree

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager

/** What the widget shows. */
data class Snapshot(
    val connected: Boolean = false,
    val mode: Int = -1,
    val updatedAt: Long = 0,
    val error: String? = null,
)

object Earbuds {
    private val lock = Any()
    private const val PREFS = "earbuds"

    fun hasPermission(context: Context) =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun findDevice(context: Context): BluetoothDevice? {
        if (!hasPermission(context)) return null
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        val bonded = try { adapter.bondedDevices.orEmpty() } catch (ignored: SecurityException) { emptySet() }
        return bonded.firstOrNull { (it.name ?: "").contains("P40i", ignoreCase = true) }
            ?: bonded.firstOrNull { (it.name ?: "").contains("soundcore", ignoreCase = true) }
    }

    fun isConnected(device: BluetoothDevice): Boolean = try {
        BluetoothDevice::class.java.getMethod("isConnected").invoke(device) as Boolean
    } catch (ignored: Throwable) {
        true // unknown, so just try
    }

    fun load(context: Context): Snapshot {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Snapshot(
            connected = p.getBoolean("connected", false),
            mode = p.getInt("mode", -1),
            updatedAt = p.getLong("updatedAt", 0),
            error = p.getString("error", null),
        )
    }

    fun save(context: Context, s: Snapshot) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("connected", s.connected)
            .putInt("mode", s.mode)
            .putLong("updatedAt", s.updatedAt)
            .putString("error", s.error)
            .apply()
    }

    /**
     * Reads the current mode (and switches it if [setMode] is set), saves it
     * and returns a short description of what happened.
     */
    @SuppressLint("MissingPermission")
    fun refresh(context: Context, setMode: Int? = null): String = synchronized(lock) {
        val old = load(context)
        if (!hasPermission(context)) {
            save(context, old.copy(error = "Open the app to allow Bluetooth"))
            return "No Bluetooth permission"
        }
        val device = findDevice(context)
        if (device == null) {
            save(context, Snapshot(error = "P40i not paired"))
            return "No paired P40i found"
        }
        if (!isConnected(device)) {
            save(context, old.copy(connected = false, error = null, updatedAt = System.currentTimeMillis()))
            return "${device.name}: not connected"
        }
        return try {
            val state = SoundcoreClient(device).exchange(setMode)
            save(context, Snapshot(connected = true, mode = state.mode, updatedAt = System.currentTimeMillis()))
            "${device.name}: connected, mode ${state.mode}"
        } catch (e: Exception) {
            save(context, old.copy(connected = true, error = "Couldn't reach earbuds", updatedAt = System.currentTimeMillis()))
            "${device.name}: failed (${e.message ?: e.javaClass.simpleName})"
        }
    }
}
