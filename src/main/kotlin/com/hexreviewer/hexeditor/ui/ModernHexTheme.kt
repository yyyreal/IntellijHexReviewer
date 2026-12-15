package com.hexreviewer.hexeditor.ui

import com.hexreviewer.hexeditor.structure.StructureColorCategory
import com.intellij.ide.ui.UISettings
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.geom.RoundRectangle2D
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.UIManager
import javax.swing.text.StyleContext

object ModernHexTheme {

    val canvasBg: Color
        get() = JBColor.namedColor("Editor.background", JBColor(0xFFFFFF, 0x1E1F22))

    val surfaceBg: Color
        get() = JBColor.namedColor("ToolWindow.background", JBColor(0xF7F8FA, 0x2B2D30))

    val headerBg: Color
        get() = JBColor(Color(0xF2, 0xF4, 0xF7), Color(0x26, 0x28, 0x2E))

    val cardBg: Color
        get() = JBColor(Color(0xFF, 0xFF, 0xFF), Color(0x25, 0x27, 0x2C))

    val hairlineBorder: Color
        get() = JBColor.namedColor("Borders.color", JBColor(0xDDE1E7, 0x393B40))

    val subtleDivider: Color
        get() = JBColor(Color(0xEB, 0xEE, 0xF2), Color(0x31, 0x33, 0x38))

    val rowHoverBg: Color
        get() = JBColor(Color(0xF5, 0xF7, 0xFA), Color(0x27, 0x29, 0x2E))

    val zebraBg: Color
        get() = JBColor(Color(0xFA, 0xFB, 0xFC), Color(0x21, 0x23, 0x27))

    val offsetFg: Color
        get() = JBColor(Color(0x7A, 0x82, 0x91), Color(0x6F, 0x73, 0x7A))

