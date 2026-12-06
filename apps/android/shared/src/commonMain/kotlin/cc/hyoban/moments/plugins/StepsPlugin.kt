package cc.hyoban.moments.plugins

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.Res
import cc.hyoban.moments.res.steps_day
import cc.hyoban.moments.res.steps_title
import cc.hyoban.moments.steps.STEPS_DATABASE
import cc.hyoban.moments.steps.StepClue
import cc.hyoban.moments.footprints.TravelClues
import cc.hyoban.moments.ui.StepsSettings
import cc.hyoban.moments.ui.design.AppIcons
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.feed.DayRecord
import cc.hyoban.moments.ui.feed.JoinSpan
import cc.hyoban.moments.ui.feed.PageRow
import cc.hyoban.moments.ui.feed.RecordRow
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.feed.JoinBuilder
import cc.hyoban.moments.ui.feed.JoinScope
import cc.hyoban.moments.ui.feed.TimelineJoin
import org.jetbrains.compose.resources.stringResource

/** 步数: how many steps each day had, read on the phone from Health Connect and shown as the day's last line. */
object StepsPlugin : Plugin {
    override val module = Module.STEPS
    val icon = AppIcons.Walk

    override fun Contributions.contribute() {
        add(Points.modules, ModuleCard(Module.STEPS, Res.string.steps_title, icon))
        // The steps stay on the phone, private; they go into its WebDAV backup and nowhere else.
        add(Points.kept, KeptFiles(databases = listOf(STEPS_DATABASE)))
        add(Points.pages, object : PageSet {
            override fun owns(route: Any) = route == StepsSettings
            override fun routeOf(link: AppLink): Any? = if (link.host == "steps") StepsSettings else null
        })
        add(Points.joins, StepsJoin)
        // Asked before the activities recognised: steps say on foot whatever those said.
        add(Points.travelClues, TravelClues(order = 10) { container, from, to ->
            Plugins.registry.service(Services.steps, container) { true }?.spans(from, to)?.takeIf { it.isNotEmpty() }?.let(::StepClue)
        })
    }
}

/**
 * Each day's steps as the day's last line, on the timeline's days and in a trip's days, as the
 * car's driving is; none at a place, and none in 演示模式, as they are private.
 */
internal object StepsJoin : TimelineJoin {
    // After the car's driving, the day's other last line.
    override val order = 3

    @Composable override fun input(container: AppContainer): Any? {
        val steps = Plugins.registry.service(Services.steps, container) { true } ?: return null
        val days by steps.days.collectAsStateWithLifecycle()
        return days
    }

    override fun join(scope: JoinScope, input: Any?, into: JoinBuilder) {
        @Suppress("UNCHECKED_CAST")
        val days = input as? Map<String, Long> ?: return
        if (scope.demo) return
        val keep: (String) -> Boolean = when (val span = scope.span) {
            is JoinSpan.Days -> span::keep
            is JoinSpan.Trip -> { day -> span.trip.start <= day && day <= span.trip.end }
            is JoinSpan.Place -> return
        }
        days.forEach { (day, count) -> if (count > 0 && keep(day)) into.loose(day, StepsRecord(day, count)) }
    }
}

/** How many steps a day had, the day's last line: known by its day alone, opening the day. */
class StepsRecord(val day: String, val count: Long) : DayRecord {
    override val key get() = "steps-$day"
    override val time get() = ""
    override val instant: Long? get() = null
    override val endsDay get() = true

    @Composable override fun open(onDay: (() -> Unit)?): (() -> Unit)? = onDay

    @Composable override fun Row(modifier: Modifier) = PageRow(
        leading = { Icon(StepsPlugin.icon, contentDescription = null) },
        title = stringResource(Res.string.steps_title) + " " + stringResource(Res.string.steps_day, "%,d".format(count)),
        supporting = null,
        onClick = null,
        modifier = modifier.testTag("steps_$day"),
    )

    @Composable override fun Line(large: Boolean, timed: Boolean) = RecordRow(
        icon = { Icon(StepsPlugin.icon, contentDescription = null, tint = tokens.tx3, modifier = Modifier.size(18.dp)) },
        title = stringResource(Res.string.steps_title),
        // Known by its day alone: the time's column stays, empty.
        time = null,
        end = AnnotatedString(stringResource(Res.string.steps_day, "%,d".format(count))),
        endColor = tokens.tx,
        large = large,
        timed = timed,
        tag = "steps_$day",
    )
}
