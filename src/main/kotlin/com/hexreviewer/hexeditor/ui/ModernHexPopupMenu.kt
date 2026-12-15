package com.hexreviewer.hexeditor.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.ListPopupStep
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.popup.WizardPopup
import com.intellij.ui.popup.list.ListPopupImpl
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.geom.RoundRectangle2D
import javax.swing.*

/**
 * Declarative item model for [ModernHexPopupMenu].
 */
data class ModernHexMenuItem(
    val text: String,
    val icon: Icon? = null,
    val hint: String? = null,
    val checked: Boolean = false,
    val separatorAbove: Boolean = false,
    val subItems: List<ModernHexMenuItem>? = null,
    val onAction: (() -> Unit)? = null
) {
    val hasSubmenu: Boolean get() = !subItems.isNullOrEmpty()
}

/**
 * Modern popup menu styled consistently with [ModernHexTheme] (matching IslandCardPanel,
 * ModernSegmentedButton, and PillBadgeLabel) while leveraging IntelliJ Platform's
 * [ListPopupImpl] for native rounded chrome, shadows, cascade submenus, keyboard navigation,
 * HiDPI scaling, and screen-edge positioning.
 */
object ModernHexPopupMenu {

    fun createPopup(
        project: Project?,
        items: List<ModernHexMenuItem>,
        title: String? = null
    ): ModernHexListPopup {
        val step = ModernHexPopupStep(title, items)
        return ModernHexListPopup(project, step)
    }

    fun showBelow(
        project: Project?,
        invoker: Component,
        items: List<ModernHexMenuItem>,
        title: String? = null
    ): ModernHexListPopup {
        val popup = createPopup(project, items, title)
        popup.show(RelativePoint(invoker, Point(0, invoker.height + JBUI.scale(2))))
        return popup
    }

    fun showAt(
        project: Project?,
        invoker: Component,
        x: Int,
        y: Int,
        items: List<ModernHexMenuItem>,
        title: String? = null
    ): ModernHexListPopup {
        val popup = createPopup(project, items, title)
        popup.show(RelativePoint(invoker, Point(x, y)))
        return popup
    }
}

private class ModernHexPopupStep(
    title: String?,
    items: List<ModernHexMenuItem>
) : BaseListPopupStep<ModernHexMenuItem>(title, items) {

    override fun getTextFor(value: ModernHexMenuItem): String = value.text

    override fun getIconFor(value: ModernHexMenuItem): Icon? = value.icon

    override fun hasSubstep(selectedValue: ModernHexMenuItem?): Boolean = selectedValue?.hasSubmenu == true

    override fun isSelectable(value: ModernHexMenuItem?): Boolean = value != null

    override fun onChosen(selectedValue: ModernHexMenuItem?, finalChoice: Boolean): PopupStep<*>? {
        if (selectedValue == null) return PopupStep.FINAL_CHOICE
        if (selectedValue.hasSubmenu) {
            return ModernHexPopupStep(null, selectedValue.subItems!!)
        }
        return doFinalStep {
            selectedValue.onAction?.invoke()
        }
    }
}

class ModernHexListPopup : ListPopupImpl {

    constructor(project: Project?, step: ListPopupStep<ModernHexMenuItem>) : super(project, step) {
        applyModernThemeChrome()
    }

    private constructor(
        project: Project?,
        parent: WizardPopup,
        step: ListPopupStep<ModernHexMenuItem>,
        parentValue: Any
    ) : super(project, parent, step, parentValue) {
        applyModernThemeChrome()
    }

    private fun applyModernThemeChrome() {
        val bg = ModernHexTheme.surfaceBg
        list.background = bg
        list.selectionBackground = bg
        list.selectionForeground = ModernHexTheme.normalHexFg
        list.isOpaque = true
        list.fixedCellHeight = -1
        list.border = JBUI.Borders.empty(4, 0)
        component.background = bg
        content.background = bg
        val parentViewport = list.parent as? JViewport
        parentViewport?.background = bg
        parentViewport?.isOpaque = true
        val scrollPane = parentViewport?.parent as? JScrollPane
        scrollPane?.background = bg
        scrollPane?.border = BorderFactory.createEmptyBorder()
    }

