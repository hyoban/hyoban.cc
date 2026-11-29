package cc.hyoban.moments.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ui.ledger.BillDraft
import cc.hyoban.moments.ui.ledger.QuickBillSheet
import cc.hyoban.moments.ui.ledger.QuickBillState
import cc.hyoban.moments.ui.theme.MomentsTheme

/**
 * 21 浮窗记一笔 in a window of the accessibility service's own, over whatever is in front: the
 * payment app stays under it, and nothing of this app opens unless 更多 is tapped. One at a time.
 */
internal class QuickBillOverlay(private val service: AccessibilityService) {
    private var host: Host? = null

    val shown: Boolean get() = host != null

    /** Raises the sheet for [state]; [onClosed] hears it go, however it went. */
    fun show(container: AppContainer, state: QuickBillState, onMore: (BillDraft) -> Unit, onClosed: () -> Unit) {
        close()
        val manager = service.getSystemService(WindowManager::class.java)
        val owner = OverlayOwner()
        val frame = BackFrame(service) { close() }
        val compose = ComposeView(service).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                MomentsTheme {
                    QuickBillSheet(container, state, onMore = { draft -> close(); onMore(draft) }, onClose = ::close)
                }
            }
        }
        frame.addView(compose)
        frame.setViewTreeLifecycleOwner(owner)
        frame.setViewTreeSavedStateRegistryOwner(owner)
        frame.setViewTreeViewModelStoreOwner(owner)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Focusable, for the keyboard to type into its fields.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Under the system bars, the sheet keeping clear of them by their insets.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
        }
        owner.start()
        manager.addView(frame, params)
        host = Host(frame, owner, onClosed)
    }

    /** Takes the sheet down, keeping nothing. */
    fun close() {
        val current = host ?: return
        host = null
        runCatching { service.getSystemService(WindowManager::class.java).removeView(current.frame) }
        current.owner.stop()
        current.onClosed()
    }

    private class Host(val frame: FrameLayout, val owner: OverlayOwner, val onClosed: () -> Unit)

    /** The window's root, taking back as closing the sheet. */
    private class BackFrame(context: Context, private val onBack: () -> Unit) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    /** What Compose needs of an owner outside an activity: a lifecycle, saved state and view models, for as long as the window is up. */
    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        override val viewModelStore = ViewModelStore()

        fun start() {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
            viewModelStore.clear()
        }
    }
}
