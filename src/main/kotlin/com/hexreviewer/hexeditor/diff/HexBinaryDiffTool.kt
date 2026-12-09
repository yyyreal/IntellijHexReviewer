package com.hexreviewer.hexeditor.diff

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.ui.ModernHexTheme
import com.hexreviewer.hexeditor.ui.PillBadgeLabel
import com.intellij.diff.DiffContext
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.contents.DiffContent
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.FileContent
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.JBColor
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import java.awt.*
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.*

class HexBinaryDiffTool : FrameDiffTool {

    override fun getName(): String = HexBundle.message("diff.tool.name")

    override fun canShow(context: DiffContext, request: DiffRequest): Boolean {
        if (request !is ContentDiffRequest) return false
        if (request.contents.size != 2) return false
        return request.contents.any { isBinaryContent(it) }
    }

    override fun createComponent(context: DiffContext, request: DiffRequest): FrameDiffTool.DiffViewer {
        return HexBinaryDiffViewer(context, request as ContentDiffRequest)
    }

    private fun isBinaryContent(content: DiffContent): Boolean {
        val ct = content.contentType
        if (ct != null && ct.isBinary) return true
        if (content is FileContent) {
            return content.file.fileType.isBinary
        }
        return false
    }
}

class HexBinaryDiffViewer(
    private val context: DiffContext,
    private val request: ContentDiffRequest
) : FrameDiffTool.DiffViewer {

    private val rootPanel = JPanel(BorderLayout())
    private val leftPane = DiffHexPane(isLeft = true)
    private val rightPane = DiffHexPane(isLeft = false)
    private val sharedScrollBar = JScrollBar(Adjustable.VERTICAL)

    private val prevDiffBtn = JButton("", AllIcons.Actions.PreviousOccurence).apply { isFocusable = false }
    private val nextDiffBtn = JButton("", AllIcons.Actions.NextOccurence).apply { isFocusable = false }
    private val statsModBadge = PillBadgeLabel("")
    private val statsInsBadge = PillBadgeLabel("")
    private val statsDelBadge = PillBadgeLabel("")
    private val statusLabel = JBLabel("").apply {
        font = JBUI.Fonts.smallFont()
        foreground = ModernHexTheme.offsetFg
    }

    private var diffResult: BinaryDiffResult? = null
    private var leftSizeBytes: Int = 0
    private var activeDiffPointer: Int = -1
    private var firstRow: Int = 0
    private var updatingScroll = false

    private val langListener = Runnable {
        SwingUtilities.invokeLater {
            if (!disposed) refreshLocalizedTexts()
        }
    }

    @Volatile
    private var disposed = false

    init {
        HexBundle.addLanguageChangeListener(langListener)
        rootPanel.add(buildToolbar(), BorderLayout.NORTH)

        val splitter = JBSplitter(false, 0.5f).apply {
            firstComponent = leftPane
            secondComponent = rightPane
        }
        val body = JPanel(BorderLayout()).apply {
            add(splitter, BorderLayout.CENTER)
            add(sharedScrollBar, BorderLayout.EAST)
        }
        rootPanel.add(body, BorderLayout.CENTER)

        sharedScrollBar.addAdjustmentListener {
            if (!updatingScroll) {
                firstRow = sharedScrollBar.value.coerceAtLeast(0)
                leftPane.repaint()
                rightPane.repaint()
            }
        }

        val wheelHandler = java.awt.event.MouseWheelListener { e ->
            val maxRow = ((diffResult?.rows?.size ?: 1) - leftPane.visibleRows()).coerceAtLeast(0)
            firstRow = (firstRow + e.unitsToScroll).coerceIn(0, maxRow)
            syncScrollBar()
            leftPane.repaint()
            rightPane.repaint()
        }
        leftPane.addMouseWheelListener(wheelHandler)
        rightPane.addMouseWheelListener(wheelHandler)

        prevDiffBtn.addActionListener { jumpDiff(forward = false) }
        nextDiffBtn.addActionListener { jumpDiff(forward = true) }

        refreshLocalizedTexts()
        computeDiffAsync()
    }

    private fun refreshLocalizedTexts() {
        prevDiffBtn.text = HexBundle.message("diff.btn.prev")
        nextDiffBtn.text = HexBundle.message("diff.btn.next")
        val res = diffResult
        if (res == null) {
            statsModBadge.updateStyle(HexBundle.message("diff.stats.mod", "0"), ModernHexTheme.modifiedBg, ModernHexTheme.accentAmber, ModernHexTheme.modifiedFg)
            statsInsBadge.updateStyle(HexBundle.message("diff.stats.ins", "0"), JBColor(Color(0xD4, 0xF5, 0xDC), Color(0x1E, 0x3D, 0x26)), ModernHexTheme.accentGreen, ModernHexTheme.accentGreen)
            statsDelBadge.updateStyle(HexBundle.message("diff.stats.del", "0"), JBColor(Color(0xFA, 0xDC, 0xDF), Color(0x47, 0x20, 0x24)), ModernHexTheme.accentRed, ModernHexTheme.accentRed)
            statusLabel.text = HexBundle.message("diff.computing")
        } else {
            applyDiffStatsTexts(res)
        }
        leftPane.repaint()
        rightPane.repaint()
    }

    private fun applyDiffStatsTexts(result: BinaryDiffResult) {
        statsModBadge.updateStyle(HexBundle.message("diff.stats.mod", result.modifiedBytes.toString()), ModernHexTheme.modifiedBg, ModernHexTheme.accentAmber, ModernHexTheme.modifiedFg)
        statsInsBadge.updateStyle(HexBundle.message("diff.stats.ins", result.insertedBytes.toString()), JBColor(Color(0xD4, 0xF5, 0xDC), Color(0x1E, 0x3D, 0x26)), ModernHexTheme.accentGreen, ModernHexTheme.accentGreen)
        statsDelBadge.updateStyle(HexBundle.message("diff.stats.del", result.deletedBytes.toString()), JBColor(Color(0xFA, 0xDC, 0xDF), Color(0x47, 0x20, 0x24)), ModernHexTheme.accentRed, ModernHexTheme.accentRed)

        statusLabel.text = when {
            result.diffRowIndices.isEmpty() -> HexBundle.message("diff.status.identical", leftSizeBytes.toString())
            result.truncated -> HexBundle.message("diff.status.truncated", result.diffRowIndices.size.toString())
            else -> HexBundle.message("diff.status.rows", result.diffRowIndices.size.toString())
        }
    }

    private fun buildToolbar(): JComponent {
        val bar = JPanel(BorderLayout()).apply {
            background = ModernHexTheme.surfaceBg
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ModernHexTheme.hairlineBorder),
                JBUI.Borders.empty(6, 10)
            )
        }
        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(prevDiffBtn)
            add(nextDiffBtn)
            add(statsModBadge)
            add(statsInsBadge)
            add(statsDelBadge)
        }
        bar.add(left, BorderLayout.WEST)
        bar.add(statusLabel, BorderLayout.EAST)
        return bar
    }

    private fun computeDiffAsync() {
        AppExecutorUtil.getAppExecutorService().execute {
            val leftBytes = readContentBytes(request.contents[0])
            val rightBytes = readContentBytes(request.contents[1])
            val result = BinaryDiffEngine.compute(leftBytes, rightBytes)
            SwingUtilities.invokeLater {
                if (disposed) return@invokeLater
                leftSizeBytes = leftBytes.size
                diffResult = result
                applyDiffStatsTexts(result)

                syncScrollBar()
                if (result.diffRowIndices.isNotEmpty()) {
                    activeDiffPointer = 0
                    scrollToRow(result.diffRowIndices[0])
                }
                leftPane.repaint()
                rightPane.repaint()
            }
        }
    }

    private fun readContentBytes(content: DiffContent): ByteArray {
        val maxBytes = 2 * 1024 * 1024
        return try {
            when (content) {
                is FileContent -> {
                    val vFile = content.file
                    if (vFile.fileSystem.protocol == LocalFileSystem.PROTOCOL && vFile.isInLocalFileSystem) {
                        val p = runCatching { Path.of(vFile.path) }.getOrNull()
                        if (p != null && Files.isRegularFile(p)) {
                            val size = Files.size(p)
                            val toRead = minOf(size, maxBytes.toLong()).toInt()
                            return Files.newInputStream(p).use { input ->
                                val buf = ByteArray(toRead)
                                var off = 0
                                while (off < toRead) {
                                    val n = input.read(buf, off, toRead - off)
                                    if (n <= 0) break
                                    off += n
                                }
                                if (off == toRead) buf else buf.copyOf(off)
                            }
                        }
                    }
                    ReadAction.compute<ByteArray, IOException> {
                        vFile.inputStream.use { it.readNBytes(maxBytes) }
                    }
                }
                is DocumentContent -> {
                    val text = ReadAction.compute<String, RuntimeException> { content.document.text }
                    val raw = text.toByteArray(Charsets.UTF_8)
                    if (raw.size <= maxBytes) raw else raw.copyOf(maxBytes)
                }
                else -> ByteArray(0)
            }
        } catch (_: IOException) {
            ByteArray(0)
        }
    }

    private fun jumpDiff(forward: Boolean) {
        val res = diffResult ?: return
        if (res.diffRowIndices.isEmpty()) return
        activeDiffPointer = if (forward) {
            (activeDiffPointer + 1) % res.diffRowIndices.size
        } else {
            if (activeDiffPointer <= 0) res.diffRowIndices.lastIndex else activeDiffPointer - 1
        }
        scrollToRow(res.diffRowIndices[activeDiffPointer])
    }

    private fun scrollToRow(rowIndex: Int) {
        val vis = leftPane.visibleRows().coerceAtLeast(1)
        firstRow = (rowIndex - vis / 3).coerceAtLeast(0)
        syncScrollBar()
        leftPane.repaint()
        rightPane.repaint()
    }

    private fun syncScrollBar() {
        val total = diffResult?.rows?.size ?: 1
        val vis = leftPane.visibleRows().coerceAtLeast(1)
        updatingScroll = true
        try {
            sharedScrollBar.minimum = 0
            sharedScrollBar.maximum = total.coerceAtLeast(1)
            sharedScrollBar.visibleAmount = minOf(vis, total.coerceAtLeast(1))
            sharedScrollBar.value = firstRow.coerceIn(0, (total - sharedScrollBar.visibleAmount).coerceAtLeast(0))
        } finally {
            updatingScroll = false
        }
    }

    override fun getComponent(): JComponent = rootPanel
    override fun getPreferredFocusedComponent(): JComponent = leftPane

    override fun init(): FrameDiffTool.ToolbarComponents {
        return FrameDiffTool.ToolbarComponents()
    }

    override fun dispose() {
        disposed = true
        HexBundle.removeLanguageChangeListener(langListener)
    }

    private inner class DiffHexPane(private val isLeft: Boolean) : JComponent() {
        private val HEX = "0123456789ABCDEF".toCharArray()
        private var rowH = JBUI.scale(22)
        private var headerH = JBUI.scale(26)

        init {
            isOpaque = true
            isFocusable = true
        }

        fun visibleRows(): Int = ((height - headerH).coerceAtLeast(rowH) / rowH).coerceAtLeast(1)

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

                val mono = ModernHexTheme.editorMonoFont(-1)
                g2.font = mono
                val fm = g2.fontMetrics
                val cw = fm.charWidth('0').coerceAtLeast(7)
                rowH = (fm.height + JBUI.scale(6)).coerceAtLeast(JBUI.scale(20))
                val baseY = (rowH - fm.height) / 2 + fm.ascent

                g2.color = ModernHexTheme.canvasBg
                g2.fillRect(0, 0, width, height)

                g2.color = ModernHexTheme.headerBg
                g2.fillRect(0, 0, width, headerH)
                g2.color = ModernHexTheme.hairlineBorder
                g2.drawLine(0, headerH - 1, width, headerH - 1)
                g2.color = ModernHexTheme.offsetFg
                val title = request.contentTitles.getOrNull(if (isLeft) 0 else 1)
                    ?: HexBundle.message(if (isLeft) "diff.pane.left" else "diff.pane.right")
                g2.font = ModernHexTheme.fontForText(title, mono)
                g2.drawString(title, JBUI.scale(10), (headerH - fm.height) / 2 + fm.ascent)
                g2.font = mono

                val res = diffResult ?: return
                val rows = res.rows
                val vis = visibleRows() + 1
                val offX = JBUI.scale(10)
                val hexStartX = offX + cw * 10
                val byteW = cw * 3
                val asciiStartX = hexStartX + BinaryDiffEngine.BYTES_PER_ROW * byteW + JBUI.scale(12)

                for (r in 0 until vis) {
                    val idx = firstRow + r
                    if (idx >= rows.size) break
                    val row = rows[idx]
                    val y = headerH + r * rowH
                    if (y > height) break

                    val isActiveDiff = activeDiffPointer in res.diffRowIndices.indices && res.diffRowIndices[activeDiffPointer] == idx
                    if (isActiveDiff) {
                        g2.color = ModernHexTheme.selectionMirrorBg
                        g2.fillRect(0, y, width, rowH)
                    } else if ((idx and 1) == 1) {
                        g2.color = ModernHexTheme.zebraBg
                        g2.fillRect(0, y, width, rowH)
                    }

                    val paneOffset = if (isLeft) row.leftOffset else row.rightOffset
                    val paneBytes = if (isLeft) row.leftBytes else row.rightBytes

                    g2.color = ModernHexTheme.offsetFg
                    val offStr = paneOffset?.toString(16)?.uppercase()?.padStart(8, '0') ?: "--------"
                    g2.drawString(offStr, offX, y + baseY)

                    for (c in 0 until BinaryDiffEngine.BYTES_PER_ROW) {
                        val kind = row.cellKinds[c]
                        val hx = hexStartX + c * byteW
                        val ax = asciiStartX + c * cw

                        if (c < paneBytes.size) {
                            val bVal = paneBytes[c].toInt() and 0xFF
                            val bg: Color? = when (kind) {
                                CellDiffKind.MODIFIED -> ModernHexTheme.modifiedBg
                                CellDiffKind.INSERTED -> if (!isLeft) JBColor(Color(0xD4, 0xF5, 0xDC), Color(0x1E, 0x45, 0x2A)) else null
                                CellDiffKind.DELETED -> if (isLeft) JBColor(Color(0xFA, 0xDC, 0xDF), Color(0x4D, 0x20, 0x25)) else null
                                else -> null
                            }
                            if (bg != null) {
                                g2.color = bg
                                g2.fillRoundRect(hx - 2, y + 2, cw * 2 + 4, rowH - 4, 4, 4)
                                g2.fillRoundRect(ax, y + 2, cw, rowH - 4, 3, 3)
                            }
                            g2.color = when (kind) {
                                CellDiffKind.MODIFIED -> ModernHexTheme.modifiedFg
                                CellDiffKind.INSERTED -> if (!isLeft) ModernHexTheme.accentGreen else ModernHexTheme.normalHexFg
                                CellDiffKind.DELETED -> if (isLeft) ModernHexTheme.accentRed else ModernHexTheme.normalHexFg
                                else -> ModernHexTheme.normalHexFg
                            }
                            g2.drawChars(charArrayOf(HEX[bVal ushr 4], HEX[bVal and 0x0F]), 0, 2, hx, y + baseY)
                            val ch = if (bVal in 0x20..0x7E) bVal.toChar() else '.'
                            g2.drawString(ch.toString(), ax, y + baseY)
                        } else if (paneOffset == null && (kind == CellDiffKind.INSERTED || kind == CellDiffKind.DELETED)) {
                            g2.color = ModernHexTheme.nullByteFg
                            g2.drawString("··", hx, y + baseY)
                        }
                    }
                }
            } finally {
                g2.dispose()
            }
        }
    }
}