    override fun getListElementRenderer(): ListCellRenderer<*> {
        val items = (step as? ListPopupStep<*>)?.values?.filterIsInstance<ModernHexMenuItem>().orEmpty()
        return ModernHexMenuCellRenderer(
            initialShowIconGutter = items.any { it.icon != null || it.checked },
            initialShowSubmenuGutter = items.any { it.hasSubmenu }
        )
    }

    @Suppress("UNCHECKED_CAST")
    override fun createPopup(parent: WizardPopup, step: PopupStep<*>, parentValue: Any): WizardPopup {
        if (step is ListPopupStep<*>) {
            return ModernHexListPopup(project, parent, step as ListPopupStep<ModernHexMenuItem>, parentValue)
        }
        return super.createPopup(parent, step, parentValue)
    }
}

internal class ModernHexMenuCellRenderer(
    private val initialShowIconGutter: Boolean,
    private val initialShowSubmenuGutter: Boolean
) : JComponent(), ListCellRenderer<Any> {

    private var currentItem: ModernHexMenuItem? = null
    private var selectedState: Boolean = false
    private var showIconGutter: Boolean = initialShowIconGutter
    private var showSubmenuGutter: Boolean = initialShowSubmenuGutter

    init {
        isOpaque = true
    }

    override fun getListCellRendererComponent(
        list: JList<out Any>?,
        value: Any?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        currentItem = value as? ModernHexMenuItem
        selectedState = isSelected
        if (list != null) {
            val model = list.model
            var anyIcon = false
            var anySub = false
            for (i in 0 until model.size) {
                val entry = model.getElementAt(i) as? ModernHexMenuItem ?: continue
                if (entry.icon != null || entry.checked) anyIcon = true
                if (entry.hasSubmenu) anySub = true
            }
            showIconGutter = anyIcon
            showSubmenuGutter = anySub
        } else {
            showIconGutter = initialShowIconGutter
            showSubmenuGutter = initialShowSubmenuGutter
        }
        background = ModernHexTheme.surfaceBg
        return this
    }

    private fun separatorBandHeight(): Int = if (currentItem?.separatorAbove == true) JBUI.scale(9) else 0

    internal fun primaryFont(item: ModernHexMenuItem): Font {
        return ModernHexTheme.fontForText(
            item.text,
            ModernHexTheme.ideMenuFont(bold = item.checked),
            bold = item.checked
        )
    }

    internal fun hintFont(hint: String): Font {
        return ModernHexTheme.fontForText(hint, ModernHexTheme.ideSmallFont(), bold = false)
    }

    override fun getPreferredSize(): Dimension {
        val item = currentItem ?: return Dimension(JBUI.scale(160), JBUI.scale(28))
        val pFont = primaryFont(item)
        val pFm = getFontMetrics(pFont)

        var width = JBUI.scale(14) * 2 // outer + inner horizontal padding
        if (showIconGutter) {
            width += JBUI.scale(22)
        }
        width += pFm.stringWidth(item.text)

        val hint = item.hint
        if (!hint.isNullOrEmpty()) {
            val hFm = getFontMetrics(hintFont(hint))
            width += JBUI.scale(22) + hFm.stringWidth(hint)
        }
        if (showSubmenuGutter) {
            width += JBUI.scale(16)
        }

        val itemHeight = maxOf(pFm.height + JBUI.scale(10), JBUI.scale(28))
        return Dimension(maxOf(width, JBUI.scale(160)), itemHeight + separatorBandHeight())
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            ModernHexTheme.setupShapeAntialiasing(g2)

            g2.color = ModernHexTheme.surfaceBg
            g2.fillRect(0, 0, width, height)

            val item = currentItem ?: return
            val sepBand = separatorBandHeight()
            if (sepBand > 0) {
                val sepY = sepBand / 2
                g2.color = ModernHexTheme.subtleDivider
                g2.drawLine(JBUI.scale(10), sepY, width - JBUI.scale(10), sepY)
            }

            val rowY = sepBand
            val rowH = height - sepBand
            val pillX = JBUI.scale(5)
            val pillY = rowY + JBUI.scale(1)
            val pillW = width - JBUI.scale(10) - 1
            val pillH = rowH - JBUI.scale(2) - 1
            val arc = JBUI.scale(7).toDouble()

            if (selectedState && pillW > 0 && pillH > 0) {
                val pillShape = RoundRectangle2D.Double(
                    pillX + 0.5,
                    pillY + 0.5,
                    pillW.toDouble(),
                    pillH.toDouble(),
                    arc,
                    arc
                )
                g2.color = ModernHexTheme.activePillBg
                g2.fill(pillShape)
                g2.color = ModernHexTheme.accentBlue
                g2.draw(pillShape)
            }

            var cursorX = pillX + JBUI.scale(9)
            val centerY = rowY + rowH / 2

            // Left icon or active checkmark
            if (showIconGutter) {
                val slotW = JBUI.scale(16)
                if (item.checked) {
                    drawCheckmark(
                        g2,
                        cursorX + JBUI.scale(2),
                        centerY,
                        if (selectedState) ModernHexTheme.activePillFg else ModernHexTheme.accentBlue
                    )
                } else if (item.icon != null) {
                    val icon = item.icon
                    val ix = cursorX + (slotW - icon.iconWidth) / 2
                    val iy = centerY - icon.iconHeight / 2
                    icon.paintIcon(this, g2, ix, iy)
                }
                cursorX += slotW + JBUI.scale(7)
            }

            // Right side: submenu arrow & hint/shortcut text
            var rightEdge = pillX + pillW - JBUI.scale(9)
            if (showSubmenuGutter) {
                if (item.hasSubmenu) {
                    val arrowColor = if (selectedState) ModernHexTheme.activePillFg else ModernHexTheme.offsetFg
                    drawSubmenuChevron(g2, rightEdge - JBUI.scale(5), centerY, arrowColor)
                }
                rightEdge -= JBUI.scale(14)
            }

            // Use IDE's native ClearType/subpixel/greyscale antialiasing settings for all text
            ModernHexTheme.setupTextAntialiasing(g2)

            val hint = item.hint
            if (!hint.isNullOrEmpty()) {
                val hFont = hintFont(hint)
                g2.font = hFont
                val hFm = g2.fontMetrics
                val hintW = hFm.stringWidth(hint)
                val hintX = rightEdge - hintW
                val hintY = rowY + (rowH - hFm.height) / 2 + hFm.ascent
                g2.color = if (selectedState) ModernHexTheme.activePillHintFg else ModernHexTheme.offsetFg
                g2.drawString(hint, hintX, hintY)
            }

            // Primary label
            val pFont = primaryFont(item)
            g2.font = pFont
            val pFm = g2.fontMetrics
            val textY = rowY + (rowH - pFm.height) / 2 + pFm.ascent
            g2.color = when {
                selectedState -> ModernHexTheme.activePillFg
                item.checked -> ModernHexTheme.accentBlue
                else -> ModernHexTheme.normalHexFg
            }
            g2.drawString(item.text, cursorX, textY)
        } finally {
            g2.dispose()
        }
    }

    private fun drawCheckmark(g2: Graphics2D, x: Int, centerY: Int, color: Color) {
        val prevStroke = g2.stroke
        g2.color = color
        g2.stroke = BasicStroke(JBUIScale.scale(1.6f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val x1 = x
        val y1 = centerY
        val x2 = x + JBUI.scale(4)
        val y2 = centerY + JBUI.scale(4)
        val x3 = x + JBUI.scale(11)
        val y3 = centerY - JBUI.scale(4)
        g2.drawLine(x1, y1, x2, y2)
        g2.drawLine(x2, y2, x3, y3)
        g2.stroke = prevStroke
    }

    private fun drawSubmenuChevron(g2: Graphics2D, x: Int, centerY: Int, color: Color) {
        val prevStroke = g2.stroke
        g2.color = color
        g2.stroke = BasicStroke(JBUIScale.scale(1.4f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val halfH = JBUI.scale(3)
        val w = JBUI.scale(4)
        g2.drawLine(x, centerY - halfH, x + w, centerY)
        g2.drawLine(x + w, centerY, x, centerY + halfH)
        g2.stroke = prevStroke
    }
}
