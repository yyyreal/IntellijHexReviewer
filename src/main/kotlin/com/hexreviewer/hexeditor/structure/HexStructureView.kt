package com.hexreviewer.hexeditor.structure

import com.hexreviewer.hexeditor.filetype.HexIcons
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.intellij.icons.AllIcons
import com.intellij.ide.structureView.*
import com.intellij.ide.structureView.StructureViewModel.ElementInfoProvider
import com.intellij.ide.util.treeView.smartTree.Filter
import com.intellij.ide.util.treeView.smartTree.Grouper
import com.intellij.ide.util.treeView.smartTree.Sorter
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.editor.Editor
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.Icon

class HexStructureViewBuilder(
    private val rootNodeProvider: () -> StructureNode?,
    private val fileName: String,
    private val addListener: (Runnable) -> Unit,
    private val removeListener: (Runnable) -> Unit,
    private val onNavigate: (offset: Long, length: Long) -> Unit
) : TreeBasedStructureViewBuilder() {

    override fun createStructureViewModel(editor: Editor?): StructureViewModel {
        return HexStructureViewModel(rootNodeProvider, fileName, addListener, removeListener, onNavigate)
    }

    override fun isRootNodeShown(): Boolean = true
}

class HexStructureViewModel(
    private val rootNodeProvider: () -> StructureNode?,
    private val fileName: String,
    private val addListener: (Runnable) -> Unit,
    private val removeListener: (Runnable) -> Unit,
    private val onNavigate: (offset: Long, length: Long) -> Unit
) : StructureViewModel, ElementInfoProvider {

    private val modelListeners = CopyOnWriteArrayList<ModelListener>()
    private val posListeners = CopyOnWriteArrayList<FileEditorPositionListener>()
    private val updateHook = Runnable {
        modelListeners.forEach { it.onModelChanged() }
    }

    init {
        addListener(updateHook)
    }

    override fun getRoot(): StructureViewTreeElement {
        val rootNode = rootNodeProvider()
            ?: StructureNode(fileName, HexBundle.message("structure.none"), 0L, 0L, StructureColorCategory.METADATA)
        return HexStructureTreeElement(rootNode, onNavigate)
    }

    override fun getSorters(): Array<Sorter> = Sorter.EMPTY_ARRAY

    override fun getFilters(): Array<Filter> = Filter.EMPTY_ARRAY

    override fun getGroupers(): Array<Grouper> = Grouper.EMPTY_ARRAY

    override fun getCurrentEditorElement(): Any? = null

    override fun addEditorPositionListener(listener: FileEditorPositionListener) {
        posListeners.add(listener)
    }

    override fun removeEditorPositionListener(listener: FileEditorPositionListener) {
        posListeners.remove(listener)
    }

    override fun addModelListener(modelListener: ModelListener) {
        modelListeners.add(modelListener)
    }

    override fun removeModelListener(modelListener: ModelListener) {
        modelListeners.remove(modelListener)
    }

    override fun shouldEnterElement(element: Any?): Boolean = false

    override fun isAlwaysShowsPlus(element: StructureViewTreeElement): Boolean = false

    override fun isAlwaysLeaf(element: StructureViewTreeElement): Boolean {
        val node = (element as? HexStructureTreeElement)?.node ?: return true
        return node.children.isEmpty()
    }

    override fun dispose() {
        removeListener(updateHook)
        modelListeners.clear()
        posListeners.clear()
    }
}

class HexStructureTreeElement(
    val node: StructureNode,
    private val onNavigate: (offset: Long, length: Long) -> Unit
) : StructureViewTreeElement, ItemPresentation {

    override fun getValue(): Any = node

    override fun getPresentation(): ItemPresentation = this

    override fun getChildren(): Array<TreeElement> {
        if (node.children.isEmpty()) return TreeElement.EMPTY_ARRAY
        return node.children.map { HexStructureTreeElement(it, onNavigate) }.toTypedArray()
    }

    override fun navigate(requestFocus: Boolean) {
        onNavigate(node.offset, node.length)
    }

    override fun canNavigate(): Boolean = true

    override fun canNavigateToSource(): Boolean = true

    override fun getPresentableText(): String = node.name

    override fun getLocationString(): String {
        val offHex = "0x${node.offset.toString(16).uppercase()}"
        return if (node.detail.isNotBlank()) "$offHex • ${node.detail}" else offHex
    }

    override fun getIcon(unused: Boolean): Icon = when (node.category) {
        StructureColorCategory.HEADER -> HexIcons.HEX_EXEC
        StructureColorCategory.TABLE -> AllIcons.Nodes.DataTables
        StructureColorCategory.PAYLOAD -> HexIcons.HEX_DATA
        StructureColorCategory.STRING_OR_RESOURCE -> AllIcons.Nodes.ResourceBundle
        StructureColorCategory.TRAILER -> AllIcons.Nodes.Tag
        StructureColorCategory.METADATA -> AllIcons.Nodes.Property
    }
}
