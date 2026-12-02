package cc.hyoban.moments

import cc.hyoban.moments.sidekey.SideKeyActions
import cc.hyoban.moments.sidekey.SideKeyConfig
import cc.hyoban.moments.sidekey.SideKeyScene
import org.junit.Assert.*
import org.junit.Test
import cc.hyoban.moments.plugins.PhonePlugins
import cc.hyoban.moments.plugins.Plugins

class SideKeyActionsTest {
    // The phone's plugins, as the app installs them when it starts.
    init { Plugins.install(PhonePlugins.all) }

    @Test fun acceptsOnlyExecutableActions() {
        listOf("none", "ledger:capture", "device:torch", "media:85", "nav:8", "app:org.example.player", "uri:https://example.invalid/path", "uri:moments://ledger")
            .forEach { assertTrue(it, SideKeyActions.valid(it)) }
        listOf("device:unknown", "app", "uri", "media:999", "nav:999", "app:", "app:org.example;reboot", "unknown:123")
            .forEach { assertFalse(it, SideKeyActions.valid(it)) }
    }

    @Test fun rejectsFileAndExecutableUrisAndControlCharacters() {
        listOf("", "example.invalid", "javascript:alert(1)", "FILE:/sdcard/private", "content://private/data", "intent://launch", "https://example.invalid/\npath")
            .forEach { assertFalse(it, SideKeyActions.validLink(it)) }
        assertTrue(SideKeyActions.validLink("example-app://page/1?q=value"))
    }

    @Test fun theAppInFrontsSceneComesBeforeTheDefaults() {
        val config = SideKeyConfig(
            actions = mapOf("single" to "device:torch", "double" to "none", "long" to "nav:8"),
            scenes = listOf(
                SideKeyScene("app:org.example.shop", "Shop", mapOf("single" to "ledger:capture", "double" to "media:85")),
            ),
        )
        assertEquals(null to "device:torch", config.resolve("single", "org.example.other"))
        assertEquals("ledger:capture", config.resolve("single", "org.example.shop").second)
        assertEquals("media:85", config.resolve("double", "org.example.shop").second)
        // A gesture the scene leaves unset follows the default.
        assertEquals(null to "nav:8", config.resolve("long", "org.example.shop"))
        assertTrue(config.needsFront("double"))
        assertFalse(config.needsFront("long"))
    }
}
