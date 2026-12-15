package com.hexreviewer.hexeditor.ui

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.JPanel

class HexStatusBar(
    private val onToggleMode: () -> Unit,
    private val onSaveNow: () -> Unit
) : JPanel(BorderLayout()) {

    private val offsetLabel = JBLabel("")
    private val selectionLabel = JBLabel("")
    private val hoverLabel = JBLabel("")
    private val sizeLabel = JBLabel("")

    private val modePill = PillBadgeLabel("OVR")
    private val rwPill = PillBadgeLabel("RW")
    private val modifiedPill = PillBadgeLabel("").apply { isVisible = false }

    private var lastOffset: Long = 0L
    private var lastSelStart: Long = 0L
    private var lastSelLen: Long = 0L
    private var lastSize: Long = 0L
    private var lastHoverOffset: Long? = null
    private var lastHoverByte: Int? = null
    private var lastMode: EditMode = EditMode.OVERWRITE
    private var lastReadOnly: Boolean = false
    private var lastReadOnlyReason: String? = null
    private var lastModified: Boolean = false

    init {
        background = ModernHexTheme.surfaceBg
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, ModernHexTheme.hairlineBorder),
            JBUI.Borders.empty(4, 10)
        )

        val small = ModernHexTheme.ideSmallFont()
        offsetLabel.font = small
        selectionLabel.font = small
        selectionLabel.foreground = ModernHexTheme.accentBlue
        hoverLabel.font = small
        hoverLabel.foreground = ModernHexTheme.offsetFg
        sizeLabel.font = small
        sizeLabel.foreground = ModernHexTheme.offsetFg

        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(12), 0)).apply {
            isOpaque = false
            add(offsetLabel)
            add(selectionLabel)
            add(hoverLabel)
        }

        modePill.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        modePill.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                onToggleMode()
            }
        })

        modifiedPill.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        modifiedPill.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                onSaveNow()
            }
        })

        val right = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(sizeLabel)
            add(modifiedPill)
            add(modePill)
            add(rwPill)
        }

        add(left, BorderLayout.CENTER)
        add(right, BorderLayout.EAST)
        refreshLocalizedTexts()
    }

    fun refreshLocalizedTexts() {
        modePill.toolTipText = HexBundle.message("status.mode.tooltip")
        modifiedPill.toolTipText = HexBundle.message("status.modified.tooltip")
        updateCursor(lastOffset, lastSelStart, lastSelLen, lastSize)
        updateHover(lastHoverOffset, lastHoverByte)
        updateEditMode(lastMode)
        updateReadOnly(lastReadOnly, lastReadOnlyReason)
        updateModified(lastModified)
    }

    fun updateCursor(offset: Long, selectionStart: Long, selectionLength: Long, fileSize: Long) {
        lastOffset = offset
        lastSelStart = selectionStart
        lastSelLen = selectionLength
        lastSize = fileSize

        offsetLabel.text = HexBundle.message("status.offset", offset.toString(16).uppercase(), offset.toString())
        selectionLabel.text = if (selectionLength > 0L) {
            HexBundle.message(
                "status.selection",
                selectionLength.toString(),
                selectionLength.toString(16).uppercase(),
                selectionStart.toString(16).uppercase(),
                (selectionStart + selectionLength - 1).toString(16).uppercase()
            )
        } else {
            ""
        }
        sizeLabel.text = HexBundle.message("status.size", formatHumanSize(fileSize), fileSize.toString())
    }

    fun updateHover(offset: Long?, byteValue: Int?) {
        lastHoverOffset = offset
        lastHoverByte = byteValue
        hoverLabel.text = if (offset != null && byteValue != null) {
            val ch = if (byteValue in 0x20..0x7E) " '${byteValue.toChar()}'" else ""
            HexBundle.message(
                "status.hover",
                offset.toString(16).uppercase(),
                byteValue.toString(16).uppercase().padStart(2, '0'),
                byteValue.toString(),
                ch
            )
        } else {
            ""
        }
    }

    fun updateEditMode(mode: EditMode) {
        lastMode = mode
        if (mode == EditMode.OVERWRITE) {
            modePill.updateStyle("OVR", ModernHexTheme.cardBg, ModernHexTheme.hairlineBorder, ModernHexTheme.normalHexFg)
        } else {
            modePill.updateStyle("INS", ModernHexTheme.selectionBg, ModernHexTheme.accentBlue, ModernHexTheme.accentBlue)
        }
    }

    fun updateReadOnly(readOnly: Boolean, reason: String?) {
        lastReadOnly = readOnly
        lastReadOnlyReason = reason
        if (readOnly) {
            rwPill.updateStyle("RO", ModernHexTheme.modifiedBg, ModernHexTheme.accentAmber, ModernHexTheme.accentAmber)
            rwPill.toolTipText = reason ?: HexBundle.message("status.ro.default")
        } else {
            rwPill.updateStyle("RW", ModernHexTheme.cardBg, ModernHexTheme.hairlineBorder, ModernHexTheme.accentGreen)
            rwPill.toolTipText = HexBundle.message("status.rw.default")
        }
    }

    fun updateModified(modified: Boolean) {
        lastModified = modified
        modifiedPill.isVisible = modified
        if (modified) {
            modifiedPill.updateStyle(
                HexBundle.message("status.modified"),
                ModernHexTheme.modifiedBg,
                ModernHexTheme.accentAmber,
                ModernHexTheme.modifiedFg
            )
        }
    }

    private fun formatHumanSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var idx = -1
        while (v >= 1024.0 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        return "%.2f %s".format(v, units[idx])
    }
}
