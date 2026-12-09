package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.ui.HexSidePanel
import com.hexreviewer.hexeditor.ui.ModernSegmentedButton
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.table.JBTable
import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage

class HexEndianToggleHighlightPlatformTest : BasePlatformTestCase() {

    fun testEndianButtonsAreMutuallyExclusiveAndHighlighted() {
        val panel = HexSidePanel(
            onJumpToRange = { _, _ -> },
            onInspectorEditValue = { _, _ -> Result.success(Unit) },
            onScanStrings = { _, _ -> },
            onCancelStringScan = {},
            onAddBookmark = {},
            onUpdateBookmark = {},
            onDeleteBookmark = {}
        )
        panel.updateInspector(byteArrayOf(0x11, 0x22, 0x33, 0x44))
        panel.setSize(360, 600)
        panel.doLayout()

        val buttons = collectComponents<ModernSegmentedButton>(panel)
        val leText = HexBundle.message("side.inspector.le")
        val beText = HexBundle.message("side.inspector.be")
        val leBtn = buttons.first { it.text == leText }
        val beBtn = buttons.first { it.text == beText }
        val table = collectComponents<JBTable>(panel).first()

        fun int16Value(): String =
            (0 until table.rowCount).firstNotNullOf { r ->
                if (table.getValueAt(r, 0).toString() == "Int16") table.getValueAt(r, 1).toString() else null
            }

        // Initially Little Endian unless user changed settings
        if (!panel.bigEndian) {
            assertTrue(leBtn.isSelected)
            assertFalse(beBtn.isSelected)
            assertNotNull("Active LE button must have highlight fill", leBtn.currentFillColor())
            assertNull("Inactive BE button must not have highlight fill", beBtn.currentFillColor())
            assertNotSame(leBtn.currentTextColor(), beBtn.currentTextColor())
            assertEquals(((0x22 shl 8) or 0x11).toString(), int16Value())
        }

        // Click BE -> mutually excludes LE highlight and recalculates Big Endian
        beBtn.doClick()
        assertFalse(leBtn.isSelected)
        assertTrue(beBtn.isSelected)
        assertTrue(panel.bigEndian)
        assertNull("Unselected LE button must clear highlight fill", leBtn.currentFillColor())
        assertNotNull("Selected BE button must show highlight fill", beBtn.currentFillColor())
        assertEquals(((0x11 shl 8) or 0x22).toString(), int16Value())

        // Click LE -> restores LE highlight and Little Endian calculation
        leBtn.doClick()
        assertTrue(leBtn.isSelected)
        assertFalse(beBtn.isSelected)
        assertFalse(panel.bigEndian)
        assertNotNull(leBtn.currentFillColor())
        assertNull(beBtn.currentFillColor())
        assertEquals(((0x22 shl 8) or 0x11).toString(), int16Value())

        // Verify custom painting runs cleanly
        val img = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        panel.paint(g)
        g.dispose()
    }

    private inline fun <reified T : Component> collectComponents(root: Component): List<T> {
        val result = ArrayList<T>()
        val queue = ArrayDeque<Component>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur is T) result.add(cur)
            if (cur is Container) {
                cur.components.forEach { queue.add(it) }
            }
        }
        return result
    }
}
