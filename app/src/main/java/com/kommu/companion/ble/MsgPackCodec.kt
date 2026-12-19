package com.kommu.companion.ble

import org.msgpack.core.MessagePack
import org.msgpack.core.MessagePacker
import org.msgpack.core.MessageUnpacker
import org.msgpack.value.ValueType
import java.io.ByteArrayOutputStream

/**
 * Lightweight MessagePack <-> Kotlin Map/List codec matching KA2 appbridged.py.
 */
object MsgPackCodec {

    fun pack(map: Map<String, Any?>): ByteArray {
        val out = ByteArrayOutputStream()
        MessagePack.newDefaultPacker(out).use { packer ->
            packValue(packer, map)
        }
        return out.toByteArray()
    }

    private fun packValue(packer: MessagePacker, value: Any?) {
        when (value) {
            null -> packer.packNil()
            is Boolean -> packer.packBoolean(value)
            is Byte -> packer.packByte(value)
            is Short -> packer.packShort(value)
            is Int -> packer.packInt(value)
            is Long -> packer.packLong(value)
            is Float -> packer.packFloat(value)
            is Double -> packer.packDouble(value)
            is String -> packer.packString(value)
            is ByteArray -> {
                packer.packBinaryHeader(value.size)
                packer.writePayload(value)
            }
            is Map<*, *> -> {
                packer.packMapHeader(value.size)
                for ((k, v) in value) {
                    packValue(packer, k?.toString() ?: "")
                    packValue(packer, v)
                }
            }
            is Iterable<*> -> {
                val list = value.toList()
                packer.packArrayHeader(list.size)
                for (item in list) {
                    packValue(packer, item)
                }
            }
            else -> packer.packString(value.toString())
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun unpackMap(bytes: ByteArray): Map<String, Any?>? {
        return try {
            MessagePack.newDefaultUnpacker(bytes).use { unpacker ->
                if (!unpacker.hasNext()) return null
                unpackValue(unpacker) as? Map<String, Any?>
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun unpackValue(unpacker: MessageUnpacker): Any? {
        val format = unpacker.nextFormat
        return when (format.valueType) {
            ValueType.NIL -> {
                unpacker.unpackNil()
                null
            }
            ValueType.BOOLEAN -> unpacker.unpackBoolean()
            ValueType.INTEGER -> {
                val v = unpacker.unpackValue()
                val iv = v.asIntegerValue()
                if (iv.isInIntRange) iv.asInt() else iv.asLong()
            }
            ValueType.FLOAT -> unpacker.unpackDouble()
            ValueType.STRING -> unpacker.unpackString()
            ValueType.BINARY -> {
                val len = unpacker.unpackBinaryHeader()
                unpacker.readPayload(len)
            }
            ValueType.ARRAY -> {
                val size = unpacker.unpackArrayHeader()
                val list = ArrayList<Any?>(size)
                repeat(size) { list.add(unpackValue(unpacker)) }
                list
            }
            ValueType.MAP -> {
                val size = unpacker.unpackMapHeader()
                val map = LinkedHashMap<String, Any?>(size)
                repeat(size) {
                    val key = unpackValue(unpacker)?.toString() ?: ""
                    val value = unpackValue(unpacker)
                    map[key] = value
                }
                map
            }
            ValueType.EXTENSION -> {
                val ext = unpacker.unpackExtensionTypeHeader()
                unpacker.readPayload(ext.length)
            }
            else -> null
        }
    }
}
