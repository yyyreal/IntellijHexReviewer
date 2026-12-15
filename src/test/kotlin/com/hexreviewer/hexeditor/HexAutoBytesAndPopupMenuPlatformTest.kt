package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.editor.HexFileEditor
import com.hexreviewer.hexeditor.export.CopyFormat
import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.settings.HexEditorSettings
import com.hexreviewer.hexeditor.strings.ExtractedString
import com.hexreviewer.hexeditor.strings.StringEncoding
import com.hexreviewer.hexeditor.structure.StructureNode
import com.hexreviewer.hexeditor.ui.HexSidePanel
import com.hexreviewer.hexeditor.ui.ModernHexMenuCellRenderer
import com.hexreviewer.hexeditor.ui.ModernHexPopupMenu
import com.hexreviewer.hexeditor.ui.ModernHexTheme
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import java.awt.Component
import java.awt.Container
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath

class HexAutoBytesAndPopupMenuPlatformTest : BasePlatformTestCase() {

    fun testDefaultBytesPerRowIsAutoAndAdaptsToCanvasWidth() {
        val settings = HexEditorSettings.getInstance().state
        val prevBpr = settings.bytesPerRow
        settings.bytesPerRow = 0
        try {
            val rawBytes = ByteArray(512) { it.toByte() }
            val vFile = myFixture.addFileToProject("auto_bpr.bin", "").virtualFile
            WriteAction.run<RuntimeException> {
                vFile.setBinaryContent(rawBytes)
            }

            val editor = HexFileEditor(project, vFile)
            try {
                val view = editor.view
                val canvas = view.canvas
                assertEquals("Fresh settings must default to Auto (0)", 0, HexEditorSettings.State().bytesPerRow)
                assertEquals("Canvas must start in Auto mode", 0, canvas.configuredBytesPerRow)

                val combos = collectComponents<ComboBox<*>>(view)
                val bprCombo = combos.first { it.itemCount == 4 }
                assertEquals("Toolbar bytes-per-row combo must select Auto by default", 3, bprCombo.selectedIndex)
                assertEquals(
                    "Auto label must stay concise",
                    HexBundle.message("toolbar.bpr.auto"),
                    bprCombo.selectedItem?.toString()
                )

                fun paintAtCanvasWidth(w: Int): Int {
                    val surface = canvas.focusTarget
                    surface.setSize(w, 400)
                    val img = BufferedImage(w, 400, BufferedImage.TYPE_INT_ARGB)
                    val g = img.createGraphics()
                    surface.paint(g)
                    g.dispose()
                    return canvas.effectiveBytesPerRow
                }

                assertEquals("Narrow canvas should pick 8 B/row", 8, paintAtCanvasWidth(420))
                assertEquals("Medium canvas should pick 16 B/row", 16, paintAtCanvasWidth(820))
                assertEquals("Wide canvas should pick 24 B/row", 24, paintAtCanvasWidth(1080))
                assertEquals("Extra-wide canvas should pick 32 B/row", 32, paintAtCanvasWidth(1600))
            } finally {
                Disposer.dispose(editor)
            }
        } finally {
            settings.bytesPerRow = prevBpr
        }
    }

