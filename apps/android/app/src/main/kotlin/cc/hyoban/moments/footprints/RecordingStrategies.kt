package cc.hyoban.moments.footprints

import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executor

/** What a strategy reports back to the recording service: its work runs on the service's event
 *  queue (`post`), and its diagnostics go into the service's run with its generation. */
internal class RecorderEvents(
    val post: (suspend () -> Unit) -> Unit,
    private val record: (String, Array<out Pair<String, Any?>>) -> Unit,
) {
    fun diagnostic(event: String, vararg fields: Pair<String, Any?>) = record(event, fields)
}

internal fun sampleFields(location: Location): Array<Pair<String, Any?>> = arrayOf(
    "fix_time_ms" to location.time, "provider" to location.provider,
    "age_ms" to (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000,
    "fix_elapsed_ms" to location.elapsedRealtimeNanos / 1_000_000,
    "accuracy_m" to location.accuracy.takeIf { location.hasAccuracy() },
    "speed_mps" to location.speed.takeIf { location.hasSpeed() },
    "speed_accuracy_mps" to location.speedAccuracyMetersPerSecond.takeIf { location.hasSpeedAccuracy() },
)

/** A low-power network position while resting without a fix; one that shows a move wakes the
 *  daily policy it was asked for. */
internal class FallbackFix(
    private val manager: LocationManager,
    private val executor: Executor,
    private val events: RecorderEvents,
    private val current: () -> DailyRecordingPolicy?,
    private val wake: suspend (source: String) -> Unit,
) {
    private var cancellation: CancellationSignal? = null
    private var policy: DailyRecordingPolicy? = null

    fun start(policy: DailyRecordingPolicy) {
        if (this.policy === policy || cancellation != null) return
        this.policy = policy
        val available = manager.getProviders(true)
        val provider = listOf(LocationManager.NETWORK_PROVIDER, "fused").firstOrNull { it in available } ?: return
        val signal = CancellationSignal()
        cancellation = signal
        events.diagnostic("fallback_start", "provider" to provider)
        val accept: (Location?) -> Unit = { location ->
            val copy = location?.let(::Location)
            events.post {
                if (cancellation !== signal || current() !== policy) return@post
                cancellation = null
                val age = copy?.let { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos }
                val point = copy?.takeIf { it.hasAccuracy() && age != null && age in 0..30_000_000_000L }
                    ?.let { TrackPoint(it.time, it.latitude, it.longitude, it.accuracy.toDouble()) }
                    ?.takeIf { it.latitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude.isFinite() && it.longitude in -180.0..180.0 }
                val woke = point != null && policy.fallbackFix(point, SystemClock.elapsedRealtime())
                events.diagnostic("fallback_result", "available" to (point != null), "woke" to woke,
                    "accuracy_m" to point?.accuracy)
                if (woke) wake("network")
            }
        }
        try {
            manager.getCurrentLocation(provider, LocationRequest.Builder(0)
                .setQuality(LocationRequest.QUALITY_LOW_POWER)
                .setDurationMillis(LocationDeliveryPolicy.FALLBACK_DURATION_MS).build(),
                signal, executor, accept)
        } catch (e: SecurityException) {
            cancellation = null
            events.diagnostic("fallback_failed", "exception" to e.javaClass.simpleName, "reason" to "permission_denied")
        } catch (e: Exception) {
            cancellation = null
            events.diagnostic("fallback_failed", "exception" to e.javaClass.simpleName)
        }
    }

    fun stop() {
        cancellation?.cancel()
        cancellation = null
        policy = null
    }
}

/** After a long pause GPS takes most of a minute to its first fix, a walk of a street or more
 *  (leaving a chosen Wi-Fi, say). A network position in that time, accurate enough for the
 *  line, starts it nearer to where recording began. It is stored only, never given to the
 *  policy, whose anchor should be a satellite fix. */
internal class DepartureFix(
    private val manager: LocationManager,
    private val executor: Executor,
    private val events: RecorderEvents,
    private val current: () -> DailyRecordingPolicy?,
    /** The point if it is usable, else null after recording why not. */
    private val usable: (Location) -> TrackPoint?,
    /** Stores the point unless GPS has already delivered, returning the store's decision. */
    private val keep: suspend (TrackPoint) -> FixDecision?,
) {
    private var cancellation: CancellationSignal? = null

    fun start(policy: DailyRecordingPolicy) {
        if (cancellation != null) return
        if (LocationManager.NETWORK_PROVIDER !in manager.getProviders(true)) return
        val signal = CancellationSignal()
        cancellation = signal
        val accept: (Location?) -> Unit = { location ->
            val copy = location?.let(::Location)
            events.post {
                if (cancellation !== signal || current() !== policy) return@post
                cancellation = null
                val point = copy?.let(usable)
                val stored = point?.let { keep(it) }
                events.diagnostic("departure_fix", "available" to (point != null), "decision" to stored?.name,
                    "accuracy_m" to point?.accuracy)
            }
        }
        try {
            manager.getCurrentLocation(LocationManager.NETWORK_PROVIDER, LocationRequest.Builder(0)
                .setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                .setDurationMillis(LocationDeliveryPolicy.FALLBACK_DURATION_MS).build(),
                signal, executor, accept)
        } catch (e: Exception) {
            cancellation = null
            events.diagnostic("departure_fix_failed", "exception" to e.javaClass.simpleName)
        }
    }

    fun stop() {
        cancellation?.cancel()
        cancellation = null
    }
}

/** The one-shot significant-motion sensor, armed while resting: the wake-up path out of deep sleep. */
internal class MotionWake(
    private val sensors: SensorManager?,
    private val events: RecorderEvents,
    private val moved: suspend () -> Unit,
) {
    private var listener: TriggerEventListener? = null

    fun arm() {
        if (listener != null) return
        val sensors = sensors
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sensors == null || sensor == null) {
            events.diagnostic("motion_sensor", "available" to false)
            return
        }
        val trigger = object : TriggerEventListener() {
            override fun onTrigger(event: TriggerEvent?) {
                val source = this
                events.post {
                    if (listener !== source) return@post
                    events.diagnostic("wake", "source" to "significant_motion")
                    listener = null // One-shot sensor is automatically disarmed by Android.
                    moved()
                }
            }
        }
        val armed = runCatching { sensors.requestTriggerSensor(trigger, sensor) }.getOrDefault(false)
        if (armed) listener = trigger
        events.diagnostic("motion_sensor", "available" to true, "armed" to armed, "wake_up" to sensor.isWakeUpSensor)
    }

    fun stop() {
        listener?.let { sensors?.cancelTriggerSensor(it, null) }
        listener = null
    }
}

