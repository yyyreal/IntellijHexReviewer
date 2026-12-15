package com.hexreviewer.hexeditor.ui

import com.hexreviewer.hexeditor.bookmarks.HexBookmark
import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.search.SearchMatch
import com.hexreviewer.hexeditor.settings.HexEditorSettings
import com.hexreviewer.hexeditor.structure.StructureHighlightRange
import com.intellij.openapi.Disposable
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.event.*
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import javax.swing.*
import kotlin.math.max
import kotlin.math.min

enum class ActivePane { HEX, ASCII }
enum class EditMode { OVERWRITE, INSERT }
enum class TextColumnEncoding(val label: String) {
    ASCII("ASCII"),
    UTF8("UTF-8"),
    ISO_8859_1("Latin-1"),
    UTF16_LE("UTF-16LE")
}

/**
 * High-performance virtualized Hex + ASCII canvas supporting 64-bit offsets (GB+ / TB+ files),
 * async viewport prefetching, synchronized Hex/ASCII selection, layout-independent hex typing,
 * structural range highlights, bookmark gutter markers/hover tooltips, and search match overlays.
 */
class HexEditorCanvas(
    private val document: BytePatchDocument,
    private val parentDisposable: Disposable
) : JPanel(BorderLayout()), Disposable {

    interface Listener {
        fun onCursorChanged(offset: Long, selectionStart: Long, selectionLength: Long) {}
        fun onModeChanged(editMode: EditMode) {}
        fun onByteInput(nibbleHexValue: Int?, asciiChar: Char?) {}
        fun onBackspaceOrDelete(isDeleteKey: Boolean) {}
        fun onUndoRequested() {}
        fun onRedoRequested() {}
        fun onCopyRequested() {}
        fun onPasteHexRequested() {}
        fun onPasteTextRequested() {}
        fun onFindRequested() {}
        fun onFindNextRequested(forward: Boolean) {}
        fun onGoToOffsetRequested() {}
        fun onBookmarkRequested() {}
        fun onSaveRequested() {}
        fun onHoverByteChanged(offset: Long?, byteValue: Int?) {}
        fun onContextMenuRequested(e: MouseEvent, offset: Long) {}
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val renderArea = RenderSurface()
    val focusTarget: JComponent get() = renderArea
    private val vScrollBar = JScrollBar(Adjustable.VERTICAL)
    private val ioExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("HexViewportLoader", 1)
    private val prefetchGeneration = AtomicLong(0L)

    // Scroll and viewport state
    private var firstVisibleRow: Long = 0L
    private var updatingScrollBar = false
    private var scrollScale: Long = 1L

    // Display settings
    var configuredBytesPerRow: Int = HexEditorSettings.getInstance().state.bytesPerRow
        set(value) {
            field = value
            recomputeScrollMetrics()
            renderArea.repaint()
        }
    var effectiveBytesPerRow: Int = 16
        private set

    var textEncoding: TextColumnEncoding = when (HexEditorSettings.getInstance().state.defaultEncoding) {
        "UTF-8" -> TextColumnEncoding.UTF8
        "ISO-8859-1" -> TextColumnEncoding.ISO_8859_1
        "UTF-16LE" -> TextColumnEncoding.UTF16_LE
        else -> TextColumnEncoding.ASCII
    }
        set(value) {
            field = value
            renderArea.repaint()
        }

    var colorizeBytes: Boolean = HexEditorSettings.getInstance().state.colorizeBytes
        set(value) {
            field = value
            renderArea.repaint()
        }

    var showStructureHighlights: Boolean = HexEditorSettings.getInstance().state.highlightStructureOnOpen
        set(value) {
            field = value
            renderArea.repaint()
        }

    // Cursor & selection state
    var caretOffset: Long = 0L
        private set
    var selectionAnchor: Long = -1L
        private set
    var activePane: ActivePane = ActivePane.HEX
        private set
    var editMode: EditMode = EditMode.OVERWRITE
        set(value) {
            field = value
            listeners.forEach { it.onModeChanged(value) }
            renderArea.repaint()
        }
    var pendingHighNibble: Int = -1

    // Overlays
    private var searchMatches: List<SearchMatch> = emptyList()
    private var activeMatchIndex: Int = -1
    private var bookmarks: List<HexBookmark> = emptyList()
    private var structureRanges: List<StructureHighlightRange> = emptyList()
    private var activeStructureRange: Pair<Long, Long>? = null
    private var hoverRow: Int = -1
    private var hoverOffset: Long = -1L
    private var lastPhysicalHexTime: Long = 0L

    // Layout metrics (computed per paint from current font)
    private var headerHeight: Int = JBUI.scale(28)
    private var rowHeight: Int = JBUI.scale(22)
    private var charWidth: Int = 9
    private var gutterWidth: Int = JBUI.scale(16)
    private var offsetColX: Int = 0
    private var offsetChars: Int = 8
    private var hexColX: Int = 0
    private var hexByteWidth: Int = 26
    private var hexGroupGap: Int = 10
    private var dividerX: Int = 0
    private var asciiColX: Int = 0

    // Debounce timer for chunk prefetch after fast scrolling
    private val scrollDebounceTimer = Timer(60) {
        val row = firstVisibleRow
        val bpr = effectiveBytesPerRow
        val gen = prefetchGeneration.incrementAndGet()
        ioExecutor.execute {
            if (gen != prefetchGeneration.get()) return@execute
            document.source.prefetchAround(row * bpr, 1)
            SwingUtilities.invokeLater {
                if (!isDisposed) renderArea.repaint()
            }
        }
    }.apply { isRepeats = false }

    @Volatile
    private var isDisposed = false

    init {
        isFocusable = false
        background = ModernHexTheme.canvasBg

        add(renderArea, BorderLayout.CENTER)
        add(vScrollBar, BorderLayout.EAST)

        vScrollBar.addAdjustmentListener {
            if (updatingScrollBar) return@addAdjustmentListener
            val newRow = if (scrollScale <= 1L) {
                vScrollBar.value.toLong()
            } else {
                vScrollBar.value.toLong() * scrollScale
            }
            val maxFirst = maxFirstVisibleRow()
            firstVisibleRow = newRow.coerceIn(0L, maxFirst)
            renderArea.repaint()
            scrollDebounceTimer.restart()
        }

        renderArea.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                recomputeScrollMetrics()
                renderArea.repaint()
            }
        })

        ToolTipManager.sharedInstance().registerComponent(renderArea)
        recomputeScrollMetrics()
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun focusCanvas() {
        renderArea.requestFocusInWindow()
    }

    fun getSelectionRange(): Pair<Long, Long>? {
        if (selectionAnchor < 0L || selectionAnchor == caretOffset) return null
        val start = min(selectionAnchor, caretOffset)
        val endExclusive = max(selectionAnchor, caretOffset) + 1L
        val maxEnd = document.size
        val clampedEnd = min(endExclusive, maxEnd)
        if (clampedEnd <= start) return null
        return start to (clampedEnd - start)
    }

    fun setCaretAndSelection(offset: Long, anchor: Long = -1L, scrollIntoView: Boolean = true, clearNibble: Boolean = true) {
        val maxOff = document.size
        caretOffset = offset.coerceIn(0L, maxOff)
        selectionAnchor = if (anchor >= 0L) anchor.coerceIn(0L, maxOff) else -1L
        if (clearNibble) pendingHighNibble = -1
        if (scrollIntoView) ensureOffsetVisible(caretOffset)
        notifyCursor()
        renderArea.repaint()
    }

    fun selectRange(offset: Long, length: Long, scrollIntoView: Boolean = true) {
        val total = document.size
        if (total <= 0L || length <= 0L) {
            setCaretAndSelection(offset.coerceIn(0L, total), -1L, scrollIntoView)
            return
        }
        val start = offset.coerceIn(0L, total - 1L)
        val end = (start + length - 1L).coerceIn(start, total - 1L)
        selectionAnchor = start
        caretOffset = end
        pendingHighNibble = -1
        if (scrollIntoView) ensureOffsetVisible(start)
        notifyCursor()
        renderArea.repaint()
    }

    fun selectAll() {
        val total = document.size
        if (total <= 0L) return
        selectionAnchor = 0L
        caretOffset = total - 1L
        pendingHighNibble = -1
        notifyCursor()
        renderArea.repaint()
    }

    fun setSearchMatches(matches: List<SearchMatch>, activeIndex: Int) {
        searchMatches = matches
        activeMatchIndex = activeIndex
        if (activeIndex in matches.indices) {
            val m = matches[activeIndex]
            selectRange(m.offset, m.length.toLong(), scrollIntoView = true)
        } else {
            renderArea.repaint()
        }
    }

    fun setBookmarks(items: List<HexBookmark>) {
        bookmarks = items
        renderArea.repaint()
    }

    fun setStructureRanges(ranges: List<StructureHighlightRange>) {
        structureRanges = ranges
        renderArea.repaint()
    }

    fun highlightStructureRange(offset: Long, length: Long) {
        activeStructureRange = offset to length
        selectRange(offset, length, scrollIntoView = true)
    }

    fun refreshContent() {
        val maxOff = document.size
        if (caretOffset > maxOff) caretOffset = maxOff
        if (selectionAnchor > maxOff) selectionAnchor = maxOff
        recomputeScrollMetrics()
        notifyCursor()
        renderArea.repaint()
    }

    fun ensureOffsetVisible(offset: Long) {
        val bpr = effectiveBytesPerRow.coerceAtLeast(1)
        val targetRow = offset / bpr
        val visRows = visibleRowCount().coerceAtLeast(1)
        if (targetRow < firstVisibleRow) {
            firstVisibleRow = targetRow
        } else if (targetRow >= firstVisibleRow + visRows) {
            firstVisibleRow = (targetRow - visRows + 1L).coerceAtLeast(0L)
        }
        syncScrollBarFromFirstRow()
    }

    private fun notifyCursor() {
        val sel = getSelectionRange()
        val selStart = sel?.first ?: caretOffset
        val selLen = sel?.second ?: 0L
        listeners.forEach { it.onCursorChanged(caretOffset, selStart, selLen) }
    }

    private fun totalRows(): Long {
        val bpr = effectiveBytesPerRow.coerceAtLeast(1)
        return ((document.size + bpr) / bpr).coerceAtLeast(1L)
    }

    private fun visibleRowCount(): Int {
        val h = (renderArea.height - headerHeight).coerceAtLeast(rowHeight)
        return (h / rowHeight).coerceAtLeast(1)
    }

    private fun maxFirstVisibleRow(): Long {
        return (totalRows() - visibleRowCount()).coerceAtLeast(0L)
    }

    private fun recomputeScrollMetrics() {
        val oldBpr = effectiveBytesPerRow.coerceAtLeast(1)
        val topOffset = firstVisibleRow * oldBpr
        updateMetrics()
        val newBpr = effectiveBytesPerRow.coerceAtLeast(1)
        if (newBpr != oldBpr && firstVisibleRow > 0L) {
            firstVisibleRow = topOffset / newBpr
        }
        val maxFirst = maxFirstVisibleRow()
        if (firstVisibleRow > maxFirst) firstVisibleRow = maxFirst
        syncScrollBarFromFirstRow()
    }

    private fun syncScrollBarFromFirstRow() {
        updatingScrollBar = true
        try {
            val total = totalRows()
            val vis = visibleRowCount()
            val maxBar = 1_000_000_000L
            if (total <= maxBar) {
                scrollScale = 1L
                vScrollBar.minimum = 0
                vScrollBar.maximum = total.toInt()
                vScrollBar.visibleAmount = min(vis, total.toInt())
                vScrollBar.value = firstVisibleRow.toInt().coerceIn(0, (total - vScrollBar.visibleAmount).toInt().coerceAtLeast(0))
            } else {
                scrollScale = (total / maxBar) + 1L
                val scaledTotal = (total / scrollScale).toInt().coerceAtLeast(100)
                val scaledVis = (vis / scrollScale).toInt().coerceAtLeast(1)
                vScrollBar.minimum = 0
                vScrollBar.maximum = scaledTotal
                vScrollBar.visibleAmount = scaledVis
                vScrollBar.value = (firstVisibleRow / scrollScale).toInt().coerceIn(0, (scaledTotal - scaledVis).coerceAtLeast(0))
            }
            vScrollBar.unitIncrement = 1
            vScrollBar.blockIncrement = max(1, vis - 2)
        } finally {
            updatingScrollBar = false
        }
    }

    private fun updateMetrics() {
        val mono = ModernHexTheme.editorMonoFont()
        val fm = renderArea.getFontMetrics(mono)
        charWidth = fm.charWidth('0').coerceAtLeast(7)
        rowHeight = (fm.height + JBUI.scale(7)).coerceAtLeast(JBUI.scale(20))
        headerHeight = JBUI.scale(28)

        val sz = document.size
        offsetChars = when {
            sz > 0xFFFFFFFFL -> 12
            else -> 8
        }

        gutterWidth = JBUI.scale(16)
        offsetColX = gutterWidth + JBUI.scale(8)
        val offsetWidth = offsetChars * charWidth
        hexColX = offsetColX + offsetWidth + JBUI.scale(20)
        hexByteWidth = charWidth * 3 // "FF "
        hexGroupGap = JBUI.scale(10)

        effectiveBytesPerRow = if (configuredBytesPerRow > 0) {
            configuredBytesPerRow
        } else {
            val viewWidth = renderArea.width
            if (viewWidth <= 0) {
                16
            } else {
                val dividerAndGap = JBUI.scale(8) + JBUI.scale(14)
                val rightPadding = JBUI.scale(16)
                fun requiredWidth(cols: Int): Int {
                    val groups = (cols - 1) / 8
                    val hexW = cols * hexByteWidth + groups * hexGroupGap
                    val asciiW = cols * charWidth
                    return hexColX + hexW + dividerAndGap + asciiW + rightPadding
                }
                when {
                    requiredWidth(32) <= viewWidth -> 32
                    requiredWidth(24) <= viewWidth -> 24
                    requiredWidth(16) <= viewWidth -> 16
                    else -> 8
                }
            }
        }

        val num8Groups = (effectiveBytesPerRow - 1) / 8
        val hexTotalWidth = effectiveBytesPerRow * hexByteWidth + num8Groups * hexGroupGap
        dividerX = hexColX + hexTotalWidth + JBUI.scale(8)
        asciiColX = dividerX + JBUI.scale(14)
    }

    private fun byteXInHex(col: Int): Int {
        val groupBreaks = col / 8
        return hexColX + col * hexByteWidth + groupBreaks * hexGroupGap
    }

    private fun byteXInAscii(col: Int): Int {
        return asciiColX + col * charWidth
    }

    private fun hitTest(p: Point, forcedPane: ActivePane? = null): Pair<Long, ActivePane>? {
        if (p.y < headerHeight && forcedPane == null) return null
        val row = if (p.y < headerHeight) {
            firstVisibleRow
        } else {
            firstVisibleRow + ((p.y - headerHeight) / rowHeight)
        }
        val bpr = effectiveBytesPerRow
        val maxOff = document.size
        if (row < 0L) return null

        val pane = forcedPane ?: if (p.x >= dividerX) ActivePane.ASCII else ActivePane.HEX
        var col = 0
        if (pane == ActivePane.HEX) {
            var bestCol = 0
            var bestDist = Int.MAX_VALUE
            for (c in 0 until bpr) {
                val x = byteXInHex(c)
                val center = x + charWidth
                val dist = kotlin.math.abs(p.x - center)
                if (dist < bestDist) {
                    bestDist = dist
                    bestCol = c
                }
            }
            col = bestCol
        } else {
            val rel = Math.floorDiv(p.x - asciiColX, charWidth)
            col = rel.coerceIn(0, bpr - 1)
        }
        val offset = (row * bpr + col).coerceIn(0L, maxOff)
        return offset to pane
    }

    override fun dispose() {
        isDisposed = true
        scrollDebounceTimer.stop()
        ToolTipManager.sharedInstance().unregisterComponent(renderArea)
    }

    private inner class RenderSurface : JComponent() {
        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
        private var dragStartOffset: Long = -1L
        private var dragStartPane: ActivePane? = null

        init {
            isFocusable = true
            isOpaque = true
            focusTraversalKeysEnabled = false // handle Tab cleanly inside Hex <-> ASCII panes

            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    requestFocusInWindow()
                    val hit = hitTest(e.point) ?: return
                    val (off, pane) = hit
                    if (SwingUtilities.isRightMouseButton(e)) {
                        val sel = getSelectionRange()
                        if (sel == null || off < sel.first || off >= sel.first + sel.second) {
                            activePane = pane
                            setCaretAndSelection(off, -1L, scrollIntoView = false)
                        }
                        listeners.forEach { it.onContextMenuRequested(e, off) }
                        return
                    }
                    activePane = pane
                    if (e.isShiftDown) {
                        val anchor = if (selectionAnchor >= 0L) selectionAnchor else caretOffset
                        setCaretAndSelection(off, anchor, scrollIntoView = false)
                    } else {
                        dragStartOffset = off
                        dragStartPane = pane
                        setCaretAndSelection(off, -1L, scrollIntoView = false)
                    }
                }

                override fun mouseReleased(e: MouseEvent) {
                    dragStartOffset = -1L
                    dragStartPane = null
                }
            })

            addMouseMotionListener(object : MouseMotionAdapter() {
                override fun mouseDragged(e: MouseEvent) {
                    if (dragStartOffset >= 0L) {
                        val hit = hitTest(e.point, forcedPane = dragStartPane) ?: return
                        val (off, _) = hit
                        val anchor = if (off == dragStartOffset) -1L else dragStartOffset
                        setCaretAndSelection(off, anchor, scrollIntoView = true)
                    }
                }

                override fun mouseMoved(e: MouseEvent) {
                    val newRow = if (e.y >= headerHeight) (e.y - headerHeight) / rowHeight else -1
                    val hit = hitTest(e.point)
                    val newOff = hit?.first ?: -1L
                    if (newRow != hoverRow || newOff != hoverOffset) {
                        hoverRow = newRow
                        hoverOffset = newOff
                        if (newOff in 0L until document.size) {
                            val b = document.readByte(newOff)
                            listeners.forEach { it.onHoverByteChanged(newOff, if (b >= 0) b else null) }
                        } else {
                            listeners.forEach { it.onHoverByteChanged(null, null) }
                        }
                        repaint()
                    }
                }
            })

            addMouseWheelListener { e ->
                val delta = e.unitsToScroll
                val maxFirst = maxFirstVisibleRow()
                firstVisibleRow = (firstVisibleRow + delta).coerceIn(0L, maxFirst)
                syncScrollBarFromFirstRow()
                repaint()
                scrollDebounceTimer.restart()
            }

            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    handleKeyPressed(e)
                }

                override fun keyTyped(e: KeyEvent) {
                    handleKeyTyped(e)
                }
            })
        }

        override fun getToolTipText(e: MouseEvent): String? {
            val hit = hitTest(e.point) ?: return null
            val off = hit.first
            val bms = bookmarks.filter { off >= it.offset && off < it.offset + it.length }
            val structs = if (showStructureHighlights) {
                structureRanges.filter { off >= it.offset && off < it.offset + it.length }
            } else {
                emptyList()
            }
            if (bms.isEmpty() && structs.isEmpty()) return null
            return buildString {
                append("<html><body style='padding:2px 4px;'>")
                for (bm in bms) {
                    append("<b>").append(escapeHtml(bm.name)).append("</b> ")
                    append("<span style='color:#888;'>[0x").append(bm.offset.toString(16).uppercase())
                    append("..0x").append((bm.offset + bm.length - 1).toString(16).uppercase()).append("]</span>")
                    if (bm.comment.isNotBlank()) {
                        append("<br/>").append(escapeHtml(bm.comment))
                    }
                    append("<br/>")
                }
                for (st in structs.take(2)) {
                    append("<span style='color:#548AF7;'>").append(escapeHtml(HexBundle.message("canvas.tooltip.structure"))).append("</span> ").append(escapeHtml(st.label))
                    append(" <span style='color:#888;'>(").append(st.length).append(" ").append(escapeHtml(HexBundle.message("canvas.tooltip.bytes"))).append(")</span><br/>")
                }
                append("</body></html>")
            }
        }

        private fun escapeHtml(s: String): String =
            s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        private fun handleKeyPressed(e: KeyEvent) {
            val ctrl = e.isControlDown || e.isMetaDown
            val shift = e.isShiftDown
            val alt = e.isAltDown

            if (ctrl && !alt) {
                when (e.keyCode) {
                    KeyEvent.VK_F -> { listeners.forEach { it.onFindRequested() }; e.consume(); return }
                    KeyEvent.VK_G -> { listeners.forEach { it.onGoToOffsetRequested() }; e.consume(); return }
                    KeyEvent.VK_B -> { listeners.forEach { it.onBookmarkRequested() }; e.consume(); return }
                    KeyEvent.VK_S -> { listeners.forEach { it.onSaveRequested() }; e.consume(); return }
                    KeyEvent.VK_A -> { selectAll(); e.consume(); return }
                    KeyEvent.VK_C -> { listeners.forEach { it.onCopyRequested() }; e.consume(); return }
                    KeyEvent.VK_V -> {
                        if (shift || activePane == ActivePane.ASCII) {
                            listeners.forEach { it.onPasteTextRequested() }
                        } else {
                            listeners.forEach { it.onPasteHexRequested() }
                        }
                        e.consume()
                        return
                    }
                    KeyEvent.VK_Z -> {
                        if (shift) listeners.forEach { it.onRedoRequested() }
                        else listeners.forEach { it.onUndoRequested() }
                        e.consume()
                        return
                    }
                    KeyEvent.VK_Y -> { listeners.forEach { it.onRedoRequested() }; e.consume(); return }
                    KeyEvent.VK_HOME -> { moveCaret(0L, shift); e.consume(); return }
                    KeyEvent.VK_END -> { moveCaret(document.size, shift); e.consume(); return }
                }
            }

            if (e.keyCode == KeyEvent.VK_F3) {
                listeners.forEach { it.onFindNextRequested(!shift) }
                e.consume()
                return
            }

            val bpr = effectiveBytesPerRow.toLong()
            when (e.keyCode) {
                KeyEvent.VK_TAB -> {
                    activePane = if (activePane == ActivePane.HEX) ActivePane.ASCII else ActivePane.HEX
                    pendingHighNibble = -1
                    repaint()
                    e.consume()
                }
                KeyEvent.VK_INSERT -> {
                    editMode = if (editMode == EditMode.OVERWRITE) EditMode.INSERT else EditMode.OVERWRITE
                    e.consume()
                }
                KeyEvent.VK_LEFT -> { moveCaret(caretOffset - 1L, shift); e.consume() }
                KeyEvent.VK_RIGHT -> { moveCaret(caretOffset + 1L, shift); e.consume() }
                KeyEvent.VK_UP -> { moveCaret(caretOffset - bpr, shift); e.consume() }
                KeyEvent.VK_DOWN -> { moveCaret(caretOffset + bpr, shift); e.consume() }
                KeyEvent.VK_HOME -> {
                    val rowStart = (caretOffset / bpr) * bpr
                    moveCaret(rowStart, shift)
                    e.consume()
                }
                KeyEvent.VK_END -> {
                    val rowEnd = min(document.size, ((caretOffset / bpr) + 1L) * bpr - 1L)
                    moveCaret(rowEnd, shift)
                    e.consume()
                }
                KeyEvent.VK_PAGE_UP -> {
                    val step = visibleRowCount().toLong() * bpr
                    moveCaret(caretOffset - step, shift)
                    e.consume()
                }
                KeyEvent.VK_PAGE_DOWN -> {
                    val step = visibleRowCount().toLong() * bpr
                    moveCaret(caretOffset + step, shift)
                    e.consume()
                }
                KeyEvent.VK_BACK_SPACE -> {
                    listeners.forEach { it.onBackspaceOrDelete(false) }
                    e.consume()
                }
                KeyEvent.VK_DELETE -> {
                    listeners.forEach { it.onBackspaceOrDelete(true) }
                    e.consume()
                }
                else -> {
                    // Layout-independent hex typing via physical key codes (works under Russian, German, CJK layouts!)
                    if (!ctrl && !alt && activePane == ActivePane.HEX) {
                        val nibble = physicalHexNibble(e.keyCode)
                        if (nibble != null) {
                            lastPhysicalHexTime = System.currentTimeMillis()
                            listeners.forEach { it.onByteInput(nibble, null) }
                            e.consume()
                        }
                    }
                }
            }
        }

        private fun handleKeyTyped(e: KeyEvent) {
            if (e.isControlDown || e.isMetaDown || e.isAltDown) return
            val ch = e.keyChar
            if (ch == KeyEvent.CHAR_UNDEFINED) return

            if (activePane == ActivePane.HEX) {
                // Avoid double-firing if physical keyPressed handled it just milliseconds ago
                if (System.currentTimeMillis() - lastPhysicalHexTime < 50L) {
                    e.consume()
                    return
                }
                val nibble = hexCharToNibble(ch)
                if (nibble != null) {
                    listeners.forEach { it.onByteInput(nibble, null) }
                    e.consume()
                }
            } else {
                if (ch.code in 0x20..0x7E) {
                    listeners.forEach { it.onByteInput(null, ch) }
                    e.consume()
                }
            }
        }

        private fun moveCaret(target: Long, extendSelection: Boolean) {
            val anchor = if (extendSelection) {
                if (selectionAnchor >= 0L) selectionAnchor else caretOffset
            } else {
                -1L
            }
            setCaretAndSelection(target, anchor, scrollIntoView = true)
        }

        private fun physicalHexNibble(keyCode: Int): Int? = when (keyCode) {
            KeyEvent.VK_0, KeyEvent.VK_NUMPAD0 -> 0
            KeyEvent.VK_1, KeyEvent.VK_NUMPAD1 -> 1
            KeyEvent.VK_2, KeyEvent.VK_NUMPAD2 -> 2
            KeyEvent.VK_3, KeyEvent.VK_NUMPAD3 -> 3
            KeyEvent.VK_4, KeyEvent.VK_NUMPAD4 -> 4
            KeyEvent.VK_5, KeyEvent.VK_NUMPAD5 -> 5
            KeyEvent.VK_6, KeyEvent.VK_NUMPAD6 -> 6
            KeyEvent.VK_7, KeyEvent.VK_NUMPAD7 -> 7
            KeyEvent.VK_8, KeyEvent.VK_NUMPAD8 -> 8
            KeyEvent.VK_9, KeyEvent.VK_NUMPAD9 -> 9
            KeyEvent.VK_A -> 10
            KeyEvent.VK_B -> 11
            KeyEvent.VK_C -> 12
            KeyEvent.VK_D -> 13
            KeyEvent.VK_E -> 14
            KeyEvent.VK_F -> 15
            else -> null
        }

        private fun hexCharToNibble(ch: Char): Int? = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> null
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                ModernHexTheme.setupShapeAntialiasing(g2)
                ModernHexTheme.setupTextAntialiasing(g2)

                updateMetrics()
                val mono = ModernHexTheme.editorMonoFont()
                val monoBold = ModernHexTheme.editorMonoBoldFont()
                g2.font = mono
                val fm = g2.fontMetrics
                val baselineOffset = (rowHeight - fm.height) / 2 + fm.ascent

                // Canvas background
                g2.color = ModernHexTheme.canvasBg
                g2.fillRect(0, 0, width, height)

                // Sticky column header
                paintHeader(g2, fm, monoBold)

                val bpr = effectiveBytesPerRow
                val visRows = visibleRowCount() + 1
                val startOffset = firstVisibleRow * bpr
                val maxReadLen = minOf((visRows.toLong() * bpr).toInt(), (document.size - startOffset).coerceAtLeast(0L).toInt())
                val rowBytes = if (maxReadLen > 0) ByteArray(maxReadLen) else ByteArray(0)
                val rowModified = if (maxReadLen > 0) BooleanArray(maxReadLen) else BooleanArray(0)
                val actualRead = if (maxReadLen > 0) {
                    document.readWithModificationFlags(startOffset, maxReadLen, rowBytes, rowModified)
                } else 0

                val sel = getSelectionRange()
                val selStart = sel?.first ?: -1L
                val selEnd = if (sel != null) sel.first + sel.second else -1L
                val activeStruct = activeStructureRange

                // Vertical 8-byte group dividers + Hex/ASCII divider
                g2.color = ModernHexTheme.subtleDivider
                for (grp in 8 until bpr step 8) {
                    val x = byteXInHex(grp) - hexGroupGap / 2 - charWidth / 4
                    g2.drawLine(x, headerHeight, x, height)
                }
                g2.color = ModernHexTheme.hairlineBorder
                g2.drawLine(dividerX, headerHeight, dividerX, height)
                g2.drawLine(gutterWidth + JBUI.scale(2), headerHeight, gutterWidth + JBUI.scale(2), height)

                val totalDocSize = document.size
                val totalRows = totalRows()

                for (r in 0 until visRows) {
                    val rowIdx = firstVisibleRow + r
                    if (rowIdx >= totalRows) break
                    val y = headerHeight + r * rowHeight
                    if (y > height) break
                    val rowOff = rowIdx * bpr

                    // Zebra striping & hover row highlight
                    if (r == hoverRow) {
                        g2.color = ModernHexTheme.rowHoverBg
                        g2.fillRect(0, y, width, rowHeight)
                    } else if ((rowIdx and 1L) == 1L) {
                        g2.color = ModernHexTheme.zebraBg
                        g2.fillRect(0, y, width, rowHeight)
                    }

                    // Bookmark gutter indicator
                    val rowEndOff = rowOff + bpr
                    val rowBookmark = bookmarks.firstOrNull { it.offset < rowEndOff && it.offset + it.length > rowOff }
                    if (rowBookmark != null) {
                        g2.color = rowBookmark.awtColor()
                        g2.fillRoundRect(JBUI.scale(5), y + JBUI.scale(4), JBUI.scale(4), rowHeight - JBUI.scale(8), 4, 4)
                    }

                    // Offset column
                    val isCursorRow = caretOffset in rowOff until rowEndOff || (caretOffset == totalDocSize && rowOff <= totalDocSize && totalDocSize < rowEndOff)
                    g2.font = if (isCursorRow) monoBold else mono
                    g2.color = if (isCursorRow) ModernHexTheme.offsetActiveFg else ModernHexTheme.offsetFg
                    val offStr = formatOffset(rowOff, offsetChars)
                    g2.drawString(offStr, offsetColX, y + baselineOffset)
                    g2.font = mono

                    // Render UTF-16LE decoded text helper if needed
                    for (c in 0 until bpr) {
                        val byteOff = rowOff + c
                        val bufIdx = (byteOff - startOffset).toInt()
                        val hasByte = byteOff < totalDocSize && bufIdx in 0 until actualRead
                        val isEofCaret = byteOff == totalDocSize && byteOff == caretOffset

                        val hx = byteXInHex(c)
                        val ax = byteXInAscii(c)
                        val byteBoxW = charWidth * 2 + JBUI.scale(2)
                        val asciiBoxW = charWidth

                        if (hasByte) {
                            val bVal = rowBytes[bufIdx].toInt() and 0xFF
                            val isModified = rowModified[bufIdx]

                            // 1. Structure range background (subtle)
                            if (showStructureHighlights) {
                                val sr = findStructureRange(byteOff)
                                if (sr != null) {
                                    g2.color = ModernHexTheme.structureFill(sr.category)
                                    g2.fillRect(hx - 2, y + 1, byteBoxW + 2, rowHeight - 2)
                                    g2.fillRect(ax, y + 1, asciiBoxW, rowHeight - 2)
                                    g2.color = ModernHexTheme.structureUnderline(sr.category)
                                    g2.fillRect(hx - 2, y + rowHeight - 2, byteBoxW + 2, 1)
                                }
                            }

                            // 2. Active structure click highlight
                            if (activeStruct != null && byteOff >= activeStruct.first && byteOff < activeStruct.first + activeStruct.second) {
                                g2.color = ModernHexTheme.selectionMirrorBg
                                g2.fillRect(hx - 2, y + 1, byteBoxW + 2, rowHeight - 2)
                            }

                            // 3. Bookmark highlight
                            val bm = findBookmark(byteOff)
                            if (bm != null) {
                                val cBm = bm.awtColor()
                                g2.color = Color(cBm.red, cBm.green, cBm.blue, 38)
                                g2.fillRect(hx - 2, y + 2, byteBoxW + 2, rowHeight - 4)
                                g2.fillRect(ax, y + 2, asciiBoxW, rowHeight - 4)
                                g2.color = Color(cBm.red, cBm.green, cBm.blue, 190)
                                g2.fillRect(hx - 2, y + rowHeight - 3, byteBoxW + 2, 2)
                            }

                            // 4. Search match highlight
                            val matchState = matchStateAt(byteOff)
                            if (matchState != 0) {
                                g2.color = if (matchState == 2) ModernHexTheme.activeMatchBg else ModernHexTheme.matchBg
                                g2.fillRoundRect(hx - 2, y + 2, byteBoxW + 2, rowHeight - 4, 4, 4)
                                g2.fillRoundRect(ax, y + 2, asciiBoxW, rowHeight - 4, 4, 4)
                            }

                            // 5. Modified dirty byte badge
                            if (isModified) {
                                g2.color = ModernHexTheme.modifiedBg
                                g2.fillRoundRect(hx - 2, y + 2, byteBoxW + 2, rowHeight - 4, 4, 4)
                                g2.fillRoundRect(ax, y + 2, asciiBoxW, rowHeight - 4, 4, 4)
                            }

                            // 6. Selection highlight
                            val isSelected = selStart >= 0L && byteOff in selStart until selEnd
                            if (isSelected) {
                                g2.color = if (activePane == ActivePane.HEX) ModernHexTheme.selectionBg else ModernHexTheme.selectionMirrorBg
                                g2.fillRect(hx - 2, y + 1, hexByteWidth, rowHeight - 2)
                                g2.color = if (activePane == ActivePane.ASCII) ModernHexTheme.selectionBg else ModernHexTheme.selectionMirrorBg
                                g2.fillRect(ax, y + 1, asciiBoxW, rowHeight - 2)
                            }

                            // 7. Caret highlight
                            val isCaret = byteOff == caretOffset
                            if (isCaret) {
                                if (activePane == ActivePane.HEX) {
                                    g2.color = ModernHexTheme.caretBg
                                    g2.fillRoundRect(hx - 2, y + 2, byteBoxW + 2, rowHeight - 4, 4, 4)
                                    g2.color = ModernHexTheme.caretMirrorBorder
                                    g2.drawRoundRect(ax, y + 2, asciiBoxW - 1, rowHeight - 5, 3, 3)
                                } else {
                                    g2.color = ModernHexTheme.caretMirrorBorder
                                    g2.drawRoundRect(hx - 2, y + 2, byteBoxW + 1, rowHeight - 5, 4, 4)
                                    g2.color = ModernHexTheme.caretBg
                                    g2.fillRoundRect(ax, y + 2, asciiBoxW, rowHeight - 4, 4, 4)
                                }
                            }

                            // 8. Hex digits text
                            val hexChars = charArrayOf(HEX_CHARS[bVal ushr 4], HEX_CHARS[bVal and 0x0F])
                            if (isCaret && activePane == ActivePane.HEX) {
                                g2.color = ModernHexTheme.caretFg
                                if (pendingHighNibble >= 0) {
                                    hexChars[0] = HEX_CHARS[pendingHighNibble]
                                    hexChars[1] = '_'
                                }
                            } else if (isModified) {
                                g2.color = ModernHexTheme.modifiedFg
                            } else {
                                g2.color = semanticByteColor(bVal)
                            }
                            g2.drawChars(hexChars, 0, 2, hx, y + baselineOffset)

                            // 9. ASCII/Text representation
                            val ch = decodeColumnChar(rowBytes, bufIdx, actualRead, bVal, c)
                            val isPrintable = ch != '.' || bVal == '.'.code
                            g2.color = when {
                                isCaret && activePane == ActivePane.ASCII -> ModernHexTheme.caretFg
                                isModified -> ModernHexTheme.modifiedFg
                                isPrintable -> ModernHexTheme.asciiPrintableFg
                                else -> ModernHexTheme.asciiDotFg
                            }
                            g2.drawString(ch.toString(), ax, y + baselineOffset)
                        } else if (isEofCaret) {
                            // Draw EOF insertion caret
                            g2.color = ModernHexTheme.caretBg
                            if (activePane == ActivePane.HEX) {
                                g2.fillRect(hx - 2, y + 2, 2, rowHeight - 4)
                                g2.color = ModernHexTheme.caretMirrorBorder
                                g2.drawRect(ax, y + 2, 2, rowHeight - 5)
                            } else {
                                g2.fillRect(ax, y + 2, 2, rowHeight - 4)
                                g2.color = ModernHexTheme.caretMirrorBorder
                                g2.drawRect(hx - 2, y + 2, 2, rowHeight - 5)
                            }
                        }
                    }
                }
            } finally {
                g2.dispose()
            }
        }

        private fun paintHeader(g2: Graphics2D, fm: FontMetrics, boldFont: Font) {
            g2.color = ModernHexTheme.headerBg
            g2.fillRect(0, 0, width, headerHeight)
            g2.color = ModernHexTheme.hairlineBorder
            g2.drawLine(0, headerHeight - 1, width, headerHeight - 1)

            val yText = (headerHeight - fm.height) / 2 + fm.ascent
            val offsetHeader = HexBundle.message("canvas.header.offset")
            g2.font = ModernHexTheme.fontForText(offsetHeader, boldFont, bold = true)
            g2.color = ModernHexTheme.offsetFg
            g2.drawString(offsetHeader, offsetColX, yText)
            g2.font = boldFont

            val activeCol = (caretOffset % effectiveBytesPerRow).toInt()
            for (c in 0 until effectiveBytesPerRow) {
                val hx = byteXInHex(c)
                if (c == activeCol) {
                    g2.color = ModernHexTheme.selectionBg
                    g2.fillRoundRect(hx - 3, JBUI.scale(4), charWidth * 2 + 5, headerHeight - JBUI.scale(8), 6, 6)
                    g2.color = ModernHexTheme.accentBlue
                } else {
                    g2.color = ModernHexTheme.offsetFg
                }
                val label = charArrayOf(HEX_CHARS[c ushr 4], HEX_CHARS[c and 0x0F])
                g2.drawChars(label, 0, 2, hx, yText)
            }
            g2.color = ModernHexTheme.offsetFg
            g2.drawString(textEncoding.label, asciiColX, yText)
        }

        private fun semanticByteColor(b: Int): Color {
            if (!colorizeBytes) return ModernHexTheme.normalHexFg
            return when {
                b == 0x00 -> ModernHexTheme.nullByteFg
                b == 0xFF -> ModernHexTheme.ffByteFg
                b < 0x20 || b == 0x7F -> ModernHexTheme.controlByteFg
                else -> ModernHexTheme.normalHexFg
            }
        }

        private fun decodeColumnChar(buf: ByteArray, idx: Int, avail: Int, bVal: Int, col: Int): Char {
            return when (textEncoding) {
                TextColumnEncoding.ASCII -> if (bVal in 0x20..0x7E) bVal.toChar() else '.'
                TextColumnEncoding.ISO_8859_1 -> if (bVal in 0x20..0x7E || bVal >= 0xA0) bVal.toChar() else '.'
                TextColumnEncoding.UTF8 -> {
                    if (bVal in 0x20..0x7E) bVal.toChar()
                    else if (bVal >= 0xC2 && idx + 1 < avail) {
                        val len = when {
                            bVal in 0xC2..0xDF -> 2
                            bVal in 0xE0..0xEF -> 3
                            bVal in 0xF0..0xF4 -> 4
                            else -> 1
                        }
                        if (idx + len <= avail) {
                            val s = String(buf, idx, len, StandardCharsets.UTF_8)
                            val ch = s.firstOrNull()
                            if (ch != null && ch != '\uFFFD' && !ch.isISOControl()) ch else '.'
                        } else '.'
                    } else '.'
                }
                TextColumnEncoding.UTF16_LE -> {
                    if ((col and 1) == 0 && idx + 1 < avail) {
                        val code = (buf[idx].toInt() and 0xFF) or ((buf[idx + 1].toInt() and 0xFF) shl 8)
                        if (code in 0x20..0x7E || (code in 0xA0..0x9FFF)) code.toChar() else '.'
                    } else '.'
                }
            }
        }

        private fun findStructureRange(offset: Long): StructureHighlightRange? {
            if (structureRanges.isEmpty()) return null
            var lo = 0
            var hi = structureRanges.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val r = structureRanges[mid]
                when {
                    offset < r.offset -> hi = mid - 1
                    offset >= r.offset + r.length -> lo = mid + 1
                    else -> return r
                }
            }
            return null
        }

        private fun findBookmark(offset: Long): HexBookmark? {
            for (b in bookmarks) {
                if (offset >= b.offset && offset < b.offset + b.length) return b
            }
            return null
        }

        private fun matchStateAt(offset: Long): Int {
            if (searchMatches.isEmpty()) return 0
            var lo = 0
            var hi = searchMatches.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val m = searchMatches[mid]
                when {
                    offset < m.offset -> hi = mid - 1
                    offset >= m.offset + m.length -> lo = mid + 1
                    else -> return if (mid == activeMatchIndex) 2 else 1
                }
            }
            return 0
        }

        private fun formatOffset(off: Long, width: Int): String {
            return off.toString(16).uppercase().padStart(width, '0')
        }
    }
}
