package com.hexreviewer.hexeditor.ui

import com.hexreviewer.hexeditor.bookmarks.HexBookmark
import com.hexreviewer.hexeditor.filetype.HexIcons
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.inspector.DataInspectorDecoder
import com.hexreviewer.hexeditor.inspector.InspectedValue
import com.hexreviewer.hexeditor.settings.HexEditorSettings
import com.hexreviewer.hexeditor.strings.ExtractedString
import com.hexreviewer.hexeditor.strings.StringEncoding
import com.hexreviewer.hexeditor.structure.StructureColorCategory
import com.hexreviewer.hexeditor.structure.StructureNode
import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/**
 * Modern collapsible right-side tool drawer hosting Data Inspector, String Discovery, and Bookmarks.
 */
class HexSidePanel(
    private val onJumpToRange: (offset: Long, length: Long) -> Unit,
    private val onInspectorEditValue: (typeKey: String, newValue: String) -> Result<Unit>,
    private val onScanStrings: (minLen: Int, encodings: Set<StringEncoding>) -> Unit,
    private val onCancelStringScan: () -> Unit,
    private val onAddBookmark: () -> Unit,
    private val onUpdateBookmark: (HexBookmark) -> Unit,
    private val onDeleteBookmark: (String) -> Unit,
    private val onJumpToStructure: (offset: Long, length: Long) -> Unit = onJumpToRange,
    private val onOpenIdeStructureWindow: (() -> Unit)? = null
) : JPanel(BorderLayout()) {

    enum class Tab { INSPECTOR, STRUCTURE, STRINGS, BOOKMARKS }

    private var currentTab: Tab = Tab.INSPECTOR
    val activeTab: Tab get() = currentTab
    private val cardLayout = CardLayout()
    private val cardsPanel = JPanel(cardLayout).apply { isOpaque = false }

    private val tabButtons = LinkedHashMap<Tab, ModernSegmentedButton>()

    // Structure state
    private var structureRoot: StructureNode? = null
    private val structureTreeModel = DefaultTreeModel(DefaultMutableTreeNode())
    internal val structureTree = Tree(structureTreeModel)
    internal val structureFilterField = JBTextField()
    private val expandStructBtn = JButton(AllIcons.Actions.Expandall).apply {
        isFocusable = false
        margin = JBUI.insets(2, 4)
    }
    private val collapseStructBtn = JButton(AllIcons.Actions.Collapseall).apply {
        isFocusable = false
        margin = JBUI.insets(2, 4)
    }
    private val openIdeStructBtn = JButton(AllIcons.Toolwindows.ToolWindowStructure).apply {
        isFocusable = false
        margin = JBUI.insets(2, 4)
    }
    private val structureHintLabel = JBLabel("").apply {
        font = ModernHexTheme.ideSmallFont()
        foreground = ModernHexTheme.offsetFg
    }
    private var suppressingStructSelect = false

    // Data Inspector state
    var bigEndian: Boolean = HexEditorSettings.getInstance().state.bigEndian
        private set
    private var lastInspectedBytes: ByteArray = ByteArray(0)
    private val leBtn = ModernSegmentedButton("", !bigEndian, strongAccent = true)
    private val beBtn = ModernSegmentedButton("", bigEndian, strongAccent = true)
    private val inspectorModel = InspectorTableModel()
    private val inspectorTable = JBTable(inspectorModel)
    private val inspectorHintLabel = JBLabel("").apply {
        font = ModernHexTheme.ideSmallFont()
        foreground = ModernHexTheme.offsetFg
    }

    // Strings state
    private val allStrings = ArrayList<ExtractedString>()
    private val filteredStrings = ArrayList<ExtractedString>()
    private val stringsModel = StringsTableModel()
    private val stringsTable = JBTable(stringsModel)
    private val stringFilterField = JBTextField()
    private val stringEncFilterCombo = JComboBox(arrayOf("", "ASCII", "UTF-8", "UTF-16LE", "UTF-16BE"))
    private val minLenSpinner = JSpinner(SpinnerNumberModel(HexEditorSettings.getInstance().state.minStringLength.coerceIn(2, 128), 2, 128, 1))
    private val scanStringsBtn = JButton("", AllIcons.Actions.Find)
    private val cancelStringsBtn = JButton(AllIcons.Actions.Cancel).apply { isVisible = false }
    private val stringsStatusLabel = JBLabel("").apply {
        font = ModernHexTheme.ideSmallFont()
        foreground = ModernHexTheme.offsetFg
    }
    private var stringsScanning = false

    // Bookmarks state
    private val bookmarksListModel = DefaultListModel<HexBookmark>()
    private val bookmarksList = JList(bookmarksListModel)
    private val addBmBtn = JButton("", AllIcons.General.Add)
    private val bmNameField = JBTextField()
    private val bmCommentArea = JBTextArea(3, 20)
    private val bmSaveNoteBtn = JButton("")
    private val bmDeleteBtn = JButton(AllIcons.Actions.GC)
    private val bmAutoSaveHint = JBLabel("").apply {
        font = ModernHexTheme.ideSmallFont()
        foreground = ModernHexTheme.offsetFg
    }
    private var selectedBookmark: HexBookmark? = null
    private var suppressingBmEvents = false

    private val bmDebounceTimer = Timer(400) {
        saveCurrentBookmarkEdits()
    }.apply { isRepeats = false }

    init {
        preferredSize = Dimension(JBUI.scale(360), JBUI.scale(400))
        minimumSize = Dimension(JBUI.scale(260), JBUI.scale(200))
        background = ModernHexTheme.surfaceBg
        border = BorderFactory.createMatteBorder(0, 1, 0, 0, ModernHexTheme.hairlineBorder)

        add(buildTabHeader(), BorderLayout.NORTH)

        cardsPanel.add(buildInspectorTab(), Tab.INSPECTOR.name)
        cardsPanel.add(buildStructureTab(), Tab.STRUCTURE.name)
        cardsPanel.add(buildStringsTab(), Tab.STRINGS.name)
        cardsPanel.add(buildBookmarksTab(), Tab.BOOKMARKS.name)
        add(cardsPanel, BorderLayout.CENTER)

        selectTab(Tab.INSPECTOR)
        refreshLocalizedTexts()
    }

    fun refreshLocalizedTexts() {
        tabButtons[Tab.INSPECTOR]?.text = HexBundle.message("side.tab.inspector")
        tabButtons[Tab.STRUCTURE]?.text = HexBundle.message("side.tab.structure")
        tabButtons[Tab.STRINGS]?.text = HexBundle.message("side.tab.strings")
        tabButtons[Tab.BOOKMARKS]?.text = HexBundle.message("side.tab.bookmarks")

        structureFilterField.emptyText.text = HexBundle.message("side.structure.filter")
        expandStructBtn.toolTipText = HexBundle.message("side.structure.expandAll")
        collapseStructBtn.toolTipText = HexBundle.message("side.structure.collapseAll")
        openIdeStructBtn.toolTipText = HexBundle.message("side.structure.openIdeWindow")
        structureHintLabel.text = HexBundle.message("side.structure.hint")
        structureTree.emptyText.text = HexBundle.message("structure.none")
        structureTree.repaint()

        leBtn.text = HexBundle.message("side.inspector.le")
        beBtn.text = HexBundle.message("side.inspector.be")
        inspectorHintLabel.text = HexBundle.message("side.inspector.hint")
        inspectorTable.columnModel.getColumn(0).headerValue = HexBundle.message("side.inspector.col.type")
        inspectorTable.columnModel.getColumn(1).headerValue = HexBundle.message("side.inspector.col.value")
        inspectorTable.tableHeader.repaint()
        updateInspector(lastInspectedBytes)

        stringFilterField.emptyText.text = HexBundle.message("side.strings.filter")
        val selEncIdx = stringEncFilterCombo.selectedIndex.coerceAtLeast(0)
        stringEncFilterCombo.model = DefaultComboBoxModel(
            arrayOf(HexBundle.message("side.strings.enc.all"), "ASCII", "UTF-8", "UTF-16LE", "UTF-16BE")
        )
        stringEncFilterCombo.selectedIndex = selEncIdx
        scanStringsBtn.text = HexBundle.message("side.strings.scan")
        stringsTable.columnModel.getColumn(0).headerValue = HexBundle.message("side.strings.col.offset")
        stringsTable.columnModel.getColumn(1).headerValue = HexBundle.message("side.strings.col.enc")
        stringsTable.columnModel.getColumn(2).headerValue = HexBundle.message("side.strings.col.string")
        stringsTable.tableHeader.repaint()
        if (!stringsScanning) {
            stringsStatusLabel.text = if (allStrings.isEmpty()) {
                HexBundle.message("side.strings.hint")
            } else {
                HexBundle.message("side.strings.count", filteredStrings.size.toString(), allStrings.size.toString())
            }
        }

        addBmBtn.text = HexBundle.message("side.bookmarks.add")
        bmDeleteBtn.toolTipText = HexBundle.message("side.bookmarks.delete.tooltip")
        bmNameField.emptyText.text = HexBundle.message("side.bookmarks.namePlaceholder")
        bmSaveNoteBtn.text = HexBundle.message("side.bookmarks.saveNote")
        bmAutoSaveHint.text = HexBundle.message("side.bookmarks.autoSaveHint")
    }

    fun selectTab(tab: Tab) {
        currentTab = tab
        cardLayout.show(cardsPanel, tab.name)
        tabButtons.forEach { (t, btn) -> btn.isSelected = (t == tab) }
    }

    fun updateInspector(bytes: ByteArray) {
        lastInspectedBytes = bytes
        val decoded = DataInspectorDecoder.decode(bytes, bigEndian)
        inspectorModel.setRows(decoded)
    }

    fun clearStringsAndShowProgress(scanning: Boolean, progress: Double, count: Int) {
        stringsScanning = scanning
        scanStringsBtn.isEnabled = !scanning
        cancelStringsBtn.isVisible = scanning
        stringsStatusLabel.text = if (scanning) {
            HexBundle.message("side.strings.scanning", (progress * 100).toInt().toString(), count.toString())
        } else {
            HexBundle.message("side.strings.count", filteredStrings.size.toString(), allStrings.size.toString())
        }
    }

    fun resetStrings() {
        allStrings.clear()
        filteredStrings.clear()
        stringsModel.fireTableDataChanged()
    }

    fun appendStrings(batch: List<ExtractedString>) {
        if (batch.isEmpty()) return
        allStrings.addAll(batch)
        applyStringFilter()
    }

    fun setStructureRoot(root: StructureNode?) {
        structureRoot = root
        rebuildStructureTree()
    }

    fun setBookmarks(items: List<HexBookmark>) {
        val prevId = selectedBookmark?.id
        bookmarksListModel.clear()
        for (item in items) bookmarksListModel.addElement(item)
        if (prevId != null) {
            for (i in 0 until bookmarksListModel.size()) {
                if (bookmarksListModel[i].id == prevId) {
                    bookmarksList.selectedIndex = i
                    break
                }
            }
        }
    }

    private fun buildTabHeader(): JComponent {
        val wrapper = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ModernHexTheme.hairlineBorder),
                JBUI.Borders.empty(6, 8)
            )
        }
        val track = ModernSegmentedTrack(GridLayout(1, 4, JBUI.scale(3), 0))
        val group = ButtonGroup()
        val defs = listOf(
            Tab.INSPECTOR to HexBundle.message("side.tab.inspector"),
            Tab.STRUCTURE to HexBundle.message("side.tab.structure"),
            Tab.STRINGS to HexBundle.message("side.tab.strings"),
            Tab.BOOKMARKS to HexBundle.message("side.tab.bookmarks")
        )
        for ((tab, title) in defs) {
            val btn = ModernSegmentedButton(title, selected = (tab == currentTab), strongAccent = false).apply {
                border = JBUI.Borders.empty(5, 6)
                addActionListener {
                    selectTab(tab)
                    track.repaint()
                }
            }
            group.add(btn)
            tabButtons[tab] = btn
            track.add(btn)
        }
        wrapper.add(track, BorderLayout.CENTER)
        return wrapper
    }

    private fun buildInspectorTab(): JComponent {
        val root = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8)
        }

        val endianBar = ModernSegmentedTrack(GridLayout(1, 2, JBUI.scale(3), 0))
        val grp = ButtonGroup()
        grp.add(leBtn)
        grp.add(beBtn)
        leBtn.addActionListener {
            bigEndian = false
            leBtn.isSelected = true
            endianBar.repaint()
            updateInspector(lastInspectedBytes)
        }
        beBtn.addActionListener {
            bigEndian = true
            beBtn.isSelected = true
            endianBar.repaint()
            updateInspector(lastInspectedBytes)
        }
        endianBar.add(leBtn)
        endianBar.add(beBtn)

        inspectorTable.setShowGrid(false)
        inspectorTable.rowHeight = JBUI.scale(24)
        val monoInspectorFont = ModernHexTheme.editorMonoFont(-1)
        val uiInspectorFont = UIManager.getFont("Table.font") ?: JBUI.Fonts.label()
        inspectorTable.font = monoInspectorFont
        inspectorTable.setDefaultRenderer(Any::class.java, object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(
                table: JTable?,
                value: Any?,
                isSelected: Boolean,
                hasFocus: Boolean,
                row: Int,
                column: Int
            ): Component {
                val c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
                val text = value?.toString().orEmpty()
                c.font = if (column == 0) {
                    ModernHexTheme.fontForText(text, uiInspectorFont)
                } else {
                    ModernHexTheme.fontForText(text, monoInspectorFont)
                }
                return c
            }
        })
        inspectorTable.columnModel.getColumn(0).preferredWidth = JBUI.scale(105)
        inspectorTable.columnModel.getColumn(1).preferredWidth = JBUI.scale(185)
        inspectorTable.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val row = inspectorTable.selectedRow
                if (row < 0) return
                val item = inspectorModel.getRow(row) ?: return
                if (e.clickCount == 2 && item.editable && item.displayValue != "—") {
                    val endianName = if (bigEndian) HexBundle.message("side.inspector.be") else HexBundle.message("side.inspector.le")
                    val input = JOptionPane.showInputDialog(
                        this@HexSidePanel,
                        HexBundle.message("side.inspector.editTitle", item.typeName, endianName),
                        item.displayValue
                    )
                    if (input != null) {
                        val res = onInspectorEditValue(item.typeKey, input)
                        res.onFailure { err ->
                            JOptionPane.showMessageDialog(
                                this@HexSidePanel,
                                err.message ?: HexBundle.message("side.inspector.invalidMsg"),
                                HexBundle.message("side.inspector.invalidTitle"),
                                JOptionPane.WARNING_MESSAGE
                            )
                        }
                    }
                } else if (SwingUtilities.isRightMouseButton(e)) {
                    CopyPasteManager.getInstance().setContents(StringSelection(item.displayValue))
                }
            }
        })

        root.add(endianBar, BorderLayout.NORTH)
        root.add(JBScrollPane(inspectorTable), BorderLayout.CENTER)
        root.add(inspectorHintLabel, BorderLayout.SOUTH)
        return root
    }

    private fun buildStructureTab(): JComponent {
        val root = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8)
        }

        structureFilterField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                rebuildStructureTree()
            }
        })

        expandStructBtn.addActionListener { expandStructureTree(expandAll = true) }
        collapseStructBtn.addActionListener { collapseStructureTree() }
        openIdeStructBtn.isVisible = onOpenIdeStructureWindow != null
        openIdeStructBtn.addActionListener { onOpenIdeStructureWindow?.invoke() }

        val btnBox = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
            isOpaque = false
            add(expandStructBtn)
            add(collapseStructBtn)
            if (onOpenIdeStructureWindow != null) {
                add(openIdeStructBtn)
            }
        }
        val topBar = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = false
            add(structureFilterField, BorderLayout.CENTER)
            add(btnBox, BorderLayout.EAST)
        }

        structureTree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        structureTree.isRootVisible = false
        structureTree.showsRootHandles = true
        structureTree.rowHeight = JBUI.scale(24)
        structureTree.cellRenderer = object : ColoredTreeCellRenderer() {
            override fun customizeCellRenderer(
                tree: JTree,
                value: Any?,
                selected: Boolean,
                expanded: Boolean,
                leaf: Boolean,
                row: Int,
                hasFocus: Boolean
            ) {
                val node = (value as? DefaultMutableTreeNode)?.userObject as? StructureNode ?: return
                icon = structureIconFor(node.category)
                val nameAttrs = if (node.children.isNotEmpty()) {
                    SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                } else {
                    SimpleTextAttributes.REGULAR_ATTRIBUTES
                }
                append(node.name, nameAttrs)

                val rangeText = if (node.length > 0L) {
                    val startHex = "0x${node.offset.toString(16).uppercase()}"
                    val endHex = "0x${(node.offset + node.length - 1L).coerceAtLeast(node.offset).toString(16).uppercase()}"
                    "[$startHex..$endHex]"
                } else {
                    "[0x${node.offset.toString(16).uppercase()}]"
                }
                val suffix = if (node.detail.isNotBlank()) "  ${node.detail}  $rangeText" else "  $rangeText"
                append(suffix, SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }

        structureTree.addTreeSelectionListener {
            if (suppressingStructSelect) return@addTreeSelectionListener
            val node = (structureTree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? StructureNode
                ?: return@addTreeSelectionListener
            onJumpToStructure(node.offset, node.length)
        }

        structureTree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val path = structureTree.getPathForLocation(e.x, e.y) ?: return
                structureTree.selectionPath = path
                val node = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? StructureNode ?: return
                if (SwingUtilities.isRightMouseButton(e)) {
                    ModernHexPopupMenu.showAt(
                        project = null,
                        invoker = structureTree,
                        x = e.x,
                        y = e.y,
                        items = buildStructureContextMenuItems(node)
                    )
                }
            }
        })

        root.add(topBar, BorderLayout.NORTH)
        root.add(JBScrollPane(structureTree), BorderLayout.CENTER)
        root.add(structureHintLabel, BorderLayout.SOUTH)
        return root
    }

    internal fun buildStructureContextMenuItems(node: StructureNode): List<ModernHexMenuItem> {
        val summary = buildString {
            append(node.name)
            if (node.detail.isNotBlank()) append(": ").append(node.detail)
            append(" (0x").append(node.offset.toString(16).uppercase())
            if (node.length > 0L) append(", ").append(node.length).append(" B")
            append(")")
        }
        return listOf(
            ModernHexMenuItem(
                text = HexBundle.message("side.structure.menu.jump"),
                icon = AllIcons.Actions.Forward,
                hint = "0x${node.offset.toString(16).uppercase()}",
                onAction = { onJumpToStructure(node.offset, node.length) }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("side.structure.menu.copy"),
                icon = AllIcons.Actions.Copy,
                onAction = { CopyPasteManager.getInstance().setContents(StringSelection(summary)) }
            )
        )
    }

    private fun rebuildStructureTree() {
        val root = structureRoot
        val query = structureFilterField.text.trim()
        suppressingStructSelect = true
        try {
            if (root == null) {
                structureTree.isRootVisible = false
                structureTreeModel.setRoot(DefaultMutableTreeNode())
                structureTreeModel.reload()
                return
            }
            val built = buildFilteredTreeNode(root, query)
            if (built == null) {
                structureTree.isRootVisible = false
                structureTreeModel.setRoot(DefaultMutableTreeNode())
                structureTreeModel.reload()
                return
            }
            structureTree.isRootVisible = true
            structureTreeModel.setRoot(built)
            structureTreeModel.reload()
            if (query.isNotEmpty()) {
                expandStructureTree(expandAll = true)
            } else {
                expandStructureTree(expandAll = false)
            }
        } finally {
            suppressingStructSelect = false
        }
    }

    private fun buildFilteredTreeNode(node: StructureNode, query: String): DefaultMutableTreeNode? {
        val selfMatches = query.isEmpty() ||
            node.name.contains(query, ignoreCase = true) ||
            node.detail.contains(query, ignoreCase = true)

        val childNodes = ArrayList<DefaultMutableTreeNode>()
        for (child in node.children) {
            val childTree = if (selfMatches && query.isEmpty()) {
                buildFilteredTreeNode(child, "")
            } else if (selfMatches) {
                // Keep all children when parent container matches filter
                buildFilteredTreeNode(child, "")
            } else {
                buildFilteredTreeNode(child, query)
            }
            if (childTree != null) {
                childNodes.add(childTree)
            }
        }

        if (!selfMatches && childNodes.isEmpty()) return null
        val treeNode = DefaultMutableTreeNode(node)
        for (c in childNodes) treeNode.add(c)
        return treeNode
    }

    private fun expandStructureTree(expandAll: Boolean) {
        val rootNode = structureTreeModel.root as? DefaultMutableTreeNode ?: return
        if (rootNode.userObject !is StructureNode) return
        val rootPath = TreePath(rootNode)
        structureTree.expandPath(rootPath)
        if (expandAll) {
            var row = 0
            while (row < structureTree.rowCount && row < 2000) {
                structureTree.expandRow(row)
                row++
            }
        } else {
            // Expand root and first non-leaf child (e.g. PNG -> Chunk: IHDR) so key fields are visible immediately
            for (i in 0 until rootNode.childCount) {
                val child = rootNode.getChildAt(i) as? DefaultMutableTreeNode ?: continue
                if (child.childCount > 0) {
                    structureTree.expandPath(rootPath.pathByAddingChild(child))
                    break
                }
            }
        }
    }

    private fun collapseStructureTree() {
        val rootNode = structureTreeModel.root as? DefaultMutableTreeNode ?: return
        if (rootNode.userObject !is StructureNode) return
        for (row in structureTree.rowCount - 1 downTo 1) {
            structureTree.collapseRow(row)
        }
    }

    private fun structureIconFor(category: StructureColorCategory): Icon = when (category) {
        StructureColorCategory.HEADER -> HexIcons.HEX_EXEC
        StructureColorCategory.TABLE -> AllIcons.Nodes.DataTables
        StructureColorCategory.PAYLOAD -> HexIcons.HEX_DATA
        StructureColorCategory.STRING_OR_RESOURCE -> AllIcons.Nodes.ResourceBundle
        StructureColorCategory.TRAILER -> AllIcons.Nodes.Tag
        StructureColorCategory.METADATA -> AllIcons.Nodes.Property
    }

    private fun buildStringsTab(): JComponent {
        val root = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8)
        }

        stringFilterField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                applyStringFilter()
            }
        })
        stringEncFilterCombo.addActionListener { applyStringFilter() }

        scanStringsBtn.isFocusable = false
        scanStringsBtn.addActionListener {
            val minLen = (minLenSpinner.value as? Int) ?: 4
            onScanStrings(
                minLen,
                setOf(StringEncoding.ASCII, StringEncoding.UTF8, StringEncoding.UTF16_LE, StringEncoding.UTF16_BE)
            )
        }
        cancelStringsBtn.isFocusable = false
        cancelStringsBtn.addActionListener { onCancelStringScan() }

        val topControls = JPanel(GridBagLayout()).apply { isOpaque = false }
        val c = GridBagConstraints().apply { fill = GridBagConstraints.HORIZONTAL; insets = JBUI.insets(2) }
        c.gridx = 0; c.gridy = 0; c.weightx = 1.0; c.gridwidth = 3
        topControls.add(stringFilterField, c)

        c.gridy = 1; c.gridwidth = 1; c.weightx = 0.6
        topControls.add(stringEncFilterCombo, c)
        c.gridx = 1; c.weightx = 0.15
        topControls.add(minLenSpinner, c)
        c.gridx = 2; c.weightx = 0.25
        val btnBox = JPanel(FlowLayout(FlowLayout.RIGHT, 2, 0)).apply {
            isOpaque = false
            add(scanStringsBtn)
            add(cancelStringsBtn)
        }
        topControls.add(btnBox, c)

        stringsTable.setShowGrid(false)
        stringsTable.rowHeight = JBUI.scale(22)
        stringsTable.columnModel.getColumn(0).preferredWidth = JBUI.scale(72)
        stringsTable.columnModel.getColumn(1).preferredWidth = JBUI.scale(56)
        stringsTable.columnModel.getColumn(2).preferredWidth = JBUI.scale(190)

        stringsTable.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val rowAtPoint = stringsTable.rowAtPoint(e.point)
                if (rowAtPoint in filteredStrings.indices) {
                    stringsTable.setRowSelectionInterval(rowAtPoint, rowAtPoint)
                }
                val row = stringsTable.selectedRow
                if (row !in filteredStrings.indices) return
                val item = filteredStrings[row]
                if (SwingUtilities.isRightMouseButton(e)) {
                    ModernHexPopupMenu.showAt(
                        project = null,
                        invoker = stringsTable,
                        x = e.x,
                        y = e.y,
                        items = buildStringsContextMenuItems(item)
                    )
                } else {
                    onJumpToRange(item.offset, item.byteLength.toLong())
                }
            }
        })

        root.add(topControls, BorderLayout.NORTH)
        root.add(JBScrollPane(stringsTable), BorderLayout.CENTER)
        root.add(stringsStatusLabel, BorderLayout.SOUTH)
        return root
    }

    internal fun buildStringsContextMenuItems(item: ExtractedString): List<ModernHexMenuItem> = listOf(
        ModernHexMenuItem(
            text = HexBundle.message("side.strings.menu.copy"),
            icon = AllIcons.Actions.Copy,
            onAction = {
                CopyPasteManager.getInstance().setContents(StringSelection(item.text))
            }
        ),
        ModernHexMenuItem(
            text = HexBundle.message("side.strings.menu.jump"),
            icon = AllIcons.Actions.Forward,
            hint = "0x${item.offset.toString(16).uppercase()}",
            onAction = {
                onJumpToRange(item.offset, item.byteLength.toLong())
            }
        )
    )

    private fun applyStringFilter() {
        val q = stringFilterField.text.trim()
        val encFilter = when (stringEncFilterCombo.selectedIndex) {
            1 -> StringEncoding.ASCII
            2 -> StringEncoding.UTF8
            3 -> StringEncoding.UTF16_LE
            4 -> StringEncoding.UTF16_BE
            else -> null
        }
        filteredStrings.clear()
        for (s in allStrings) {
            if (encFilter != null && s.encoding != encFilter) continue
            if (q.isNotEmpty() && !s.text.contains(q, ignoreCase = true)) continue
            filteredStrings.add(s)
        }
        stringsModel.fireTableDataChanged()
        stringsStatusLabel.text = HexBundle.message("side.strings.count", filteredStrings.size.toString(), allStrings.size.toString())
    }

    private fun buildBookmarksTab(): JComponent {
        val root = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8)
        }

        addBmBtn.isFocusable = false
        addBmBtn.addActionListener { onAddBookmark() }

        bmDeleteBtn.isFocusable = false
        bmDeleteBtn.addActionListener {
            val bm = bookmarksList.selectedValue ?: return@addActionListener
            selectedBookmark = null
            onDeleteBookmark(bm.id)
        }
        val topBar = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = false
            add(addBmBtn, BorderLayout.CENTER)
            add(bmDeleteBtn, BorderLayout.EAST)
        }

        bookmarksList.cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean
            ): Component {
                val lbl = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus) as JLabel
                val bm = value as? HexBookmark ?: return lbl
                val endHex = (bm.offset + bm.length - 1).coerceAtLeast(bm.offset).toString(16).uppercase()
                lbl.text = "<html><b>${bm.name}</b> <span style='color:#888;'>0x${bm.offset.toString(16).uppercase()}..0x$endHex (${bm.length} B)</span></html>"
                lbl.border = JBUI.Borders.empty(4, 6)
                lbl.icon = ColorDotIcon(bm.awtColor())
                return lbl
            }
        }

        bookmarksList.addListSelectionListener {
            val bm = bookmarksList.selectedValue
            selectedBookmark = bm
            suppressingBmEvents = true
            try {
                bmNameField.text = bm?.name ?: ""
                bmCommentArea.text = bm?.comment ?: ""
                bmNameField.isEnabled = bm != null
                bmCommentArea.isEnabled = bm != null
                bmSaveNoteBtn.isEnabled = bm != null
            } finally {
                suppressingBmEvents = false
            }
            if (!it.valueIsAdjusting && bm != null) {
                onJumpToRange(bm.offset, bm.length)
            }
        }

        val autoSaveAdapter = object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                if (!suppressingBmEvents && selectedBookmark != null) {
                    bmDebounceTimer.restart()
                }
            }
        }
        bmNameField.document.addDocumentListener(autoSaveAdapter)
        bmCommentArea.document.addDocumentListener(autoSaveAdapter)
        bmCommentArea.lineWrap = true
        bmCommentArea.wrapStyleWord = true
        bmSaveNoteBtn.isFocusable = false
        bmSaveNoteBtn.addActionListener { saveCurrentBookmarkEdits() }

        val editorBox = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            isOpaque = false
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, ModernHexTheme.hairlineBorder),
                JBUI.Borders.emptyTop(6)
            )
            add(bmNameField, BorderLayout.NORTH)
            add(JBScrollPane(bmCommentArea), BorderLayout.CENTER)
            add(bmAutoSaveHint, BorderLayout.SOUTH)
        }

        bmNameField.isEnabled = false
        bmCommentArea.isEnabled = false

        root.add(topBar, BorderLayout.NORTH)
        root.add(JBScrollPane(bookmarksList), BorderLayout.CENTER)
        root.add(editorBox, BorderLayout.SOUTH)
        return root
    }

    private fun saveCurrentBookmarkEdits() {
        val bm = selectedBookmark ?: return
        val newName = bmNameField.text.trim().ifEmpty { bm.name }
        val updated = bm.copy(name = newName, comment = bmCommentArea.text)
        selectedBookmark = updated
        onUpdateBookmark(updated)
    }

    private class InspectorTableModel : AbstractTableModel() {
        private var rows: List<InspectedValue> = emptyList()

        fun setRows(newRows: List<InspectedValue>) {
            rows = newRows
            fireTableDataChanged()
        }

        fun getRow(row: Int): InspectedValue? = rows.getOrNull(row)

        override fun getRowCount(): Int = rows.size
        override fun getColumnCount(): Int = 2
        override fun getColumnName(column: Int): String =
            if (column == 0) HexBundle.message("side.inspector.col.type") else HexBundle.message("side.inspector.col.value")

        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
            val item = rows[rowIndex]
            return if (columnIndex == 0) item.typeName else item.displayValue
        }
    }

    private inner class StringsTableModel : AbstractTableModel() {
        override fun getRowCount(): Int = filteredStrings.size
        override fun getColumnCount(): Int = 3
        override fun getColumnName(column: Int): String = when (column) {
            0 -> HexBundle.message("side.strings.col.offset")
            1 -> HexBundle.message("side.strings.col.enc")
            else -> HexBundle.message("side.strings.col.string")
        }

        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
            val item = filteredStrings[rowIndex]
            return when (columnIndex) {
                0 -> "0x${item.offset.toString(16).uppercase()}"
                1 -> item.encoding.label
                else -> item.text
            }
        }
    }

    private class ColorDotIcon(private val color: Color) : Icon {
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = color
            g2.fillOval(x + 1, y + 3, 8, 8)
            g2.dispose()
        }

        override fun getIconWidth(): Int = 10
        override fun getIconHeight(): Int = 14
    }
}
