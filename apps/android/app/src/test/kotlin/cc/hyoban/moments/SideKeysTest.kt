package cc.hyoban.moments

import cc.hyoban.moments.sidekey.SideKeyPhase
import cc.hyoban.moments.sidekey.SideKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class SideKeysTest {
    /** The system connects the service as the process starts, before the plugins have. */
    @Test
    fun theServiceMayConnectBeforeTheSideKeyIsInitialized() {
        SideKeys.accessibilityChanged(true)
        SideKeys.refresh()
        SideKeys.accessibilityChanged(false)
        assertEquals(SideKeyPhase.OFF, SideKeys.state.value.phase)
    }
}
