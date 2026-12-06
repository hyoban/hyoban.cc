package cc.hyoban.moments.update

import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.plugins.PhoneNeed

/** Installing the app's updates, which only the system's settings allow. */
object UpdateNeeds {
    val install = PhoneNeed(
        "update_install", AppIcons.Download, Res.string.permission_install_title, Res.string.permission_install_body,
        check = { it.packageManager.canRequestPackageInstalls() },
        opens = { it.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${it.packageName}".toUri())) },
    )

    val all = listOf(install)
}
