package cc.hyoban.moments.plugins

import android.content.Context
import androidx.compose.ui.graphics.vector.ImageVector
import cc.hyoban.moments.res.*
import org.jetbrains.compose.resources.StringResource

/**
 * One thing a plugin needs of the phone: Android permissions the app asks for, or a setting only the
 * system's own page gives (an accessibility service, the battery's limits, installing apps, Shizuku).
 * Its plugin adds it to [PhonePoints.needs]; the plugin's pages list what of it is missing and ask
 * for it from here, in the order it was added.
 */
class PhoneNeed(
    /** Its row's test tag, where it has one. */
    val key: String,
    val icon: ImageVector,
    /** The words that name it. */
    val title: StringResource,
    /** Why it is needed, said while it isn't given. */
    val why: StringResource? = null,
    /** What its row says once given, where it stays shown. */
    val allowed: StringResource? = null,
    /** Whether its plugin's list of needs shows it; false for one asked only as its feature starts. */
    val listed: Boolean = true,
    private val asked: () -> List<String> = { emptyList() },
    private val needed: (Context) -> Boolean = { true },
    private val check: (Context) -> Boolean,
    private val opens: (Context) -> Unit,
) {
    /** The Android permissions asked for it in the app, on this phone's Android; none for a system setting. */
    val permissions: Array<String> get() = asked().toTypedArray()

    /** Whether the phone needs it now, as it is set up (the background location only for precise location). */
    fun applies(context: Context): Boolean = needed(context)

    fun given(context: Context): Boolean = check(context)

    /** Needed now and not given. */
    fun missing(context: Context): Boolean = applies(context) && !given(context)

    /** The system's page where it is given. */
    fun open(context: Context) = opens(context)
}
