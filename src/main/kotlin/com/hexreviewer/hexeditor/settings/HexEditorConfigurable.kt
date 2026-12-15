package com.hexreviewer.hexeditor.settings

import com.hexreviewer.hexeditor.i18n.HexBundle
import com.hexreviewer.hexeditor.i18n.UiLanguage
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.dsl.builder.*

class HexEditorConfigurable : BoundConfigurable(HexBundle.message("configurable.hexeditor.displayName")) {

    private val settings get() = HexEditorSettings.getInstance().state

    override fun createPanel(): DialogPanel = panel {
        val langAuto = HexBundle.message("settings.language.auto")
        val langZh = HexBundle.message("settings.language.zh")
        val langEn = HexBundle.message("settings.language.en")
        val byteOrderLe = HexBundle.message("settings.byteOrder.le")
        val byteOrderBe = HexBundle.message("settings.byteOrder.be")

        group(HexBundle.message("settings.group.display")) {
            row(HexBundle.message("settings.language.label")) {
                comboBox(listOf(langAuto, langZh, langEn))
                    .bindItem(
                        {
                            when (UiLanguage.fromCode(settings.uiLanguage)) {
                                UiLanguage.ZH_CN -> langZh
                                UiLanguage.EN -> langEn
                                UiLanguage.AUTO -> langAuto
                            }
                        },
                        { selected ->
                            settings.uiLanguage = when (selected) {
                                langZh -> UiLanguage.ZH_CN.code
                                langEn -> UiLanguage.EN.code
                                else -> UiLanguage.AUTO.code
                            }
                        }
                    )
                    .comment(HexBundle.message("settings.language.comment"))
            }
            row(HexBundle.message("settings.bytesPerRow.label")) {
                comboBox(
                    listOf(0, 8, 16, 32),
                    SimpleListCellRenderer.create("") { value ->
                        when (value) {
                            0 -> HexBundle.message("toolbar.bpr.auto")
                            8 -> HexBundle.message("toolbar.bpr.8")
                            32 -> HexBundle.message("toolbar.bpr.32")
                            else -> HexBundle.message("toolbar.bpr.16")
                        }
                    }
                )
                    .bindItem(
                        { settings.bytesPerRow },
                        { settings.bytesPerRow = it ?: 0 }
                    )
                    .comment(HexBundle.message("settings.bytesPerRow.comment"))
            }
            row(HexBundle.message("settings.defaultEncoding.label")) {
                comboBox(listOf("ASCII", "UTF-8", "ISO-8859-1", "UTF-16LE"))
                    .bindItem(
                        { settings.defaultEncoding },
                        { settings.defaultEncoding = it ?: "ASCII" }
                    )
            }
            row(HexBundle.message("settings.byteOrder.label")) {
                comboBox(listOf(byteOrderLe, byteOrderBe))
                    .bindItem(
                        { if (settings.bigEndian) byteOrderBe else byteOrderLe },
                        { settings.bigEndian = (it == byteOrderBe) }
                    )
            }
            row {
                checkBox(HexBundle.message("settings.colorizeBytes"))
                    .bindSelected(settings::colorizeBytes)
            }
            row {
                checkBox(HexBundle.message("settings.highlightStructure"))
                    .bindSelected(settings::highlightStructureOnOpen)
            }
            row {
                checkBox(HexBundle.message("settings.showInspector"))
                    .bindSelected(settings::showInspectorByDefault)
            }
        }

        group(HexBundle.message("settings.group.editing")) {
            row {
                checkBox(HexBundle.message("settings.autoSave"))
                    .bindSelected(settings::autoSaveEdits)
            }
            row(HexBundle.message("settings.autoSaveDelay")) {
                intTextField(200..10000)
                    .bindIntText(settings::autoSaveDelayMs)
            }
            row {
                checkBox(HexBundle.message("settings.previewPaste"))
                    .bindSelected(settings::previewPasteBeforeApply)
                    .comment(HexBundle.message("settings.previewPaste.comment"))
            }
            row {
                checkBox(HexBundle.message("settings.warnLargeFile"))
                    .bindSelected(settings::warnLargeFileEdit)
            }
            row(HexBundle.message("settings.warnLargeFileThreshold")) {
                intTextField(1..16384)
                    .bindIntText(settings::largeFileThresholdMb)
            }
        }

        group(HexBundle.message("settings.group.strings")) {
            row(HexBundle.message("settings.minStringLength")) {
                intTextField(2..128)
                    .bindIntText(settings::minStringLength)
            }
        }
    }

    override fun apply() {
        val prevLang = settings.uiLanguage
        super.apply()
        if (prevLang != settings.uiLanguage) {
            HexBundle.notifyLanguageChanged()
        } else {
            HexBundle.notifyLanguageChanged()
        }
    }
}
