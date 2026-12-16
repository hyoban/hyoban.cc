package cc.hyoban.moments.ui.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AssistChip
import cc.hyoban.moments.ui.design.AssistChipDefaults
import cc.hyoban.moments.ui.compose.TimeDialog
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.theme.Corners
import cc.hyoban.moments.ui.theme.cardBorder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ledger.Category
import cc.hyoban.moments.ledger.CategoryType
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Payment
import cc.hyoban.moments.ledger.Reimburse
import cc.hyoban.moments.ledger.TransferType
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Button
import cc.hyoban.moments.ui.design.FilterChip
import cc.hyoban.moments.ui.design.LinearProgressIndicator
import cc.hyoban.moments.ui.design.OutlinedTextField
import cc.hyoban.moments.ui.design.rememberFieldState
import cc.hyoban.moments.ui.design.SheetHandle
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import cc.hyoban.moments.ui.design.rememberHaptics
import cc.hyoban.moments.ui.design.sheetSurface
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import cc.hyoban.moments.data.money.formatCents
import java.time.ZoneOffset

// 21 浮窗记一笔: the sheet the side key's 记账 raises over the app in front, filled by the
// owner's model while it is up. Saving writes the bill as 记一笔 would; 更多 hands what it holds
// to the whole form.

/** Where the sheet stands: the model still reading, its answer in, or why it gave none. */
sealed interface QuickBillPhase {
    data object Reading : QuickBillPhase
    data object Ready : QuickBillPhase
    /** The model gave nothing to fill, for [reason]; the owner fills it in. */
    data class Empty(val reason: StringResource) : QuickBillPhase
    /** Its answer is in, and the ledger may already have it as [existing], which saving can update. */
    data class AlreadySaved(val existing: Txn) : QuickBillPhase
}

/** The sheet's bill and phase, made before the model answers and filled when it does. */
@Stable
class QuickBillState(ledger: Ledger, seenAt: Long) {
    var phase by mutableStateOf<QuickBillPhase>(QuickBillPhase.Reading)
    var error by mutableStateOf<StringResource?>(null)
    val draft = BillDraft(
        kind = TxnKind.EXPENSE,
        transfer = TransferType.TRANSFER,
        book = null,
        amount = "",
        currency = null,
        category = null,
        // The account last paid from, as 记一笔 starts with.
        account = ledger.txns.firstOrNull { it.kind == TxnKind.EXPENSE && it.account != null }?.account,
        splitting = false,
        splits = "",
        toAccount = null,
        toAmount = "",
        fee = "",
        discount = "",
        time = OffsetDateTime.ofInstant(Instant.ofEpochMilli(seenAt), ZoneId.systemDefault()).withNano(0).toString(),
        note = "",
        reimburse = Reimburse.NONE,
        excluded = false,
        place = null,
    )

    /** What the model read, over what the sheet started with; ids it has are the ledger's own. */
    fun fill(ledger: Ledger, payment: Payment, existing: Txn?) {
        draft.amount = fieldOf(payment.amount)
        payment.note?.let { draft.note = it }
        payment.category?.let { id ->
            draft.category = id
            draft.book = ledger.categoriesById[id]?.book
        }
        payment.account?.let { draft.account = it }
        payment.time?.let { draft.time = OffsetDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()).withNano(0).toString() }
        draft.end = payment.end?.let { OffsetDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()).withNano(0).toString() }
        phase = existing?.let(QuickBillPhase::AlreadySaved) ?: QuickBillPhase.Ready
    }
}

/**
 * The sheet over the whole window, the app in front dimmed behind it: tapped behind, backed out
 * of or 取消 calls [onClose] with nothing kept; saved, the bill is in the ledger before it closes;
 * 更多 hands the draft to [onMore].
 */
