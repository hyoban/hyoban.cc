package cc.hyoban.moments.ui.ledger

import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.theme.tokens
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import cc.hyoban.moments.ui.design.AlertDialog
import cc.hyoban.moments.ui.design.DropdownMenu
import cc.hyoban.moments.ui.design.DropdownMenuItem
import cc.hyoban.moments.ui.design.FilterChip
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.OutlinedTextField
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.local.Ulid
import cc.hyoban.moments.ledger.Account
import cc.hyoban.moments.ledger.AccountKind
import cc.hyoban.moments.data.money.COMMON_CURRENCIES
import cc.hyoban.moments.data.money.currencySymbol
import cc.hyoban.moments.ledger.uses
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.components.Tooltip
import cc.hyoban.moments.ui.settings.SegmentedGroup
import cc.hyoban.moments.ui.settings.SwitchRow
import cc.hyoban.moments.ui.theme.Space
import kotlinx.coroutines.launch
import kotlin.math.abs

/** An amount that may be below zero, as an account's balance is: `-1200.5`. */
private fun parseSigned(text: String): Long? {
    val trimmed = text.trim()
    val negative = trimmed.startsWith("-")
    return parseAmount(trimmed.removePrefix("-").removePrefix("+"))?.let { if (negative) -it else it }
}

