package com.hexreviewer.hexeditor.ui

import com.hexreviewer.hexeditor.bookmarks.HexBookmark
import com.hexreviewer.hexeditor.export.ByteFormatter
import com.hexreviewer.hexeditor.export.CopyFormat
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.*

class HexGoToOffsetDialog(
    project: Project?,
    private val fileSize: Long,
    private val currentOffset: Long
) : DialogWrapper(project) {

    private val inputField = JBTextField("0x${currentOffset.toString(16).uppercase()}")
    private val radixCombo = JComboBox(
        arrayOf(
            HexBundle.message("dialog.goto.fmt.auto"),
            HexBundle.message("dialog.goto.fmt.hex"),
            HexBundle.message("dialog.goto.fmt.dec"),
            HexBundle.message("dialog.goto.fmt.rel")
        )
    )
    var resolvedOffset: Long = currentOffset
        private set

    init {
        title = HexBundle.message("dialog.goto.title")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(GridBagLayout())
        val c = GridBagConstraints().apply { fill = GridBagConstraints.HORIZONTAL; insets = JBUI.insets(4) }

        c.gridx = 0; c.gridy = 0; c.weightx = 0.0
        panel.add(JBLabel(HexBundle.message("dialog.goto.offset")), c)
        c.gridx = 1; c.weightx = 1.0
        inputField.preferredSize = Dimension(JBUI.scale(240), inputField.preferredSize.height)
        panel.add(inputField, c)

        c.gridx = 0; c.gridy = 1; c.weightx = 0.0
        panel.add(JBLabel(HexBundle.message("dialog.goto.format")), c)
        c.gridx = 1; c.weightx = 1.0
        panel.add(radixCombo, c)

        c.gridx = 0; c.gridy = 2; c.gridwidth = 2
        panel.add(JBLabel(HexBundle.message("dialog.goto.hint", fileSize.toString(16).uppercase(), fileSize.toString())).apply {
            font = ModernHexTheme.ideSmallFont()
            foreground = ModernHexTheme.offsetFg
        }, c)

        return panel
    }

    override fun getPreferredFocusedComponent(): JComponent = inputField

    override fun doValidate(): ValidationInfo? {
        val raw = inputField.text.trim()
        if (raw.isEmpty()) return ValidationInfo(HexBundle.message("dialog.goto.err.empty"), inputField)
        val parsed = parseOffset(raw) ?: return ValidationInfo(HexBundle.message("dialog.goto.err.invalid"), inputField)
        if (parsed < 0L || parsed > fileSize) {
            return ValidationInfo(HexBundle.message("dialog.goto.err.range", fileSize.toString()), inputField)
        }
        resolvedOffset = parsed
        return null
    }

    private fun parseOffset(raw: String): Long? {
        if (raw.endsWith("%")) {
            val pct = raw.dropLast(1).trim().toDoubleOrNull() ?: return null
            return ((pct / 100.0) * fileSize).toLong().coerceIn(0L, fileSize)
        }
        return when (radixCombo.selectedIndex) {
            1 -> raw.removePrefix("0x").removePrefix("0X").removeSuffix("h").removeSuffix("H").toLongOrNull(16)
            2 -> raw.toLongOrNull(10)
            3 -> {
                val delta = if (raw.contains("0x", true)) {
                    val sign = if (raw.startsWith("-")) -1L else 1L
                    val abs = raw.removePrefix("+").removePrefix("-").removePrefix("0x").removePrefix("0X").toLongOrNull(16) ?: return null
                    sign * abs
                } else {
                    raw.toLongOrNull(10) ?: return null
                }
                currentOffset + delta
            }
            else -> {
                when {
                    raw.startsWith("+") || raw.startsWith("-") -> {
                        val delta = raw.toLongOrNull(10) ?: return null
                        currentOffset + delta
                    }
                    raw.startsWith("0x", true) -> raw.substring(2).toLongOrNull(16)
                    raw.endsWith("h", true) -> raw.dropLast(1).toLongOrNull(16)
                    else -> raw.toLongOrNull(10) ?: raw.toLongOrNull(16)
                }
            }
        }
    }
}

class HexPastePreviewDialog(
    project: Project?,
    private val targetOffset: Long,
    private val bytesToPaste: ByteArray,
    private val clampedFromLength: Int,
    private val isInsertMode: Boolean
) : DialogWrapper(project) {

    init {
        title = HexBundle.message("dialog.paste.title")
        setOKButtonText(HexBundle.message("dialog.paste.ok"))
        init()
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(BorderLayout(0, JBUI.scale(8)))
        panel.preferredSize = Dimension(JBUI.scale(480), JBUI.scale(260))

        val modeText = if (isInsertMode) HexBundle.message("dialog.paste.insert") else HexBundle.message("dialog.paste.overwrite")
        val clampNote = if (clampedFromLength > bytesToPaste.size) {
            HexBundle.message("dialog.paste.clamped", clampedFromLength.toString())
        } else ""
        val header = JBLabel(
            HexBundle.message("dialog.paste.header", modeText, bytesToPaste.size.toString(), targetOffset.toString(16).uppercase(), clampNote)
        )

        val previewLimit = minOf(bytesToPaste.size, 512)
        val previewBytes = if (previewLimit == bytesToPaste.size) bytesToPaste else bytesToPaste.copyOf(previewLimit)
        val dump = ByteFormatter.format(previewBytes, CopyFormat.HEX_DUMP, targetOffset, 16) +
            if (bytesToPaste.size > previewLimit) HexBundle.message("dialog.paste.more", (bytesToPaste.size - previewLimit).toString()) else ""

        val textArea = JBTextArea(dump).apply {
            isEditable = false
            font = ModernHexTheme.editorMonoFont(-1)
        }

        panel.add(header, BorderLayout.NORTH)
        panel.add(JBScrollPane(textArea), BorderLayout.CENTER)
        return panel
    }
}