    val offsetActiveFg: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0), Color(0x54, 0x8A, 0xF7))

    val normalHexFg: Color
        get() = JBColor(Color(0x1F, 0x23, 0x28), Color(0xDF, 0xE1, 0xE5))

    val nullByteFg: Color
        get() = JBColor(Color(0xB4, 0xBA, 0xC4), Color(0x4E, 0x51, 0x57))

    val ffByteFg: Color
        get() = JBColor(Color(0xC0, 0x54, 0x4F), Color(0xCF, 0x8E, 0x6D))

    val controlByteFg: Color
        get() = JBColor(Color(0x6E, 0x48, 0xB3), Color(0xC7, 0x7D, 0xBB))

    val asciiPrintableFg: Color
        get() = JBColor(Color(0x1F, 0x23, 0x28), Color(0xBC, 0xBE, 0xC4))

    val asciiDotFg: Color
        get() = JBColor(Color(0xB8, 0xBE, 0xC8), Color(0x4C, 0x50, 0x56))

    val accentBlue: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0), Color(0x54, 0x8A, 0xF7))

    val accentGreen: Color
        get() = JBColor(Color(0x20, 0x8A, 0x3C), Color(0x57, 0x96, 0x5C))

    val accentAmber: Color
        get() = JBColor(Color(0xB8, 0x6B, 0x00), Color(0xF2, 0xC5, 0x5C))

    val accentRed: Color
        get() = JBColor(Color(0xDB, 0x3B, 0x4B), Color(0xF7, 0x54, 0x64))

    val modifiedBg: Color
        get() = JBColor(Color(0xFF, 0xF0, 0xC2, 220), Color(0x52, 0x3C, 0x16, 200))

    val modifiedFg: Color
        get() = JBColor(Color(0x9A, 0x55, 0x00), Color(0xF7, 0xC6, 0x5E))

    val selectionBg: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0, 48), Color(0x35, 0x74, 0xF0, 72))

    val selectionMirrorBg: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0, 26), Color(0x35, 0x74, 0xF0, 44))

    val caretBg: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0, 225), Color(0x54, 0x8A, 0xF7, 230))

    val caretFg: Color
        get() = JBColor(Color.WHITE, Color.WHITE)

    val caretMirrorBorder: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0, 180), Color(0x54, 0x8A, 0xF7, 190))

    val activePillBg: Color
        get() = JBColor(Color(0xE8, 0xF0, 0xFE), Color(0x2E, 0x43, 0x6E))

    val activePillFg: Color
        get() = JBColor(Color(0x1D, 0x4E, 0xD8), Color.WHITE)

    val activePillHintFg: Color
        get() = JBColor(Color(0x35, 0x74, 0xF0), Color(0xB8, 0xCE, 0xFF))

    val matchBg: Color
        get() = JBColor(Color(0xFF, 0xD2, 0x4C, 125), Color(0x9E, 0x77, 0x1C, 150))

    val activeMatchBg: Color
        get() = JBColor(Color(0xFF, 0x8C, 0x24, 185), Color(0xD9, 0x77, 0x06, 210))

    fun structureFill(category: StructureColorCategory): Color = when (category) {
        StructureColorCategory.HEADER -> JBColor(Color(0x35, 0x74, 0xF0, 24), Color(0x54, 0x8A, 0xF7, 34))
        StructureColorCategory.METADATA -> JBColor(Color(0x9E, 0x62, 0xF5, 22), Color(0xA7, 0x7A, 0xF5, 32))
        StructureColorCategory.TABLE -> JBColor(Color(0x1F, 0x9E, 0x9C, 22), Color(0x2A, 0xB7, 0xB5, 30))
        StructureColorCategory.PAYLOAD -> JBColor(Color(0x20, 0x8A, 0x3C, 20), Color(0x57, 0x96, 0x5C, 28))
        StructureColorCategory.STRING_OR_RESOURCE -> JBColor(Color(0xD9, 0x82, 0x2B, 24), Color(0xE0, 0x9A, 0x48, 32))
        StructureColorCategory.TRAILER -> JBColor(Color(0xE0, 0x53, 0x4A, 22), Color(0xE5, 0x6B, 0x63, 30))
    }

    fun structureUnderline(category: StructureColorCategory): Color = when (category) {
        StructureColorCategory.HEADER -> JBColor(Color(0x35, 0x74, 0xF0, 140), Color(0x54, 0x8A, 0xF7, 160))
        StructureColorCategory.METADATA -> JBColor(Color(0x9E, 0x62, 0xF5, 140), Color(0xA7, 0x7A, 0xF5, 160))
        StructureColorCategory.TABLE -> JBColor(Color(0x1F, 0x9E, 0x9C, 140), Color(0x2A, 0xB7, 0xB5, 160))
        StructureColorCategory.PAYLOAD -> JBColor(Color(0x20, 0x8A, 0x3C, 130), Color(0x57, 0x96, 0x5C, 150))
        StructureColorCategory.STRING_OR_RESOURCE -> JBColor(Color(0xD9, 0x82, 0x2B, 140), Color(0xE0, 0x9A, 0x48, 160))
        StructureColorCategory.TRAILER -> JBColor(Color(0xE0, 0x53, 0x4A, 140), Color(0xE5, 0x6B, 0x63, 160))
    }

    /**
     * Applies IntelliJ IDEA's exact configured text antialiasing (Subpixel LCD / Greyscale,
     * LCD contrast, and fractional metrics) so custom-painted text matches native IDE controls.
     */
    fun setupTextAntialiasing(g2: Graphics2D) {
        UISettings.setupAntialiasing(g2)
    }

    /**
     * Applies crisp vector antialiasing for rounded rectangles, borders, and icons across HiDPI scales.
     */
    fun setupShapeAntialiasing(g2: Graphics2D) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    }

    /**
     * Returns the active IDE UI font (following Appearance settings and IDE's composite CJK fallback chain).
     */
    fun ideUiFont(bold: Boolean = false, sizeDelta: Float = 0f): Font {
        val base = UIManager.getFont("Label.font") ?: JBUI.Fonts.label()
        val style = if (bold) Font.BOLD else Font.PLAIN
        val targetSize = (base.size2D + sizeDelta).coerceAtLeast(9f)
        return base.deriveFont(style, targetSize)
    }

    /**
     * Returns the active IDE menu font so popup menus match IntelliJ's native menus.
     */
    fun ideMenuFont(bold: Boolean = false): Font {
        val base = UIManager.getFont("MenuItem.font") ?: UIManager.getFont("Label.font") ?: JBUI.Fonts.label()
        val style = if (bold) Font.BOLD else Font.PLAIN
        return base.deriveFont(style, base.size2D)
    }

    /**
     * Returns a compact secondary UI font derived directly from the IDE UI font (1pt smaller),
     * keeping the exact same family and fallback chain for both Latin and CJK text.
     */
    fun ideSmallFont(bold: Boolean = false): Font = ideUiFont(bold = bold, sizeDelta = -1f)

    fun editorMonoFont(sizeDelta: Int = 0): Font = editorMonoStyledFont(Font.PLAIN, sizeDelta)

    fun editorMonoBoldFont(sizeDelta: Int = 0): Font = editorMonoStyledFont(Font.BOLD, sizeDelta)

    private fun editorMonoStyledFont(style: Int, sizeDelta: Int): Font {
        val scheme = EditorColorsManager.getInstance().globalScheme
        val fontSize = (scheme.editorFontSize + sizeDelta).coerceIn(10, 28)
        // Use StyleContext so Swing/JBR attaches composite fallback slots for CJK/Unicode glyphs
        // instead of creating a standalone physical font that renders missing glyphs as boxes.
        val composite = StyleContext.getDefaultStyleContext().getFont(scheme.editorFontName, style, fontSize)
        if (composite.canDisplay('中')) {
            return composite
        }
        val logicalMono = StyleContext.getDefaultStyleContext().getFont(Font.MONOSPACED, style, fontSize)
        return if (logicalMono.canDisplay('中')) logicalMono else Font(Font.DIALOG, style, fontSize)
    }

    /**
     * Ensures [text] can be displayed without missing-glyph tofu while strictly preserving
     * [preferred]'s font size and requested weight so Latin and CJK labels stay identical in size.
     */
    fun fontForText(text: String, preferred: Font, bold: Boolean = false): Font {
        val style = if (bold) Font.BOLD else (preferred.style and Font.BOLD)
        val styledPreferred = if (preferred.style == style) preferred else preferred.deriveFont(style)
        if (text.isEmpty() || styledPreferred.canDisplayUpTo(text) < 0) {
            return styledPreferred
        }
        val uiBase = UIManager.getFont("Label.font") ?: JBUI.Fonts.label()
        val uiFallback = uiBase.deriveFont(style, preferred.size2D)
        if (uiFallback.canDisplayUpTo(text) < 0) {
            return uiFallback
        }
        return StyleContext.getDefaultStyleContext()
            .getFont(Font.DIALOG, style, preferred.size)
            .deriveFont(style, preferred.size2D)
    }
}

