package com.hexreviewer.hexeditor.editor

import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.core.PagedFileDataSource
import com.hexreviewer.hexeditor.core.VirtualFileDataSource
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.structure.HexStructureViewBuilder
import com.intellij.ide.structureView.StructureViewBuilder
import com.intellij.openapi.command.undo.DocumentReference
import com.intellij.openapi.command.undo.DocumentReferenceManager
import com.intellij.openapi.command.undo.DocumentReferenceProvider
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorLocation
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.beans.PropertyChangeListener
import java.beans.PropertyChangeSupport
import java.nio.file.Path
import javax.swing.JComponent

class HexFileEditor(
    private val project: Project,
    private val virtualFile: VirtualFile
) : UserDataHolderBase(), FileEditor, DocumentReferenceProvider {

    private val pcs = PropertyChangeSupport(this)
    private val document: BytePatchDocument = createDocument(virtualFile)
    private var lastModified = false
    private var cachedDocumentReference: DocumentReference? = null

    val view: HexEditorView = HexEditorView(project, virtualFile, document) { isMod ->
        if (lastModified != isMod) {
            val old = lastModified
            lastModified = isMod
            pcs.firePropertyChange(FileEditor.getPropModified(), old, isMod)
        }
    }.apply {
        ownerFileEditor = this@HexFileEditor
    }

    override fun getComponent(): JComponent = view

    override fun getPreferredFocusedComponent(): JComponent = view.canvas.focusTarget

    override fun getName(): String = HexBundle.message("editor.tab.name")

    override fun setState(state: FileEditorState) {}

    override fun isModified(): Boolean = document.isModified

    override fun isValid(): Boolean = virtualFile.isValid

    override fun selectNotify() {
        view.onEditorSelected()
    }

    override fun addPropertyChangeListener(listener: PropertyChangeListener) {
        pcs.addPropertyChangeListener(listener)
    }

    override fun removePropertyChangeListener(listener: PropertyChangeListener) {
        pcs.removePropertyChangeListener(listener)
    }

    override fun getCurrentLocation(): FileEditorLocation? = null

    override fun getFile(): VirtualFile = virtualFile

    override fun getDocumentReferences(): Collection<DocumentReference> {
        if (virtualFile.isValid) {
            cachedDocumentReference = DocumentReferenceManager.getInstance().create(virtualFile)
        }
        return listOfNotNull(cachedDocumentReference)
    }

    override fun getStructureViewBuilder(): StructureViewBuilder {
        return HexStructureViewBuilder(
            rootNodeProvider = { view.parsedStructure },
            fileName = virtualFile.name,
            addListener = { r -> view.addStructureListener(r) },
            removeListener = { r -> view.removeStructureListener(r) },
            onNavigate = { off, len ->
                view.canvas.highlightStructureRange(off, len)
            }
        )
    }

    override fun dispose() {
        view.dispose()
    }

    private fun createDocument(file: VirtualFile): BytePatchDocument {
        val localPath = if (file.fileSystem.protocol == LocalFileSystem.PROTOCOL && file.isInLocalFileSystem) {
            runCatching { java.nio.file.Path.of(file.path) }.getOrNull()
                ?.takeIf { java.nio.file.Files.isRegularFile(it) }
        } else null

        val source = if (localPath != null) {
            PagedFileDataSource(localPath)
        } else {
            VirtualFileDataSource(file)
        }
        return BytePatchDocument(source)
    }
}
