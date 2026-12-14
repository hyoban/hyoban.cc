package cc.hyoban.moments.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * An address the app reaches, set on the settings page, or the build's own until it is; one
 * the build has none of is empty until set. Its value is Compose state, so what reads it while drawing draws again when it changes.
 */
class Setting(private val prefs: Prefs, private val key: String, val default: String) {
    var value: String by mutableStateOf(prefs.getString(key, null) ?: default)
        private set

    val isDefault get() = value == default

    val isSet get() = value.isNotEmpty()

    /** Keeps [text] without the slash it may end in; blank goes back to [default]. */
    fun set(text: String) {
        value = normalize(text).ifEmpty { default }
        prefs.edit { if (value == default) remove(key) else putString(key, value) }
    }

    companion object {
        fun normalize(text: String) = text.trim().trimEnd('/')
    }
}

/**
 * The owner's token for the API's writes, in a file of the app's that backups leave out,
 * so it stays on this phone. Compose state, as [Setting]'s value is; empty when there is none.
 */
class Token(private val file: File) {
    private val state by lazy { mutableStateOf(runCatching { file.readText().trim() }.getOrDefault("")) }

    val value: String get() = state.value

    val isSet get() = value.isNotEmpty()

    /** Keeps [text], trimmed; blank forgets the token. */
    fun set(text: String) {
        val trimmed = text.trim()
        state.value = trimmed
        if (trimmed.isEmpty()) file.delete() else file.writeText(trimmed)
    }
}
