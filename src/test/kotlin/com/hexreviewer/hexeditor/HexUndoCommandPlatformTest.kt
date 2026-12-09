package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.editor.HexFileEditor
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.event.KeyEvent

class HexUndoCommandPlatformTest : BasePlatformTestCase() {

    fun testHexTypingRecordsCommandUndoAndRedoWithoutAssertion() {
        val vFile = myFixture.addFileToProject("sample.bin", "ABCD").virtualFile
        val editor = HexFileEditor(project, vFile)
        try {
            assertTrue("Preferred focus component must be focusable", editor.preferredFocusedComponent.isFocusable)

            val focusComp = editor.preferredFocusedComponent
            val pressA = KeyEvent(focusComp, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, KeyEvent.VK_A, 'a')
            val pressB = KeyEvent(focusComp, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, KeyEvent.VK_B, 'b')
            focusComp.keyListeners.forEach {
                it.keyPressed(pressA)
                it.keyPressed(pressB)
            }

            assertEquals(0xAB, editor.view.document.readByte(0))
            assertTrue(editor.isModified)

            val um = UndoManager.getInstance(project)
            assertTrue("Undo must be available on HexFileEditor", um.isUndoAvailable(editor))

            um.undo(editor)
            um.undo(editor)
            assertEquals('A'.code, editor.view.document.readByte(0))

            assertTrue("Redo must be available on HexFileEditor", um.isRedoAvailable(editor))
            um.redo(editor)
            um.redo(editor)
            assertEquals(0xAB, editor.view.document.readByte(0))
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testCtrlZRedoAndSequentialEditsHaveNoClash() {
        val vFile = myFixture.addFileToProject("seq.bin", "ABCD").virtualFile
        val editor = HexFileEditor(project, vFile)
        try {
            assertFalse("HexFileEditor must expose DocumentReference for IDE UndoManager", editor.documentReferences.isEmpty())
            val focusComp = editor.preferredFocusedComponent
            val ctrl = java.awt.event.InputEvent.CTRL_DOWN_MASK
            val ctrlShift = ctrl or java.awt.event.InputEvent.SHIFT_DOWN_MASK

            fun pressKey(keyCode: Int, ch: Char, modifiers: Int = 0) {
                val ev = KeyEvent(focusComp, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers, keyCode, ch)
                focusComp.keyListeners.forEach { it.keyPressed(ev) }
            }

            // Overwrite byte 0 ('A' -> 0xAB) and byte 1 ('B' -> 0xCD)
            pressKey(KeyEvent.VK_A, 'a')
            pressKey(KeyEvent.VK_B, 'b')
            pressKey(KeyEvent.VK_C, 'c')
            pressKey(KeyEvent.VK_D, 'd')
            assertEquals(0xAB, editor.view.document.readByte(0))
            assertEquals(0xCD, editor.view.document.readByte(1))

            // Ctrl+Z twice reverts byte 1 back to 'B' (0x42)
            pressKey(KeyEvent.VK_Z, 'z', ctrl)
            pressKey(KeyEvent.VK_Z, 'z', ctrl)
            assertEquals('B'.code, editor.view.document.readByte(1))

            // Ctrl+Shift+Z restores high nibble (0xC2), then Delete zeroes byte 1, then Ctrl+Z restores 0xC2
            pressKey(KeyEvent.VK_Z, 'z', ctrlShift)
            assertEquals(0xC2, editor.view.document.readByte(1))

            pressKey(KeyEvent.VK_DELETE, KeyEvent.CHAR_UNDEFINED)
            assertEquals(0x00, editor.view.document.readByte(1))

            pressKey(KeyEvent.VK_Z, 'z', ctrl)
            assertEquals(0xC2, editor.view.document.readByte(1))
        } finally {
            Disposer.dispose(editor)
        }
    }
}
