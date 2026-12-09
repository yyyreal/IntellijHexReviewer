package com.hexreviewer.hexeditor.inspector

import com.hexreviewer.hexeditor.i18n.HexBundle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class InspectedValue(
    val typeKey: String,
    val typeName: String,
    val displayValue: String,
    val byteCount: Int,
    val editable: Boolean = false
)

object DataInspectorDecoder {

    private val TIMESTAMP_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z").withZone(ZoneId.systemDefault())

    fun decode(bytes: ByteArray, bigEndian: Boolean): List<InspectedValue> {
        if (bytes.isEmpty()) return emptyList()
        val order = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val list = ArrayList<InspectedValue>(16)

        val binLabel = HexBundle.message("inspector.type.binary")
        val octLabel = HexBundle.message("inspector.type.octal")
        val unixLabel = HexBundle.message("inspector.type.unixTime32")

        val b0 = bytes[0].toInt() and 0xFF
        list += InspectedValue("Binary (8-bit)", binLabel, b0.toString(2).padStart(8, '0').chunked(4).joinToString(" "), 1, true)
        list += InspectedValue("Octal (8-bit)", octLabel, "0${b0.toString(8).padStart(3, '0')}", 1, false)
        list += InspectedValue("Int8", "Int8", bytes[0].toInt().toString(), 1, true)
        list += InspectedValue("UInt8", "UInt8", b0.toString(), 1, true)

        if (bytes.size >= 2) {
            val buf2 = ByteBuffer.wrap(bytes, 0, 2).order(order)
            val s = buf2.short
            list += InspectedValue("Int16", "Int16", s.toString(), 2, true)
            list += InspectedValue("UInt16", "UInt16", (s.toInt() and 0xFFFF).toString(), 2, true)
        } else {
            list += InspectedValue("Int16", "Int16", "—", 2)
            list += InspectedValue("UInt16", "UInt16", "—", 2)
        }

        if (bytes.size >= 4) {
            val buf4 = ByteBuffer.wrap(bytes, 0, 4).order(order)
            val v = buf4.int
            val u = v.toLong() and 0xFFFFFFFFL
            val f = java.lang.Float.intBitsToFloat(v)
            list += InspectedValue("Int32", "Int32", v.toString(), 4, true)
            list += InspectedValue("UInt32", "UInt32", u.toString(), 4, true)
            list += InspectedValue("Float32", "Float32", formatFloat(f.toDouble()), 4, true)
            val tsStr = runCatching { TIMESTAMP_FMT.format(Instant.ofEpochSecond(u)) }
                .getOrElse { HexBundle.message("inspector.val.outOfRange") }
            list += InspectedValue("Unix Time32", unixLabel, tsStr, 4, false)
        } else {
            list += InspectedValue("Int32", "Int32", "—", 4)
            list += InspectedValue("UInt32", "UInt32", "—", 4)
            list += InspectedValue("Float32", "Float32", "—", 4)
            list += InspectedValue("Unix Time32", unixLabel, "—", 4)
        }

        if (bytes.size >= 8) {
            val buf8 = ByteBuffer.wrap(bytes, 0, 8).order(order)
            val v = buf8.long
            val u = java.lang.Long.toUnsignedString(v)
            val d = java.lang.Double.longBitsToDouble(v)
            list += InspectedValue("Int64", "Int64", v.toString(), 8, true)
            list += InspectedValue("UInt64", "UInt64", u, 8, true)
            list += InspectedValue("Float64", "Float64", formatFloat(d), 8, true)
        } else {
            list += InspectedValue("Int64", "Int64", "—", 8)
            list += InspectedValue("UInt64", "UInt64", "—", 8)
            list += InspectedValue("Float64", "Float64", "—", 8)
        }

        val asciiChar = if (b0 in 0x20..0x7E) "'${b0.toChar()}'" else controlName(b0)
        list += InspectedValue("ASCII", "ASCII", asciiChar, 1, false)

        val utf8Char = decodeFirstUtf8Char(bytes)
        list += InspectedValue("UTF-8", "UTF-8", utf8Char.first, utf8Char.second, false)

        if (bytes.size >= 2) {
            val u16Charset = if (bigEndian) StandardCharsets.UTF_16BE else StandardCharsets.UTF_16LE
            val u16Str = String(bytes, 0, 2, u16Charset)
            val cp = u16Str.firstOrNull()?.code ?: 0
            val disp = if (cp in 0x20..0x7E || cp >= 0xA0) "'$u16Str' (U+${Integer.toHexString(cp).uppercase().padStart(4, '0')})" else "U+${Integer.toHexString(cp).uppercase().padStart(4, '0')}"
            list += InspectedValue("UTF-16", "UTF-16", disp, 2, false)
        } else {
            list += InspectedValue("UTF-16", "UTF-16", "—", 2)
        }

        val (uleb, ulebLen) = decodeUleb128(bytes)
        list += InspectedValue("ULEB128", "ULEB128", if (ulebLen > 0) "$uleb ($ulebLen B)" else HexBundle.message("inspector.val.overflow"), ulebLen.coerceAtLeast(1), false)

        val (sleb, slebLen) = decodeSleb128(bytes)
        list += InspectedValue("SLEB128", "SLEB128", if (slebLen > 0) "$sleb ($slebLen B)" else HexBundle.message("inspector.val.overflow"), slebLen.coerceAtLeast(1), false)

        return list
    }

