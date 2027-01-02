package com.kommu.companion.ble

import android.os.SystemClock

/**
 * 1:1 implementation of selfdrive/appbridged/ble_helper.py chunking & reassembly.
 * Header: [channel (1B), msgId (1B, 1..255), totalSegments (1B), segIdx (1B)] + <=240B payload.
 */
object BleConstants {
    const val UART_SERVICE_UUID = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
    const val RX_CHAR_UUID = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E" // Phone -> KA2
    const val TX_CHAR_UUID = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E" // KA2 -> Phone
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    const val CHANNEL_VISUALISATION = 0x01
    const val CHANNEL_SETTINGS = 0x02
    const val CHANNEL_VIDEO = 0x03

    const val CHUNK_SIZE = 240
    const val CHUNK_TIMEOUT_MS = 1000L
    // msgId is one byte, so a message can never span more than 255 chunks.
    const val MAX_PAYLOAD_BYTES = 255 * CHUNK_SIZE
}

class BleChunker {
    private val counters = HashMap<Int, Int>()

    @Synchronized
    fun chunk(channel: Int, payload: ByteArray, chunkSize: Int = BleConstants.CHUNK_SIZE): List<ByteArray> {
        if (payload.isEmpty() || chunkSize <= 0) return emptyList()
        val msgId = ((counters[channel] ?: 0) % 255) + 1
        counters[channel] = msgId

        val totalSegments = (payload.size + chunkSize - 1) / chunkSize
        require(channel in 0..255 && payload.size <= BleConstants.MAX_PAYLOAD_BYTES) {
            "BLE chunk header overflow (${payload.size} bytes)"
        }

        val packets = ArrayList<ByteArray>(totalSegments)
        for (segIdx in 0 until totalSegments) {
            val offset = segIdx * chunkSize
            val end = minOf(offset + chunkSize, payload.size)
            val pkt = ByteArray(4 + (end - offset))
            pkt[0] = channel.toByte()
            pkt[1] = msgId.toByte()
            pkt[2] = totalSegments.toByte()
            pkt[3] = segIdx.toByte()
            System.arraycopy(payload, offset, pkt, 4, end - offset)
            packets.add(pkt)
        }
        return packets
    }
}

class BleReassembler {
    private data class Entry(
        var chunks: Array<ByteArray?>,
        var missingCount: Int,
        var lastUpdatedMs: Long,
    )

    private val active = HashMap<Int, Entry>()
    private var nextCleanupMs = SystemClock.elapsedRealtime() + (BleConstants.CHUNK_TIMEOUT_MS / 2)

    data class AssembledMessage(
        val channel: Int,
        val msgId: Int,
        val payload: ByteArray,
    )

    @Synchronized
    fun onPacket(pkt: ByteArray): AssembledMessage? {
        if (pkt.size < 4) return null
        val channel = pkt[0].toInt() and 0xFF
        val msgId = pkt[1].toInt() and 0xFF
        val totalSegments = pkt[2].toInt() and 0xFF
        val segIdx = pkt[3].toInt() and 0xFF
        if (totalSegments == 0 || segIdx >= totalSegments) return null

        val chunk = pkt.copyOfRange(4, pkt.size)
        val key = (channel shl 8) or msgId
        val now = SystemClock.elapsedRealtime()

        val entry = active[key]
        if (entry == null || entry.chunks.size != totalSegments) {
            val arr = arrayOfNulls<ByteArray>(totalSegments)
            arr[segIdx] = chunk
            val missing = totalSegments - 1
            if (missing == 0) {
                active.remove(key)
                return AssembledMessage(channel, msgId, chunk)
            }
            active[key] = Entry(arr, missing, now)
        } else {
            if (entry.chunks[segIdx] == null) {
                entry.missingCount--
            }
            entry.chunks[segIdx] = chunk
            entry.lastUpdatedMs = now
            if (entry.missingCount == 0) {
                active.remove(key)
                val totalLen = entry.chunks.sumOf { it?.size ?: 0 }
                val combined = ByteArray(totalLen)
                var pos = 0
                for (c in entry.chunks) {
                    if (c != null) {
                        System.arraycopy(c, 0, combined, pos, c.size)
                        pos += c.size
                    }
                }
                return AssembledMessage(channel, msgId, combined)
            }
        }

        if (now >= nextCleanupMs) {
            active.entries.removeIf { now - it.value.lastUpdatedMs > BleConstants.CHUNK_TIMEOUT_MS }
            nextCleanupMs = now + (BleConstants.CHUNK_TIMEOUT_MS / 2)
        }
        return null
    }

    @Synchronized
    fun clear() {
        active.clear()
    }
}
