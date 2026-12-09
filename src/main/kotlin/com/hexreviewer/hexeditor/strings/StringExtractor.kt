package com.hexreviewer.hexeditor.strings

import com.hexreviewer.hexeditor.core.BytePatchDocument
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

enum class StringEncoding(val label: String) {
    ASCII("ASCII"),
    UTF8("UTF-8"),
    UTF16_LE("UTF-16LE"),
    UTF16_BE("UTF-16BE")
}

data class ExtractedString(
    val offset: Long,
    val byteLength: Int,
    val encoding: StringEncoding,
    val text: String
)

/**
 * Streaming cancelable extractor for readable ASCII, UTF-8, and UTF-16 LE/BE strings.
 */
object StringExtractor {

    private const val BUFFER_SIZE = 1024 * 1024 // 1 MB
    const val MAX_RESULTS = 100_000

    fun extract(
        document: BytePatchDocument,
        minLength: Int = 4,
        encodings: Set<StringEncoding> = setOf(
            StringEncoding.ASCII,
            StringEncoding.UTF8,
            StringEncoding.UTF16_LE,
            StringEncoding.UTF16_BE
        ),
        cancelled: AtomicBoolean,
        onBatch: ((items: List<ExtractedString>, progress: Double) -> Unit)? = null
    ): List<ExtractedString> {
        val results = ArrayList<ExtractedString>(512)
        val batch = ArrayList<ExtractedString>(128)
        val total = document.size
        if (total <= 0L || encodings.isEmpty()) {
            onBatch?.invoke(emptyList(), 1.0)
            return results
        }

        val scanAscii = StringEncoding.ASCII in encodings
        val scanUtf8 = StringEncoding.UTF8 in encodings
        val scanUtf16Le = StringEncoding.UTF16_LE in encodings
        val scanUtf16Be = StringEncoding.UTF16_BE in encodings

        val buf = ByteArray(BUFFER_SIZE)
        var pos = 0L

        // Accumulators across chunk boundaries (capped at 4096 bytes per string)
        val asciiRun = ByteArrayBuilder(256)
        var asciiStart = -1L

        val utf16LeRun = ByteArrayBuilder(256)
        var utf16LeStart = -1L

        val utf16BeRun = ByteArrayBuilder(256)
        var utf16BeStart = -1L

        var prevByte = -1
        var prevOffset = -1L

        fun emit(item: ExtractedString) {
            if (results.size >= MAX_RESULTS) return
            results.add(item)
            batch.add(item)
        }

        fun flushAscii() {
            val len = asciiRun.size()
            if (len >= minLength && asciiStart >= 0L) {
                val raw = asciiRun.toByteArray()
                val isPureAscii = raw.all { (it.toInt() and 0x80) == 0 }
                if (isPureAscii && scanAscii) {
                    emit(ExtractedString(asciiStart, len, StringEncoding.ASCII, String(raw, StandardCharsets.US_ASCII)))
                } else if (!isPureAscii && scanUtf8) {
                    val decoded = String(raw, StandardCharsets.UTF_8)
                    if (!decoded.contains('\uFFFD') && decoded.length >= minLength) {
                        emit(ExtractedString(asciiStart, len, StringEncoding.UTF8, decoded))
                    }
                } else if (scanUtf8 && !scanAscii) {
                    emit(ExtractedString(asciiStart, len, StringEncoding.UTF8, String(raw, StandardCharsets.UTF_8)))
                }
            }
            asciiRun.clear()
            asciiStart = -1L
        }

        fun flushUtf16(run: ByteArrayBuilder, start: Long, enc: StringEncoding, charset: java.nio.charset.Charset) {
            val len = run.size()
            if (len >= minLength * 2 && start >= 0L) {
                val text = String(run.toByteArray(), charset)
                if (text.length >= minLength) {
                    emit(ExtractedString(start, len, enc, text))
                }
            }
            run.clear()
        }

        while (pos < total && !cancelled.get() && results.size < MAX_RESULTS) {
            val n = document.read(pos, buf, 0, minOf(buf.size.toLong(), total - pos).toInt())
            if (n <= 0) break

            for (i in 0 until n) {
                if (cancelled.get() || results.size >= MAX_RESULTS) break
                val b = buf[i].toInt() and 0xFF
                val off = pos + i

                // ASCII / UTF-8 stream
                if (scanAscii || scanUtf8) {
                    val printableAscii = (b in 0x20..0x7E) || b == 0x09
                    val utf8ContinueOrLead = scanUtf8 && (b >= 0x80 && b != 0xFF && b != 0xFE)
                    if ((printableAscii || utf8ContinueOrLead) && asciiRun.size() < 4096) {
                        if (asciiStart < 0L) asciiStart = off
                        asciiRun.append(b.toByte())
                    } else {
                        flushAscii()
                    }
                }

                // UTF-16LE (aligned on 2-byte pairs relative to start or even offset)
                if (scanUtf16Le && (off and 1L) == 1L && prevOffset == off - 1L) {
                    val code = prevByte or (b shl 8)
                    if (isReadableUtf16Char(code) && utf16LeRun.size() < 4096) {
                        if (utf16LeStart < 0L) utf16LeStart = prevOffset
                        utf16LeRun.append(prevByte.toByte())
                        utf16LeRun.append(b.toByte())
                    } else {
                        flushUtf16(utf16LeRun, utf16LeStart, StringEncoding.UTF16_LE, StandardCharsets.UTF_16LE)
                        utf16LeStart = -1L
                    }
                }

                // UTF-16BE
                if (scanUtf16Be && (off and 1L) == 1L && prevOffset == off - 1L) {
                    val code = (prevByte shl 8) or b
                    if (isReadableUtf16Char(code) && utf16BeRun.size() < 4096) {
                        if (utf16BeStart < 0L) utf16BeStart = prevOffset
                        utf16BeRun.append(prevByte.toByte())
                        utf16BeRun.append(b.toByte())
                    } else {
                        flushUtf16(utf16BeRun, utf16BeStart, StringEncoding.UTF16_BE, StandardCharsets.UTF_16BE)
                        utf16BeStart = -1L
                    }
                }

                prevByte = b
                prevOffset = off
            }

            pos += n
            if (batch.isNotEmpty()) {
                val progress = (pos.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
                onBatch?.invoke(ArrayList(batch), progress)
                batch.clear()
            }
        }

        if (!cancelled.get()) {
            flushAscii()
            flushUtf16(utf16LeRun, utf16LeStart, StringEncoding.UTF16_LE, StandardCharsets.UTF_16LE)
            flushUtf16(utf16BeRun, utf16BeStart, StringEncoding.UTF16_BE, StandardCharsets.UTF_16BE)
            onBatch?.invoke(ArrayList(batch), 1.0)
        }
        return results
    }

    private fun isReadableUtf16Char(code: Int): Boolean {
        return (code in 0x20..0x7E) || (code in 0xA0..0x02FF) || (code in 0x0400..0x04FF) || (code in 0x4E00..0x9FFF)
    }

    private class ByteArrayBuilder(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity)
        private var count = 0

        fun append(b: Byte) {
            if (count == buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[count++] = b
        }

        fun size(): Int = count

        fun clear() {
            count = 0
        }

        fun toByteArray(): ByteArray = buf.copyOf(count)
    }
}