    /**
     * Encodes an edited value string back into bytes for the given [typeKey].
     */
    fun encode(typeKey: String, input: String, bigEndian: Boolean): Result<ByteArray> {
        val text = input.trim()
        val order = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        return runCatching {
            when (typeKey) {
                "Binary (8-bit)" -> {
                    val clean = text.replace(" ", "")
                    require(clean.length in 1..8 && clean.all { it == '0' || it == '1' }) {
                        HexBundle.message("inspector.err.binaryBits")
                    }
                    byteArrayOf(clean.toInt(2).toByte())
                }
                "Int8" -> byteArrayOf(text.toByte())
                "UInt8" -> {
                    val v = text.toInt()
                    require(v in 0..255) { HexBundle.message("inspector.err.range255") }
                    byteArrayOf(v.toByte())
                }
                "Int16" -> ByteBuffer.allocate(2).order(order).putShort(text.toShort()).array()
                "UInt16" -> {
                    val v = text.toInt()
                    require(v in 0..65535) { HexBundle.message("inspector.err.range65535") }
                    ByteBuffer.allocate(2).order(order).putShort(v.toShort()).array()
                }
                "Int32" -> ByteBuffer.allocate(4).order(order).putInt(text.toInt()).array()
                "UInt32" -> {
                    val v = text.toLong()
                    require(v in 0L..0xFFFFFFFFL) { HexBundle.message("inspector.err.rangeU32") }
                    ByteBuffer.allocate(4).order(order).putInt(v.toInt()).array()
                }
                "Float32" -> ByteBuffer.allocate(4).order(order).putFloat(text.toFloat()).array()
                "Int64" -> ByteBuffer.allocate(8).order(order).putLong(text.toLong()).array()
                "UInt64" -> ByteBuffer.allocate(8).order(order).putLong(java.lang.Long.parseUnsignedLong(text)).array()
                "Float64" -> ByteBuffer.allocate(8).order(order).putDouble(text.toDouble()).array()
                else -> error(HexBundle.message("inspector.err.readOnly", typeKey))
            }
        }
    }

    private fun formatFloat(v: Double): String {
        if (v.isNaN()) return "NaN"
        if (v.isInfinite()) return if (v > 0) "+Infinity" else "-Infinity"
        return "%.6g".format(v)
    }

    private fun decodeFirstUtf8Char(bytes: ByteArray): Pair<String, Int> {
        val b0 = bytes[0].toInt() and 0xFF
        val seqLen = when {
            b0 < 0x80 -> 1
            b0 in 0xC2..0xDF -> 2
            b0 in 0xE0..0xEF -> 3
            b0 in 0xF0..0xF4 -> 4
            else -> return HexBundle.message("inspector.val.invalidByte", b0.toString(16).uppercase()) to 1
        }
        if (bytes.size < seqLen) return HexBundle.message("inspector.val.incomplete", seqLen.toString()) to 1
        val str = String(bytes, 0, seqLen, StandardCharsets.UTF_8)
        if (str.contains('\uFFFD')) return HexBundle.message("inspector.val.invalidUtf8") to 1
        val cp = str.codePointAt(0)
        return if (cp < 0x20 || cp == 0x7F) {
            "${controlName(cp)} (U+${Integer.toHexString(cp).uppercase().padStart(4, '0')})" to seqLen
        } else {
            "'$str' (U+${Integer.toHexString(cp).uppercase().padStart(4, '0')})" to seqLen
        }
    }

    private fun decodeUleb128(bytes: ByteArray): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        for (i in 0 until minOf(bytes.size, 9)) {
            val b = bytes[i].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to (i + 1)
            shift += 7
        }
        return 0L to -1
    }

    private fun decodeSleb128(bytes: ByteArray): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        for (i in 0 until minOf(bytes.size, 9)) {
            val b = bytes[i].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            shift += 7
            if ((b and 0x80) == 0) {
                if (shift < 64 && (b and 0x40) != 0) {
                    result = result or (-1L shl shift)
                }
                return result to (i + 1)
            }
        }
        return 0L to -1
    }

    private fun controlName(b: Int): String = when (b) {
        0x00 -> "NUL (0x00)"
        0x09 -> "TAB (\\t)"
        0x0A -> "LF (\\n)"
        0x0D -> "CR (\\r)"
        0x1B -> "ESC (0x1B)"
        0x7F -> "DEL (0x7F)"
        else -> if (b < 0x20) "CTRL (0x${b.toString(16).uppercase().padStart(2, '0')})" else "0x${b.toString(16).uppercase().padStart(2, '0')}"
    }
}
