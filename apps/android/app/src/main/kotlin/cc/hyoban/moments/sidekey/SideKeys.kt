package cc.hyoban.moments.sidekey

import cc.hyoban.moments.container
import cc.hyoban.moments.core.rethrowIfCancellation
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.res.*
import cc.hyoban.moments.BuildConfig
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import cc.hyoban.moments.accessibility.ShareAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import cc.hyoban.moments.PhoneContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import android.os.Build
import cc.hyoban.moments.plugins.PhonePlugins
import kotlinx.coroutines.CancellationException

/**
 * Where a press can be: `app:<package>` while that app is in front. A gesture missing from
 * [actions] follows the default.
 */
internal data class SideKeyScene(
    val id: String,
    val name: String = "",
    val actions: Map<String, String> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
)

internal data class SideKeyConfig(
    val enabled: Boolean = false,
    val actions: Map<String, String> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val doubleMs: Int = 300,
    val longMs: Int = 600,
    val scenes: List<SideKeyScene> = emptyList(),
) {
    /** The app in front's scene, then the defaults: the scene a press is in, if any, and its action. */
    fun resolve(gesture: String, foreground: String?): Pair<SideKeyScene?, String> {
        val scene = scenes.firstOrNull { gesture in it.actions && it.id == "app:$foreground" }
        return scene to (scene?.actions?.get(gesture) ?: actions[gesture] ?: "none")
    }

    /** Whether any scene changes a gesture, so a press needs to look at what is in front. */
    fun needsFront(gesture: String) = scenes.any { gesture in it.actions }
}

internal enum class SideKeyPhase(val label: StringResource) {
    OFF(Res.string.side_key_off), CONNECTING(Res.string.side_key_connecting),
    RUNNING(Res.string.side_key_running), NEEDS_ACCESSIBILITY(Res.string.side_key_needs_accessibility),
    NEEDS_SHIZUKU(Res.string.side_key_needs_shizuku), NEEDS_PERMISSION(Res.string.side_key_needs_permission),
    ERROR(Res.string.side_key_error),
}

internal data class SideKeyState(
    val phase: SideKeyPhase = SideKeyPhase.OFF,
    val lastGesture: String? = null,
    val lastTime: Long? = null,
    val lastScene: String? = null,
    val lastAction: String? = null,
    val lastLabel: String = "",
    val message: String? = null,
    val restorePending: Boolean = false,
)

/** A single listener hosted by the accessibility service; preferences stay on this phone. */
internal object SideKeys {
    /**
     * The one phone the side key is for, the OPPO Find X10 Pro Max (model PMX110), whose key
     * advertises `BTN_TRIGGER_HAPPY32`: on any other, 我 shows no 侧键 row.
     */
    val supported: Boolean = Build.MANUFACTURER.equals("OPPO", ignoreCase = true) && Build.MODEL == "PMX110"

