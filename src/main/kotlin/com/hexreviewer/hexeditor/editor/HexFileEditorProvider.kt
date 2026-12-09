package com.hexreviewer.hexeditor.editor

import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile

open class HexFileEditorProvider : FileEditorProvider, DumbAware {

    override fun accept(project: Project, file: VirtualFile): Boolean {
        if (!file.isValid || file.isDirectory) return false

        // Explicit user request ("Open in Hex Editor") works on any file
        if (file.getUserData(FORCE_HEX_EDITOR_KEY) == true) return true

        // Never hijack IDE's internal diff preview virtual files
        val clsName = file.javaClass.name
        if (clsName.contains("DiffVirtualFile") || clsName.contains("DiffViewer")) return false

        val ext = file.extension?.lowercase() ?: ""
        return ext in PRIMARY_BINARY_EXTENSIONS
    }

    override fun createEditor(project: Project, file: VirtualFile): FileEditor {
        return HexFileEditor(project, file)
    }

    override fun getEditorTypeId(): String = EDITOR_TYPE_ID

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.PLACE_BEFORE_DEFAULT_EDITOR

    companion object {
        const val EDITOR_TYPE_ID = "modern-hex-editor"
        @JvmField
        val FORCE_HEX_EDITOR_KEY: Key<Boolean> = Key.create("modern.hex.editor.force")

        val PRIMARY_BINARY_EXTENSIONS = setOf(
            "exe", "dll", "so", "dylib", "obj", "o", "elf", "macho",
            "sys", "ocx", "scr", "wasm", "efi", "ko",
            "bin", "iso", "img", "rom", "fw", "firmware", "dmp", "dump"
        )

        val SECONDARY_BINARY_EXTENSIONS = setOf(
            "class", "bundle", "jar", "war", "ear", "apk",
            "pyc", "pyo", "pyd", "png", "pdf", "zip"
        )
    }
}

/**
 * Secondary tab provider for formats that already have native IDE viewers (images, .class decompiler, archives, PDF),
 * placing the "Hex Editor" tab after the default IDE editor without hijacking double-click previews.
 */
class HexSecondaryFileEditorProvider : FileEditorProvider, DumbAware {

    override fun accept(project: Project, file: VirtualFile): Boolean {
        if (!file.isValid || file.isDirectory) return false
        if (file.getUserData(HexFileEditorProvider.FORCE_HEX_EDITOR_KEY) == true) return false
        val clsName = file.javaClass.name
        if (clsName.contains("DiffVirtualFile") || clsName.contains("DiffViewer")) return false
        val ext = file.extension?.lowercase() ?: ""
        return ext in HexFileEditorProvider.SECONDARY_BINARY_EXTENSIONS
    }

    override fun createEditor(project: Project, file: VirtualFile): FileEditor {
        return HexFileEditor(project, file)
    }

    override fun getEditorTypeId(): String = "modern-hex-editor-secondary"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.PLACE_AFTER_DEFAULT_EDITOR
}
