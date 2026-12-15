package com.hexreviewer.hexeditor.ui

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.search.SearchMode
import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import javax.swing.*

class HexSearchBar(
    private val onSearchTriggered: (query: String, mode: SearchMode, caseSensitive: Boolean) -> Unit,
    private val onNavigateMatch: (forward: Boolean) -> Unit,
    private val onCancelSearch: () -> Unit,
    private val onReplaceOne: (replaceText: String, mode: SearchMode) -> Unit,
    private val onClose: () -> Unit
) : JPanel(BorderLayout()) {

    private val queryField = JBTextField(26)
    private val modeCombo = ComboBox(SearchMode.entries.toTypedArray())
    private val caseCheck = JBCheckBox("Aa", true)
    private val replaceToggle = JButton("▸").apply {
        isBorderPainted = false
        isContentAreaFilled = false
        margin = JBUI.insets(2, 4)
    }
    private val replaceField = JBTextField(20)
    private val replaceLabel = JBLabel("").apply { font = ModernHexTheme.ideSmallFont() }
    private val replaceBtn = JButton("")
    private val replacePanel = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(2)))

    private val prevBtn = JButton(AllIcons.Actions.PreviousOccurence).apply { isFocusable = false }
    private val nextBtn = JButton(AllIcons.Actions.NextOccurence).apply { isFocusable = false }
    private val findBtn = JButton("").apply { isFocusable = false }
    private val cancelBtn = JButton(AllIcons.Actions.Cancel).apply {
        isVisible = false
        isFocusable = false
    }
    private val closeBtn = JButton(AllIcons.Actions.Close).apply {
        isBorderPainted = false
        isContentAreaFilled = false
        isFocusable = false
    }

    private val statusLabel = JBLabel("")
    private val progressBar = JProgressBar(0, 100).apply {
        preferredSize = Dimension(JBUI.scale(80), JBUI.scale(6))
        isVisible = false
    }

    init {
        isVisible = false
        background = ModernHexTheme.surfaceBg
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, ModernHexTheme.hairlineBorder),
            JBUI.Borders.empty(4, 8)
        )

        statusLabel.font = ModernHexTheme.ideSmallFont()
        statusLabel.foreground = ModernHexTheme.offsetFg

        val topRow = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(2))).apply {
            isOpaque = false
            add(replaceToggle)
            add(queryField)
            add(modeCombo)
            add(caseCheck)
            add(findBtn)
            add(prevBtn)
            add(nextBtn)
            add(progressBar)
            add(cancelBtn)
            add(statusLabel)
        }

        val rightBox = JPanel(FlowLayout(FlowLayout.RIGHT, 0, JBUI.scale(2))).apply {
            isOpaque = false
            add(closeBtn)
        }

        val mainStrip = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(topRow, BorderLayout.CENTER)
            add(rightBox, BorderLayout.EAST)
        }

        replacePanel.isOpaque = false
        replacePanel.isVisible = false
        replacePanel.border = JBUI.Borders.emptyLeft(26)
        replacePanel.add(replaceLabel)
        replacePanel.add(replaceField)
        replacePanel.add(replaceBtn)

        add(mainStrip, BorderLayout.NORTH)
        add(replacePanel, BorderLayout.SOUTH)

        modeCombo.renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean
            ): Component {
                val label = when (value as? SearchMode) {
                    SearchMode.HEX -> HexBundle.message("search.mode.hex")
                    SearchMode.ASCII -> HexBundle.message("search.mode.ascii")
                    SearchMode.UTF8 -> HexBundle.message("search.mode.utf8")
                    SearchMode.UTF16_LE -> HexBundle.message("search.mode.utf16le")
                    SearchMode.UTF16_BE -> HexBundle.message("search.mode.utf16be")
                    null -> ""
                }
                return super.getListCellRendererComponent(list, label, index, isSelected, cellHasFocus)
            }
        }

        modeCombo.addActionListener {
            val mode = modeCombo.selectedItem as? SearchMode ?: SearchMode.HEX
            caseCheck.isEnabled = mode != SearchMode.HEX
        }
        caseCheck.isEnabled = false

        replaceToggle.addActionListener {
            replacePanel.isVisible = !replacePanel.isVisible
            replaceToggle.text = if (replacePanel.isVisible) "▾" else "▸"
            revalidate()
        }

        findBtn.addActionListener { triggerSearch() }
        prevBtn.addActionListener { onNavigateMatch(false) }
        nextBtn.addActionListener { onNavigateMatch(true) }
        cancelBtn.addActionListener { onCancelSearch() }
        closeBtn.addActionListener { closeBar() }

        replaceBtn.addActionListener {
            val mode = modeCombo.selectedItem as? SearchMode ?: SearchMode.HEX
            onReplaceOne(replaceField.text, mode)
        }

        val keyHandler = object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_ESCAPE -> {
                        closeBar()
                        e.consume()
                    }
                    KeyEvent.VK_ENTER -> {
                        if (e.isShiftDown) {
                            onNavigateMatch(false)
                        } else if (lastSubmittedQuery == currentQuerySignature()) {
                            onNavigateMatch(true)
                        } else {
                            triggerSearch()
                        }
                        e.consume()
                    }
                    KeyEvent.VK_F3 -> {
                        onNavigateMatch(!e.isShiftDown)
                        e.consume()
                    }
                }
            }
        }
        queryField.addKeyListener(keyHandler)
        replaceField.addKeyListener(keyHandler)

        refreshLocalizedTexts()
    }

    private var lastSubmittedQuery: String = ""

    fun refreshLocalizedTexts() {
        queryField.emptyText.text = HexBundle.message("search.placeholder")
        replaceField.emptyText.text = HexBundle.message("search.replace.placeholder")
        replaceToggle.toolTipText = HexBundle.message("search.replace.toggle.tooltip")
        replaceLabel.text = HexBundle.message("search.replace.label")
        replaceBtn.text = HexBundle.message("search.replace.btn")
        findBtn.text = HexBundle.message("search.find.btn")
        prevBtn.toolTipText = HexBundle.message("search.prev.tooltip")
        nextBtn.toolTipText = HexBundle.message("search.next.tooltip")
        cancelBtn.toolTipText = HexBundle.message("search.cancel.tooltip")
        closeBtn.toolTipText = HexBundle.message("search.close.tooltip")
        caseCheck.toolTipText = HexBundle.message("search.case.tooltip")
        modeCombo.repaint()
    }

    private fun currentQuerySignature(): String {
        val mode = modeCombo.selectedItem as? SearchMode ?: SearchMode.HEX
        return "${mode.name}|${caseCheck.isSelected}|${queryField.text}"
    }

    fun openAndFocus(prefillHex: String? = null) {
        isVisible = true
        if (!prefillHex.isNullOrBlank()) {
            queryField.text = prefillHex
            modeCombo.selectedItem = SearchMode.HEX
        }
        queryField.requestFocusInWindow()
        queryField.selectAll()
    }

    fun closeBar() {
        isVisible = false
        onCancelSearch()
        onClose()
    }

    fun triggerSearch() {
        val mode = modeCombo.selectedItem as? SearchMode ?: SearchMode.HEX
        lastSubmittedQuery = currentQuerySignature()
        onSearchTriggered(queryField.text, mode, caseCheck.isSelected)
    }

    fun setSearchingState(searching: Boolean, progress: Double, matchCount: Int, activeIndex: Int, errorMessage: String? = null) {
        progressBar.isVisible = searching
        cancelBtn.isVisible = searching
        if (searching) {
            progressBar.value = (progress * 100).toInt().coerceIn(0, 100)
        }
        when {
            errorMessage != null -> {
                statusLabel.foreground = JBColor(0xDB3B4B, 0xF75464)
                statusLabel.text = errorMessage
            }
            searching -> {
                statusLabel.foreground = ModernHexTheme.offsetFg
                statusLabel.text = HexBundle.message("search.status.searching", (progress * 100).toInt().toString(), matchCount.toString())
            }
            matchCount == 0 && lastSubmittedQuery.isNotEmpty() -> {
                statusLabel.foreground = JBColor(0xDB3B4B, 0xF75464)
                statusLabel.text = HexBundle.message("search.status.none")
            }
            matchCount > 0 -> {
                statusLabel.foreground = ModernHexTheme.offsetFg
                val cur = if (activeIndex >= 0) activeIndex + 1 else 0
                statusLabel.text = "$cur / $matchCount"
            }
            else -> {
                statusLabel.text = ""
            }
        }
    }
}
