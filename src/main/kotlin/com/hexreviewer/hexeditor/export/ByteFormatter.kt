package com.hexreviewer.hexeditor.export

import com.hexreviewer.hexeditor.i18n.HexBundle
import java.nio.charset.StandardCharsets
import java.util.Base64

enum class CopyFormat(val displayName: String, private val bundleKey: String) {
    HEX_SPACED("Hex String (FF AB CD)", "copy.fmt.hexSpaced"),
    HEX_COMPACT("Hex String (FFABCD)", "copy.fmt.hexCompact"),
    HEX_DUMP("Hex Dump (Offset + Hex + ASCII)", "copy.fmt.hexDump"),
    C_ARRAY("C Array", "copy.fmt.cArray"),
    JAVA_ARRAY("Java byte[]", "copy.fmt.javaArray"),
    KOTLIN_ARRAY("Kotlin byteArrayOf(...)", "copy.fmt.kotlinArray"),
    PYTHON_BYTES("Python bytes (b\"...\")", "copy.fmt.pythonBytes"),
    GO_SLICE("Go []byte{...}", "copy.fmt.goSlice"),
    BASE64("Base64", "copy.fmt.base64"),
    TEXT_ASCII("ASCII Text", "copy.fmt.textAscii"),
    TEXT_UTF8("UTF-8 Text", "copy.fmt.textUtf8");

    fun displayLabel(): String = HexBundle.message(bundleKey)
}

object ByteFormatter {

    private val HEX_UPPER = "0123456789ABCDEF".toCharArray()
    private val HEX_LOWER = "0123456789abcdef".toCharArray()

