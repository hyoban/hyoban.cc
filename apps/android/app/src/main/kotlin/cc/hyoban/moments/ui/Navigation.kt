package cc.hyoban.moments.ui

import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.runtime.NavEntry
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.window.DialogProperties
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import java.util.UUID
import kotlin.reflect.KClass

/** A page on a back stack: its route, and an id of its own, as the same route can be on a stack twice. */
@Immutable
class Page(val route: Any, val id: String = UUID.randomUUID().toString()) {
    override fun toString(): String = "Page($route, $id)"
}

/**
 * How a page is drawn: as a page, as a dialog over the page under it, or as a [sheet] over it,
 * which draws its own window.
 */
class PageSpec(val dialog: DialogProperties?, val sheet: Boolean = false, val content: @Composable (Any) -> Unit)

/** The pages the app can show, each by its route's class. */
class PageBuilder {
    @PublishedApi
    internal val specs = mutableMapOf<KClass<*>, PageSpec>()

    /** A page for routes of [T]. */
    inline fun <reified T : Any> screen(noinline content: @Composable (T) -> Unit) {
        @Suppress("UNCHECKED_CAST")
        specs[T::class] = PageSpec(null) { content(it as T) }
    }

    /** A dialog for routes of [T], over the page under it. */
    inline fun <reified T : Any> dialog(properties: DialogProperties, noinline content: @Composable (T) -> Unit) {
        @Suppress("UNCHECKED_CAST")
        specs[T::class] = PageSpec(properties) { content(it as T) }
    }

    /** A sheet for routes of [T], over the page under it; it opens its own window and pops when dismissed. */
    inline fun <reified T : Any> sheet(noinline content: @Composable (T) -> Unit) {
        @Suppress("UNCHECKED_CAST")
        specs[T::class] = PageSpec(null, sheet = true) { content(it as T) }
    }

    fun spec(route: Any): PageSpec? = specs[route::class]
}

/** Draws a [PageBuilder.sheet] route over the pages under it, which stay as they are. */
class SheetSceneStrategy<T : Any> : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        val last = entries.lastOrNull()?.takeIf { it.metadata[SHEET] == true } ?: return null
        val under = entries.dropLast(1)
        return SheetScene(last.contentKey, last, under, under)
    }

    companion object {
        private const val SHEET = "sheet"

        /** The metadata that marks an entry as a sheet. */
        fun sheet(): Map<String, Any> = mapOf(SHEET to true)
    }
}

private class SheetScene<T : Any>(
    override val key: Any,
    private val entry: NavEntry<T>,
    override val previousEntries: List<NavEntry<T>>,
    override val overlaidEntries: List<NavEntry<T>>,
) : OverlayScene<T> {
    override val entries: List<NavEntry<T>> = listOf(entry)
    override val content: @Composable () -> Unit = { entry.Content() }
}

/**
 * The app's back stacks, one for each tab by its first page's class, and the tab shown. Each keeps
 * its pages while another tab is shown, as a tab's pages are left.
 */
@Stable
class AppNav internal constructor(stacks: Map<KClass<*>, List<Page>>, tab: KClass<*>) {
    val stacks = mutableStateMapOf<KClass<*>, SnapshotStateList<Page>>().apply {
        stacks.forEach { (key, pages) -> put(key, pages.toMutableStateList()) }
    }

    /** The tab shown, by its first page's class. */
    var tab by mutableStateOf(tab)
        private set

    /** The pages of the tab shown, its own page first. */
    val stack: SnapshotStateList<Page> get() = stacks.getValue(tab)

    val top: Page get() = stack.last()

    /** The page under the one shown, if there is one. */
    val previous: Page? get() = stack.getOrNull(stack.lastIndex - 1)

    /** The pages in sight now, as navigation draws them, a page and the one it leaves while they change. */
    val visible = mutableStateListOf<Page>()

    /** Whether [page] is the first of its stack: a tab's own page, a menu page's when it is that. */
    fun isRoot(page: Page): Boolean = stacks.values.any { it.firstOrNull() === page }

    fun navigate(route: Any) {
        stack += Page(route)
    }

    /** Back to the page under the one shown; false with none under it. */
    fun pop(): Boolean {
        if (stack.size < 2) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /**
     * Back to the last page of [type], or past it too, [inclusive]; false when there is none, or
     * it is the tab's own page and would go too.
     */
    fun popTo(type: KClass<*>, inclusive: Boolean): Boolean {
        val index = stack.indexOfLast { type.isInstance(it.route) }
        val keep = if (inclusive) index else index + 1
        if (index < 0 || keep < 1) return false
        while (stack.size > keep) stack.removeAt(stack.lastIndex)
        return true
    }

    /** Shows the tab of [route]: its pages as they were left, or [route] alone the first time. */
    fun select(route: Any) {
        val key = route::class
        if (stacks[key] == null) stacks[key] = mutableStateListOf(Page(route))
        tab = key
    }

    companion object {
        /** A tab of [pages], the first its own page. */
        fun of(pages: List<Any>): AppNav {
            val first = pages.first()
            return AppNav(mapOf(first::class to pages.map { Page(it) }), first::class)
        }

        /** Kept across the activity being made again, by each route's class and its fields. */
        val Saver: Saver<AppNav, Any> = Saver(
            save = { nav ->
                arrayListOf<String>().apply {
                    add(nav.tab.java.name)
                    nav.stacks.forEach { (key, pages) ->
                        add(STACK)
                        add(key.java.name)
                        pages.forEach { page ->
                            add(page.id)
                            add(page.route::class.java.name)
                            add(encode(page.route))
                        }
                    }
                }
            },
            restore = { saved ->
                @Suppress("UNCHECKED_CAST")
                val items = saved as List<String>
                val stacks = linkedMapOf<KClass<*>, MutableList<Page>>()
                var current: MutableList<Page>? = null
                var i = 1
                while (i < items.size) {
                    if (items[i] == STACK) {
                        current = mutableListOf<Page>().also { stacks[Class.forName(items[i + 1]).kotlin] = it }
                        i += 2
                    } else {
                        current!!.add(Page(decode(items[i + 1], items[i + 2]), items[i]))
                        i += 3
                    }
                }
                AppNav(stacks, Class.forName(items[0]).kotlin)
            },
        )

        private const val STACK = "\u0000stack"

        @OptIn(InternalSerializationApi::class)
        @Suppress("UNCHECKED_CAST")
        private fun encode(route: Any): String = Json.encodeToString(route::class.serializer() as KSerializer<Any>, route)

        @OptIn(InternalSerializationApi::class)
        private fun decode(type: String, value: String): Any = Json.decodeFromString(Class.forName(type).kotlin.serializer(), value)
    }
}

private fun <T> List<T>.toMutableStateList(): SnapshotStateList<T> = mutableStateListOf<T>().also { it.addAll(this) }
