package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.i18n.UiLanguage
import com.hexreviewer.hexeditor.settings.HexEditorSettings
import com.hexreviewer.hexeditor.ui.HexSidePanel
import com.hexreviewer.hexeditor.ui.ModernHexMenuCellRenderer
import com.hexreviewer.hexeditor.ui.ModernHexMenuItem
import com.hexreviewer.hexeditor.ui.ModernHexTheme
import com.hexreviewer.hexeditor.ui.ModernSegmentedButton
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.table.JBTable
import java.awt.Component
import java.awt.Container
import javax.swing.UIManager

class HexFontFallbackPlatformTest : BasePlatformTestCase() {

    fun testEditorMonoAndInspectorTableDisplayChineseWithoutTofu() {
        val prevLang = HexEditorSettings.getInstance().state.uiLanguage
        HexEditorSettings.getInstance().state.uiLanguage = UiLanguage.ZH_CN.code
        HexBundle.notifyLanguageChanged()
        try {
            val mono = ModernHexTheme.editorMonoFont(-1)
            val monoBold = ModernHexTheme.editorMonoBoldFont()
            assertEquals("editorMonoFont must render 二进制 (8-bit)", -1, mono.canDisplayUpTo("二进制 (8-bit)"))
            assertEquals("editorMonoFont must render 八进制 (8-bit)", -1, mono.canDisplayUpTo("八进制 (8-bit)"))
            assertEquals("editorMonoBoldFont must render 偏移地址", -1, monoBold.canDisplayUpTo("偏移地址"))

            val panel = HexSidePanel(
                onJumpToRange = { _, _ -> },
                onInspectorEditValue = { _, _ -> Result.success(Unit) },
                onScanStrings = { _, _ -> },
                onCancelStringScan = {},
                onAddBookmark = {},
                onUpdateBookmark = {},
                onDeleteBookmark = {}
            )
            // Byte 0 = 0xFF exercises Chinese type labels and Chinese value text (无效字节 / 无效 UTF-8)
            panel.updateInspector(byteArrayOf(0xFF.toByte(), 0x41, 0x42, 0x43, 0xE4.toByte(), 0xB8.toByte(), 0xAD.toByte(), 0x00))

            val inspectorTable = findFirstComponent<JBTable>(panel)
            assertNotNull("Inspector JBTable must exist in HexSidePanel", inspectorTable)
            inspectorTable!!
            assertTrue("Inspector table must have rows", inspectorTable.rowCount >= 5)

            for (r in 0 until inspectorTable.rowCount) {
                for (c in 0 until inspectorTable.columnCount) {
                    val value = inspectorTable.getValueAt(r, c)?.toString().orEmpty()
                    val renderer = inspectorTable.getCellRenderer(r, c)
                    val comp = renderer.getTableCellRendererComponent(inspectorTable, value, false, false, r, c)
                    val undisplayableIdx = comp.font.canDisplayUpTo(value)
                    assertEquals(
                        "Cell($r,$c) '$value' has undisplayable glyph at index $undisplayableIdx with font ${comp.font}",
                        -1,
                        undisplayableIdx
                    )
                }
            }
        } finally {
            HexEditorSettings.getInstance().state.uiLanguage = prevLang
            HexBundle.notifyLanguageChanged()
        }
    }

    fun testChineseAndEnglishControlsAlignWithIdeFontSizes() {
        val ideLabel = UIManager.getFont("Label.font")
        val ideMenu = UIManager.getFont("MenuItem.font") ?: ideLabel

        val uiFont = ModernHexTheme.ideUiFont()
        val menuFont = ModernHexTheme.ideMenuFont()
        val smallFont = ModernHexTheme.ideSmallFont()

        if (ideLabel != null) {
            assertEquals("ideUiFont size must match IDE Label.font", ideLabel.size2D, uiFont.size2D, 0.01f)
            assertEquals("ideSmallFont must be exactly 1pt smaller than IDE Label.font", (ideLabel.size2D - 1f).coerceAtLeast(9f), smallFont.size2D, 0.01f)
        }
        if (ideMenu != null) {
            assertEquals("ideMenuFont size must match IDE MenuItem.font", ideMenu.size2D, menuFont.size2D, 0.01f)
        }

        // Segmented buttons must keep identical font size for Chinese and English labels
        val zhSeg = ModernSegmentedButton("结构", selected = true)
        val enSeg = ModernSegmentedButton("Structure", selected = true)
        assertEquals("Chinese and English segmented tab fonts must share exact size", enSeg.resolvedFont().size2D, zhSeg.resolvedFont().size2D, 0.01f)
        assertEquals("Chinese segmented tab must have no missing glyphs", -1, zhSeg.resolvedFont().canDisplayUpTo("结构"))

        // Popup menu primary & right-side hint fonts must keep identical sizes across Latin and CJK
        val renderer = ModernHexMenuCellRenderer(initialShowIconGutter = true, initialShowSubmenuGutter = false)
        val hintIde = renderer.hintFont("IDE")
        val hintZh = renderer.hintFont("中文")
        val hintEn = renderer.hintFont("EN")
        assertEquals("Popup hint '中文' must match 'IDE' size", hintIde.size2D, hintZh.size2D, 0.01f)
        assertEquals("Popup hint 'EN' must match 'IDE' size", hintIde.size2D, hintEn.size2D, 0.01f)
        assertEquals("Popup hint '中文' must have no missing glyphs", -1, hintZh.canDisplayUpTo("中文"))

        val primaryZh = renderer.primaryFont(ModernHexMenuItem(text = "简体中文 (Simplified Chinese)", checked = true))
        val primaryEn = renderer.primaryFont(ModernHexMenuItem(text = "English", checked = false))
        assertEquals("Popup primary Chinese and English items must share exact IDE menu font size", primaryEn.size2D, primaryZh.size2D, 0.01f)
        assertEquals("Popup primary Chinese item must have no missing glyphs", -1, primaryZh.canDisplayUpTo("简体中文 (Simplified Chinese)"))
    }

    private inline fun <reified T : Component> findFirstComponent(root: Component): T? {
        val queue = ArrayDeque<Component>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur is T) return cur
            if (cur is Container) {
                cur.components.forEach { queue.add(it) }
            }
        }
        return null
    }
}
