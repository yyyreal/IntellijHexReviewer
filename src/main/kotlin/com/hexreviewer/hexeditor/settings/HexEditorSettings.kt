package com.hexreviewer.hexeditor.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@Service(Service.Level.APP)
@State(
    name = "ModernHexEditorSettings",
    storages = [Storage("modernHexEditor.xml")]
)
class HexEditorSettings : PersistentStateComponent<HexEditorSettings.State> {

    data class State(
        var bytesPerRow: Int = 16,
        var defaultEncoding: String = "ASCII",
        var bigEndian: Boolean = false,
        var colorizeBytes: Boolean = true,
        var highlightStructureOnOpen: Boolean = true,
        var autoSaveEdits: Boolean = true,
        var autoSaveDelayMs: Int = 800,
        var previewPasteBeforeApply: Boolean = false,
        var warnLargeFileEdit: Boolean = true,
        var largeFileThresholdMb: Int = 64,
        var minStringLength: Int = 4,
        var showInspectorByDefault: Boolean = true,
        var uiLanguage: String = "AUTO"
    )

    private var myState = State()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    companion object {
        @JvmStatic
        fun getInstance(): HexEditorSettings =
            ApplicationManager.getApplication().getService(HexEditorSettings::class.java)
    }
}
