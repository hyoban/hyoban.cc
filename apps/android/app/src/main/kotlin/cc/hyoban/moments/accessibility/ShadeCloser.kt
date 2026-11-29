package cc.hyoban.moments.accessibility

import android.app.Activity
import android.os.Bundle

/**
 * Nothing to see: started by 控制中心's 「AI 记账」 only so the system closes the shade, which a
 * tile can't do alone on every phone. In a task of its own, it finishes at once and leaves the app
 * that was under the shade in front, for its page to be read.
 */
class ShadeCloser : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
