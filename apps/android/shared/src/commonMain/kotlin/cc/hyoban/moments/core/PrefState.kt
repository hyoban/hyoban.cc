package cc.hyoban.moments.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * A setting kept in [prefs] under [key], read as Compose state so what draws it draws again when
 * it changes; setting it keeps it with [write].
 */
class PrefState<T>(
    private val prefs: Prefs,
    private val key: String,
    initial: T,
    private val write: PrefsEditor.(String, T) -> Unit,
) : ReadWriteProperty<Any?, T> {
    private var value by mutableStateOf(initial)

    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
        prefs.edit { write(key, value) }
    }
}

fun Prefs.boolean(key: String, default: Boolean) = PrefState(this, key, getBoolean(key, default)) { k, v -> putBoolean(k, v) }

/** A text setting; one never kept reads as [default]. */
fun Prefs.string(key: String, default: String = "") = PrefState(this, key, getString(key, null) ?: default) { k, v -> putString(k, v) }

fun Prefs.stringSet(key: String) = PrefState(this, key, getStringSet(key, null).orEmpty().toSet()) { k, v -> putStringSet(k, v) }
