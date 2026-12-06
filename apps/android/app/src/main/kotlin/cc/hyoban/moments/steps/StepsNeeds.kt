package cc.hyoban.moments.steps

import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.plugins.PhoneNeed

/** What 步数 needs: Health Connect letting the steps be read, asked for on its page by Health Connect's own prompt. */
object StepsNeeds {
    val read = PhoneNeed(
        "steps_need_read", AppIcons.Walk, Res.string.steps_need_read, Res.string.steps_need_read_note, Res.string.steps_allowed,
        check = { HealthSteps.allowed(it) },
        opens = { HealthSteps.open(it) },
    )

    val all = listOf(read)
}