/** Other apps' locations while resting; one far enough from the stay wakes the daily policy. */
internal class PassiveFixes(
    private val manager: LocationManager,
    private val events: RecorderEvents,
    private val current: () -> DailyRecordingPolicy?,
    /** The point if it is usable, else null after recording why not. */
    private val usable: (Location) -> TrackPoint?,
    private val wake: suspend (source: String) -> Unit,
    /** Stores the point in the current segment, returning the store's decision. */
    private val keep: suspend (TrackPoint) -> FixDecision,
) {
    private var listener: LocationListener? = null

    fun start() {
        if (listener != null) return
        val updates = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val source = this
                val copy = Location(location)
                events.post {
                    if (listener !== source) return@post
                    val point = usable(copy) ?: return@post
                    val woke = current()?.passiveFix(point, SystemClock.elapsedRealtime()) == true
                    events.diagnostic("passive_fix", "woke" to woke, *sampleFields(copy))
                    if (woke) {
                        events.diagnostic("wake", "source" to "passive_displacement")
                        Log.i("Footprints", "Passive displacement woke daily recording")
                        wake("passive_displacement")
                        // The fix that showed the move is a real one: keep it as the new segment's
                        // first sample, so the route starts nearer to where it left the stay.
                        val stored = keep(point)
                        events.diagnostic("passive_wake_stored", "decision" to stored.name)
                    }
                }
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Legacy LocationListener callback")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        try {
            // Opportunistic observations only: this provider does not turn on GPS or scan Wi-Fi.
            manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 30_000L, 0f, updates, Looper.getMainLooper())
            listener = updates
            events.diagnostic("passive_listener", "enabled" to true)
        } catch (e: IllegalArgumentException) { // Some devices do not provide passive locations.
            events.diagnostic("passive_listener", "enabled" to false, "exception" to e.javaClass.simpleName)
        } catch (e: SecurityException) { // Motion sensing and timed probes remain available.
            events.diagnostic("passive_listener", "enabled" to false, "exception" to e.javaClass.simpleName)
        }
    }

    fun stop() {
        if (listener != null) events.diagnostic("passive_listener", "enabled" to false)
        listener?.let { manager.removeUpdates(it) }
        listener = null
    }
}
