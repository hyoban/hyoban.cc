package cc.hyoban.moments.sidekey

import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.res.*
import cc.hyoban.moments.plugins.PhonePoints
import cc.hyoban.moments.plugins.Plugins


internal object SideKeyActions {
    /** Every action, the modules' own after 无 whether they are on or off, so a gesture bound to one keeps it. */
    val choices: Map<String, StringResource> get() = linkedMapOf(
        "none" to Res.string.side_key_none,
    ) + Plugins.registry.all(PhonePoints.sideKeys).flatMap { it.actions.entries.map { (key, label) -> key to label } } + linkedMapOf(
        "device:torch" to Res.string.side_key_torch,
        "app" to Res.string.side_key_app,
        "uri" to Res.string.side_key_link,
        "media:85" to Res.string.side_key_play_pause,
        "media:87" to Res.string.side_key_next,
        "media:88" to Res.string.side_key_previous,
        "media:24" to Res.string.side_key_volume_up,
        "media:25" to Res.string.side_key_volume_down,
        "nav:1" to Res.string.side_key_back,
        "nav:2" to Res.string.side_key_home,
        "nav:3" to Res.string.side_key_recents,
        "nav:4" to Res.string.side_key_notifications,
        "nav:5" to Res.string.side_key_quick_settings,
        "nav:8" to Res.string.side_key_lock,
    )

    fun valid(action: String): Boolean = when {
        action == "app" || action == "uri" -> false
        action in choices -> true
        action.startsWith("app:") -> Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+").matches(action.substringAfter(':'))
        action.startsWith("uri:") -> validLink(action.substringAfter(':'))
        else -> false
    }

    fun validLink(link: String): Boolean {
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):.+$", RegexOption.DOT_MATCHES_ALL)
            .find(link)?.groupValues?.get(1)?.lowercase() ?: return false
        return scheme !in setOf("file", "intent", "javascript", "content") && !link.any { it.isISOControl() }
    }

    fun gestureLabel(gesture: String): StringResource = when (gesture) {
        "single" -> Res.string.side_key_single
        "double" -> Res.string.side_key_double
        else -> Res.string.side_key_long
    }
}