@Composable
fun QuickBillSheet(container: AppContainer, state: QuickBillState, onMore: (BillDraft) -> Unit, onClose: () -> Unit) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    EnsureBook(container)
    val draft = state.draft
    val reading = state.phase == QuickBillPhase.Reading
    val at = OffsetDateTime.parse(draft.time)
    val bookId = draft.book ?: ledger.book?.id
    val book = ledger.books.firstOrNull { it.id == bookId }
    // The book's expense categories, most used first as 记一笔's grid has them; the open accounts, the chosen one first.
    val categories = remember(ledger, bookId) {
        ledger.categories.filter { it.book == bookId && it.type == CategoryType.EXPENSE }
            .sortedByDescending { ledger.categoryUses[it.id] ?: 0 }
    }
    val accounts = remember(ledger, draft.account) {
        ledger.accounts.filter { !it.archived }.sortedWith(compareBy({ it.id != draft.account }, { it.position }))
    }

    val existing = (state.phase as? QuickBillPhase.AlreadySaved)?.existing
    var timeOpen by remember { mutableStateOf(false) }
    var endOpen by remember { mutableStateOf(false) }

    /** The sheet's bill as a new one, or over [over]: what the sheet shows, the rest of [over] as it was. */
    fun save(over: Txn?) {
        val written = draft.toTxn(ledger, at, over, null, null) { state.error = it } ?: run { haptics.reject(); return }
        val txn = if (over == null) written else updated(over, written)
        scope.launch {
            container.ledger.editor?.saveTxn(txn)
            haptics.confirm()
            onClose()
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val shape = AppTheme.shapes.large.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize)
        Column(
            Modifier.statusBarsPadding().widthIn(max = 640.dp).fillMaxWidth()
                .sheetSurface(tokens.surface, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = Space.l, end = Space.l, bottom = Space.l)
                .testTag("quick_bill"),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            SheetHandle(Modifier.align(Alignment.CenterHorizontally))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.ledger_new_bill), style = AppTheme.typography.title, modifier = Modifier.weight(1f))
                book?.name?.let { Text(it, style = AppTheme.typography.caption, color = tokens.tx2) }
            }
            // When it was, and until when, each its own chip: what the model read, or set here.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { timeOpen = true },
                    label = { Text(at.format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))) },
                    leadingIcon = { Icon(AppIcons.Calendar, null, Modifier.size(AssistChipDefaults.IconSize)) },
                    enabled = !reading,
                    modifier = Modifier.testTag("quick_bill_time"),
                )
                val ends = draft.end?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
                LinkChip(
                    ends?.let { stringResource(Res.string.ledger_end_time) + " " + it.format(DateTimeFormatter.ofPattern(if (it.toLocalDate() == at.toLocalDate()) "HH:mm" else "M月d日 HH:mm")) },
                    stringResource(Res.string.ledger_end_time), AppIcons.Clock, "quick_bill_end",
                    onClear = { draft.end = null; state.error = null },
                ) { endOpen = true }
            }
            if (timeOpen) TimeDialog(at, onDismiss = { timeOpen = false }) { picked -> draft.time = picked.toString(); state.error = null; timeOpen = false }
            if (endOpen) {
                val ends = draft.end?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: at.plusHours(1)
                TimeDialog(ends.withOffsetSameInstant(at.offset), onDismiss = { endOpen = false }) { picked -> draft.end = picked.toString(); state.error = null; endOpen = false }
            }
            OutlinedTextField(
                rememberFieldState(draft.amount) { draft.amount = it; state.error = null },
                label = { Text(stringResource(Res.string.ledger_amount)) },
                placeholder = "¥",
                textStyle = AppTheme.typography.titlePage,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                lineLimits = TextFieldLineLimits.SingleLine,
                enabled = !reading,
                modifier = Modifier.fillMaxWidth().testTag("quick_bill_amount"),
            )
            // What the model is doing, or why the sheet is empty, or that the bill may be in already.
            when (val phase = state.phase) {
                QuickBillPhase.Reading -> Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(stringResource(Res.string.payment_capture_reading), style = AppTheme.typography.caption, color = tokens.tx2)
                    // The model says nothing of how far it is: the bar fills and starts again.
                    val going by rememberInfiniteTransition().animateFloat(0.1f, 0.9f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Reverse))
                    LinearProgressIndicator({ going }, Modifier.fillMaxWidth())
                }
                is QuickBillPhase.Empty -> Text(stringResource(phase.reason), style = AppTheme.typography.caption, color = tokens.tx2)
                is QuickBillPhase.AlreadySaved -> Text(
                    stringResource(Res.string.quick_bill_duplicate, existingSummary(ledger, phase.existing)),
                    style = AppTheme.typography.caption, color = tokens.tx2, modifier = Modifier.testTag("quick_bill_duplicate"),
                )
                QuickBillPhase.Ready -> Unit
            }
            state.error?.let { Text(stringResource(it), style = AppTheme.typography.caption, color = tokens.danger) }
            OutlinedTextField(
                rememberFieldState(draft.note) { draft.note = it },
                label = { Text(stringResource(Res.string.ledger_note)) },
                placeholder = stringResource(Res.string.ledger_note_hint),
                lineLimits = TextFieldLineLimits.SingleLine,
                enabled = !reading,
                modifier = Modifier.fillMaxWidth().testTag("quick_bill_note"),
            )
            ChipRow(stringResource(Res.string.ledger_categories)) {
                CategoryChips(categories, draft.category, enabled = !reading) { id ->
                    draft.category = id
                    id?.let { draft.book = ledger.categoriesById[it]?.book }
                }
            }
            ChipRow(stringResource(Res.string.ledger_account)) {
                accounts.forEach { account ->
                    FilterChip(
                        selected = account.id == draft.account,
                        onClick = { draft.account = account.id; state.error = null },
                        label = { Text(account.name) },
                        enabled = !reading,
                    )
                }
            }
            Column(Modifier.padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                // A bill the ledger may have already is updated first; 另记一笔 keeps both.
                Button(onClick = { save(existing) }, enabled = !reading, modifier = Modifier.fillMaxWidth().testTag("quick_bill_save")) {
                    Text(stringResource(if (existing != null) Res.string.quick_bill_update else Res.string.action_save))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    if (existing != null) TextButton(onClick = { save(null) }, modifier = Modifier.weight(1f).testTag("quick_bill_save_new")) { Text(stringResource(Res.string.quick_bill_save_new)) }
                    TextButton(onClick = { onMore(draft) }, modifier = Modifier.weight(1f).testTag("quick_bill_more")) { Text(stringResource(Res.string.action_more)) }
                    TextButton(onClick = onClose, modifier = Modifier.weight(1f).testTag("quick_bill_cancel")) { Text(stringResource(Res.string.action_cancel)) }
                }
            }
        }
    }
}