    val gestures = listOf("single", "double", "long")
    private const val ORIGINAL = "original"
    /** The application context, never an activity's or a service's. */
    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    /** A child of the app container's scope, set by [initialize] before anything is launched. */
    private lateinit var scope: CoroutineScope
    private val mutex = Mutex()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val configState = MutableStateFlow(SideKeyConfig())
    val config = configState.asStateFlow()
    private val runtime = MutableStateFlow(SideKeyState())
    val state = runtime.asStateFlow()
    @Volatile private var accessible = false
    /**
     * Set once [initialize] has what the rest needs. It runs off the main thread after the first
     * frame, while the system connects the accessibility service as soon as the process starts.
     */
    @Volatile private var ready = false
    private var remote: IKeyBridge? = null
    private var connection: ServiceConnection? = null
    private var generation = 0
    private var failed = false
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, KeyBridge::class.java.name))
            .daemon(false).processNameSuffix("sidekey").tag("side-key").version(1)
    }
    private val detector = GestureDetector(::execute)
    private val torch by lazy { SideKeyTorch(app) }
    private val tick = Runnable {
        detector.tick(SystemClock.uptimeMillis())
        scheduleTick()
    }
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != ORIGINAL) scope.launch {
            configState.value = readConfig()
            detector.doubleMs = configState.value.doubleMs.toLong()
            detector.longMs = configState.value.longMs.toLong()
            reconcile()
        }
    }

    fun initialize(base: Context, container: PhoneContainer) {
        if (!supported || ::app.isInitialized) return
        app = base.applicationContext
        scope = CoroutineScope(container.scope.coroutineContext + SupervisorJob(container.scope.coroutineContext.job))
        prefs = app.getSharedPreferences("side-key", Context.MODE_PRIVATE)
        // The scene once kept for WeChat's and Alipay's paid pages, gone now that 记账 reads any app.
        prefs.all.keys.filter { it.startsWith("payment/") }.takeIf { it.isNotEmpty() }?.let { stale ->
            prefs.edit().apply { stale.forEach(::remove) }.apply()
        }
        configState.value = readConfig()
        detector.doubleMs = configState.value.doubleMs.toLong()
        detector.longMs = configState.value.longMs.toLong()
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
        ready = true
        Shizuku.addBinderReceivedListenerSticky { scope.launch { reconcile() } }
        Shizuku.addBinderDeadListener { scope.launch { reconcile() } }
        scope.launch { reconcile() }
    }

    private fun readConfig() = SideKeyConfig(
        prefs.getBoolean("enabled", false),
        gestures.associateWith { prefs.getString(it, "none") ?: "none" },
        gestures.associateWith { prefs.getString("${it}Label", "") ?: "" },
        prefs.getInt("doubleMs", 300).coerceIn(150, 600),
        prefs.getInt("longMs", 600).coerceIn(400, 2000),
        appScenes().sortedBy { prefs.getString("$it/name", "").orEmpty().lowercase() }.map { id ->
            val set = gestures.filter { prefs.contains("$id/$it") }
            SideKeyScene(id, prefs.getString("$id/name", "").orEmpty(),
                set.associateWith { prefs.getString("$id/$it", "none") ?: "none" },
                set.associateWith { prefs.getString("$id/${it}Label", "") ?: "" })
        },
    )

    private fun appScenes(): Set<String> = prefs.getStringSet("scenes", emptySet()).orEmpty().toSet()

    /** Nothing before [initialize] is done, which ends by reconciling itself. */
    fun refresh() { if (ready) scope.launch { reconcile() } }

    fun accessibilityChanged(connected: Boolean) {
        accessible = connected
        refresh()
    }

    fun setEnabled(enabled: Boolean) {
        failed = false
        runtime.value = runtime.value.copy(message = null)
        prefs.edit().putBoolean("enabled", enabled).apply()
        scope.launch { configState.value = readConfig(); reconcile() }
    }

    fun setAction(gesture: String, action: String, label: String = "") {
        require(gesture in gestures && SideKeyActions.valid(action))
        prefs.edit().putString(gesture, action).putString("${gesture}Label", label).apply()
    }

    /** A scene's action for a gesture, or with a null [action], the default's again. */
    fun setSceneAction(scene: String, gesture: String, action: String?, label: String = "") {
        require(gesture in gestures && scene in appScenes() && (action == null || SideKeyActions.valid(action)))
        prefs.edit().apply {
            if (action == null) remove("$scene/$gesture").remove("$scene/${gesture}Label")
            else putString("$scene/$gesture", action).putString("$scene/${gesture}Label", label)
        }.apply()
        configState.value = readConfig()
    }

    /** A scene for an app, every gesture following the default until one is chosen. */
    fun addAppScene(packageName: String, name: String): String {
        require(SideKeyActions.valid("app:$packageName"))
        val id = "app:$packageName"
        prefs.edit().putStringSet("scenes", appScenes() + id).putString("$id/name", name).apply()
        configState.value = readConfig()
        return id
    }

    fun removeAppScene(id: String) {
        prefs.edit().putStringSet("scenes", appScenes() - id).remove("$id/name").apply {
            gestures.forEach { remove("$id/$it").remove("$id/${it}Label") }
        }.apply()
        configState.value = readConfig()
    }

    fun setTiming(doubleMs: Int, longMs: Int) {
        require(doubleMs in 150..600 && longMs in 400..2000)
        resetGesture()
        prefs.edit().putInt("doubleMs", doubleMs).putInt("longMs", longMs).apply()
    }

    private fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) { false }

    private fun shouldRun() = configState.value.enabled && accessible && shizukuReady()

    private fun desiredPhase(): SideKeyPhase = when {
        !configState.value.enabled -> if (failed) SideKeyPhase.ERROR else SideKeyPhase.OFF
        !accessible -> SideKeyPhase.NEEDS_ACCESSIBILITY
        !Shizuku.pingBinder() -> SideKeyPhase.NEEDS_SHIZUKU
        !shizukuReady() -> SideKeyPhase.NEEDS_PERMISSION
        else -> SideKeyPhase.CONNECTING
    }

    private fun showPhase(phase: SideKeyPhase) {
        runtime.value = runtime.value.copy(phase = phase, restorePending = prefs.contains(ORIGINAL) && phase != SideKeyPhase.RUNNING)
    }

    /** Serialize setup and restoration so a quick disable cannot leave a reader running. */
    private suspend fun reconcile() = mutex.withLock {
        if (!shouldRun()) {
            disconnect()
            showPhase(desiredPhase())
            if (prefs.contains(ORIGINAL) && shizukuReady()) bind()
        } else if (connection == null) {
            showPhase(SideKeyPhase.CONNECTING)
            bind()
        }
    }

    private fun bind() {
        val token = ++generation
        val candidate = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                scope.launch {
                    mutex.withLock {
                        if (token != generation) return@withLock
                        val bridge = IKeyBridge.Stub.asInterface(binder)
                        remote = bridge
                        try {
                            withContext(Dispatchers.IO) {
                                if (shouldRun()) {
                                    if (!prefs.contains(ORIGINAL)) {
                                        val original = bridge.getSystemAction()
                                        check(prefs.edit().putString(ORIGINAL, original).commit())
                                    }
                                    bridge.setSystemAction("nothing")
                                    bridge.start(object : IKeyCallback.Stub() {
                                        override fun event(down: Boolean, time: Long) {
                                            scope.launch {
                                                if (token == generation && shouldRun()) {
                                                    detector.event(down, time)
                                                    scheduleTick()
                                                }
                                            }
                                        }
                                        override fun status(code: Int) {
                                            scope.launch {
                                                if (token == generation) {
                                                    if (code == 0) showPhase(SideKeyPhase.RUNNING) else fail()
                                                }
                                            }
                                        }
                                    })
                                }
                            }
                            if (!shouldRun()) {
                                disconnect()
                                showPhase(desiredPhase())
                            }
                        } catch (e: Exception) {
                            e.rethrowIfCancellation()
                            fail()
                            disconnect()
                            showPhase(SideKeyPhase.ERROR)
                        }
                    }
                }
            }
            override fun onServiceDisconnected(name: ComponentName) {
                scope.launch {
                    mutex.withLock {
                        if (token != generation) return@withLock
                        remote = null
                        connection = null
                        generation++
                        resetGesture()
                        if (shizukuReady()) fail()
                        showPhase(desiredPhase())
                    }
                }
            }
        }
        connection = candidate
        try { Shizuku.bindUserService(args, candidate) }
        catch (_: Exception) { connection = null; fail(); showPhase(SideKeyPhase.ERROR) }
    }

    private fun scheduleTick() {
        handler.removeCallbacks(tick)
        val next = detector.nextDeadline()
        if (next != Long.MAX_VALUE) handler.postAtTime(tick, next)
    }

    private fun resetGesture() { handler.removeCallbacks(tick); detector.reset() }

    private suspend fun disconnect() {
        resetGesture()
        generation++
        val oldConnection = connection
        val bridge = remote
        connection = null
        remote = null
        try {
            withContext(Dispatchers.IO) {
                bridge?.stop()
                val original = prefs.getString(ORIGINAL, null)
                if (bridge != null && original != null) {
                    bridge.setSystemAction(original)
                    check(prefs.edit().remove(ORIGINAL).commit())
                }
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            runtime.value = runtime.value.copy(message = textOf(Res.string.side_key_restore_pending))
        } finally {
            if (oldConnection != null) runCatching { Shizuku.unbindUserService(args, oldConnection, true) }
        }
    }

    private fun fail() {
        failed = true
        runtime.value = runtime.value.copy(message = textOf(Res.string.side_key_error))
        prefs.edit().putBoolean("enabled", false).apply()
        scope.launch { configState.value = readConfig(); reconcile() }
    }

    private fun report(message: String, toast: Boolean = false) {
        runtime.value = runtime.value.copy(message = message)
        if (toast) Toast.makeText(app, message, Toast.LENGTH_LONG).show()
    }

    private fun execute(gesture: String) {
        val config = configState.value
        val front = if (config.needsFront(gesture)) {
            ShareAccessibilityService.sideKeyFront()
        } else null
        val (scene, action) = config.resolve(gesture, front?.packageName)
        val label = (scene?.labels ?: config.labels)[gesture].orEmpty()
        runtime.value = runtime.value.copy(lastGesture = gesture, lastTime = System.currentTimeMillis(), lastScene = scene?.id,
            lastAction = action, lastLabel = label, message = null)
        try {
            when {
                action == "none" -> Unit
                action == "device:torch" -> scope.launch {
                    try {
                        val enabled = torch.toggle()
                        report(textOf(if (enabled) Res.string.side_key_torch_on else Res.string.side_key_torch_off))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        report(textOf(Res.string.side_key_torch_unavailable), true)
                    }
                }
                PhonePlugins.sideKeyOwner(action) != null -> {
                    // A module's own, bound still while it is off, so it is there again when it is turned back on.
                    val owner = PhonePlugins.sideKeyOwner(action)!!
                    val settings = app.container.settings
                    val (message, toast) = owner.item.run(action, owner.shownWith(settings::isOn))
                    report(message, toast)
                }
                action.startsWith("media:") -> {
                    val bridge = checkNotNull(remote)
                    scope.launch {
                        try { withContext(Dispatchers.IO) { bridge.media(action.substringAfter(':').toInt()) } }
                        catch (_: Exception) { report(textOf(Res.string.side_key_action_failed), true) }
                    }
                }
                action.startsWith("nav:") -> check(ShareAccessibilityService.sideKeyNavigation(action.substringAfter(':').toInt()))
                action.startsWith("app:") -> {
                    val intent = app.packageManager.getLaunchIntentForPackage(action.substringAfter(':'))
                    check(intent != null && ShareAccessibilityService.sideKeyOpen(intent))
                }
                action.startsWith("uri:") && SideKeyActions.validLink(action.substringAfter(':')) ->
                    check(ShareAccessibilityService.sideKeyOpen(Intent(Intent.ACTION_VIEW, Uri.parse(action.substringAfter(':')))))
                else -> report(textOf(Res.string.side_key_action_failed), true)
            }
        } catch (_: Exception) { report(textOf(Res.string.side_key_action_failed), true) }
    }
}
