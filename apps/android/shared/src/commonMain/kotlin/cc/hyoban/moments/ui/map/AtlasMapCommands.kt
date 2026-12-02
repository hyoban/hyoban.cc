package cc.hyoban.moments.ui.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * What the atlas is asked to do, each ask once: find where the device is, turn back to north,
 * sweep the fog in or out as it is turned. The map counts the asks it has handled.
 */
@Stable
class AtlasMapCommands {
    var locateAsks by mutableIntStateOf(0)
        private set
    var northAsks by mutableIntStateOf(0)
        private set
    var fogSweeps by mutableIntStateOf(0)
        private set

    fun locate() {
        locateAsks++
    }

    fun turnNorth() {
        northAsks++
    }

    fun sweepFog() {
        fogSweeps++
    }
}