/**
 * The first-level categories as chips; the chosen one's second-level ones open right after its
 * chip, in a pill of their own, as 记一笔's grid opens them under its row. A chip with second-level
 * ones ends in a chevron, turned back while they are open. The chosen chip is scrolled into view.
 */
@Composable
private fun CategoryChips(categories: List<Category>, selected: String?, enabled: Boolean, onPick: (String?) -> Unit) {
    val byId = remember(categories) { categories.associateBy { it.id } }
    val tops = categories.filter { it.parent == null }
    val parents = remember(categories) { categories.mapNotNullTo(mutableSetOf()) { it.parent } }
    val top = selected?.let { byId[it]?.parent ?: it }
    val shownOpen = stringResource(Res.string.quick_bill_subcategories_open)
    val shownClosed = stringResource(Res.string.quick_bill_subcategories_closed)
    val subsState: (Boolean) -> String = { if (it) shownOpen else shownClosed }
    tops.forEach { category ->
        val open = category.id == top && category.id in parents
        val view = remember { BringIntoViewRequester() }
        if (category.id == top) LaunchedEffect(selected) { view.bringIntoView() }
        Row(Modifier.bringIntoViewRequester(view), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = category.id == top,
                onClick = { onPick(if (category.id == selected) null else category.id) },
                label = { Text(category.name) },
                enabled = enabled,
                trailingIcon = if (category.id in parents) {
                    { Icon(if (open) AppIcons.ChevronLeft else AppIcons.ChevronRight, null, Modifier.size(16.dp)) }
                } else null,
                modifier = Modifier.testTag("quick_bill_category_${category.name}").then(
                    if (category.id in parents) Modifier.semantics { stateDescription = subsState(open) } else Modifier,
                ),
            )
            if (open) Row(
                Modifier.border(cardBorder(), Corners.full).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                categories.filter { it.parent == category.id }.forEach { sub ->
                    FilterChip(
                        selected = sub.id == selected,
                        onClick = { onPick(if (sub.id == selected) category.id else sub.id) },
                        label = { Text(sub.name) },
                        enabled = enabled,
                        modifier = Modifier.testTag("quick_bill_subcategory_${sub.name}"),
                    )
                }
            }
        }
    }
}

/**
 * [written], the sheet's bill made over [over], keeping what the sheet doesn't show: where it was,
 * the record the site has it in, its reimbursement, visibility and discount, and its split while the amount
 * stays the same.
 */
fun updated(over: Txn, written: Txn): Txn {
    val sameSplit = over.splits.isNotEmpty() && written.amount == over.amount
    return written.copy(
        splits = if (sameSplit) over.splits else written.splits,
        account = if (sameSplit) null else written.account,
        accountAmount = if (sameSplit) null else written.accountAmount,
        place = over.place,
        carrier = over.carrier,
        related = over.related,
        reimburse = over.reimburse,
        excluded = over.excluded,
        visibility = over.visibility,
        discount = over.discount,
        discountAccount = over.discountAccount,
        spreadFrom = over.spreadFrom,
        spreadTo = over.spreadTo,
    )
}

/** The bill the ledger may have already, as the sheet names it: its time, amount and note. */
private fun existingSummary(ledger: Ledger, txn: Txn): String {
    val time = OffsetDateTime.ofInstant(Instant.ofEpochMilli(txn.time), ZoneOffset.ofTotalSeconds(txn.offsetMinutes * 60))
    val note = txn.note.ifBlank { txn.category?.let { ledger.categoriesById[it]?.name }.orEmpty() }
    return listOf(time.format(DateTimeFormatter.ofPattern("HH:mm")), "¥" + formatCents(txn.amount), note)
        .filter { it.isNotBlank() }.joinToString(" ")
}

/** A named row of chips, scrolling sideways, 8 apart. */
@Composable
private fun ChipRow(title: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(title, style = AppTheme.typography.caption, color = tokens.tx2, modifier = Modifier.padding(start = Space.xs))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    }
}
