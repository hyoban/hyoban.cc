package cc.hyoban.moments.ui.ledger

import android.content.Intent
import android.provider.Settings
import cc.hyoban.moments.accessibility.ShareAccessibilityService
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.plugins.PhoneNeed

/** What 自动记账 needs: its accessibility service, which reads the page when the side key asks. */
object AutoBillNeeds {
    val service = PhoneNeed(
        "auto_bill_service", AppIcons.Accessibility, Res.string.share_assist_enable_service, Res.string.auto_bill_service_note,
        check = { ShareAccessibilityService.connected.value },
        opens = { it.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
    )

    val all = listOf(service)
}
