package cc.hyoban.moments.plugins

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.NoteSignIn
import cc.hyoban.moments.ui.design.AlertDialog
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.OutlinedTextField
import cc.hyoban.moments.ui.design.Spinner
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import cc.hyoban.moments.ui.settings.AddressDialog
import cc.hyoban.moments.ui.settings.SettingsGroupSpec
import cc.hyoban.moments.ui.settings.SettingsRow
import cc.hyoban.moments.ui.settings.TokenDialog
import cc.hyoban.moments.ui.settings.TokenWords
import cc.hyoban.moments.ui.settings.addressRow
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Alignment
import cc.hyoban.moments.PLAN_CHATS_FILE
import cc.hyoban.moments.data.ai.ChatClient
import cc.hyoban.moments.ui.format.failureReason

/**
 * Planning with AI, on every device: its group on 服务, the model a plan is talked over with
 * (its address, the owner's key, the model's name and what the owner tells it besides), and,
 * where the device reads it, Xiaohongshu, signed in to on its own page.
 */
object AiPlanPlugin : Plugin, SettingsGroup {
    override val page = SettingsPage.SERVICES
    override val order = 40

    private val KEY = TokenWords(Res.string.setting_ai_key, Res.string.ai_key_hint, Res.string.tencent_key_replace, Res.string.settings_ai_key_note, Res.string.action_forget_tencent_key, Res.string.action_show_key, Res.string.action_hide_key)

    override fun Contributions.contribute() {
        add(Points.settingsGroups, this@AiPlanPlugin)
        // The plans' conversations stay on the device and in its WebDAV backup.
        add(Points.kept, KeptFiles(files = listOf(PLAN_CHATS_FILE)))
    }

    @Composable
    override fun group(container: AppContainer, nav: SettingsPageNav): SettingsGroupSpec {
        val settings = container.settings
        var editingUrl by rememberSaveable { mutableStateOf(false) }
        var editingKey by rememberSaveable { mutableStateOf(false) }
        var editingModel by rememberSaveable { mutableStateOf(false) }
        var editingNotes by rememberSaveable { mutableStateOf(false) }
        var editingVision by rememberSaveable { mutableStateOf(false) }
        val address = addressRow(settings.aiUrl, Res.string.setting_ai_url, AppIcons.Cloud) { editingUrl = true }
        val aiKey = SettingsRow.Value(
            AppIcons.Key, stringResource(Res.string.setting_ai_key), "ai_key",
            stringResource(if (settings.aiKey.isSet) Res.string.token_set else Res.string.token_unset),
            maxLines = Int.MAX_VALUE,
        ) { editingKey = true }
        val aiModel = SettingsRow.Value(
            AppIcons.Sliders, stringResource(Res.string.setting_ai_model), "ai_model",
            settings.aiModel.value.ifEmpty { stringResource(Res.string.setting_unset) },
        ) { editingModel = true }
        // 识图模型 for 出行's 从截图识别 while 出行 is on: empty, the same model, named so.
        val vision = if (!settings.isOn(Module.TRANSIT)) null else SettingsRow.Value(
            AppIcons.Image, stringResource(Res.string.setting_vision_model), "vision_model",
            settings.visionModel.value.ifBlank { null }
                ?: settings.aiModel.value.ifBlank { null }?.let { stringResource(Res.string.vision_model_same, it) }
                ?: stringResource(Res.string.setting_unset),
        ) { editingVision = true }
        // What the owner tells the model besides, its first line shown.
        val aiNotes = SettingsRow.Value(
            AppIcons.Notes, stringResource(Res.string.setting_ai_notes), "ai_notes",
            settings.aiNotes.value.trim().lineSequence().first().ifEmpty { stringResource(Res.string.ai_notes_unset) },
        ) { editingNotes = true }
        // Xiaohongshu, for the model to search its notes: signed in to on its own page, where the device has it.
        val noteSearch = container.noteSearch
        val navigate = nav.navigate
        val xiaohongshu = if (noteSearch != null && navigate != null) {
            SettingsRow.Page(
                AppIcons.Xiaohongshu, stringResource(Res.string.setting_xiaohongshu), "xiaohongshu",
                supporting = stringResource(if (noteSearch.signedIn.value) Res.string.xiaohongshu_signed_in else Res.string.xiaohongshu_signed_out),
                onClick = { navigate(NoteSignIn) },
            )
        } else {
            null
        }
        val note = stringResource(Res.string.settings_ai_note).let { note ->
            if (xiaohongshu != null) note + stringResource(Res.string.settings_ai_note_xiaohongshu) else note
        }

        if (editingKey) {
            TokenDialog(settings.aiKey, KEY, "ai_key", onDismiss = { editingKey = false }) { text ->
                settings.aiKey.set(text)
                editingKey = false
            }
        }
        if (editingModel) {
            ModelDialog(settings.aiModel.value, settings.aiUrl.value, settings.aiKey.value, onDismiss = { editingModel = false }) { text ->
                settings.aiModel.set(text)
                editingModel = false
            }
        }
        if (editingVision) {
            ModelDialog(
                settings.visionModel.value, settings.aiUrl.value, settings.aiKey.value,
                onDismiss = { editingVision = false },
                title = Res.string.setting_vision_model,
                hint = Res.string.vision_model_hint,
            ) { text ->
                settings.visionModel.set(text.trim())
                editingVision = false
            }
        }
        if (editingNotes) {
            NotesDialog(settings.aiNotes.value, onDismiss = { editingNotes = false }) { text ->
                settings.aiNotes.set(text.trim())
                editingNotes = false
            }
        }
        if (editingUrl) {
            AddressDialog(settings.aiUrl, stringResource(Res.string.setting_ai_url), onDismiss = { editingUrl = false }) { text ->
                settings.aiUrl.set(text)
                editingUrl = false
            }
        }
        return SettingsGroupSpec(stringResource(Res.string.section_ai), note, listOfNotNull(address, aiKey, aiModel, vision, aiNotes, xiaohongshu))
    }
}

