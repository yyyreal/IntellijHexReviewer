package com.hexreviewer.hexeditor.editor

import com.hexreviewer.hexeditor.bookmarks.HexBookmark
import com.hexreviewer.hexeditor.bookmarks.HexBookmarkService
import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.export.ByteFormatter
import com.hexreviewer.hexeditor.export.CopyFormat
import com.hexreviewer.hexeditor.filetype.HexIcons
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.i18n.UiLanguage
import com.hexreviewer.hexeditor.inspector.DataInspectorDecoder
import com.hexreviewer.hexeditor.search.CompiledPattern
import com.hexreviewer.hexeditor.search.SearchEngine
import com.hexreviewer.hexeditor.search.SearchMatch
import com.hexreviewer.hexeditor.search.SearchMode
import com.hexreviewer.hexeditor.settings.HexEditorSettings
import com.hexreviewer.hexeditor.strings.StringEncoding
import com.hexreviewer.hexeditor.strings.StringExtractor
import com.hexreviewer.hexeditor.structure.BinaryStructureParserRegistry
import com.hexreviewer.hexeditor.structure.StructureNode
import com.hexreviewer.hexeditor.ui.*
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.undo.BasicUndoableAction
import com.intellij.openapi.command.undo.DocumentReference
import com.intellij.openapi.command.undo.DocumentReferenceManager
import com.intellij.openapi.command.undo.DocumentReferenceProvider
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.LowMemoryWatcher
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.ReadonlyStatusHandler
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.JBSplitter
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.swing.*

