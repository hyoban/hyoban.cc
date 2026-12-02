package cc.hyoban.moments.ui.ledger

import cc.hyoban.moments.res.*
import cc.hyoban.moments.plugins.ledger
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import cc.hyoban.moments.ui.design.DateDialog
import cc.hyoban.moments.ui.format.formatDate
import java.time.LocalDate
import androidx.compose.runtime.rememberCoroutineScope
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ui.design.AppIcons
import kotlinx.coroutines.launch
import cc.hyoban.moments.ui.settings.SettingsGroupSpec
import cc.hyoban.moments.ui.settings.SettingsGroupView
import cc.hyoban.moments.ui.settings.SettingsRow

/**
 * 公开 on the ledger's settings: whether each book's bills are public, from the day picked as it
 * is switched on (or all of them, for a book made public before there was a day). Gone where the
 * ledger can't be written.
 */
@Composable
fun BookVisibilityGroup(container: AppContainer) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
        val books = ledger.books.filter { !it.archived }
        // The book whose first public day is being picked, as it is switched on or after.
        var picking by rememberSaveable { mutableStateOf<String?>(null) }
        if (books.isNotEmpty() && container.ledger.writable) {
            SettingsGroupView(
                SettingsGroupSpec(
                    stringResource(Res.string.ledger_visibility),
                    stringResource(Res.string.ledger_book_note),
                    books.flatMap { book ->
                        val public = book.visibility == "public"
                        listOfNotNull(
                            SettingsRow.Switch(
                                AppIcons.Receipt,
                                book.name,
                                "book_public_${book.id}",
                                public,
                                supporting = stringResource(Res.string.ledger_book_public),
                            ) {
                                if (public) {
                                    scope.launch { container.ledger.editor?.saveBook(book.copy(visibility = "private", publicFrom = null)) }
                                } else {
                                    picking = book.id
                                }
                            },
                            if (public) {
                                SettingsRow.Value(
                                    AppIcons.Calendar,
                                    stringResource(Res.string.ledger_book_public_from),
                                    "book_public_from_${book.id}",
                                    book.publicFrom?.let { formatDate(it) } ?: stringResource(Res.string.ledger_book_public_all),
                                    maxLines = Int.MAX_VALUE,
                                ) { picking = book.id }
                            } else {
                                null
                            },
                        )
                    },
                ),
            )
        }
        books.firstOrNull { it.id == picking }?.let { book ->
            DateDialog(
                book.publicFrom?.let(LocalDate::parse) ?: LocalDate.now(),
                stringResource(Res.string.ledger_book_public_from),
                onDismiss = { picking = null },
            ) { day ->
                picking = null
                scope.launch { container.ledger.editor?.saveBook(book.copy(visibility = "public", publicFrom = day.toString())) }
            }
        }
}
