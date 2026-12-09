package com.hexreviewer.hexeditor

import org.junit.Assert.*
import org.junit.Test
import java.text.MessageFormat
import java.util.*

class HexBundleI18nTest {

    @Test
    fun `english and simplified chinese bundles contain identical keys and valid placeholders`() {
        val en = ResourceBundle.getBundle("messages.HexBundle", Locale.ROOT, javaClass.classLoader)
        val zhCn = ResourceBundle.getBundle("messages.HexBundle", Locale.SIMPLIFIED_CHINESE, javaClass.classLoader)
        val zh = ResourceBundle.getBundle("messages.HexBundle", Locale.CHINESE, javaClass.classLoader)

        val enKeys = en.keySet()
        val zhCnKeys = zhCn.keySet()
        val zhKeys = zh.keySet()

        assertTrue("Expected keys in HexBundle", enKeys.isNotEmpty())
        assertEquals("Missing keys in zh_CN bundle: ${enKeys - zhCnKeys}", enKeys, zhCnKeys)
        assertEquals("Missing keys in zh bundle: ${enKeys - zhKeys}", enKeys, zhKeys)

        val placeholderRegex = Regex("\\{(\\d+)(?:,[^}]+)?}")
        for (key in enKeys) {
            val enVal = en.getString(key)
            val zhVal = zhCn.getString(key)
            assertFalse("Blank zh_CN translation for $key", zhVal.isBlank())

            val enPlaceholders = placeholderRegex.findAll(enVal).map { it.groupValues[1] }.toSet()
            val zhPlaceholders = placeholderRegex.findAll(zhVal).map { it.groupValues[1] }.toSet()
            assertEquals("Placeholder mismatch for key '$key'", enPlaceholders, zhPlaceholders)

            if (enPlaceholders.isNotEmpty()) {
                val args = Array<Any>(enPlaceholders.maxOf { it.toInt() } + 1) { i -> "ARG$i" }
                val formattedZh = MessageFormat.format(zhVal, *args)
                assertTrue("MessageFormat dropped argument for $key: $formattedZh", formattedZh.contains("ARG0"))
            }
        }
    }

    @Test
    fun `chinese bundle resolves utf8 strings cleanly without mojibake`() {
        val zhCn = ResourceBundle.getBundle("messages.HexBundle", Locale.SIMPLIFIED_CHINESE, javaClass.classLoader)
        assertEquals("在十六进制编辑器中打开", zhCn.getString("action.com.hexreviewer.hexeditor.OpenInHexEditorAction.text"))
        assertEquals("十六进制编辑器", zhCn.getString("editor.tab.name"))
        assertEquals("数据解析", zhCn.getString("side.tab.inspector"))
    }
}