class PillBadgeLabel(
    text: String,
    private var pillBg: Color = ModernHexTheme.cardBg,
    private var pillBorder: Color = ModernHexTheme.hairlineBorder,
    private var pillFg: Color = ModernHexTheme.normalHexFg
) : JLabel(text) {

    init {
        isOpaque = false
        font = ModernHexTheme.ideSmallFont(bold = true)
        foreground = pillFg
        border = JBUI.Borders.empty(2, 8)
    }

    fun updateStyle(text: String, bg: Color, borderColor: Color, fg: Color) {
        this.text = text
        this.pillBg = bg
        this.pillBorder = borderColor
        this.pillFg = fg
        this.foreground = fg
        this.font = ModernHexTheme.fontForText(text, ModernHexTheme.ideSmallFont(bold = true), bold = true)
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            ModernHexTheme.setupShapeAntialiasing(g2)
            val arc = JBUI.scale(10).toDouble()
            val shape = RoundRectangle2D.Double(0.5, 0.5, (width - 1).coerceAtLeast(0).toDouble(), (height - 1).coerceAtLeast(0).toDouble(), arc, arc)
            g2.color = pillBg
            g2.fill(shape)
            g2.color = pillBorder
            g2.draw(shape)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

class IslandCardPanel(layout: LayoutManager = BorderLayout()) : JPanel(layout) {
    init {
        isOpaque = false
        border = JBUI.Borders.empty(1)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            ModernHexTheme.setupShapeAntialiasing(g2)
            val arc = JBUI.scale(10).toDouble()
            val shape = RoundRectangle2D.Double(0.5, 0.5, (width - 1).coerceAtLeast(0).toDouble(), (height - 1).coerceAtLeast(0).toDouble(), arc, arc)
            g2.color = ModernHexTheme.surfaceBg
            g2.fill(shape)
            g2.color = ModernHexTheme.hairlineBorder
            g2.draw(shape)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

class ModernSegmentedTrack(layout: LayoutManager = GridLayout(1, 2, JBUI.scale(3), 0)) : JPanel(layout) {
    init {
        isOpaque = false
        border = JBUI.Borders.empty(3)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            ModernHexTheme.setupShapeAntialiasing(g2)
            val arc = JBUI.scale(9).toDouble()
            val shape = RoundRectangle2D.Double(0.5, 0.5, (width - 1).coerceAtLeast(0).toDouble(), (height - 1).coerceAtLeast(0).toDouble(), arc, arc)
            g2.color = ModernHexTheme.headerBg
            g2.fill(shape)
            g2.color = ModernHexTheme.hairlineBorder
            g2.draw(shape)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

class ModernSegmentedButton(
    text: String = "",
    selected: Boolean = false,
    private val strongAccent: Boolean = false
) : JToggleButton(text, selected) {

    init {
        isFocusable = false
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        isRolloverEnabled = true
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        font = ModernHexTheme.ideSmallFont()
        border = JBUI.Borders.empty(5, 10)
        addChangeListener { repaint() }
    }

    fun currentFillColor(): Color? = when {
        isSelected && strongAccent -> ModernHexTheme.accentBlue
        isSelected -> ModernHexTheme.activePillBg
        model.isPressed -> ModernHexTheme.subtleDivider
        model.isRollover -> ModernHexTheme.rowHoverBg
        else -> null
    }

    fun currentTextColor(): Color = when {
        isSelected && strongAccent -> Color.WHITE
        isSelected -> ModernHexTheme.activePillFg
        model.isRollover || model.isPressed -> ModernHexTheme.normalHexFg
        else -> ModernHexTheme.offsetFg
    }

    internal fun resolvedFont(bold: Boolean = isSelected): Font {
        val label = text ?: ""
        return ModernHexTheme.fontForText(label, ModernHexTheme.ideSmallFont(bold = bold), bold = bold)
    }

    override fun getPreferredSize(): Dimension {
        val label = text ?: ""
        val fm = getFontMetrics(resolvedFont(bold = true))
        val ins = insets
        val w = fm.stringWidth(label) + ins.left + ins.right
        val h = maxOf(fm.height + ins.top + ins.bottom, JBUI.scale(26))
        return Dimension(w, h)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            ModernHexTheme.setupShapeAntialiasing(g2)
            val arc = JBUI.scale(7).toDouble()
            val shape = RoundRectangle2D.Double(0.5, 0.5, (width - 1).coerceAtLeast(0).toDouble(), (height - 1).coerceAtLeast(0).toDouble(), arc, arc)
            val fill = currentFillColor()
            if (fill != null) {
                g2.color = fill
                g2.fill(shape)
            }
            if (isSelected) {
                g2.color = ModernHexTheme.accentBlue
                g2.draw(shape)
            } else if (model.isRollover || model.isPressed) {
                g2.color = ModernHexTheme.hairlineBorder
                g2.draw(shape)
            }

            val label = text ?: ""
            if (label.isNotEmpty()) {
                ModernHexTheme.setupTextAntialiasing(g2)
                g2.font = resolvedFont(bold = isSelected)
                g2.color = currentTextColor()
                val fm = g2.fontMetrics
                val textX = (width - fm.stringWidth(label)) / 2
                val textY = (height - fm.height) / 2 + fm.ascent
                g2.drawString(label, textX, textY)
            }
        } finally {
            g2.dispose()
        }
    }
}