/**
 * The model to talk plans over with: typed, the whole of it selected to type over, or picked from
 * what the service offers, asked of it as the dialog opens when its address and key are set and
 * narrowed by what is typed; blank forgets it.
 */
@Composable
fun ModelDialog(
    value: String,
    url: String,
    key: String,
    onDismiss: () -> Unit,
    title: StringResource = Res.string.setting_ai_model,
    hint: StringResource = Res.string.ai_model_hint,
    onSave: (String) -> Unit,
) {
    val field = rememberTextFieldState(value, TextRange(0, value.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // The service's models: null while asked, then the list, or why there is none.
    var models by remember { mutableStateOf<List<String>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val canAsk = url.isNotEmpty() && key.isNotEmpty()
    LaunchedEffect(url, key) {
        if (!canAsk) return@LaunchedEffect
        try {
            models = ChatClient.models(url, key)
        } catch (error: Exception) {
            error.rethrowIfCancellation()
            failure = textOf(Res.string.ai_models_failed, failureReason(error))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedTextField(
                    field,
                    placeholder = stringResource(hint),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    onKeyboardAction = { onSave(field.text.toString()) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("ai_model_field"),
                )
                when {
                    !canAsk -> Text(stringResource(Res.string.ai_models_need_key), style = AppTheme.typography.caption, color = tokens.tx2)
                    failure != null -> Text(failure!!, style = AppTheme.typography.caption, color = tokens.tx2)
                    models == null -> Spinner(Modifier.size(24.dp))
                    else -> {
                        // Narrowed by what is typed, unless what is typed is what was set.
                        val typed = field.text.toString().trim()
                        val shown = models!!.filter { typed.isEmpty() || typed == value || it.contains(typed, ignoreCase = true) }
                        if (shown.isEmpty()) {
                            Text(stringResource(Res.string.ai_models_none), style = AppTheme.typography.caption, color = tokens.tx2)
                        } else {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp).testTag("ai_models")) {
                                items(shown.size) { index ->
                                    val model = shown[index]
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clickable { onSave(model) }
                                            .padding(horizontal = Space.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Space.m),
                                    ) {
                                        Text(model, style = AppTheme.typography.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        if (model == value) Icon(AppIcons.Check, contentDescription = null, tint = tokens.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(field.text.toString()) }, modifier = Modifier.testTag("ai_model_save")) { Text(stringResource(Res.string.action_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/**
 * What the owner tells the model besides (补充说明, 记账说明), in a field of four lines growing to ten, a line
 * under it saying where it goes; blank forgets it.
 */
@Composable
fun NotesDialog(
    value: String,
    onDismiss: () -> Unit,
    title: StringResource = Res.string.setting_ai_notes,
    hint: StringResource = Res.string.ai_notes_hint,
    note: StringResource = Res.string.ai_notes_note,
    tag: String = "ai_notes",
    onSave: (String) -> Unit,
) {
    val field = rememberTextFieldState(value, TextRange(value.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedTextField(
                    field,
                    placeholder = stringResource(hint),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 10),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("${tag}_field"),
                )
                Text(stringResource(note), style = AppTheme.typography.caption, color = tokens.tx2)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(field.text.toString()) }, modifier = Modifier.testTag("${tag}_save")) { Text(stringResource(Res.string.action_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}
