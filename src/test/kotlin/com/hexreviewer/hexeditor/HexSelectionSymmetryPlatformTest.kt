package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.editor.HexFileEditor
import com.hexreviewer.hexeditor.ui.HexSidePanel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.table.JBTable
import java.awt.Component
import java.awt.Container
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage

class HexSelectionSymmetryPlatformTest : BasePlatformTestCase() {

    fun testLeftToRightAndRightToLeftSelectionProduceIdenticalInspectorValues() {
        val rawBytes = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte(), 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte(), 0x00)
        val vFile = myFixture.addFileToProject("sym.bin", "")
            .virtualFile
        com.intellij.openapi.application.WriteAction.run<RuntimeException> {
            vFile.setBinaryContent(rawBytes)
        }
        val editor = HexFileEditor(project, vFile)
        try {
            val view = editor.view
            val canvas = view.canvas
            val sidePanel = findFirstComponent<HexSidePanel>(view)!!
            val inspectorTable = findFirstComponent<JBTable>(sidePanel)!!

            // Layout and paint once so hitTest metrics match real UI rendering
            view.setSize(1200, 600)
            view.doLayout()
            val surface = canvas.focusTarget
            val img = BufferedImage(surface.width.coerceAtLeast(800), surface.height.coerceAtLeast(400), BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            surface.paint(g)
            g.dispose()
            assertEquals("Default bytes-per-row must be Auto (0)", 0, canvas.configuredBytesPerRow)
            assertTrue("Auto mode must resolve to a valid tier (8/16/24/32)", canvas.effectiveBytesPerRow in setOf(8, 16, 24, 32))

            fun snapshotInspector(): List<Pair<String, String>> =
                (0 until inspectorTable.rowCount).map { r ->
                    inspectorTable.getValueAt(r, 0).toString() to inspectorTable.getValueAt(r, 1).toString()
                }

            // 1. Programmatic symmetric selection: L->R (anchor=1, caret=4) vs R->L (anchor=4, caret=1)
            canvas.setCaretAndSelection(offset = 4L, anchor = 1L, scrollIntoView = false)
            assertEquals(1L to 4L, canvas.getSelectionRange())
            val lrRows = snapshotInspector()

            canvas.setCaretAndSelection(offset = 1L, anchor = 4L, scrollIntoView = false)
            assertEquals(1L to 4L, canvas.getSelectionRange())
            val rlRows = snapshotInspector()

            assertEquals("L->R and R->L selection must yield identical inspector values", lrRows, rlRows)
            // Verify it decodes from selection start (offset 1 = 0x22), NOT end (offset 4 = 0x55)
            val int8Row = lrRows.first { it.first == "Int8" }
            assertEquals(0x22.toString(), int8Row.second)

            // 2. Real mouse drag L->R vs R->L across bytes 0..3 inside the hex row
            val yRow0 = com.intellij.util.ui.JBUI.scale(38)
            val fm = surface.getFontMetrics(com.hexreviewer.hexeditor.ui.ModernHexTheme.editorMonoFont())
            val cw = fm.charWidth('0').coerceAtLeast(7)
            val offsetChars = 8
            val hexCol0X = com.intellij.util.ui.JBUI.scale(16) + com.intellij.util.ui.JBUI.scale(8) + offsetChars * cw + com.intellij.util.ui.JBUI.scale(20) + cw
            val hexCol3X = hexCol0X + 3 * (cw * 3)

            fun drag(fromX: Int, toX: Int) {
                val press = MouseEvent(surface, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, fromX, yRow0, 1, false, MouseEvent.BUTTON1)
                val dragEv = MouseEvent(surface, MouseEvent.MOUSE_DRAGGED, System.currentTimeMillis(), MouseEvent.BUTTON1_DOWN_MASK, toX, yRow0, 0, false, MouseEvent.BUTTON1)
                val release = MouseEvent(surface, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), 0, toX, yRow0, 1, false, MouseEvent.BUTTON1)
                surface.mouseListeners.forEach { it.mousePressed(press) }
                surface.mouseMotionListeners.forEach { it.mouseDragged(dragEv) }
                surface.mouseListeners.forEach { it.mouseReleased(release) }
            }

            drag(hexCol0X, hexCol3X)
            assertEquals(0L to 4L, canvas.getSelectionRange())
            val mouseLr = snapshotInspector()

            drag(hexCol3X, hexCol0X)
            assertEquals(0L to 4L, canvas.getSelectionRange())
            val mouseRl = snapshotInspector()

            assertEquals("Mouse drag L->R and R->L must yield identical inspector values", mouseLr, mouseRl)
            assertEquals(0x11.toString(), mouseLr.first { it.first == "Int8" }.second)
        } finally {
            Disposer.dispose(editor)
        }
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