    fun testAllPluginMenusUseModernHexPopupThemeAndRenderCleanly() {
        val rawBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val vFile = myFixture.addFileToProject("menu_test.bin", "").virtualFile
        WriteAction.run<RuntimeException> {
            vFile.setBinaryContent(rawBytes)
        }
        val editor = HexFileEditor(project, vFile)
        try {
            val view = editor.view
            val sidePanel = collectComponents<HexSidePanel>(view).first()

            // 1. Copy As toolbar menu
            val copyAsItems = view.buildCopyAsMenuItems()
            assertEquals(CopyFormat.entries.size, copyAsItems.size)
            verifyModernPopup(copyAsItems)

            // 2. Canvas right-click context menu (including nested Copy As submenu)
            val contextItems = view.buildCanvasContextMenuItems()
            val copyAsParent = contextItems.first { it.text == HexBundle.message("menu.copyAs") }
            assertTrue("Context menu Copy As item must have submenu", copyAsParent.hasSubmenu)
            assertEquals(CopyFormat.entries.size, copyAsParent.subItems?.size)
            verifyModernPopup(contextItems)

            // 3. Language switch menu
            val langItems = view.buildLanguageSwitchMenuItems()
            assertEquals(3, langItems.size)
            assertEquals("Exactly one language option must be checked", 1, langItems.count { it.checked })
            verifyModernPopup(langItems)

            // 4. Strings table right-click menu
            val sampleStr = ExtractedString(offset = 0x10L, byteLength = 4, text = "PNG!", encoding = StringEncoding.ASCII)
            val strItems = sidePanel.buildStringsContextMenuItems(sampleStr)
            assertEquals(2, strItems.size)
            verifyModernPopup(strItems)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testFormatBadgeOpensEmbeddedPngStructureTreeAndHighlightsCanvas() {
        // Minimal valid PNG: 8-byte signature + IHDR chunk (13 bytes data, 1920x1080 RGBA) + IEND chunk
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            // IHDR length = 13
            0x00, 0x00, 0x00, 0x0D,
            // "IHDR"
            0x49, 0x48, 0x44, 0x52,
            // Width = 1920 (0x00000780), Height = 1080 (0x00000438)
            0x00, 0x00, 0x07, 0x80.toByte(),
            0x00, 0x00, 0x04, 0x38,
            // BitDepth=8, ColorType=6, Comp=0, Filter=0, Interlace=0
            0x08, 0x06, 0x00, 0x00, 0x00,
            // Dummy CRC32
            0x01, 0x02, 0x03, 0x04,
            // IEND length = 0
            0x00, 0x00, 0x00, 0x00,
            // "IEND"
            0x49, 0x45, 0x4E, 0x44,
            // Dummy CRC32
            0xAE.toByte(), 0x42, 0x60, 0x82.toByte()
        )
        val vFile = myFixture.addFileToProject("sample_logo.png", "").virtualFile
        WriteAction.run<RuntimeException> {
            vFile.setBinaryContent(pngBytes)
        }

        val editor = HexFileEditor(project, vFile)
        try {
            val view = editor.view
            val deadline = System.currentTimeMillis() + 5000L
            while (view.parsedStructure == null && System.currentTimeMillis() < deadline) {
                UIUtil.dispatchAllInvocationEvents()
                Thread.sleep(20)
            }
            UIUtil.dispatchAllInvocationEvents()

            val root = view.parsedStructure
            assertNotNull("PNG structure must be parsed asynchronously", root)
            assertEquals("PNG File", view.formatBadge.text)

            // Click the format badge -> should switch side panel directly to STRUCTURE tab
            assertEquals(HexSidePanel.Tab.INSPECTOR, view.sidePanel.activeTab)
            val click = MouseEvent(
                view.formatBadge,
                MouseEvent.MOUSE_CLICKED,
                System.currentTimeMillis(),
                0,
                5,
                5,
                1,
                false,
                MouseEvent.BUTTON1
            )
            view.formatBadge.mouseListeners.forEach { it.mouseClicked(click) }
            assertEquals(
                "Clicking format badge must open Structure tab",
                HexSidePanel.Tab.STRUCTURE,
                view.sidePanel.activeTab
            )

            // Tree must display PNG File + expanded IHDR fields including Width
            val tree = view.sidePanel.structureTree
            assertTrue("Structure tree must show parsed rows", tree.rowCount >= 4)

            // Filter by "Width" and select the Width node -> highlights bytes 16..19 on canvas
            view.sidePanel.structureFilterField.text = "Width"
            var widthPath: TreePath? = null
            var widthNode: StructureNode? = null
            for (r in 0 until tree.rowCount) {
                val p = tree.getPathForRow(r)
                val sn = (p?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? StructureNode
                if (sn?.name == "Width") {
                    widthPath = p
                    widthNode = sn
                    break
                }
            }
            assertNotNull("Filtered structure tree must include Width node", widthNode)
            tree.selectionPath = widthPath
            assertEquals("Selecting Width must highlight offset 16, length 4", 16L to 4L, view.canvas.getSelectionRange())

            // Right-click menu on structure node must also use ModernHexPopupMenu
            val structMenuItems = view.sidePanel.buildStructureContextMenuItems(widthNode!!)
            assertEquals(2, structMenuItems.size)
            verifyModernPopup(structMenuItems)
        } finally {
            Disposer.dispose(editor)
        }
    }

    private fun verifyModernPopup(items: List<com.hexreviewer.hexeditor.ui.ModernHexMenuItem>) {
        val popup = ModernHexPopupMenu.createPopup(project, items)
        try {
            assertEquals("Popup list background must match ModernHexTheme.surfaceBg", ModernHexTheme.surfaceBg, popup.list.background)
            // Render both unselected and selected states to ensure our ModernHexMenuCellRenderer is active and paints cleanly
            val renderer = popup.list.cellRenderer
            for (i in items.indices) {
                for (selected in listOf(false, true)) {
                    val comp = renderer.getListCellRendererComponent(popup.list, items[i], i, selected, selected)
                    assertTrue(
                        "Rendered menu cell component must be ModernHexMenuCellRenderer (actual: ${comp.javaClass.name})",
                        comp is ModernHexMenuCellRenderer || collectComponents<ModernHexMenuCellRenderer>(comp).isNotEmpty()
                    )
                    val pref = comp.preferredSize
                    assertTrue("Menu row width must be positive", pref.width >= 160)
                    assertTrue("Menu row height must be positive", pref.height >= 28)
                    comp.setSize(pref.width, pref.height)
                    val img = BufferedImage(pref.width, pref.height, BufferedImage.TYPE_INT_ARGB)
                    val g = img.createGraphics()
                    comp.paint(g)
                    g.dispose()
                }
            }
        } finally {
            Disposer.dispose(popup)
        }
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
