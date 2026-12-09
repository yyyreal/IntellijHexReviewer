package com.hexreviewer.hexeditor.core

import com.intellij.openapi.vfs.VirtualFile
import java.io.IOException

/**
 * [BinaryDataSource] for non-local [VirtualFile] entries (e.g., files inside JAR/ZIP archives, TempFileSystem, or LightVirtualFiles).
 */
class VirtualFileDataSource(
    private val virtualFile: VirtualFile
) : BinaryDataSource {

    @Volatile
    private var bytes: ByteArray = loadBytes()

    @Volatile
    private var cachedModStamp: Long = virtualFile.modificationStamp

    override val size: Long
        get() = bytes.size.toLong()

    override val isReadOnly: Boolean
        get() = !virtualFile.isWritable

    override val readOnlyReason: String?
        get() = if (isReadOnly) "Virtual file is read-only (${virtualFile.fileSystem.protocol})" else null

    override val modificationStamp: Long
        get() = cachedModStamp

    override val sourcePath
        get() = null

    override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        val data = bytes
        if (offset < 0L || offset >= data.size || length <= 0) return 0
        val start = offset.toInt()
        val count = minOf(length, data.size - start, dest.size - destOffset)
        if (count <= 0) return 0
        System.arraycopy(data, start, dest, destOffset, count)
        return count
    }

    override fun reload() {
        bytes = loadBytes()
        cachedModStamp = virtualFile.modificationStamp
    }

    override fun hasExternalModification(): Boolean {
        return virtualFile.modificationStamp != cachedModStamp
    }

    override fun close() {
        bytes = ByteArray(0)
    }

    private fun loadBytes(): ByteArray {
        return try {
            virtualFile.contentsToByteArray(false)
        } catch (_: IOException) {
            try {
                virtualFile.inputStream.use { it.readAllBytes() }
            } catch (_: IOException) {
                ByteArray(0)
            }
        }
    }
}
