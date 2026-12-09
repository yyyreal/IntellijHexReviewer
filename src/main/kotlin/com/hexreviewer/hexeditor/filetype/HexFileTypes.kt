package com.hexreviewer.hexeditor.filetype

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

object HexIcons {
    @JvmField
    val HEX_FILE: Icon = IconLoader.getIcon("/icons/hex_file.svg", HexIcons::class.java)

    @JvmField
    val HEX_EXEC: Icon = IconLoader.getIcon("/icons/hex_exec.svg", HexIcons::class.java)

    @JvmField
    val HEX_DATA: Icon = IconLoader.getIcon("/icons/hex_data.svg", HexIcons::class.java)
}

class HexExecutableFileType private constructor() : FileType {
    override fun getName(): String = "HexExecutable"
    override fun getDescription(): String = HexBundle.message("filetype.exec.description")
    override fun getDefaultExtension(): String = "bin"
    override fun getIcon(): Icon = HexIcons.HEX_EXEC
    override fun isBinary(): Boolean = true
    override fun isReadOnly(): Boolean = false

    companion object {
        @JvmField
        val INSTANCE = HexExecutableFileType()
    }
}

class HexBinaryDataFileType private constructor() : FileType {
    override fun getName(): String = "HexBinaryData"
    override fun getDescription(): String = HexBundle.message("filetype.data.description")
    override fun getDefaultExtension(): String = "bin"
    override fun getIcon(): Icon = HexIcons.HEX_DATA
    override fun isBinary(): Boolean = true
    override fun isReadOnly(): Boolean = false

    companion object {
        @JvmField
        val INSTANCE = HexBinaryDataFileType()
    }
}