/** An account: its balance in its currency, a way to set it to what it really is, and its bills. */
@Composable
fun AccountScreen(container: AppContainer, id: String, nav: LedgerNav) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val account = ledger.accountsById[id] ?: return
    val scope = rememberCoroutineScope()
    val balance = ledger.balances[id] ?: 0
    val bills = remember(ledger, id) { ledger.txns.filter { it.uses(id) } }
    var calibrating by remember { mutableStateOf(false) }

    SubPage(
        accountName(account),
        nav.back,
        subtitle = accountKindLabel(account.kind) + " " + account.currency,
        actions = {
            if (container.ledger.writable) Tooltip(stringResource(Res.string.action_edit), below = true) {
                IconButton(onClick = { nav.editAccount(id) }, modifier = Modifier.testTag("edit_account")) {
                    Icon(AppIcons.Pen, contentDescription = stringResource(Res.string.action_edit))
                }
            }
        },
    ) {
        BillList(ledger, bills, account.currency, nav, header = {
            Column(Modifier.padding(start = Space.gutter + Space.l, end = Space.gutter, top = Space.s, bottom = Space.s)) {
                Text(stringResource(Res.string.ledger_balance_label), style = AppTheme.typography.label, color = tokens.tx2)
                Text(money(balance, account.currency), style = AppTheme.typography.titlePage, modifier = Modifier.testTag("account_balance"))
                if (container.ledger.writable) Row(Modifier.padding(top = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    TextButton(onClick = { nav.entry(LedgerEntryArgs(account = id)) }) {
                        Icon(AppIcons.Plus, contentDescription = null)
                        Text(stringResource(Res.string.ledger_new_bill), modifier = Modifier.padding(start = Space.s))
                    }
                    TextButton(onClick = { calibrating = true }, modifier = Modifier.testTag("calibrate")) {
                        Icon(AppIcons.Sliders, contentDescription = null)
                        Text(stringResource(Res.string.ledger_calibrate), modifier = Modifier.padding(start = Space.s))
                    }
                }
            }
        })
    }

    if (calibrating) {
        val value = rememberTextFieldState(fieldOf(abs(balance)).let { if (balance < 0) "-$it" else it })
        AlertDialog(
            onDismissRequest = { calibrating = false },
            title = { Text(stringResource(Res.string.ledger_calibrate)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text(stringResource(Res.string.ledger_calibrate_note), style = AppTheme.typography.body)
                    OutlinedTextField(
                        value,
                        prefix = { Text(currencySymbol(account.currency)) },
                        isError = parseSigned(value.text.toString()) == null,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("calibrate_field"),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = parseSigned(value.text.toString()) ?: return@TextButton
                    calibrating = false
                    scope.launch { container.ledger.editor?.saveAccount(account.copy(opening = account.opening + target - balance)) }
                }) { Text(stringResource(Res.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { calibrating = false }) { Text(stringResource(Res.string.action_cancel)) } },
        )
    }
}

/**
 * An account to add or change, a full-screen dialog: its name, kind and currency, what it
 * held before its first bill, whether it counts in the net assets, and archiving it, or
 * deleting it while no bill uses it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountEditScreen(container: AppContainer, id: String?, nav: LedgerNav) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val original = id?.let(ledger.accountsById::get)
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState(original?.name.orEmpty())
    var kind by rememberSaveable { mutableStateOf(original?.kind ?: AccountKind.DEBIT) }
    var currency by rememberSaveable { mutableStateOf(original?.currency ?: ledger.book?.currency ?: "CNY") }
    val opening = rememberTextFieldState(original?.opening?.let { if (it < 0) "-" + fieldOf(-it) else fieldOf(it) }.orEmpty())
    var counted by rememberSaveable { mutableStateOf(original?.counted ?: true) }
    var archived by rememberSaveable { mutableStateOf(original?.archived ?: false) }
    val note = rememberTextFieldState(original?.note.orEmpty())
    val used = original != null && ledger.txns.any { it.uses(original.id) }
    var deleting by remember { mutableStateOf(false) }

    fun save() {
        if (name.text.isBlank()) return
        val account = Account(
            id = original?.id ?: Ulid.next(),
            name = name.text.trim().toString(),
            kind = kind,
            currency = currency,
            opening = parseSigned(opening.text.toString().ifBlank { "0" }) ?: 0,
            counted = counted,
            archived = archived,
            note = note.text.trim().toString(),
            position = original?.position ?: ledger.accounts.size,
        )
        scope.launch {
            container.ledger.editor?.saveAccount(account)
            nav.back()
        }
    }

    SubPage(
        stringResource(if (original == null) Res.string.ledger_add_account else Res.string.ledger_edit_account),
        nav.back,
        close = true,
        actions = { TextButton(onClick = ::save, enabled = name.text.isNotBlank(), modifier = Modifier.testTag("save_account")) { Text(stringResource(Res.string.action_save)) } },
    ) {
        PageWidth(maxColumns = 1) { columns ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = LocalTopClearance.current).imePadding().navigationBarsPadding()
                    .padding(start = columns.margin, end = columns.margin, bottom = Space.xl),
            ) {
                Column(Modifier.padding(horizontal = Space.gutter, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    OutlinedTextField(name, label = { Text(stringResource(Res.string.ledger_account_name)) }, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().testTag("account_name"))
                    Text(stringResource(Res.string.ledger_account_kind), style = AppTheme.typography.label, color = tokens.tx2)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        AccountKind.entries.forEach { entry ->
                            FilterChip(
                                selected = kind == entry,
                                onClick = { kind = entry },
                                label = { Text(accountKindLabel(entry)) },
                                leadingIcon = { Icon(accountKindIcon(entry), contentDescription = null) },
                            )
                        }
                    }
                    Box {
                        var open by remember { mutableStateOf(false) }
                        TextButton(onClick = { open = true }, modifier = Modifier.testTag("account_currency")) {
                            Text(stringResource(Res.string.ledger_currency) + " " + currency)
                        }
                        DropdownMenu(open, onDismissRequest = { open = false }) {
                            (COMMON_CURRENCIES + ledger.rates.currencies.sorted()).distinct().forEach { code ->
                                DropdownMenuItem(text = { Text(code) }, onClick = { currency = code; open = false })
                            }
                        }
                    }
                    OutlinedTextField(
                        opening,
                        label = { Text(stringResource(Res.string.ledger_opening)) },
                        supportingText = { Text(stringResource(if (kind.liability) Res.string.ledger_opening_owed_note else Res.string.ledger_opening_note)) },
                        prefix = { Text(currencySymbol(currency)) },
                        isError = opening.text.isNotBlank() && parseSigned(opening.text.toString()) == null,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(note, label = { Text(stringResource(Res.string.ledger_note)) }, modifier = Modifier.fillMaxWidth())
                }
                SegmentedGroup(
                    null,
                    null,
                    listOf(
                        { shapes -> SwitchRow(counted, AppIcons.Eye, stringResource(Res.string.ledger_counted), "counted", shapes, supporting = stringResource(Res.string.ledger_counted_note)) { counted = !counted } },
                        { shapes -> SwitchRow(archived, AppIcons.Archive, stringResource(Res.string.ledger_archive), "archived", shapes, supporting = stringResource(Res.string.ledger_archive_note)) { archived = !archived } },
                    ),
                )
                if (original != null) {
                    TextButton(
                        onClick = { deleting = true },
                        enabled = !used,
                        modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.l),
                    ) { Text(stringResource(if (used) Res.string.ledger_account_in_use else Res.string.ledger_delete_account), color = if (used) tokens.tx2 else tokens.danger) }
                }
            }
        }
    }
    if (deleting && original != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(Res.string.ledger_delete_account)) },
            text = { Text(original.name) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch {
                        container.ledger.editor?.deleteAccount(original.id)
                        nav.back()
                        nav.back()
                    }
                }) { Text(stringResource(Res.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(Res.string.action_cancel)) } },
        )
    }
}