class HexEditorView(
    private val project: Project,
    private val virtualFile: VirtualFile,
    val document: BytePatchDocument,
    private val onModifiedStateChanged: (Boolean) -> Unit
) : JPanel(BorderLayout()), Disposable {

    val canvas = HexEditorCanvas(document, this)
    private val searchBar = HexSearchBar(
        onSearchTriggered = { q, mode, cs -> startSearch(q, mode, cs) },
        onNavigateMatch = { fwd -> navigateMatch(fwd) },
        onCancelSearch = { cancelSearch() },
        onReplaceOne = { txt, mode -> replaceCurrentMatch(txt, mode) },
        onClose = { canvas.focusCanvas() }
    )
    internal val sidePanel = HexSidePanel(
        onJumpToRange = { off, len ->
            canvas.selectRange(off, len, scrollIntoView = true)
            canvas.focusCanvas()
        },
        onInspectorEditValue = { typeKey, newVal -> editFromInspector(typeKey, newVal) },
        onScanStrings = { minLen, encs -> startStringScan(minLen, encs) },
        onCancelStringScan = { cancelStringScan() },
        onAddBookmark = { promptAddBookmark() },
        onUpdateBookmark = { bm -> updateBookmark(bm) },
        onDeleteBookmark = { id -> deleteBookmark(id) },
        onJumpToStructure = { off, len ->
            canvas.highlightStructureRange(off, len)
            canvas.focusCanvas()
        },
        onOpenIdeStructureWindow = { openIdeStructureToolWindow() }
    )
    private val statusBar = HexStatusBar(
        onToggleMode = {
            canvas.editMode = if (canvas.editMode == EditMode.OVERWRITE) EditMode.INSERT else EditMode.OVERWRITE
        },
        onSaveNow = { saveDocumentAsync(userInitiated = true) }
    )

    private val splitter = JBSplitter(false, 0.72f).apply {
        splitterProportionKey = "ModernHexEditor.SideSplitter"
    }

    // Toolbar controls
    internal val formatBadge = PillBadgeLabel("")
    private val bprCombo = ComboBox(arrayOf("8", "16", "32", "Auto")).apply { isFocusable = false }
    private var refreshingBprModel = false
    private val gotoBtn = JButton("", AllIcons.Actions.Forward).apply { isFocusable = false }
    private val findBtn = JButton("", AllIcons.Actions.Find).apply { isFocusable = false }
    private val copyAsBtn = JButton("", AllIcons.Actions.Copy).apply { isFocusable = false }
    private val bmBtn = JButton("", AllIcons.Nodes.Bookmark).apply { isFocusable = false }
    private val saveBtn = JButton("", AllIcons.Actions.MenuSaveall).apply {
        isFocusable = false
        isEnabled = false
    }
    private val structToggleBtn = JToggleButton("", HexIcons.HEX_EXEC).apply {
        isFocusable = false
        isSelected = HexEditorSettings.getInstance().state.highlightStructureOnOpen
    }
    private val sideDrawerToggleBtn = JToggleButton("", AllIcons.General.LayoutEditorOnly).apply {
        isFocusable = false
        isSelected = HexEditorSettings.getInstance().state.showInspectorByDefault
    }
    private val langBtn = JButton("").apply {
        isFocusable = false
        font = ModernHexTheme.ideSmallFont(bold = true)
    }
    private val settingsBtn = JButton(AllIcons.General.Settings).apply { isFocusable = false }

    // Background executors & state
    private val bgExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("HexEditorWorker", 2)
    private val saveExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("HexEditorSaver", 1)

    private var searchCancelFlag = AtomicBoolean(false)
    private val searchVersion = AtomicLong(0L)
    private var currentMatches: MutableList<SearchMatch> = ArrayList()
    private var currentMatchIdx: Int = -1

    private var stringCancelFlag = AtomicBoolean(false)
    private val stringScanVersion = AtomicLong(0L)

    @Volatile
    var ownerFileEditor: FileEditor? = null

    @Volatile
    var parsedStructure: StructureNode? = null
        private set

    private val structureListeners = CopyOnWriteArrayList<Runnable>()

    fun addStructureListener(listener: Runnable) {
        structureListeners.add(listener)
    }

    fun removeStructureListener(listener: Runnable) {
        structureListeners.remove(listener)
    }

    private var largeFileWarningAccepted = false
    private var writableConfirmed = false
    private var isReloadingOrSaving = false

    private val bookmarkService = HexBookmarkService.getInstance(project)
    private val bookmarkFileKey = bookmarkService.resolveKey(virtualFile)
    private val bookmarkListener = HexBookmarkService.Listener { key ->
        if (key == bookmarkFileKey) {
            SwingUtilities.invokeLater { refreshBookmarks() }
        }
    }
    private val languageListener = Runnable {
        SwingUtilities.invokeLater {
            if (!disposed) refreshLocalizedTexts()
        }
    }

    private val autoSaveTimer = Timer(HexEditorSettings.getInstance().state.autoSaveDelayMs.coerceIn(200, 10000)) {
        if (document.isModified && !document.source.isReadOnly && HexEditorSettings.getInstance().state.autoSaveEdits) {
            saveDocumentAsync(userInitiated = false)
        }
    }.apply { isRepeats = false }

    @Volatile
    private var disposed = false

    init {
        val topArea = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(buildToolbar(), BorderLayout.NORTH)
            add(searchBar, BorderLayout.SOUTH)
        }
        add(topArea, BorderLayout.NORTH)

        splitter.firstComponent = canvas
        splitter.secondComponent = if (sideDrawerToggleBtn.isSelected) sidePanel else null
        add(splitter, BorderLayout.CENTER)
        add(statusBar, BorderLayout.SOUTH)

        hookCanvasEvents()
        refreshBookmarks()
        bookmarkService.addListener(bookmarkListener)
        HexBundle.addLanguageChangeListener(languageListener)

        // Memory pressure reaction
        LowMemoryWatcher.register({
            document.source.trimCaches()
        }, this)

        // External file changes via VFS
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (isReloadingOrSaving || disposed) return
                val touched = events.any { it is VFileContentChangeEvent && it.file == virtualFile }
                if (touched) {
                    SwingUtilities.invokeLater { handleExternalModificationCheck() }
                }
            }
        })

        // Save lifecycle integration (Save All, Build, VCS Commit)
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            FileDocumentManagerListener.TOPIC,
            object : FileDocumentManagerListener {
                override fun beforeAllDocumentsSaving() {
                    if (!disposed && document.isModified && !document.source.isReadOnly) {
                        saveDocumentAsync(userInitiated = false)
                    }
                }
            }
        )

        // Initial read-only / status update
        statusBar.updateEditMode(canvas.editMode)
        statusBar.updateReadOnly(document.source.isReadOnly, document.source.readOnlyReason)
        statusBar.updateCursor(0L, 0L, 0L, document.size)
        updateInspectorAt(0L)
        refreshLocalizedTexts()

        if (document.source.isReadOnly && document.source.readOnlyReason != null) {
            notifyUser(
                HexBundle.message("notify.ro.title"),
                document.source.readOnlyReason!!,
                NotificationType.INFORMATION
            )
        }

        // Parse binary structure asynchronously
        parseStructureAsync()
    }

    private fun buildToolbar(): JComponent {
        val bar = JPanel(BorderLayout()).apply {
            background = ModernHexTheme.surfaceBg
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ModernHexTheme.hairlineBorder),
                JBUI.Borders.empty(4, 8)
            )
        }

        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply { isOpaque = false }
        val right = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply { isOpaque = false }

        formatBadge.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        formatBadge.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    openStructureTab()
                }
            }
        })
        left.add(formatBadge)

        bprCombo.selectedIndex = when (HexEditorSettings.getInstance().state.bytesPerRow) {
            8 -> 0
            32 -> 2
            0 -> 3
            else -> 1
        }
        bprCombo.addActionListener {
            if (refreshingBprModel) return@addActionListener
            canvas.configuredBytesPerRow = when (bprCombo.selectedIndex) {
                0 -> 8
                2 -> 32
                3 -> 0
                else -> 16
            }
        }
        left.add(bprCombo)

        val encCombo = ComboBox(TextColumnEncoding.entries.toTypedArray()).apply {
            isFocusable = false
            selectedItem = canvas.textEncoding
            renderer = object : DefaultListCellRenderer() {
                override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean): Component {
                    return super.getListCellRendererComponent(list, (value as? TextColumnEncoding)?.label ?: "", index, isSelected, cellHasFocus)
                }
            }
            addActionListener {
                (selectedItem as? TextColumnEncoding)?.let { canvas.textEncoding = it }
            }
        }
        left.add(encCombo)

        gotoBtn.addActionListener { showGoToOffsetDialog() }
        findBtn.addActionListener { openSearchBar() }
        copyAsBtn.addActionListener { showCopyAsMenu(copyAsBtn) }
        bmBtn.addActionListener { promptAddBookmark() }

        structToggleBtn.addActionListener {
            canvas.showStructureHighlights = structToggleBtn.isSelected
        }
        saveBtn.addActionListener { saveDocumentAsync(userInitiated = true) }

        langBtn.addActionListener { showLanguageSwitchMenu() }
        settingsBtn.addActionListener {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, HexBundle.message("configurable.hexeditor.displayName"))
        }

        sideDrawerToggleBtn.addActionListener {
            splitter.secondComponent = if (sideDrawerToggleBtn.isSelected) sidePanel else null
            splitter.revalidate()
            canvas.focusCanvas()
        }

        left.add(gotoBtn)
        left.add(findBtn)
        left.add(copyAsBtn)
        left.add(bmBtn)
        left.add(structToggleBtn)
        left.add(saveBtn)

        right.add(sideDrawerToggleBtn)
        right.add(langBtn)
        right.add(settingsBtn)

        bar.add(left, BorderLayout.CENTER)
        bar.add(right, BorderLayout.EAST)
        return bar
    }

    internal fun buildLanguageSwitchMenuItems(): List<ModernHexMenuItem> {
        val settings = HexEditorSettings.getInstance().state
        val current = UiLanguage.fromCode(settings.uiLanguage)
        val items = listOf(
            Triple(UiLanguage.AUTO, HexBundle.message("settings.language.auto"), "IDE"),
            Triple(UiLanguage.ZH_CN, HexBundle.message("settings.language.zh"), "中文"),
            Triple(UiLanguage.EN, HexBundle.message("settings.language.en"), "EN")
        )
        return items.map { (lang, label, tag) ->
            ModernHexMenuItem(
                text = label,
                hint = tag,
                checked = (lang == current),
                onAction = {
                    settings.uiLanguage = lang.code
                    HexBundle.notifyLanguageChanged()
                }
            )
        }
    }

    private fun showLanguageSwitchMenu() {
        ModernHexPopupMenu.showBelow(project, langBtn, buildLanguageSwitchMenuItems())
    }

    fun refreshLocalizedTexts() {
        val root = parsedStructure
        if (root != null) {
            formatBadge.updateStyle(root.name, ModernHexTheme.selectionBg, ModernHexTheme.accentBlue, ModernHexTheme.accentBlue)
        } else {
            formatBadge.updateStyle(HexBundle.message("toolbar.format.raw"), ModernHexTheme.cardBg, ModernHexTheme.hairlineBorder, ModernHexTheme.offsetFg)
        }
        formatBadge.toolTipText = HexBundle.message("toolbar.format.tooltip")

        val bprIdx = bprCombo.selectedIndex.coerceIn(0, 3)
        refreshingBprModel = true
        try {
            bprCombo.model = DefaultComboBoxModel(
                arrayOf(
                    HexBundle.message("toolbar.bpr.8"),
                    HexBundle.message("toolbar.bpr.16"),
                    HexBundle.message("toolbar.bpr.32"),
                    HexBundle.message("toolbar.bpr.auto")
                )
            )
            bprCombo.selectedIndex = bprIdx
        } finally {
            refreshingBprModel = false
        }

        gotoBtn.text = HexBundle.message("toolbar.goto")
        gotoBtn.toolTipText = HexBundle.message("toolbar.goto.tooltip")
        findBtn.text = HexBundle.message("toolbar.find")
        findBtn.toolTipText = HexBundle.message("toolbar.find.tooltip")
        copyAsBtn.text = HexBundle.message("toolbar.copyAs")
        copyAsBtn.toolTipText = HexBundle.message("toolbar.copyAs.tooltip")
        bmBtn.text = HexBundle.message("toolbar.bookmark")
        bmBtn.toolTipText = HexBundle.message("toolbar.bookmark.tooltip")
        structToggleBtn.text = HexBundle.message("toolbar.structure")
        structToggleBtn.toolTipText = HexBundle.message("toolbar.structure.tooltip")
        saveBtn.text = HexBundle.message("toolbar.save")
        saveBtn.toolTipText = HexBundle.message("toolbar.save.tooltip")
        sideDrawerToggleBtn.text = HexBundle.message("toolbar.inspector")
        sideDrawerToggleBtn.toolTipText = HexBundle.message("toolbar.inspector.tooltip")
        langBtn.text = if (HexBundle.isChinese()) "中文" else "EN"
        langBtn.font = ModernHexTheme.fontForText(langBtn.text, ModernHexTheme.ideSmallFont(bold = true), bold = true)
        langBtn.toolTipText = HexBundle.message("toolbar.lang.tooltip")
        settingsBtn.toolTipText = HexBundle.message("toolbar.settings.tooltip")

        searchBar.refreshLocalizedTexts()
        sidePanel.refreshLocalizedTexts()
        statusBar.refreshLocalizedTexts()
        canvas.repaint()
    }

    private fun hookCanvasEvents() {
        canvas.addListener(object : HexEditorCanvas.Listener {
            override fun onCursorChanged(offset: Long, selectionStart: Long, selectionLength: Long) {
                statusBar.updateCursor(offset, selectionStart, selectionLength, document.size)
                updateInspectorAt(selectionStart)
            }

            override fun onModeChanged(editMode: EditMode) {
                statusBar.updateEditMode(editMode)
            }

            override fun onByteInput(nibbleHexValue: Int?, asciiChar: Char?) {
                handleByteInput(nibbleHexValue, asciiChar)
            }

            override fun onBackspaceOrDelete(isDeleteKey: Boolean) {
                handleDeleteKey(isDeleteKey)
            }

            override fun onUndoRequested() {
                performIdeUndo(redo = false)
            }

            override fun onRedoRequested() {
                performIdeUndo(redo = true)
            }

            override fun onCopyRequested() {
                val fmt = if (canvas.activePane == ActivePane.ASCII) CopyFormat.TEXT_ASCII else CopyFormat.HEX_SPACED
                copySelectionAs(fmt)
            }

            override fun onPasteHexRequested() {
                pasteFromClipboard(hexMode = true)
            }

            override fun onPasteTextRequested() {
                pasteFromClipboard(hexMode = false)
            }

            override fun onFindRequested() {
                openSearchBar()
            }

            override fun onFindNextRequested(forward: Boolean) {
                navigateMatch(forward)
            }

            override fun onGoToOffsetRequested() {
                showGoToOffsetDialog()
            }

            override fun onBookmarkRequested() {
                promptAddBookmark()
            }

            override fun onSaveRequested() {
                saveDocumentAsync(userInitiated = true)
            }

            override fun onHoverByteChanged(offset: Long?, byteValue: Int?) {
                statusBar.updateHover(offset, byteValue)
            }

            override fun onContextMenuRequested(e: MouseEvent, offset: Long) {
                showCanvasContextMenu(e)
            }
        })
    }

    private fun handleByteInput(nibbleHexValue: Int?, asciiChar: Char?) {
        if (!ensureReadyToEdit()) return
        val off = canvas.caretOffset
        val isInsert = canvas.editMode == EditMode.INSERT

        if (nibbleHexValue != null) {
            if (isInsert && canvas.pendingHighNibble < 0) {
                val newByte = (nibbleHexValue shl 4).toByte()
                val delta = document.insert(off, byteArrayOf(newByte), HexBundle.message("undo.insertHex"))
                if (delta != null) {
                    recordUndoableDelta(delta, off, off)
                    canvas.pendingHighNibble = nibbleHexValue
                    canvas.refreshContent()
                }
                return
            }

            if (canvas.pendingHighNibble < 0) {
                if (off >= document.size) {
                    val newByte = (nibbleHexValue shl 4).toByte()
                    val delta = document.insert(off, byteArrayOf(newByte), HexBundle.message("undo.appendHex"))
                    if (delta != null) {
                        recordUndoableDelta(delta, off, off)
                        canvas.pendingHighNibble = nibbleHexValue
                        canvas.refreshContent()
                    }
                } else {
                    val existing = document.readByte(off).coerceAtLeast(0)
                    val newByte = ((nibbleHexValue shl 4) or (existing and 0x0F)).toByte()
                    val delta = document.overwrite(off, byteArrayOf(newByte), true, HexBundle.message("undo.editHexHigh"))
                    if (delta != null) {
                        recordUndoableDelta(delta, off, off)
                        canvas.pendingHighNibble = nibbleHexValue
                        canvas.refreshContent()
                    }
                }
            } else {
                val combined = ((canvas.pendingHighNibble shl 4) or nibbleHexValue).toByte()
                canvas.pendingHighNibble = -1
                val delta = document.overwrite(off, byteArrayOf(combined), true, HexBundle.message("undo.editHexLow"))
                if (delta != null) {
                    recordUndoableDelta(delta, off, minOf(off + 1L, document.size))
                }
                canvas.setCaretAndSelection(minOf(off + 1L, document.size), -1L, scrollIntoView = true)
            }
        } else if (asciiChar != null) {
            val b = asciiChar.code.toByte()
            if (isInsert || off >= document.size) {
                val delta = document.insert(off, byteArrayOf(b), HexBundle.message("undo.insertAscii"))
                if (delta != null) {
                    recordUndoableDelta(delta, off, off + 1L)
                    canvas.setCaretAndSelection(off + 1L, -1L, scrollIntoView = true)
                }
            } else {
                val delta = document.overwrite(off, byteArrayOf(b), true, HexBundle.message("undo.editAscii"))
                if (delta != null) {
                    recordUndoableDelta(delta, off, minOf(off + 1L, document.size))
                    canvas.setCaretAndSelection(minOf(off + 1L, document.size), -1L, scrollIntoView = true)
                }
            }
        }
    }

    private fun handleDeleteKey(isDeleteKey: Boolean) {
        if (!ensureReadyToEdit()) return
        val sel = canvas.getSelectionRange()
        if (canvas.editMode == EditMode.INSERT) {
            if (sel != null) {
                val delta = document.delete(sel.first, sel.second, HexBundle.message("undo.deleteSel")) ?: return
                recordUndoableDelta(delta, sel.first, sel.first)
                canvas.setCaretAndSelection(sel.first, -1L, scrollIntoView = true)
            } else if (isDeleteKey && canvas.caretOffset < document.size) {
                val off = canvas.caretOffset
                val delta = document.delete(off, 1L, HexBundle.message("undo.deleteByte")) ?: return
                recordUndoableDelta(delta, off, off)
                canvas.setCaretAndSelection(off, -1L, scrollIntoView = true)
            } else if (!isDeleteKey && canvas.caretOffset > 0L) {
                val off = canvas.caretOffset - 1L
                val delta = document.delete(off, 1L, HexBundle.message("undo.backspaceByte")) ?: return
                recordUndoableDelta(delta, off, off)
                canvas.setCaretAndSelection(off, -1L, scrollIntoView = true)
            }
        } else {
            if (isDeleteKey) {
                val start = sel?.first ?: canvas.caretOffset
                val len = (sel?.second ?: 1L).coerceAtMost(1024L * 1024L).toInt()
                if (start < document.size && len > 0) {
                    val zeros = ByteArray(len)
                    val delta = document.overwrite(start, zeros, true, HexBundle.message("undo.zeroBytes")) ?: return
                    recordUndoableDelta(delta, start, start)
                    canvas.refreshContent()
                }
            } else {
                canvas.pendingHighNibble = -1
                canvas.setCaretAndSelection((canvas.caretOffset - 1L).coerceAtLeast(0L), -1L, scrollIntoView = true)
            }
        }
    }

    private fun editFromInspector(typeKey: String, newValue: String): Result<Unit> {
        if (!ensureReadyToEdit()) return Result.failure(IllegalStateException(HexBundle.message("notify.roEdit.msg")))
        val encoded = DataInspectorDecoder.encode(typeKey, newValue, sidePanel.bigEndian)
            .getOrElse { return Result.failure(it) }
        val off = activeInspectOffset()
        val caretBefore = canvas.caretOffset
        val delta = document.overwrite(off, encoded, clampToEof = true, description = HexBundle.message("undo.editInspector", typeKey))
            ?: return Result.failure(IllegalStateException(HexBundle.message("notify.pasteIgnore.eof")))
        recordUndoableDelta(delta, caretBefore, off)
        canvas.refreshContent()
        updateInspectorAt(activeInspectOffset())
        return Result.success(Unit)
    }

    private fun pasteFromClipboard(hexMode: Boolean) {
        if (!ensureReadyToEdit()) return
        val text = CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor)
        if (text.isNullOrEmpty()) {
            notifyUser(HexBundle.message("notify.pasteFail.title"), HexBundle.message("notify.pasteFail.empty"), NotificationType.WARNING)
            return
        }

        val parsed = if (hexMode) ByteFormatter.parseHexPaste(text) else ByteFormatter.parseSingleByteTextPaste(text)
        val rawBytes = parsed.getOrElse { err ->
            notifyUser(HexBundle.message("notify.pasteReject.title"), err.message ?: HexBundle.message("notify.pasteReject.invalid"), NotificationType.WARNING)
            return
        }

        val off = canvas.caretOffset
        val isInsert = canvas.editMode == EditMode.INSERT
        val avail = (document.size - off).coerceAtLeast(0L)
        val finalBytes = if (!isInsert && rawBytes.size.toLong() > avail) {
            rawBytes.copyOf(avail.toInt())
        } else {
            rawBytes
        }
        if (finalBytes.isEmpty()) {
            notifyUser(HexBundle.message("notify.pasteIgnore.title"), HexBundle.message("notify.pasteIgnore.eof"), NotificationType.INFORMATION)
            return
        }

        if (HexEditorSettings.getInstance().state.previewPasteBeforeApply) {
            val dlg = HexPastePreviewDialog(project, off, finalBytes, rawBytes.size, isInsert)
            if (!dlg.showAndGet()) return
        }

        val desc = HexBundle.message("undo.paste", finalBytes.size.toString())
        val delta = if (isInsert) {
            document.insert(off, finalBytes, desc)
        } else {
            document.overwrite(off, finalBytes, clampToEof = true, description = desc)
        } ?: return

        val nextCaret = minOf(off + finalBytes.size.toLong(), document.size)
        recordUndoableDelta(delta, off, nextCaret)
        canvas.setCaretAndSelection(nextCaret, -1L, scrollIntoView = true)
    }

    private fun copySelectionAs(format: CopyFormat) {
        val sel = canvas.getSelectionRange()
        val off = sel?.first ?: canvas.caretOffset
        val len = (sel?.second ?: 1L).coerceAtMost(MAX_COPY_BYTES).toInt()
        if (sel != null && sel.second > MAX_COPY_BYTES) {
            notifyUser(
                HexBundle.message("notify.copyTrunc.title"),
                HexBundle.message("notify.copyTrunc.msg", (MAX_COPY_BYTES / (1024 * 1024)).toString()),
                NotificationType.INFORMATION
            )
        }
        val bytes = document.readBytes(off, len)
        if (bytes.isEmpty()) return
        val formatted = ByteFormatter.format(bytes, format, off, canvas.effectiveBytesPerRow)
        CopyPasteManager.getInstance().setContents(StringSelection(formatted))
    }

    private fun ensureReadyToEdit(): Boolean {
        if (document.source.isReadOnly) {
            notifyUser(
                HexBundle.message("notify.roEdit.title"),
                document.source.readOnlyReason ?: HexBundle.message("notify.roEdit.msg"),
                NotificationType.WARNING
            )
            return false
        }
        if (!writableConfirmed) {
            val status = ReadonlyStatusHandler.getInstance(project).ensureFilesWritable(listOf(virtualFile))
            if (status.hasReadonlyFiles()) {
                notifyUser(HexBundle.message("notify.writeProt.title"), HexBundle.message("notify.writeProt.msg"), NotificationType.WARNING)
                return false
            }
            writableConfirmed = true
        }
        val settings = HexEditorSettings.getInstance().state
        val thresholdBytes = settings.largeFileThresholdMb.toLong().coerceAtLeast(1L) * 1024L * 1024L
        if (settings.warnLargeFileEdit && !largeFileWarningAccepted && document.size >= thresholdBytes) {
            val dlg = HexLargeFileEditWarningDialog(project, document.size / (1024L * 1024L))
            if (!dlg.showAndGet()) return false
            largeFileWarningAccepted = true
            if (dlg.dontWarnAgain) {
                settings.warnLargeFileEdit = false
            }
        }
        return true
    }

    private fun resolveDocumentReference(): DocumentReference? {
        (ownerFileEditor as? DocumentReferenceProvider)?.getDocumentReferences()?.firstOrNull()?.let { return it }
        return if (virtualFile.isValid) DocumentReferenceManager.getInstance().create(virtualFile) else null
    }

    private fun recordUndoableDelta(delta: BytePatchDocument.ByteEditDelta, caretBefore: Long, caretAfter: Long) {
        val docRef = resolveDocumentReference()
        val refs = if (docRef != null) arrayOf(docRef) else DocumentReference.EMPTY_ARRAY
        val actionEpoch = document.reloadEpoch
        val action = object : BasicUndoableAction(*refs) {
            override fun undo() {
                if (document.reloadEpoch != actionEpoch) return
                document.applyDeltaUndo(delta)
                canvas.setCaretAndSelection(caretBefore, -1L, scrollIntoView = true)
                onDocumentMutated(scheduleAutoSave = true)
            }

            override fun redo() {
                if (document.reloadEpoch != actionEpoch) return
                document.applyDeltaRedo(delta)
                canvas.setCaretAndSelection(caretAfter, -1L, scrollIntoView = true)
                onDocumentMutated(scheduleAutoSave = true)
            }
        }
        CommandProcessor.getInstance().executeCommand(
            project,
            {
                UndoManager.getInstance(project).undoableActionPerformed(action)
            },
            delta.description,
            null
        )
        onDocumentMutated(scheduleAutoSave = true)
    }

    private fun performIdeUndo(redo: Boolean) {
        val um = UndoManager.getInstance(project)
        val editor = ownerFileEditor ?: FileEditorManager.getInstance(project).getSelectedEditor(virtualFile)
        if (redo && um.isRedoAvailable(editor)) {
            um.redo(editor)
        } else if (!redo && um.isUndoAvailable(editor)) {
            um.undo(editor)
        }
    }

    private fun onDocumentMutated(scheduleAutoSave: Boolean) {
        val mod = document.isModified
        saveBtn.isEnabled = mod
        statusBar.updateModified(mod)
        onModifiedStateChanged(mod)
        updateInspectorAt(activeInspectOffset())
        if (scheduleAutoSave && mod && HexEditorSettings.getInstance().state.autoSaveEdits) {
            autoSaveTimer.delay = HexEditorSettings.getInstance().state.autoSaveDelayMs.coerceIn(200, 10000)
            autoSaveTimer.restart()
        }
    }

    fun saveDocumentAsync(userInitiated: Boolean) {
        val path = document.source.sourcePath
        if (path == null) {
            if (userInitiated) {
                notifyUser(HexBundle.message("notify.saveUnavail.title"), HexBundle.message("notify.saveUnavail.msg"), NotificationType.WARNING)
            }
            return
        }
        if (!document.isModified) return

        saveExecutor.execute {
            isReloadingOrSaving = true
            try {
                document.saveTransactionally(path)
                SwingUtilities.invokeLater {
                    if (disposed) return@invokeLater
                    val mod = document.isModified
                    saveBtn.isEnabled = mod
                    statusBar.updateModified(mod)
                    onModifiedStateChanged(mod)
                    canvas.refreshContent()
                    virtualFile.refresh(true, false)
                    parseStructureAsync()
                }
            } catch (ex: Exception) {
                SwingUtilities.invokeLater {
                    if (!disposed) {
                        notifyUser(HexBundle.message("notify.saveFail.title"), ex.message ?: HexBundle.message("notify.saveFail.msg"), NotificationType.ERROR)
                    }
                }
            } finally {
                isReloadingOrSaving = false
            }
        }
    }

    private fun handleExternalModificationCheck() {
        if (!document.source.hasExternalModification()) return
        if (!document.isModified) {
            isReloadingOrSaving = true
            try {
                document.reloadFromSource()
                UndoManager.getInstance(project).nonundoableActionPerformed(
                    DocumentReferenceManager.getInstance().create(virtualFile),
                    false
                )
                statusBar.updateReadOnly(document.source.isReadOnly, document.source.readOnlyReason)
                canvas.refreshContent()
                updateInspectorAt(activeInspectOffset())
                parseStructureAsync()
            } finally {
                isReloadingOrSaving = false
            }
        } else {
            val dlg = HexExternalConflictDialog(project, virtualFile.name)
            dlg.show()
            when (dlg.choice) {
                ExternalConflictChoice.RELOAD_FROM_DISK -> {
                    isReloadingOrSaving = true
                    try {
                        document.reloadFromSource()
                        UndoManager.getInstance(project).nonundoableActionPerformed(
                            DocumentReferenceManager.getInstance().create(virtualFile),
                            false
                        )
                        onDocumentMutated(scheduleAutoSave = false)
                        canvas.refreshContent()
                        parseStructureAsync()
                    } finally {
                        isReloadingOrSaving = false
                    }
                }
                ExternalConflictChoice.KEEP_LOCAL_CHANGES -> {}
                ExternalConflictChoice.SAVE_MINE_TO_DISK -> {
                    saveDocumentAsync(userInitiated = true)
                }
            }
        }
    }

    fun onEditorSelected() {
        if (!disposed && !isReloadingOrSaving) {
            handleExternalModificationCheck()
        }
    }

    private fun activeInspectOffset(): Long = canvas.getSelectionRange()?.first ?: canvas.caretOffset

    private fun updateInspectorAt(offset: Long) {
        val sample = document.readBytes(offset, 16)
        sidePanel.updateInspector(sample)
    }

    private fun openSearchBar() {
        val sel = canvas.getSelectionRange()
        val prefill = if (sel != null && sel.second in 1L..32L) {
            ByteFormatter.format(document.readBytes(sel.first, sel.second.toInt()), CopyFormat.HEX_SPACED)
        } else null
        searchBar.openAndFocus(prefill)
    }

    private fun startSearch(query: String, mode: SearchMode, caseSensitive: Boolean) {
        cancelSearch()
        val compiled = CompiledPattern.compile(query, mode, caseSensitive).getOrElse { err ->
            searchBar.setSearchingState(false, 0.0, 0, -1, err.message)
            return
        }

        val ver = searchVersion.incrementAndGet()
        val cancel = AtomicBoolean(false)
        searchCancelFlag = cancel
        currentMatches.clear()
        currentMatchIdx = -1
        canvas.setSearchMatches(emptyList(), -1)
        searchBar.setSearchingState(true, 0.0, 0, -1)

        bgExecutor.execute {
            val all = SearchEngine.searchAll(document, compiled, cancel) { batch, progress ->
                if (cancel.get() || ver != searchVersion.get() || disposed) return@searchAll
                SwingUtilities.invokeLater {
                    if (cancel.get() || ver != searchVersion.get() || disposed) return@invokeLater
                    if (batch.isNotEmpty()) {
                        val wasEmpty = currentMatches.isEmpty()
                        currentMatches.addAll(batch)
                        if (wasEmpty) {
                            currentMatchIdx = pickFirstMatchFrom(canvas.caretOffset)
                            canvas.setSearchMatches(currentMatches.toList(), currentMatchIdx)
                        } else {
                            canvas.setSearchMatches(currentMatches.toList(), currentMatchIdx)
                        }
                    }
                    searchBar.setSearchingState(progress < 1.0, progress, currentMatches.size, currentMatchIdx)
                }
            }
            SwingUtilities.invokeLater {
                if (ver != searchVersion.get() || disposed) return@invokeLater
                if (cancel.get()) {
                    searchBar.setSearchingState(false, 0.0, currentMatches.size, currentMatchIdx)
                } else {
                    if (currentMatches.isEmpty() && all.isNotEmpty()) {
                        currentMatches.addAll(all)
                    }
                    if (currentMatchIdx < 0 && currentMatches.isNotEmpty()) {
                        currentMatchIdx = pickFirstMatchFrom(canvas.caretOffset)
                    }
                    canvas.setSearchMatches(currentMatches.toList(), currentMatchIdx)
                    searchBar.setSearchingState(false, 1.0, currentMatches.size, currentMatchIdx)
                }
            }
        }
    }

    private fun pickFirstMatchFrom(offset: Long): Int {
        if (currentMatches.isEmpty()) return -1
        val idx = currentMatches.indexOfFirst { it.offset >= offset }
        return if (idx >= 0) idx else 0
    }

    private fun navigateMatch(forward: Boolean) {
        if (currentMatches.isEmpty()) return
        currentMatchIdx = if (forward) {
            (currentMatchIdx + 1) % currentMatches.size
        } else {
            if (currentMatchIdx <= 0) currentMatches.lastIndex else currentMatchIdx - 1
        }
        canvas.setSearchMatches(currentMatches.toList(), currentMatchIdx)
        searchBar.setSearchingState(false, 1.0, currentMatches.size, currentMatchIdx)
    }

    private fun cancelSearch() {
        searchVersion.incrementAndGet()
        searchCancelFlag.set(true)
        searchBar.setSearchingState(false, 0.0, currentMatches.size, currentMatchIdx)
    }

    private fun replaceCurrentMatch(replaceText: String, mode: SearchMode) {
        if (currentMatchIdx !in currentMatches.indices) return
        if (!ensureReadyToEdit()) return
        val replacement = when (mode) {
            SearchMode.HEX -> ByteFormatter.parseHexPaste(replaceText).getOrElse {
                notifyUser(HexBundle.message("notify.replaceErr.title"), it.message ?: HexBundle.message("notify.replaceErr.msg"), NotificationType.WARNING)
                return
            }
            SearchMode.ASCII -> replaceText.toByteArray(Charsets.US_ASCII)
            SearchMode.UTF8 -> replaceText.toByteArray(Charsets.UTF_8)
            SearchMode.UTF16_LE -> replaceText.toByteArray(Charsets.UTF_16LE)
            SearchMode.UTF16_BE -> replaceText.toByteArray(Charsets.UTF_16BE)
        }
        val match = currentMatches[currentMatchIdx]
        val delta = document.overwrite(match.offset, replacement, clampToEof = true, description = HexBundle.message("undo.replaceMatch")) ?: return
        recordUndoableDelta(delta, match.offset, match.offset)
        canvas.refreshContent()
        navigateMatch(true)
    }

    private fun startStringScan(minLen: Int, encodings: Set<StringEncoding>) {
        cancelStringScan()
        val ver = stringScanVersion.incrementAndGet()
        val cancel = AtomicBoolean(false)
        stringCancelFlag = cancel
        sidePanel.resetStrings()
        sidePanel.clearStringsAndShowProgress(true, 0.0, 0)

        bgExecutor.execute {
            var count = 0
            StringExtractor.extract(document, minLen, encodings, cancel) { batch, progress ->
                if (cancel.get() || ver != stringScanVersion.get() || disposed) return@extract
                count += batch.size
                SwingUtilities.invokeLater {
                    if (cancel.get() || ver != stringScanVersion.get() || disposed) return@invokeLater
                    sidePanel.appendStrings(batch)
                    sidePanel.clearStringsAndShowProgress(progress < 1.0, progress, count)
                }
            }
            SwingUtilities.invokeLater {
                if (ver == stringScanVersion.get() && !disposed) {
                    sidePanel.clearStringsAndShowProgress(false, 1.0, count)
                }
            }
        }
    }

    private fun cancelStringScan() {
        stringScanVersion.incrementAndGet()
        stringCancelFlag.set(true)
        sidePanel.clearStringsAndShowProgress(false, 0.0, 0)
    }

    private fun promptAddBookmark() {
        val sel = canvas.getSelectionRange()
        val off = sel?.first ?: canvas.caretOffset
        val len = sel?.second ?: 1L
        val dlg = HexBookmarkDialog(project, off, len)
        if (dlg.showAndGet()) {
            bookmarkService.addOrUpdate(bookmarkFileKey, dlg.createBookmark())
            sideDrawerToggleBtn.isSelected = true
            splitter.secondComponent = sidePanel
            sidePanel.selectTab(HexSidePanel.Tab.BOOKMARKS)
        }
    }

    private fun updateBookmark(bm: HexBookmark) {
        bookmarkService.addOrUpdate(bookmarkFileKey, bm)
    }

    private fun deleteBookmark(id: String) {
        bookmarkService.remove(bookmarkFileKey, id)
    }

    private fun refreshBookmarks() {
        val list = bookmarkService.getBookmarks(bookmarkFileKey)
        canvas.setBookmarks(list)
        sidePanel.setBookmarks(list)
    }

    internal fun openStructureTab() {
        sideDrawerToggleBtn.isSelected = true
        if (splitter.secondComponent !== sidePanel) {
            splitter.secondComponent = sidePanel
            splitter.revalidate()
        }
        sidePanel.selectTab(HexSidePanel.Tab.STRUCTURE)
    }

    private fun openIdeStructureToolWindow() {
        val tw = ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.STRUCTURE_VIEW)
        tw?.activate(null)
    }

    private fun parseStructureAsync() {
        bgExecutor.execute {
            val root = BinaryStructureParserRegistry.parse(document, virtualFile.name)
            val ranges = BinaryStructureParserRegistry.collectHighlightRanges(root)
            SwingUtilities.invokeLater {
                if (disposed) return@invokeLater
                parsedStructure = root
                canvas.setStructureRanges(ranges)
                sidePanel.setStructureRoot(root)
                structureListeners.forEach { it.run() }
                if (root != null) {
                    formatBadge.updateStyle(
                        root.name,
                        ModernHexTheme.selectionBg,
                        ModernHexTheme.accentBlue,
                        ModernHexTheme.accentBlue
                    )
                } else {
                    formatBadge.updateStyle(
                        HexBundle.message("toolbar.format.raw"),
                        ModernHexTheme.cardBg,
                        ModernHexTheme.hairlineBorder,
                        ModernHexTheme.offsetFg
                    )
                }
            }
        }
    }

    private fun showGoToOffsetDialog() {
        val dlg = HexGoToOffsetDialog(project, document.size, canvas.caretOffset)
        if (dlg.showAndGet()) {
            canvas.setCaretAndSelection(dlg.resolvedOffset, -1L, scrollIntoView = true)
            canvas.focusCanvas()
        }
    }

    internal fun buildCopyAsMenuItems(): List<ModernHexMenuItem> {
        return CopyFormat.entries.map { fmt ->
            val icon = when (fmt) {
                CopyFormat.HEX_SPACED, CopyFormat.HEX_COMPACT, CopyFormat.HEX_DUMP -> HexIcons.HEX_DATA
                CopyFormat.C_ARRAY, CopyFormat.JAVA_ARRAY, CopyFormat.KOTLIN_ARRAY,
                CopyFormat.PYTHON_BYTES, CopyFormat.GO_SLICE -> AllIcons.FileTypes.Any_type
                CopyFormat.BASE64, CopyFormat.TEXT_ASCII, CopyFormat.TEXT_UTF8 -> AllIcons.FileTypes.Text
            }
            ModernHexMenuItem(
                text = fmt.displayLabel(),
                icon = icon,
                separatorAbove = (fmt == CopyFormat.C_ARRAY || fmt == CopyFormat.BASE64),
                onAction = { copySelectionAs(fmt) }
            )
        }
    }

    internal fun buildCanvasContextMenuItems(): List<ModernHexMenuItem> {
        fun shortcut(key: String, shift: Boolean = false): String {
            return if (SystemInfo.isMac) {
                if (shift) "⇧⌘$key" else "⌘$key"
            } else {
                if (shift) "Ctrl+Shift+$key" else "Ctrl+$key"
            }
        }
        return listOf(
            ModernHexMenuItem(
                text = HexBundle.message("menu.copy"),
                icon = AllIcons.Actions.Copy,
                hint = shortcut("C"),
                onAction = {
                    val fmt = if (canvas.activePane == ActivePane.ASCII) CopyFormat.TEXT_ASCII else CopyFormat.HEX_SPACED
                    copySelectionAs(fmt)
                }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.copyAs"),
                icon = AllIcons.Actions.Copy,
                subItems = buildCopyAsMenuItems()
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.pasteHex"),
                icon = AllIcons.Actions.MenuPaste,
                hint = shortcut("V"),
                separatorAbove = true,
                onAction = { pasteFromClipboard(true) }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.pasteText"),
                icon = AllIcons.Actions.MenuPaste,
                hint = shortcut("V", shift = true),
                onAction = { pasteFromClipboard(false) }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.goto"),
                icon = AllIcons.Actions.Forward,
                hint = shortcut("G"),
                separatorAbove = true,
                onAction = { showGoToOffsetDialog() }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.find"),
                icon = AllIcons.Actions.Find,
                hint = shortcut("F"),
                onAction = { openSearchBar() }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.addBookmark"),
                icon = AllIcons.Nodes.Bookmark,
                hint = shortcut("B"),
                onAction = { promptAddBookmark() }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.fillSelection"),
                icon = AllIcons.Actions.Edit,
                separatorAbove = true,
                onAction = { fillSelectionWithByte() }
            ),
            ModernHexMenuItem(
                text = HexBundle.message("menu.selectAll"),
                icon = AllIcons.Actions.Selectall,
                hint = shortcut("A"),
                onAction = { canvas.selectAll() }
            )
        )
    }

    private fun showCopyAsMenu(invoker: Component) {
        ModernHexPopupMenu.showBelow(project, invoker, buildCopyAsMenuItems())
    }

    private fun showCanvasContextMenu(e: MouseEvent) {
        ModernHexPopupMenu.showAt(project, e.component, e.x, e.y, buildCanvasContextMenuItems())
    }

    private fun fillSelectionWithByte() {
        if (!ensureReadyToEdit()) return
        val sel = canvas.getSelectionRange() ?: (canvas.caretOffset to 1L)
        val input = Messages.showInputDialog(
            project,
            HexBundle.message("dialog.fill.prompt", sel.second.toString()),
            HexBundle.message("dialog.fill.title"),
            null,
            "00",
            null
        ) ?: return
        val byteVal = input.trim().removePrefix("0x").toIntOrNull(16)
        if (byteVal == null || byteVal !in 0..255) {
            notifyUser(HexBundle.message("notify.invalidByte.title"), HexBundle.message("notify.invalidByte.msg"), NotificationType.WARNING)
            return
        }
        val len = sel.second.coerceAtMost(8L * 1024 * 1024).toInt()
        val fill = ByteArray(len) { byteVal.toByte() }
        val delta = document.overwrite(sel.first, fill, clampToEof = true, description = HexBundle.message("undo.fillSel")) ?: return
        recordUndoableDelta(delta, sel.first, sel.first)
        canvas.refreshContent()
    }

    private fun notifyUser(title: String, content: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Modern Hex Editor")
            .createNotification(title, content, type)
            .notify(project)
    }

    override fun dispose() {
        disposed = true
        autoSaveTimer.stop()
        cancelSearch()
        cancelStringScan()
        bookmarkService.removeListener(bookmarkListener)
        HexBundle.removeLanguageChangeListener(languageListener)
        canvas.dispose()
        document.source.close()
    }

    companion object {
        private const val MAX_COPY_BYTES = 16L * 1024 * 1024
    }
}
