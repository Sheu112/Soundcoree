package com.sheu.soundcoree

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager

/** What the widget shows. Battery values are 0..100, or -1 if unknown. */
data class Snapshot(
    val connected: Boolean = false,
    val mode: Int = -1,
    val left: Int = -1,
    val right: Int = -1,
    val case: Int = -1,
    val leftExact: Boolean = false,
    val rightExact: Boolean = false,
    val caseExact: Boolean = false,
    val leftCharging: Boolean = false,
    val rightCharging: Boolean = false,
    /** The single number Android's Bluetooth settings may report, or -1. */
    val bluetoothLevel: Int = -1,
    val updatedAt: Long = 0,
    val error: String? = null,
)

/** Results of trying each battery source, shown in the app for testing. */
data class Diagnostics(
    val deviceName: String?,
    val fastPair: String,
    val bluetoothLevel: String,
    val soundcore: String,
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

    @SuppressLint("MissingPermission")
    fun isConnected(device: BluetoothDevice): Boolean = try {
        BluetoothDevice::class.java.getMethod("isConnected").invoke(device) as Boolean
    } catch (ignored: Throwable) {
        true // unknown, so just try
    }

    /** Exact per-bud levels from Google Fast Pair, if Android lets us read them. */
    private fun fastPairLevels(device: BluetoothDevice): Pair<IntArray?, String> = try {
        val getMetadata = BluetoothDevice::class.java.getMethod("getMetadata", Int::class.javaPrimitiveType)
        fun read(key: Int): Int {
            val bytes = getMetadata.invoke(device, key) as? ByteArray ?: return -1
            return String(bytes).trim().toIntOrNull()?.takeIf { it in 0..100 } ?: -1
        }
        // METADATA_UNTETHERED_LEFT_BATTERY = 10, RIGHT = 11, CASE = 12
        val levels = intArrayOf(read(10), read(11), read(12))
        if (levels.all { it < 0 }) null to "Readable, but no values" else levels to "Works: L ${levels[0]} R ${levels[1]} Case ${levels[2]}"
    } catch (e: Throwable) {
        val cause = (e.cause ?: e)
        null to "Blocked by Android (${cause.javaClass.simpleName})"
    }

    /** The headset battery number Android's Bluetooth settings can show. */
    private fun bluetoothLevel(device: BluetoothDevice): Pair<Int, String> = try {
        val level = BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(device) as Int
        if (level in 0..100) level to "Works: $level%" else -1 to "Not reported"
    } catch (e: Throwable) {
        -1 to "Blocked by Android (${(e.cause ?: e).javaClass.simpleName})"
    }

    fun load(context: Context): Snapshot {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Snapshot(
            connected = p.getBoolean("connected", false),
            mode = p.getInt("mode", -1),
            left = p.getInt("left", -1),
            right = p.getInt("right", -1),
            case = p.getInt("case", -1),
            leftExact = p.getBoolean("leftExact", false),
            rightExact = p.getBoolean("rightExact", false),
            caseExact = p.getBoolean("caseExact", false),
            leftCharging = p.getBoolean("leftCharging", false),
            rightCharging = p.getBoolean("rightCharging", false),
            bluetoothLevel = p.getInt("bluetoothLevel", -1),
            updatedAt = p.getLong("updatedAt", 0),
            error = p.getString("error", null),
        )
    }

    fun save(context: Context, s: Snapshot) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("connected", s.connected)
            .putInt("mode", s.mode)
            .putInt("left", s.left)
            .putInt("right", s.right)
            .putInt("case", s.case)
            .putBoolean("leftExact", s.leftExact)
            .putBoolean("rightExact", s.rightExact)
            .putBoolean("caseExact", s.caseExact)
            .putBoolean("leftCharging", s.leftCharging)
            .putBoolean("rightCharging", s.rightCharging)
            .putInt("bluetoothLevel", s.bluetoothLevel)
            .putLong("updatedAt", s.updatedAt)
            .putString("error", s.error)
            .apply()
    }

    /**
     * Reads everything (and switches mode if [setMode] is set), saves it and
     * returns what each battery source did.
     */
    fun refresh(context: Context, setMode: Int? = null): Diagnostics = synchronized(lock) {
        val old = load(context)
        if (!hasPermission(context)) {
            save(context, old.copy(error = "Open the app to allow Bluetooth"))
            return Diagnostics(null, "-", "-", "No Bluetooth permission")
        }
        val device = findDevice(context)
        if (device == null) {
            save(context, Snapshot(error = "P40i not paired"))
            return Diagnostics(null, "-", "-", "No paired P40i found")
        }
        @SuppressLint("MissingPermission")
        val name = device.name
        if (!isConnected(device)) {
            save(context, old.copy(connected = false, error = null, updatedAt = System.currentTimeMillis()))
            return Diagnostics(name, "-", "-", "Earbuds not connected")
        }

        val (fastPair, fastPairNote) = fastPairLevels(device)
        val (btLevel, btNote) = bluetoothLevel(device)

        var soundcoreNote: String
        var state: EarbudsState? = null
        try {
            state = SoundcoreClient(device).exchange(setMode)
            soundcoreNote = "Works: L ${state.leftSteps}/5 R ${state.rightSteps}/5 Case ${state.caseSteps}/5, mode ${state.mode}"
        } catch (e: Exception) {
            soundcoreNote = "Failed: ${e.message ?: e.javaClass.simpleName}"
        }

        fun pick(exact: Int?, steps: Int?): Pair<Int, Boolean> = when {
            exact != null && exact >= 0 -> exact to true
            steps != null && steps >= 0 -> steps * 20 to false
            else -> -1 to false
        }
        val (l, lExact) = pick(fastPair?.get(0), state?.leftSteps)
        val (r, rExact) = pick(fastPair?.get(1), state?.rightSteps)
        val (c, cExact) = pick(fastPair?.get(2), state?.caseSteps)

        save(
            context,
            Snapshot(
                connected = true,
                mode = state?.mode ?: old.mode,
                left = if (l >= 0) l else old.left,
                right = if (r >= 0) r else old.right,
                case = if (c >= 0) c else old.case,
                leftExact = lExact,
                rightExact = rExact,
                caseExact = cExact,
                leftCharging = state?.leftCharging ?: false,
                rightCharging = state?.rightCharging ?: false,
                bluetoothLevel = btLevel,
                updatedAt = System.currentTimeMillis(),
                error = if (state == null) "Couldn't reach earbuds" else null,
            ),
        )
        return Diagnostics(name, fastPairNote, btNote, soundcoreNote)
    }
}