class HexBookmarkDialog(
    project: Project?,
    private val initialOffset: Long,
    private val initialLength: Long
) : DialogWrapper(project) {

    private val nameField = JBTextField(HexBundle.message("dialog.bookmark.defaultName", initialOffset.toString(16).uppercase()))
    private val commentArea = JBTextArea(3, 28)
    private val colorKeys = listOf("color.blue", "color.green", "color.amber", "color.red", "color.purple", "color.teal")
    private val colorCombo = JComboBox(colorKeys.map { HexBundle.message(it) }.toTypedArray())

    init {
        title = HexBundle.message("dialog.bookmark.title")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(GridBagLayout())
        val c = GridBagConstraints().apply { fill = GridBagConstraints.HORIZONTAL; insets = JBUI.insets(4) }

        c.gridx = 0; c.gridy = 0; c.weightx = 0.0
        panel.add(JBLabel(HexBundle.message("dialog.bookmark.range")), c)
        c.gridx = 1; c.weightx = 1.0
        panel.add(JBLabel(HexBundle.message("dialog.bookmark.rangeVal", initialOffset.toString(16).uppercase(), initialLength.coerceAtLeast(1L).toString())), c)

        c.gridx = 0; c.gridy = 1; c.weightx = 0.0
        panel.add(JBLabel(HexBundle.message("dialog.bookmark.name")), c)
        c.gridx = 1; c.weightx = 1.0
        panel.add(nameField, c)

        c.gridx = 0; c.gridy = 2; c.weightx = 0.0
        panel.add(JBLabel(HexBundle.message("dialog.bookmark.color")), c)
        c.gridx = 1; c.weightx = 1.0
        panel.add(colorCombo, c)

        c.gridx = 0; c.gridy = 3; c.weightx = 0.0; c.anchor = GridBagConstraints.NORTHWEST
        panel.add(JBLabel(HexBundle.message("dialog.bookmark.comment")), c)
        c.gridx = 1; c.weightx = 1.0; c.weighty = 1.0; c.fill = GridBagConstraints.BOTH
        commentArea.lineWrap = true
        commentArea.wrapStyleWord = true
        panel.add(JBScrollPane(commentArea), c)

        return panel
    }

    override fun getPreferredFocusedComponent(): JComponent = nameField

    fun createBookmark(): HexBookmark {
        val colorHex = HexBookmark.DEFAULT_COLORS.getOrElse(colorCombo.selectedIndex) { HexBookmark.DEFAULT_COLORS[0] }.second
        return HexBookmark(
            offset = initialOffset,
            length = initialLength.coerceAtLeast(1L),
            name = nameField.text.trim().ifEmpty { HexBundle.message("dialog.bookmark.defaultName", initialOffset.toString(16).uppercase()) },
            comment = commentArea.text,
            colorHex = colorHex
        )
    }
}

class HexLargeFileEditWarningDialog(
    project: Project?,
    fileSizeMb: Long
) : DialogWrapper(project) {

    private val dontWarnCheck = JBCheckBox(HexBundle.message("dialog.largeFile.dontWarn"))
    val dontWarnAgain: Boolean get() = dontWarnCheck.isSelected

    init {
        title = HexBundle.message("dialog.largeFile.title")
        setOKButtonText(HexBundle.message("dialog.largeFile.ok"))
        init()
    }

    private val messageLabel = JBLabel(HexBundle.message("dialog.largeFile.msg", fileSizeMb.toString()))

    override fun createCenterPanel(): JComponent {
        return JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            add(messageLabel, BorderLayout.CENTER)
            add(dontWarnCheck, BorderLayout.SOUTH)
        }
    }
}

enum class ExternalConflictChoice {
    RELOAD_FROM_DISK,
    KEEP_LOCAL_CHANGES,
    SAVE_MINE_TO_DISK
}

class HexExternalConflictDialog(
    project: Project?,
    fileName: String
) : DialogWrapper(project) {

    var choice: ExternalConflictChoice = ExternalConflictChoice.KEEP_LOCAL_CHANGES
        private set

    private val messageLabel = JBLabel(HexBundle.message("dialog.conflict.msg", fileName))

    init {
        title = HexBundle.message("dialog.conflict.title")
        init()
    }

    override fun createCenterPanel(): JComponent = messageLabel

    override fun createActions(): Array<Action> {
        val reloadAction = object : DialogWrapperAction(HexBundle.message("dialog.conflict.reload")) {
            override fun doAction(e: java.awt.event.ActionEvent?) {
                choice = ExternalConflictChoice.RELOAD_FROM_DISK
                close(OK_EXIT_CODE)
            }
        }
        val keepAction = object : DialogWrapperAction(HexBundle.message("dialog.conflict.keep")) {
            override fun doAction(e: java.awt.event.ActionEvent?) {
                choice = ExternalConflictChoice.KEEP_LOCAL_CHANGES
                close(OK_EXIT_CODE)
            }
        }
        val saveMineAction = object : DialogWrapperAction(HexBundle.message("dialog.conflict.saveMine")) {
            override fun doAction(e: java.awt.event.ActionEvent?) {
                choice = ExternalConflictChoice.SAVE_MINE_TO_DISK
                close(OK_EXIT_CODE)
            }
        }
        return arrayOf(reloadAction, keepAction, saveMineAction)
    }
}
