package cc.hyoban.moments.sidekey

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import cc.hyoban.moments.accessibility.ShareAccessibilityService
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import rikka.shizuku.Shizuku
import android.content.pm.PackageManager
import cc.hyoban.moments.plugins.PhoneNeed

/** What 侧键 needs: its accessibility service and Shizuku, with its permission. */
object SideKeyNeeds {
    val accessibility = PhoneNeed(
        "sidekey_accessibility", AppIcons.Accessibility, Res.string.side_key_service, Res.string.side_key_service_off, Res.string.side_key_service_on,
        check = { ShareAccessibilityService.connected.value },
        opens = { it.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
    )
    val shizuku = PhoneNeed(
        "sidekey_shizuku", AppIcons.Key, Res.string.side_key_shizuku,
        check = {
            runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        },
        opens = { context ->
            val intent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (intent != null) context.startActivity(intent)
            else Toast.makeText(context, textOf(Res.string.side_key_shizuku_missing), Toast.LENGTH_LONG).show()
        },
    )

    val all = listOf(accessibility, shizuku)
}
