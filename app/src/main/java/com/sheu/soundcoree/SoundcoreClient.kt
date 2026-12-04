package com.sheu.soundcoree

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * Talks to Soundcore earbuds (tested layout: P40i / A3955) over their private
 * Bluetooth channel. Packet layout and offsets come from the open-source
 * OpenSCQ30 project (https://github.com/Oppzippy/OpenSCQ30).
 */
object Mode {
    const val NOISE_CANCELLING = 0
    const val TRANSPARENCY = 1
    const val NORMAL = 2
}

class EarbudsState(
    /** Battery steps 0..5, or -1 if unknown. */
    val leftSteps: Int,
    val rightSteps: Int,
    val caseSteps: Int,
    val leftCharging: Boolean,
    val rightCharging: Boolean,
    val mode: Int,
    val soundModes: ByteArray,
)

private class Packet(val cmd0: Int, val cmd1: Int, val body: ByteArray)

private object Proto {
    private val OUT_HEADER = byteArrayOf(0x08, 0xEE.toByte(), 0x00, 0x00, 0x00)

    fun build(cmd0: Int, cmd1: Int, body: ByteArray = ByteArray(0)): ByteArray {
        val length = 5 + 2 + 2 + body.size + 1
        val out = ByteArray(length)
        OUT_HEADER.copyInto(out, 0)
        out[5] = cmd0.toByte()
        out[6] = cmd1.toByte()
        out[7] = (length and 0xFF).toByte()
        out[8] = ((length shr 8) and 0xFF).toByte()
        body.copyInto(out, 9)
        var sum = 0
        for (i in 0 until length - 1) sum += out[i].toInt() and 0xFF
        out[length - 1] = (sum and 0xFF).toByte()
        return out
    }
}

private class PacketReader(private val input: InputStream) {
    private var data = ByteArray(0)

    fun next(): Packet {
        while (true) {
            tryParse()?.let { return it }
            val chunk = ByteArray(1024)
            val n = input.read(chunk)
            if (n < 0) throw IOException("Connection closed")
            data += chunk.copyOf(n)
        }
    }

    fun waitFor(cmd0: Int, cmd1: Int): Packet {
        while (true) {
            val p = next()
            if (p.cmd0 == cmd0 && p.cmd1 == cmd1) return p
        }
    }

    private fun isHeader(i: Int) =
        data[i] == 0x09.toByte() && data[i + 1] == 0xFF.toByte() &&
            data[i + 2] == 0x00.toByte() && data[i + 3] == 0x00.toByte() &&
            data[i + 4] == 0x01.toByte()

    private fun tryParse(): Packet? {
        while (true) {
            var start = -1
            for (i in 0..data.size - 5) {
                if (isHeader(i)) { start = i; break }
            }
            if (start < 0) {
                if (data.size > 4) data = data.copyOfRange(data.size - 4, data.size)
                return null
            }
            if (start > 0) data = data.copyOfRange(start, data.size)
            if (data.size < 9) return null
            val length = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
            if (length < 10 || length > 4096) {
                data = data.copyOfRange(1, data.size)
                continue
            }
            if (data.size < length) return null
            val pkt = data.copyOfRange(0, length)
            data = data.copyOfRange(length, data.size)
            return Packet(
                pkt[5].toInt() and 0xFF,
                pkt[6].toInt() and 0xFF,
                pkt.copyOfRange(9, length - 1),
            )
        }
    }
}

@SuppressLint("MissingPermission")
class SoundcoreClient(private val device: BluetoothDevice) {

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
        private const val VENDOR_PREFIX = "0cf12d31-fac3-4553-bd80-d6832e7"
        private const val SOUND_MODES_OFFSET = 119
        private const val SOUND_MODES_LENGTH = 7
        private const val CASE_OFFSET = 37
    }

    private fun candidateUuids(): List<UUID> {
        val vendor = device.uuids
            ?.map { it.uuid }
            ?.filter { it.toString().lowercase().startsWith(VENDOR_PREFIX) }
            .orEmpty()
        return (vendor + SPP_UUID).distinct()
    }

    /**
     * Connects, reads the current state and, if [setMode] is given, switches
     * to that mode. Returns the latest state.
     */
    fun exchange(setMode: Int?, timeoutMs: Long = 9000): EarbudsState {
        var lastError: Exception? = null
        for (uuid in candidateUuids()) {
            try {
                return exchangeOn(uuid, setMode, timeoutMs)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Couldn't connect")
    }

    private fun exchangeOn(uuid: UUID, setMode: Int?, timeoutMs: Long): EarbudsState {
        val socket: BluetoothSocket = device.createRfcommSocketToServiceRecord(uuid)
        // Blocking Bluetooth reads have no timeout, so close the socket if it hangs.
        val watchdog = Thread {
            try {
                Thread.sleep(timeoutMs)
                socket.close()
            } catch (ignored: InterruptedException) {
            } catch (ignored: IOException) {
            }
        }
        watchdog.isDaemon = true
        watchdog.start()
        try {
            socket.connect()
            Thread.sleep(100)
            val out = socket.outputStream
            val reader = PacketReader(socket.inputStream)

            out.write(Proto.build(0x01, 0x01))
            out.flush()
            var state = parseState(reader.waitFor(0x01, 0x01).body)

            if (setMode != null && state.mode != setMode) {
                val modes = state.soundModes.copyOf()
                modes[0] = setMode.toByte()
                out.write(Proto.build(0x06, 0x81, modes))
                out.flush()
                Thread.sleep(250)
                // Ask again so the widget shows what the earbuds actually did.
                out.write(Proto.build(0x01, 0x01))
                out.flush()
                state = parseState(reader.waitFor(0x01, 0x01).body)
            }
            return state
        } finally {
            watchdog.interrupt()
            try { socket.close() } catch (ignored: IOException) { }
        }
    }

    private fun parseState(body: ByteArray): EarbudsState {
        if (body.size < SOUND_MODES_OFFSET + SOUND_MODES_LENGTH) {
            throw IOException("Unexpected reply from earbuds (${body.size} bytes)")
        }
        fun u(i: Int) = body[i].toInt() and 0xFF
        fun steps(i: Int) = u(i).takeIf { it in 0..5 } ?: -1

        val modes = body.copyOfRange(SOUND_MODES_OFFSET, SOUND_MODES_OFFSET + SOUND_MODES_LENGTH)
        val mode = modes[0].toInt() and 0xFF
        // Sanity checks so we never send garbage back if the layout is different.
        val transparency = modes[2].toInt() and 0xFF
        if (mode !in 0..2 || transparency !in 0..1) {
            throw IOException("Earbud reply didn't match the P40i layout")
        }
        return EarbudsState(
            leftSteps = steps(2),
            rightSteps = steps(3),
            caseSteps = steps(CASE_OFFSET),
            leftCharging = u(4) == 1,
            rightCharging = u(5) == 1,
            mode = mode,
            soundModes = modes,
        )
    }
}