    fun format(bytes: ByteArray, format: CopyFormat, baseOffset: Long = 0L, bytesPerRow: Int = 16): String {
        if (bytes.isEmpty()) return ""
        return when (format) {
            CopyFormat.HEX_SPACED -> formatHexSpaced(bytes)
            CopyFormat.HEX_COMPACT -> formatHexCompact(bytes)
            CopyFormat.HEX_DUMP -> formatHexDump(bytes, baseOffset, bytesPerRow)
            CopyFormat.C_ARRAY -> formatCArray(bytes)
            CopyFormat.JAVA_ARRAY -> formatJavaArray(bytes)
            CopyFormat.KOTLIN_ARRAY -> formatKotlinArray(bytes)
            CopyFormat.PYTHON_BYTES -> formatPythonBytes(bytes)
            CopyFormat.GO_SLICE -> formatGoSlice(bytes)
            CopyFormat.BASE64 -> Base64.getEncoder().encodeToString(bytes)
            CopyFormat.TEXT_ASCII -> buildString(bytes.size) {
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    append(if (v in 0x20..0x7E) v.toChar() else '.')
                }
            }
            CopyFormat.TEXT_UTF8 -> String(bytes, StandardCharsets.UTF_8)
        }
    }

    private fun formatHexSpaced(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 3)
        for (i in bytes.indices) {
            if (i > 0) sb.append(' ')
            val v = bytes[i].toInt() and 0xFF
            sb.append(HEX_UPPER[v ushr 4])
            sb.append(HEX_UPPER[v and 0x0F])
        }
        return sb.toString()
    }

    private fun formatHexCompact(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_UPPER[v ushr 4])
            sb.append(HEX_UPPER[v and 0x0F])
        }
        return sb.toString()
    }

    private fun formatHexDump(bytes: ByteArray, baseOffset: Long, bytesPerRow: Int): String {
        val cols = bytesPerRow.coerceAtLeast(8)
        val sb = StringBuilder(bytes.size * 4)
        var idx = 0
        while (idx < bytes.size) {
            if (idx > 0) sb.append('\n')
            val rowOffset = baseOffset + idx
            sb.append(String.format("%08X  ", rowOffset))
            val rowEnd = minOf(idx + cols, bytes.size)
            for (c in 0 until cols) {
                if (c > 0 && c % 8 == 0) sb.append(' ')
                if (idx + c < rowEnd) {
                    val v = bytes[idx + c].toInt() and 0xFF
                    sb.append(HEX_UPPER[v ushr 4])
                    sb.append(HEX_UPPER[v and 0x0F])
                    sb.append(' ')
                } else {
                    sb.append("   ")
                }
            }
            sb.append(" |")
            for (c in idx until rowEnd) {
                val v = bytes[c].toInt() and 0xFF
                sb.append(if (v in 0x20..0x7E) v.toChar() else '.')
            }
            sb.append('|')
            idx += cols
        }
        return sb.toString()
    }

    private fun formatCArray(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 6 + 48)
        sb.append("const unsigned char data[").append(bytes.size).append("] = {\n    ")
        for (i in bytes.indices) {
            if (i > 0) {
                sb.append(if (i % 12 == 0) ",\n    " else ", ")
            }
            val v = bytes[i].toInt() and 0xFF
            sb.append("0x").append(HEX_UPPER[v ushr 4]).append(HEX_UPPER[v and 0x0F])
        }
        sb.append("\n};")
        return sb.toString()
    }

    private fun formatJavaArray(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 13 + 48)
        sb.append("byte[] data = new byte[] {\n    ")
        for (i in bytes.indices) {
            if (i > 0) {
                sb.append(if (i % 8 == 0) ",\n    " else ", ")
            }
            val v = bytes[i].toInt() and 0xFF
            if (v >= 0x80) sb.append("(byte) ")
            sb.append("0x").append(HEX_UPPER[v ushr 4]).append(HEX_UPPER[v and 0x0F])
        }
        sb.append("\n};")
        return sb.toString()
    }

    private fun formatKotlinArray(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 14 + 32)
        sb.append("val data = byteArrayOf(\n    ")
        for (i in bytes.indices) {
            if (i > 0) {
                sb.append(if (i % 8 == 0) ",\n    " else ", ")
            }
            val v = bytes[i].toInt() and 0xFF
            sb.append("0x").append(HEX_UPPER[v ushr 4]).append(HEX_UPPER[v and 0x0F])
            if (v >= 0x80) sb.append(".toByte()")
        }
        sb.append("\n)")
        return sb.toString()
    }

    private fun formatPythonBytes(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 4 + 4)
        sb.append("b\"")
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append("\\x").append(HEX_LOWER[v ushr 4]).append(HEX_LOWER[v and 0x0F])
        }
        sb.append('"')
        return sb.toString()
    }

    private fun formatGoSlice(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 6 + 24)
        sb.append("data := []byte{\n\t")
        for (i in bytes.indices) {
            if (i > 0) {
                sb.append(if (i % 12 == 0) ",\n\t" else ", ")
            }
            val v = bytes[i].toInt() and 0xFF
            sb.append("0x").append(HEX_LOWER[v ushr 4]).append(HEX_LOWER[v and 0x0F])
        }
        sb.append(",\n}")
        return sb.toString()
    }

    /**
     * Parses a pasted hex string ("FF AB CD", "FFABCD", "0xFF, 0xAB", etc.) into raw bytes.
     * Returns failure if the string contains invalid hex characters or an odd nibble count.
     */
    fun parseHexPaste(text: String): Result<ByteArray> {
        val cleaned = text.trim()
            .replace("0x", "", ignoreCase = true)
            .replace("\\x", "", ignoreCase = true)
            .replace(Regex("[\\s,;:{}\\[\\]]+"), "")

        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException(HexBundle.message("paste.err.noHex")))
        }
        if (cleaned.length % 2 != 0) {
            return Result.failure(IllegalArgumentException(HexBundle.message("paste.err.oddDigits", cleaned.length.toString())))
        }
        val out = ByteArray(cleaned.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(cleaned[i * 2], 16)
            val lo = Character.digit(cleaned[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) {
                return Result.failure(IllegalArgumentException(HexBundle.message("paste.err.invalidHex")))
            }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return Result.success(out)
    }

    /**
     * Parses pasted text strictly as single-byte raw characters (code points 0..255).
     * Characters outside single-byte range are rejected cleanly without modifying data.
     */
    fun parseSingleByteTextPaste(text: String): Result<ByteArray> {
        if (text.isEmpty()) {
            return Result.failure(IllegalArgumentException(HexBundle.message("paste.err.emptyText")))
        }
        val out = ByteArray(text.length)
        for (i in text.indices) {
            val code = text[i].code
            if (code > 0xFF) {
                return Result.failure(
                    IllegalArgumentException(
                        HexBundle.message(
                            "paste.err.nonSingleByte",
                            text[i].toString(),
                            Integer.toHexString(code).uppercase()
                        )
                    )
                )
            }
            out[i] = code.toByte()
        }
        return Result.success(out)
    }
}
