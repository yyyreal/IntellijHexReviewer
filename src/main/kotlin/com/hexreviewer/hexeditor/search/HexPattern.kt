package com.hexreviewer.hexeditor.search

import com.hexreviewer.hexeditor.i18n.HexBundle
import java.nio.charset.StandardCharsets

enum class SearchMode {
    HEX,
    ASCII,
    UTF8,
    UTF16_LE,
    UTF16_BE
}

/**
 * Compiled binary search pattern supporting exact byte sequences, nibble/byte wildcards,
 * and case-insensitive text matching.
 */
sealed interface CompiledPattern {
    val length: Int

    fun matches(window: ByteArray, index: Int): Boolean

    class ExactBytes(val bytes: ByteArray) : CompiledPattern {
        override val length: Int = bytes.size

        // Boyer-Moore-Horspool bad-character shift table
        val shift = IntArray(256) { bytes.size.coerceAtLeast(1) }.apply {
            for (i in 0 until bytes.size - 1) {
                this[bytes[i].toInt() and 0xFF] = bytes.size - 1 - i
            }
        }

        override fun matches(window: ByteArray, index: Int): Boolean {
            for (i in bytes.indices) {
                if (window[index + i] != bytes[i]) return false
            }
            return true
        }
    }

    class MaskedBytes(
        val values: ByteArray,
        val masks: ByteArray
    ) : CompiledPattern {
        override val length: Int = values.size

        // Index of the first completely fixed byte (mask == 0xFF), or -1 if none
        val anchorIndex: Int = masks.indexOfFirst { it == 0xFF.toByte() }
        val anchorByte: Byte = if (anchorIndex >= 0) values[anchorIndex] else 0

        override fun matches(window: ByteArray, index: Int): Boolean {
            for (i in values.indices) {
                val m = masks[i].toInt() and 0xFF
                if ((window[index + i].toInt() and m) != (values[i].toInt() and m)) {
                    return false
                }
            }
            return true
        }
    }

    class CaseInsensitiveText(
        private val lowerBytes: ByteArray,
        private val upperBytes: ByteArray,
        private val stride: Int // 1 for ASCII/UTF8, 2 for UTF16
    ) : CompiledPattern {
        override val length: Int = lowerBytes.size

        override fun matches(window: ByteArray, index: Int): Boolean {
            if (stride == 1) {
                for (i in lowerBytes.indices) {
                    val b = window[index + i]
                    if (b != lowerBytes[i] && b != upperBytes[i]) return false
                }
                return true
            } else {
                var i = 0
                while (i + 1 < lowerBytes.size) {
                    val b0 = window[index + i]
                    val b1 = window[index + i + 1]
                    val matchLower = (b0 == lowerBytes[i] && b1 == lowerBytes[i + 1])
                    val matchUpper = (b0 == upperBytes[i] && b1 == upperBytes[i + 1])
                    if (!matchLower && !matchUpper) return false
                    i += 2
                }
                return true
            }
        }
    }

    companion object {
        fun compile(query: String, mode: SearchMode, caseSensitive: Boolean): Result<CompiledPattern> {
            if (query.isBlank() && mode == SearchMode.HEX) {
                return Result.failure(IllegalArgumentException(HexBundle.message("search.error.hexEmpty")))
            }
            if (query.isEmpty()) {
                return Result.failure(IllegalArgumentException(HexBundle.message("search.error.queryEmpty")))
            }

            return when (mode) {
                SearchMode.HEX -> compileHex(query)
                SearchMode.ASCII -> compileText(query, StandardCharsets.US_ASCII, 1, caseSensitive)
                SearchMode.UTF8 -> compileText(query, StandardCharsets.UTF_8, 1, caseSensitive)
                SearchMode.UTF16_LE -> compileText(query, StandardCharsets.UTF_16LE, 2, caseSensitive)
                SearchMode.UTF16_BE -> compileText(query, StandardCharsets.UTF_16BE, 2, caseSensitive)
            }
        }

        private fun compileHex(raw: String): Result<CompiledPattern> {
            val tokens = raw.trim()
                .replace(",", " ")
                .replace("0x", "", ignoreCase = true)
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }

            if (tokens.isEmpty()) {
                return Result.failure(IllegalArgumentException(HexBundle.message("search.error.emptyHex")))
            }

            // Support contiguous hex like "FFABCD" or "FF??CD" as well as spaced tokens
            val byteTokens = ArrayList<String>()
            for (token in tokens) {
                if (token.length <= 2) {
                    byteTokens.add(token.padStart(2, '0'))
                } else {
                    if (token.length % 2 != 0) {
                        return Result.failure(IllegalArgumentException(HexBundle.message("search.error.oddNibbles", token)))
                    }
                    for (i in token.indices step 2) {
                        byteTokens.add(token.substring(i, i + 2))
                    }
                }
            }

            val values = ByteArray(byteTokens.size)
            val masks = ByteArray(byteTokens.size)
            var hasWildcard = false

            for ((idx, tok) in byteTokens.withIndex()) {
                val c0 = tok[0]
                val c1 = tok[1]
                var v = 0
                var m = 0

                if (c0 == '?' || c0 == '*') {
                    hasWildcard = true
                } else {
                    val d0 = hexVal(c0)
                        ?: return Result.failure(IllegalArgumentException(HexBundle.message("search.error.invalidHexChar", c0.toString())))
                    v = v or (d0 shl 4)
                    m = m or 0xF0
                }

                if (c1 == '?' || c1 == '*') {
                    hasWildcard = true
                } else {
                    val d1 = hexVal(c1)
                        ?: return Result.failure(IllegalArgumentException(HexBundle.message("search.error.invalidHexChar", c1.toString())))
                    v = v or d1
                    m = m or 0x0F
                }

                values[idx] = v.toByte()
                masks[idx] = m.toByte()
            }

            return if (!hasWildcard) {
                Result.success(ExactBytes(values))
            } else {
                Result.success(MaskedBytes(values, masks))
            }
        }

        private fun compileText(
            query: String,
            charset: java.nio.charset.Charset,
            stride: Int,
            caseSensitive: Boolean
        ): Result<CompiledPattern> {
            return if (caseSensitive) {
                val bytes = query.toByteArray(charset)
                if (bytes.isEmpty()) Result.failure(IllegalArgumentException(HexBundle.message("search.error.emptyEncoded")))
                else Result.success(ExactBytes(bytes))
            } else {
                val lower = query.lowercase().toByteArray(charset)
                val upper = query.uppercase().toByteArray(charset)
                if (lower.size != upper.size) {
                    // Fallback to exact UTF-8 case-sensitive or lower if locale expansion changed byte length
                    Result.success(ExactBytes(query.toByteArray(charset)))
                } else {
                    Result.success(CaseInsensitiveText(lower, upper, stride))
                }
            }
        }

        private fun hexVal(c: Char): Int? = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> null
        }
    }
}
