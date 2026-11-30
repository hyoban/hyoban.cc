package cc.hyoban.moments.footprints

import kotlinx.serialization.Serializable

@Serializable
data class ConnectionRules(
    val enabled: Boolean = false,
    val wifi: Set<String> = emptySet(),
    /** Stable device addresses, with their last user-visible names. No scanning or pairing. */
    val bluetooth: Map<String, String> = emptyMap(),
) {
    val hasTargets get() = wifi.isNotEmpty() || bluetooth.isNotEmpty()
}

enum class ConnectionKind { WIFI, BLUETOOTH }

data class ConnectionSignal(val kind: ConnectionKind, val id: String, val connected: Boolean) {
    val start get() = if (kind == ConnectionKind.WIFI) !connected else connected
}

/** An automatic start resumes an existing trip; otherwise it enables daily recording. */
fun ConnectionSignal.command(state: RecordingState): String? = when {
    state.recording == start -> null
    !start -> "pause"
    state.requested -> "resume"
    else -> "daily_on"
}

/**
 * Pure transition detector. Compare settled snapshots, not individual radio callbacks:
 * roaming/reconnecting within the debounce window produces no action. Unknown Wi-Fi
 * identity means permission/redaction, never a fabricated disconnection.
 */
class ConnectionTransitions(private val rules: ConnectionRules) {
    private var wifiBefore: Set<String>? = null
    private var wifiNow: Set<String>? = null
    private var wifiResolving = false
    private val bluetoothBefore = mutableMapOf<String, Boolean>()
    private val bluetoothNow = mutableMapOf<String, Boolean>()

    fun wifi(ssids: Set<String>?, seed: Boolean = false) {
        wifiNow = ssids?.intersect(rules.wifi)
        if (seed || ssids == null || wifiBefore == null) wifiBefore = wifiNow
    }

    /** Keep the last settled identity while a new connection's short lookup is in flight. */
    fun resolvingWifi(resolving: Boolean) { wifiResolving = resolving }

    fun bluetooth(address: String, connected: Boolean, seed: Boolean = false): Boolean {
        if (address !in rules.bluetooth) return false
        // A late profile snapshot cannot overwrite a newer ACL event.
        if (seed && address in bluetoothNow) return false
        val changed = bluetoothNow[address] != connected
        bluetoothNow[address] = connected
        if (seed) bluetoothBefore[address] = connected
        return changed && !seed
    }

    /** Restore an actual system-delivered transition when its listener process had to be recreated. */
    fun restoreBluetoothTransition(address: String, previous: Boolean?, connected: Boolean): Boolean {
        if (address !in rules.bluetooth) return false
        bluetoothBefore[address] = previous ?: connected
        bluetoothNow[address] = connected
        return previous != null && previous != connected
    }

    fun bluetoothOff() {
        bluetoothNow.keys.toList().forEach { bluetoothNow[it] = false }
    }

    fun current(signal: ConnectionSignal): Boolean = when (signal.kind) {
        ConnectionKind.WIFI -> !wifiResolving && (wifiNow?.let { if (signal.connected) signal.id in it else it.isEmpty() } ?: false)
        ConnectionKind.BLUETOOTH -> if (signal.connected) bluetoothNow[signal.id] == true
            else bluetoothNow[signal.id] == false && bluetoothNow.values.none { it }
    }

    /** Whether [steady] reflects the connections now: no Wi-Fi identity unknown or still being looked up. */
    val steadyKnown get() = rules.wifi.isEmpty() || (!wifiResolving && wifiNow != null)

    /**
     * What the connections say now, not what changed: a chosen Bluetooth device starts, else a
     * chosen Wi-Fi pauses and being on none of them starts. Nothing chosen and connected
     * without Wi-Fi rules says nothing.
     */
    fun steady(): ConnectionSignal? {
        bluetoothNow.filterValues { it }.keys.minOrNull()?.let { return ConnectionSignal(ConnectionKind.BLUETOOTH, it, true) }
        if (!steadyKnown || rules.wifi.isEmpty()) return null
        val now = wifiNow ?: return null
        return if (now.isNotEmpty()) ConnectionSignal(ConnectionKind.WIFI, now.min(), true)
            else ConnectionSignal(ConnectionKind.WIFI, rules.wifi.min(), false)
    }

    /**
     * A recording a connection started ([startedBy] is the latest command's source) that the
     * connections now say to pause: its pause was missed, e.g. the process was killed while a
     * rejoined Wi-Fi settled, and the restart took that Wi-Fi as its starting point. A recording
     * started by hand is left alone.
     */
    fun missedPause(state: RecordingState, startedBy: String?): ConnectionSignal? {
        if (!state.recording || ConnectionKind.entries.none { it.name.lowercase() == startedBy }) return null
        return steady()?.takeIf { !it.start }
    }

    /** Consume the settled changes and return at most one action, with Bluetooth taking priority. */
    fun settle(state: RecordingState, manual: Boolean = false): ConnectionSignal? {
        val changes = mutableListOf<ConnectionSignal>()
        val before = wifiBefore
        val now = wifiNow
        if (!wifiResolving && before != null && now != null && before.isEmpty() != now.isEmpty()) {
            changes += ConnectionSignal(ConnectionKind.WIFI, (if (now.isEmpty()) before else now).sorted().first(), now.isNotEmpty())
        }
        if (!wifiResolving) wifiBefore = now
        else if (manual) wifiBefore = null // A late identity must not undo a manual choice.
        val previouslyConnected = bluetoothBefore.values.any { it }
        val connected = bluetoothNow.values.any { it }
        if (connected && !previouslyConnected) {
            changes += ConnectionSignal(ConnectionKind.BLUETOOTH, bluetoothNow.filterValues { it }.keys.sorted().first(), true)
        } else if (!connected) {
            val disconnected = bluetoothNow.keys.filter { bluetoothNow[it] == false && bluetoothBefore[it] != false }
            if (disconnected.isNotEmpty()) changes += ConnectionSignal(ConnectionKind.BLUETOOTH, disconnected.sorted().first(), false)
        }
        bluetoothBefore.clear()
        bluetoothBefore.putAll(bluetoothNow)
        if (changes.isEmpty()) return null // Startup snapshots never undo a manual choice.
        // Resolve priority before checking the recorder state. Otherwise the same conflicting
        // connections could alternate between start and pause depending on the current state.
        val chosen = if (connected) {
            ConnectionSignal(ConnectionKind.BLUETOOTH, bluetoothNow.filterValues { it }.keys.sorted().first(), true)
        } else changes.last() // Bluetooth disconnection takes precedence over simultaneous Wi-Fi changes.
        return chosen.takeIf { it.command(state) != null && current(it) }
    }
}
