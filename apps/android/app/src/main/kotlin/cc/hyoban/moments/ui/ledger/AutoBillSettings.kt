package cc.hyoban.moments.ui.ledger

import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.stringResource
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.plugins.AutoBillNeeds
import cc.hyoban.moments.plugins.AutoBillPlugin
import cc.hyoban.moments.plugins.ModelDialog
import cc.hyoban.moments.plugins.NotesDialog
import cc.hyoban.moments.plugins.PhonePlugins
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.accessibility.ShareAccessibilityService
import cc.hyoban.moments.ui.settings.SettingsGroupSpec
import cc.hyoban.moments.ui.settings.SettingsRow

/**
 * 自动记账: 记账说明, what the owner tells the model reading a payment page, and what it still
 * needs: the accessibility service turned on in the system's settings.
 */
@Composable
internal fun autoBillGroup(container: AppContainer): SettingsGroupSpec {
    val context = LocalContext.current
    val settings = container.settings
    val connected by ShareAccessibilityService.connected.collectAsStateWithLifecycle()
    var editingNotes by rememberSaveable { mutableStateOf(false) }
    var editingModel by rememberSaveable { mutableStateOf(false) }
    if (editingModel) {
        ModelDialog(
            settings.billModel.value, settings.aiUrl.value, settings.aiKey.value,
            onDismiss = { editingModel = false },
            title = Res.string.auto_bill_model,
            hint = Res.string.auto_bill_model_hint,
        ) { text ->
            settings.billModel.set(text.trim())
            editingModel = false
        }
    }
    if (editingNotes) {
        NotesDialog(
            settings.billNotes.value,
            onDismiss = { editingNotes = false },
            title = Res.string.auto_bill_notes,
            hint = Res.string.auto_bill_notes_hint,
            note = Res.string.auto_bill_notes_note,
            tag = "auto_bill_notes",
        ) { text ->
            settings.billNotes.set(text.trim())
            editingNotes = false
        }
    }
    val rows = buildList<SettingsRow> {
        // Empty, the same model as 和 AI 规划's, named so.
        add(
            SettingsRow.Value(
                AppIcons.Sliders, stringResource(Res.string.auto_bill_model), "auto_bill_model",
                settings.billModel.value.ifBlank { null }
                    ?: settings.aiModel.value.ifBlank { null }?.let { stringResource(Res.string.auto_bill_model_same, it) }
                    ?: stringResource(Res.string.setting_unset),
            ) { editingModel = true },
        )
        add(
            SettingsRow.Value(
                AppIcons.Notes, stringResource(Res.string.auto_bill_notes), "auto_bill_notes",
                settings.billNotes.value.trim().lineSequence().first().ifEmpty { stringResource(Res.string.ai_notes_unset) },
            ) { editingNotes = true },
        )
        // What it still needs, as its plugin declares them, in their order.
        PhonePlugins.needsOf(AutoBillPlugin).forEach { need ->
            val given = if (need == AutoBillNeeds.service) connected else need.given(context)
            if (!given) add(
                SettingsRow.Action(need.icon, stringResource(need.title), need.key, supporting = need.why?.let { stringResource(it) }) {
                    need.open(context)
                },
            )
        }
    }
    return SettingsGroupSpec(stringResource(Res.string.auto_bill_title_group), stringResource(Res.string.auto_bill_note), rows)
}
