package cc.hyoban.moments.accessibility

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import cc.hyoban.moments.MomentsApplication
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*

/**
 * 控制中心的「AI 记账」: the side key's 记账 for any phone. A tap closes the shade (through
 * [ShadeCloser], as some systems close it for nothing else), then reads the page left in front, as a
 * press of the side key would; locked, it asks to unlock first.
 */
class QuickBillTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::capture) else capture()
    }

    private fun capture() {
        val settings = (applicationContext as MomentsApplication).container.settings
        if (!settings.isOn(Module.LEDGER)) return toast(textOf(Res.string.side_key_ledger_off))
        if (!ShareAccessibilityService.connected.value) return toast(textOf(PaymentCapture.DISCONNECTED.message))
        val closer = Intent(this, ShadeCloser::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, closer, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(closer)
        }
        ShareAccessibilityService.captureFromShade()?.let { toast(textOf(it.message)) }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
