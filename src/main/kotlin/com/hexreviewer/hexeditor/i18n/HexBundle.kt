package com.hexreviewer.hexeditor.i18n

import com.hexreviewer.hexeditor.settings.HexEditorSettings
import com.intellij.DynamicBundle
import com.intellij.openapi.application.ApplicationManager
import org.jetbrains.annotations.PropertyKey
import java.text.MessageFormat
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

private const val BUNDLE = "messages.HexBundle"

enum class UiLanguage(val code: String) {
    AUTO("AUTO"),
    ZH_CN("zh_CN"),
    EN("en");

    companion object {
        fun fromCode(code: String?): UiLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: AUTO
    }
}

object HexBundle {
    private val dynamicBundle = object : DynamicBundle(HexBundle::class.java, BUNDLE) {}
    private val listeners = CopyOnWriteArrayList<Runnable>()

    fun effectiveLocale(): Locale {
        val settingCode = if (ApplicationManager.getApplication() != null) {
            runCatching { HexEditorSettings.getInstance().state.uiLanguage }.getOrNull()
        } else null

        return when (UiLanguage.fromCode(settingCode)) {
            UiLanguage.ZH_CN -> Locale.SIMPLIFIED_CHINESE
            UiLanguage.EN -> Locale.ROOT
            UiLanguage.AUTO -> {
                if (ApplicationManager.getApplication() != null) {
                    runCatching { DynamicBundle.getLocale() }.getOrNull() ?: Locale.getDefault()
                } else {
                    Locale.getDefault()
                }
            }
        }
    }

    fun isChinese(): Boolean = effectiveLocale().language.equals("zh", ignoreCase = true)

    @JvmStatic
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String {
        val settingCode = if (ApplicationManager.getApplication() != null) {
            runCatching { HexEditorSettings.getInstance().state.uiLanguage }.getOrNull()
        } else null

        val lang = UiLanguage.fromCode(settingCode)
        return if (lang == UiLanguage.AUTO && ApplicationManager.getApplication() != null) {
            dynamicBundle.getMessage(key, *params)
        } else {
            val loc = effectiveLocale()
            val bundle = ResourceBundle.getBundle(BUNDLE, loc, HexBundle::class.java.classLoader)
            val pattern = bundle.getString(key)
            if (params.isEmpty()) pattern else MessageFormat.format(pattern, *params)
        }
    }

    fun addLanguageChangeListener(listener: Runnable) {
        listeners.add(listener)
    }

    fun removeLanguageChangeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    fun notifyLanguageChanged() {
        listeners.forEach { it.run() }
    }
}
