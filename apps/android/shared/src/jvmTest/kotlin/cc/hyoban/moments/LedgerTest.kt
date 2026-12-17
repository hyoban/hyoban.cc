package cc.hyoban.moments

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import cc.hyoban.moments.ledger.Account
import cc.hyoban.moments.ledger.AccountKind
import cc.hyoban.moments.ledger.Book
import cc.hyoban.moments.ledger.Category
import cc.hyoban.moments.ledger.CategoryType
import cc.hyoban.moments.ledger.DISCOUNT_CATEGORY
import cc.hyoban.moments.ledger.FEE_CATEGORY
import cc.hyoban.moments.ledger.Flow
import cc.hyoban.moments.ledger.UNCATEGORIZED_EXPENSE
import cc.hyoban.moments.ledger.UNCATEGORIZED_INCOME
import cc.hyoban.moments.ledger.comparedUntil
import cc.hyoban.moments.ledger.Spread
import cc.hyoban.moments.ledger.Summary
import cc.hyoban.moments.ledger.spreadEntries
import cc.hyoban.moments.ledger.monthlyAverage
import cc.hyoban.moments.ledger.ICostBackup
import cc.hyoban.moments.ledger.ICostImport
import cc.hyoban.moments.ledger.ICostRow
import cc.hyoban.moments.ledger.noteWithTags
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Rates
import cc.hyoban.moments.ledger.Reimburse
import cc.hyoban.moments.ledger.TransferType
import cc.hyoban.moments.ledger.Split
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ledger.Xlsx
import cc.hyoban.moments.data.money.formatCents
import cc.hyoban.moments.data.money.formatMoney
import cc.hyoban.moments.ledger.parseCents
import cc.hyoban.moments.ledger.netAssetsByMonth
import cc.hyoban.moments.ledger.runningTotals
import cc.hyoban.moments.ledger.summarize
import cc.hyoban.moments.ledger.weekdayAverages
import java.time.YearMonth
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import cc.hyoban.moments.ui.ledger.LedgerFilter
import cc.hyoban.moments.ui.ledger.filterBills
import cc.hyoban.moments.ui.ledger.parseAmount
import cc.hyoban.moments.ui.ledger.typeKey
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory

class LedgerTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val header = listOf("日期", "类型", "金额", "一级分类", "二级分类", "账户1", "账户2", "备注", "货币", "标签", "账本", "退款", "优惠", "手续费")
    private val rates = Rates.EMPTY.with(mapOf("SGD" to mapOf(LocalDate.of(2025, 1, 1) to 0.2), "HKD" to mapOf(LocalDate.of(2025, 1, 1) to 1.0)))

    private fun row(date: String, type: String, amount: String, category: String = "", sub: String = "", account: String = "", account2: String = "",
        note: String = "", currency: String = "CNY", tags: String = "", book: String = "默认账本", refund: String = "", discount: String = "") =
        listOf(date, type, amount, category, sub, account, account2, note, currency, tags, book, refund, discount, "")

    private var next = 0
    private fun read(vararg rows: List<String>, existing: Ledger = Ledger()) =
        ICostImport.read(listOf(header) + rows.toList(), zone, rates, existing) { "id${next++}" }

    private fun ledgerOf(result: ICostImport.Result) = Ledger(result.books, result.accounts, result.categories, result.txns.sortedByDescending { it.time }, rates)

    @Test fun parsesAmountsToCents() {
        assertEquals(876L, parseCents("-8.76"))
        assertEquals(584L, parseCents("5.840000000000003"))
        assertEquals(250000L, parseCents("-2500.00"))
        assertNull(parseCents(""))
        assertEquals("1,234.50", formatCents(123450))
        assertEquals("12", formatCents(1200))
        assertEquals("-HK$8.76", formatMoney(-876, "HKD"))
    }

    @Test fun readsSplitsAndTags() {
        assertEquals(listOf("红包" to 2389L, "中国银行 储蓄卡4049" to 1L), ICostImport.parseSplits("红包[-23.89]/中国银行 储蓄卡4049[-0.01]"))
        assertEquals(listOf("京东", "已卖出"), ICostImport.parseTags("#京东 #已卖出"))
        assertEquals(listOf("a", "b"), ICostImport.parseTags("#a#b"))
        assertEquals("午饭 #京东 #已卖出", noteWithTags(" 午饭 ", listOf("京东", "#已卖出", "京东")))
        assertEquals("#京东", noteWithTags("", listOf("京东")))
        assertEquals("买了 #京东", noteWithTags("买了 #京东", listOf("京东")))
        assertEquals(2, Xlsx.columnOf("C12"))
        assertEquals(26, Xlsx.columnOf("AA3"))
    }

    @Test fun guessesAccountKinds() {
        assertEquals(AccountKind.CREDIT, ICostImport.kindOf("花呗", false))
        assertEquals(AccountKind.LOAN, ICostImport.kindOf("车贷", false))
        assertEquals(AccountKind.INVESTMENT, ICostImport.kindOf("余额宝", false))
        assertEquals(AccountKind.DEBIT, ICostImport.kindOf("中国银行 储蓄卡4049", false))
        assertEquals(AccountKind.WALLET, ICostImport.kindOf("微信余额（hyoban）", false))
        assertEquals(AccountKind.STORED, ICostImport.kindOf("京东卡", false))
        assertEquals(AccountKind.PERSON, ICostImport.kindOf("妈", true))
    }

    @Test fun matchesRefundsAndFoldsTheirSurplus() {
        val result = read(
            row("2025/01/03 08:54", "支出", "-183", "人情", "家人", "中国银行 储蓄卡4049", tags = "#妈-抖音", refund = "188.84"),
            row("2025/01/07 16:47", "支出", "-366", "人情", "家人", "中国银行 储蓄卡4049", refund = "188"),
            row("2025/01/08 20:31", "退款入账", "188.84", "人情", "家人", "微信余额（hyoban）"),
            row("2025/01/08 20:31", "退款收入", "5.840000000000003", "人情", "家人", "微信余额（hyoban）"),
            row("2025/01/14 09:01", "退款入账", "188", "人情", "家人", "微信余额（hyoban）"),
        )
        assertEquals(4, result.txns.size)
        assertEquals(2, result.report.refundsMatched)
        assertEquals(1, result.report.folded)
        val ledger = ledgerOf(result)
        val first = result.txns.first { it.amount == 18300L }
        assertEquals(first.id, result.txns.first { it.amount == 18884L }.related)
        // 183 spent and 188.84 back: nothing spent in the end, and 5.84 earned.
        val summary = summarize(ledger.entries.filter { it.txn.id == first.id || it.txn.related == first.id }, ledger.rates, "CNY", null, null)
        assertEquals(0L, summary.expense)
        assertEquals(584L, summary.income)
        assertEquals(-18300L + 18884L + 0L, ledger.balances.getValue(result.accounts.first { it.name.startsWith("中国") }.id) + 36600 + ledger.balances.getValue(result.accounts.first { it.name.startsWith("微信") }.id) - 18800)
    }

    @Test fun aRefundComesOffItsExpensesDayNotItsOwn() {
        val ledger = ledgerOf(read(
            row("2025/08/14 21:07", "支出", "-1000", "购车", account = "中国银行 储蓄卡4049", refund = "400"),
            row("2026/07/11 23:11", "退款入账", "400", "购车", account = "微信余额（hyoban）"),
            row("2026/07/12 10:00", "支出", "-50", "停车", account = "中国银行 储蓄卡4049"),
        ))
        val of = { year: Int -> summarize(ledger.entries, ledger.rates, "CNY", LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1)) }
        assertEquals(60000L, of(2025).expense)
        assertEquals(60000L, of(2025).expenseByDay.getValue(LocalDate.of(2025, 8, 14)))
        assertEquals(5000L, of(2026).expense)
        assertEquals(0L, of(2026).income)
    }

    @Test fun foldsTransferDiscountsAndConvertsCurrencies() {
        val result = read(
            row("2025/02/09 17:40", "还款", "658.33", "还款", "", "余额宝", "花呗", discount = "2.08"),
            row("2025/02/09 17:40", "还款优惠", "2.08", "还款", "", "余额宝"),
            row("2025/01/31 12:50", "转账", "100", "转账", "", "OCBC 360", "中国银行 储蓄卡4049", currency = "SGD"),
            row("2025/02/01 12:00", "支出", "-10", "三餐", "", "OCBC 360", currency = "SGD"),
            row("2025/02/02 12:00", "支出", "-10", "三餐", "", "中国银行 储蓄卡4049"),
        )
        assertEquals(1, result.report.folded)
        val repay = result.txns.first { it.transfer == TransferType.REPAY }
        assertEquals(208L, repay.discount)
        assertEquals(result.accounts.first { it.name == "余额宝" }.id, repay.discountAccount)
        val transfer = result.txns.first { it.currency == "SGD" && it.kind == TxnKind.TRANSFER }
        // 100 SGD at 0.2 SGD to the yuan.
        assertEquals(50000L, transfer.toAmount)
        val ledger = ledgerOf(result)
        val bank = result.accounts.first { it.name.startsWith("中国") }
        assertEquals("CNY", bank.currency)
        assertEquals(50000L - 1000L, ledger.balances[bank.id])
        val huabei = result.accounts.first { it.name == "花呗" }
        assertEquals(AccountKind.CREDIT, huabei.kind)
        assertEquals(65833L, ledger.balances[huabei.id])
        // The discount is earned.
        assertEquals(208L, ledger.entries.filter { it.flow == Flow.INCOME }.sumOf { it.amount })
    }

    @Test fun matchesReimbursementsAndLoans() {
        val result = read(
            row("2025/12/13 20:43", "已报销", "-108", "入职", "", "SafePal", note = "体检"),
            row("2025/12/23 13:58", "报销入账", "108", "入职", "", "招商银行 储蓄卡 2857"),
            row("2026/03/18 20:41", "借出", "20000", "转账", "", "中国银行 储蓄卡4049", "姐"),
            row("2026/01/01 22:59", "借入", "6000", "转账", "", "姐", "中国银行 储蓄卡4049"),
            row("2025/11/29 20:01", "支出", "-18", "饮料", "", "中国银行 储蓄卡4049[-0.01]/红包[-17.99]"),
        )
        val expense = result.txns.first { it.kind == TxnKind.EXPENSE && it.reimburse == Reimburse.DONE }
        assertEquals(expense.id, result.txns.first { it.kind == TxnKind.REIMBURSEMENT }.related)
        val ledger = ledgerOf(result)
        // Reimbursed in full: none of it is one's own spending.
        assertEquals(1800L, ledger.entries.filter { it.flow == Flow.EXPENSE }.sumOf { it.amount })
        val sister = result.accounts.first { it.name == "姐" }
        assertEquals(AccountKind.PERSON, sister.kind)
        assertEquals(2000000L - 600000L, ledger.balances[sister.id])
        val split = result.txns.first { it.splits.isNotEmpty() }
        assertEquals(listOf(1L, 1799L), split.splits.map { it.amount })
        assertNull(split.account)
    }

    @Test fun replacingKeepsWhatThePhoneSaid() {
        val first = read(row("2025/01/02 18:10", "支出", "-4.28", "饮料", "", "钱包", note = "奶茶"))
        val book = first.books.single().copy(visibility = "public", publicFrom = "2025-01-01")
        val bill = first.txns.single().copy(visibility = "private", published = "{}", carrier = "m1")
        val ledger = ledgerOf(first).copy(books = listOf(book), txns = listOf(bill))
        val replaced = ICostImport.keeping(
            read(
                row("2025/01/02 18:10", "支出", "-4.28", "饮料", "", "钱包", note = "奶茶"),
                row("2025/01/03 18:10", "支出", "-5", "饮料", "", "钱包"),
            ),
            ledger,
        )
        assertEquals(listOf(book), replaced.books.map { it.copy(position = book.position) })
        assertTrue(replaced.categories.all { it.book == book.id })
        val kept = replaced.txns.single { it.id == bill.id }
        assertEquals(book.id, kept.book)
        assertEquals("private", kept.visibility)
        assertEquals("{}", kept.published)
        assertEquals("m1", kept.carrier)
        val fresh = replaced.txns.single { it.id != bill.id }
        assertEquals(book.id, fresh.book)
        assertNull(fresh.published)
    }

    @Test fun leavesOutWhatIsAlreadyThere() {
        val first = read(row("2025/01/02 18:10", "支出", "-4.28", "饮料", "", "中国银行 储蓄卡4049", note = "山楂莓莓"))
        val again = read(
            row("2025/01/02 18:10", "支出", "-4.28", "饮料", "", "中国银行 储蓄卡4049", note = "山楂莓莓"),
            row("2025/01/03 18:10", "支出", "-5", "饮料", "", "中国银行 储蓄卡4049"),
            existing = ledgerOf(first),
        )
        assertEquals(1, again.report.duplicates)
        assertEquals(1, again.txns.size)
        assertEquals(0, again.accounts.size)
        assertEquals(0, again.categories.size)
        assertEquals(first.categories.single().id, again.txns.single().category)
    }

    @Test fun leavesOutABillWrittenHereOfTheSamePayment() {
        val first = read(row("2025/01/02 08:00", "支出", "-1", "饮料", "", "中国银行 储蓄卡4049"))
        val ledger = ledgerOf(first)
        val book = ledger.books.single().id
        // Written from 自动记账 at the payment's second, with its own note and another account.
        val at = LocalDateTime.of(2025, 1, 2, 18, 10, 41).atZone(zone).toInstant().toEpochMilli()
        val here = Txn("here", book, TxnKind.EXPENSE, at, 480, 428, "CNY", note = "某某茶饮(某某店)外卖订单")
        val again = read(
            row("2025/01/02 18:10", "支出", "-4.28", "饮料", "", "中国银行 储蓄卡4049", note = "山楂莓莓"),
            // Another of the same amount within the ten minutes, with only one bill here for both.
            row("2025/01/02 18:15", "支出", "-4.28", "饮料", "", "中国银行 储蓄卡4049"),
            row("2025/01/02 18:40", "支出", "-4.28", "饮料", "", "中国银行 储蓄卡4049"),
            row("2025/01/02 18:10", "支出", "-4.29", "饮料", "", "中国银行 储蓄卡4049"),
            existing = ledger.copy(txns = listOf(here) + ledger.txns),
        )
        assertEquals(1, again.report.duplicates)
        assertEquals(3, again.txns.size)
        assertTrue(again.txns.none { it.id == "here" })
    }

    @Test fun aLaterExportAddsOnlyWhatIsNewAndKeepsItsLinks() {
        val expense = row("2025/01/03 08:54", "支出", "-183", "人情", "家人", "中国银行 储蓄卡4049", refund = "188.84")
        val repay = row("2025/02/09 17:40", "还款", "658.33", "还款", "", "余额宝", "花呗", discount = "2.08")
        val stray = row("2025/02/10 10:00", "转账优惠", "1.5", "转账", "", "余额宝")
        val first = read(expense, repay, row("2025/02/09 17:40", "还款优惠", "2.08", "还款", "", "余额宝"), stray)
        val ledger = ledgerOf(first)
        // The refund arrives later, in a later export that has everything the first had.
        val again = read(
            expense,
            repay,
            row("2025/02/09 17:40", "还款优惠", "2.08", "还款", "", "余额宝"),
            stray,
            row("2025/01/08 20:31", "退款入账", "188.84", "人情", "家人", "微信余额（hyoban）"),
            row("2025/01/08 20:31", "退款收入", "5.84", "人情", "家人", "微信余额（hyoban）"),
            existing = ledger,
        )
        assertEquals(3, again.report.duplicates)
        val refund = again.txns.single()
        assertEquals(TxnKind.REFUND, refund.kind)
        assertEquals(first.txns.first { it.kind == TxnKind.EXPENSE }.id, refund.related)
        assertEquals(1, again.report.refundsMatched)
        // Importing the same export a third time adds nothing.
        val merged = Ledger(ledger.books, ledger.accounts + again.accounts, ledger.categories + again.categories, (ledger.txns + again.txns).sortedByDescending { it.time }, rates)
        assertEquals(0, read(expense, repay, stray, existing = merged).txns.size)
    }

    @Test fun everyBookSumsCategoriesOfTheSameNameTogether() {
        val result = read(
            row("2025/01/02 12:00", "支出", "-10", "三餐", "沙县小吃", "中国银行 储蓄卡4049"),
            row("2025/01/03 12:00", "支出", "-20", "三餐", "", "中国银行 储蓄卡4049", book = "旅游账本"),
            row("2025/01/04 12:00", "支出", "-5", "饮料", "", "中国银行 储蓄卡4049", book = "旅游账本"),
        )
        val ledger = ledgerOf(result).copy(allBooks = true)
        assertEquals(2, ledger.shownBooks.size)
        val summary = summarize(ledger.entries, ledger.rates, "CNY", null, null, ledger::topCategoryName)
        assertEquals(listOf("三餐" to 3000L, "饮料" to 500L), summary.expenseByCategory)
    }

    @Test fun runningTotalsStopAtToday() {
        val start = LocalDate.of(2025, 1, 1)
        val days = mapOf(start to 100L, start.plusDays(2) to 50L, start.plusDays(5) to 7L)
        assertEquals(listOf(100L, 100L, 150L), runningTotals(days, start, start.plusMonths(1), until = start.plusDays(2)))
        assertEquals(31, runningTotals(days, start, start.plusMonths(1)).size)
    }

    @Test fun weekdayAveragesCountDaysWithNothingSpent() {
        // 2025-01-06 and 13 are Mondays; nothing on the 13th.
        val days = mapOf(LocalDate.of(2025, 1, 6) to 100L, LocalDate.of(2025, 1, 7) to 30L)
        val averages = weekdayAverages(days, LocalDate.of(2025, 1, 6), LocalDate.of(2025, 1, 20))
        assertEquals(listOf(50L, 15L, 0L, 0L, 0L, 0L, 0L), averages)
    }

    @Test fun monthlyAveragesCountWholeMonthsFromTheFirstBill() {
        val first = LocalDate.of(2025, 6, 20)
        val year = LocalDate.of(2025, 1, 1)
        val days = mapOf(first to 100L, LocalDate.of(2025, 7, 1) to 200L, LocalDate.of(2025, 8, 31) to 300L, LocalDate.of(2025, 9, 2) to 9000L)
        val average = { today: LocalDate -> monthlyAverage(days, first, year, year.plusYears(1), today) }
        assertEquals(200L, average(LocalDate.of(2025, 9, 15)))
        assertEquals(null, average(LocalDate.of(2025, 6, 30)))
        // The whole year once it is over, its months with nothing too.
        assertEquals(9600L / 7, average(LocalDate.of(2026, 2, 1)))
        assertEquals(9600L / 7, monthlyAverage(days, first, null, null, LocalDate.of(2026, 1, 1)))
        assertEquals(null, monthlyAverage(days, first, year.plusYears(1), year.plusYears(2), LocalDate.of(2026, 1, 10)))
    }

    @Test fun aStretchOverIsComparedWithAllOfTheLast() {
        fun month(start: LocalDate, today: LocalDate) = comparedUntil(start.minusMonths(1), start, start.plusMonths(1), today)
        fun year(start: LocalDate, today: LocalDate) = comparedUntil(start.minusYears(1), start, start.plusYears(1), today)
        val february = LocalDate.of(2025, 2, 1)
        val march = LocalDate.of(2025, 3, 1)
        assertEquals(february, month(february, LocalDate.of(2025, 5, 1)))
        assertEquals(february, month(february, LocalDate.of(2025, 2, 28)))
        assertEquals(LocalDate.of(2025, 1, 11), month(february, LocalDate.of(2025, 2, 10)))
        assertEquals(march, month(march, LocalDate.of(2025, 3, 30)))
        assertEquals(null, month(march, LocalDate.of(2025, 2, 28)))
        // After a leap day, the same date a year before.
        assertEquals(LocalDate.of(2024, 12, 16), year(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 15)))
        assertEquals(LocalDate.of(2025, 1, 1), year(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 3, 1)))
    }

    @Test fun aSpreadExpenseCountsOnTheDaysItIsFor() {
        fun at(date: LocalDate) = date.atTime(12, 0).toInstant(java.time.ZoneOffset.ofHours(8)).toEpochMilli()
        val bought = LocalDate.of(2025, 3, 10)
        // Renewed before the year is over, each for its own year.
        val first = Txn("first", "car", TxnKind.EXPENSE, at(bought), 480, 365_01, "CNY", spreadFrom = "2025-03-10", spreadTo = "2026-03-09")
        val renewed = Txn("renewed", "car", TxnKind.EXPENSE, at(LocalDate.of(2026, 2, 20)), 480, 730_00, "CNY", spreadFrom = "2026-03-10", spreadTo = "2027-03-09")
        val wash = Txn("wash", "car", TxnKind.EXPENSE, at(LocalDate.of(2026, 2, 21)), 480, 30_00, "CNY")
        val ledger = Ledger(listOf(Book("car", "车")), emptyList(), emptyList(), listOf(wash, renewed, first), rates)
        fun sums(today: LocalDate, start: LocalDate?, end: LocalDate?) = summarize(spreadEntries(ledger, today), rates, "CNY", start, end)
        val later = LocalDate.of(2030, 1, 1)

        val year = sums(later, bought, bought.plusYears(1))
        assertEquals(365_01L + 30_00, year.expense)
        assertEquals(year.expense, year.expenseByDay.values.sum())
        assertEquals(365, year.expenseByDay.size)
        assertEquals(730_00L, sums(later, bought.plusYears(1), bought.plusYears(2)).expense)
        // The calendar years add up to what was paid, to the cent.
        assertEquals(365_01L + 730_00 + 30_00, (2025..2027).sumOf { sums(later, LocalDate.of(it, 1, 1), LocalDate.of(it + 1, 1, 1)).expense })
        // Only up to today, over all time too, and nothing of one that has not begun.
        assertEquals(10_00L, sums(bought.plusDays(9), null, null).expense - 30_00)
        // The bills themselves stay whole on their days.
        assertEquals(730_00L + 30_00, summarize(ledger.entries, rates, "CNY", LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1)).expense)

        val listed = { period: String, spread: Boolean ->
            filterBills(ledger, LedgerFilter(period = period, spread = spread), "", emptyMap(), emptyList(), later).map { it.id }
        }
        assertEquals(listOf("wash", "renewed"), listed("2026-02", false))
        assertEquals(listOf("wash", "first"), listed("2026-02", true))
        assertEquals(listOf("renewed", "first"), listed("2026-03", true))
        assertEquals(listOf("renewed"), listed("2027", true))
    }

    @Test fun aRefundIsSpreadWithItsExpense() {
        val day = LocalDate.of(2025, 1, 1)
        fun at(date: LocalDate) = date.atTime(12, 0).toInstant(java.time.ZoneOffset.ofHours(8)).toEpochMilli()
        val car = Txn("car", "car", TxnKind.EXPENSE, at(day), 480, 100_01, "CNY", spreadFrom = "2025-01-01", spreadTo = "2026-12-31")
        val sold = Txn("sold", "car", TxnKind.REFUND, at(LocalDate.of(2026, 12, 31)), 480, 40_00, "CNY", related = "car")
        fun expense(txns: List<Txn>, start: LocalDate?, end: LocalDate?): Summary {
            val ledger = Ledger(listOf(Book("car", "车")), emptyList(), emptyList(), txns, rates)
            return summarize(spreadEntries(ledger, LocalDate.of(2030, 1, 1)), rates, "CNY", start, end)
        }
        assertEquals(60_01L, expense(listOf(sold, car), null, null).expense)
        assertEquals(30_00L, expense(listOf(sold, car), day, day.plusYears(1)).expense)
        // Returned whole, nothing is left of it on any day.
        assertTrue(expense(listOf(sold.copy(amount = 100_01), car), null, null).expenseByDay.values.all { it == 0L })
    }

    @Test fun anExpenseSpreadUpToTodayIsSharedByTheDaysSoFar() {
        val bought = LocalDate.of(2025, 1, 1)
        val car = Txn("car", "car", TxnKind.EXPENSE, bought.atTime(12, 0).toInstant(java.time.ZoneOffset.ofHours(8)).toEpochMilli(), 480, 730_00, "CNY", spreadFrom = "2025-01-01")
        val ledger = Ledger(listOf(Book("car", "车")), emptyList(), emptyList(), listOf(car), rates)
        fun first(today: LocalDate) = summarize(spreadEntries(ledger, today), rates, "CNY", bought, bought.plusYears(1)).expense
        fun all(today: LocalDate) = summarize(spreadEntries(ledger, today), rates, "CNY", null, null).expense
        // All of it counts whatever the day, each day's share less as the days go on.
        assertEquals(730_00L, first(LocalDate.of(2025, 6, 30)))
        assertEquals(365_00L, first(LocalDate.of(2026, 12, 31)))
        assertEquals(730_00L, all(LocalDate.of(2026, 12, 31)))
        // Told apart from one with days of its own, the statistics and their lists can leave it out.
        val insurance = car.copy(id = "insurance", spreadTo = "2025-12-31")
        val both = ledger.copy(txns = listOf(car, insurance))
        val later = LocalDate.of(2026, 12, 31)
        assertEquals(listOf(true, false), spreadEntries(both, later).sortedBy { it.txn.id }.map { it.spread?.open })
        val listed = { open: Boolean ->
            filterBills(both, LedgerFilter(period = "2025", spread = true, openSpread = open), "", emptyMap(), emptyList(), later).map { it.id }
        }
        assertEquals(listOf("car", "insurance"), listed(true))
        assertEquals(listOf("insurance"), listed(false))
        // Nothing before it begins.
        assertEquals(0L, all(LocalDate.of(2024, 12, 31)))
    }

    @Test fun whatASpreadExpenseComesToAMonth() {
        val start = LocalDate.of(2025, 3, 10)
        assertEquals(100_00L, Spread(start, start.plusYears(1).minusDays(1)).monthly(1200_00))
        assertEquals(1666_66L, Spread(start, start.plusYears(10).minusDays(1)).monthly(200_000_00))
        assertEquals(304_38L, Spread(start, start.plusDays(99)).monthly(1000_00))
        assertEquals(null, Spread(start, start.plusDays(9)).monthly(1000_00))
    }

    @Test fun listsTheBillsOfNoCategoryAndOfFeesAlone() {
        val category = Category("food", "book", CategoryType.EXPENSE, "三餐")
        val txns = listOf(
            Txn("spent", "book", TxnKind.EXPENSE, 4, 480, 100, "CNY"),
            Txn("earned", "book", TxnKind.INCOME, 3, 480, 100, "CNY"),
            Txn("meal", "book", TxnKind.EXPENSE, 2, 480, 100, "CNY", category = "food"),
            Txn("moved", "book", TxnKind.TRANSFER, 1, 480, 100, "CNY", fee = 5),
            Txn("free", "book", TxnKind.TRANSFER, 0, 480, 100, "CNY"),
        )
        val ledger = Ledger(listOf(Book("book", "账本")), emptyList(), listOf(category), txns, rates)
        val ids = { of: String -> filterBills(ledger, LedgerFilter(category = of), "", emptyMap(), emptyList()).map { it.id } }
        assertEquals(listOf("spent"), ids(UNCATEGORIZED_EXPENSE))
        assertEquals(listOf("earned"), ids(UNCATEGORIZED_INCOME))
        assertEquals(listOf("moved"), ids(FEE_CATEGORY))
        assertEquals(emptyList<String>(), ids(DISCOUNT_CATEGORY))
        assertEquals(listOf("meal"), ids("food"))
    }

    @Test fun netAssetsAreTakenBackMonthByMonth() {
        val result = read(
            row("2025/01/10 12:00", "收入", "1000", "工资", "", "中国银行 储蓄卡4049"),
            row("2025/02/10 12:00", "支出", "-300", "三餐", "", "中国银行 储蓄卡4049"),
            row("2025/03/10 12:00", "支出", "-200", "三餐", "", "中国银行 储蓄卡4049"),
        )
        val ledger = ledgerOf(result)
        val months = netAssetsByMonth(ledger, "CNY", 4, today = LocalDate.of(2025, 3, 20))
        assertEquals(listOf(YearMonth.of(2024, 12), YearMonth.of(2025, 1), YearMonth.of(2025, 2), YearMonth.of(2025, 3)), months.map { it.first })
        assertEquals(listOf(0L, 100000L, 70000L, 50000L), months.map { it.second })
    }

    /** The whole of a real export, when `ICOST_EXPORT` names one; it stays out of the repository. */
    @Test fun picksTheMostUsedAccountsFirst() {
        val accounts = listOf(Account("a", "现金", position = 0), Account("b", "储蓄卡", position = 1), Account("c", "信用卡", position = 2), Account("d", "旧卡", archived = true))
        val txns = listOf(
            Txn("1", "book", TxnKind.EXPENSE, 3, 480, 100, "CNY", account = "c"),
            Txn("2", "book", TxnKind.TRANSFER, 2, 480, 100, "CNY", account = "b", toAccount = "c"),
            Txn("3", "book", TxnKind.EXPENSE, 1, 480, 100, "CNY", splits = listOf(Split("b", 50), Split("d", 50))),
            Txn("4", "book", TxnKind.EXPENSE, 0, 480, 100, "CNY", account = "c"),
        )
        assertEquals(listOf("c", "b", "a"), Ledger(accounts = accounts, txns = txns).accountsByUse.map { it.id })
    }

    @Test fun picksTheMostUsedCategoriesAndCurrenciesFirst() {
        val categories = listOf(Category("food", "book", CategoryType.EXPENSE, "餐饮"), Category("snack", "book", CategoryType.EXPENSE, "零食", parent = "food"))
        val txns = listOf(
            Txn("1", "book", TxnKind.EXPENSE, 2, 480, 100, "JPY", category = "snack", place = "p1"),
            Txn("2", "book", TxnKind.EXPENSE, 1, 480, 100, "JPY", category = "food", place = "p1"),
            Txn("3", "book", TxnKind.EXPENSE, 0, 480, 100, "ISK", place = "p2"),
        )
        val ledger = Ledger(categories = categories, txns = txns)
        assertEquals(mapOf("food" to 2, "snack" to 1), ledger.categoryUses)
        assertEquals(listOf("JPY", "ISK", "CNY", "USD"), ledger.currenciesByUse.take(4))
    }

    @Test
    fun packedRatesMatchBundledJson() {
        val fromJson = File("../app/src/main/assets/ledger-rates.json").readText().let(Rates::parseSeries)
        val fromBin = Rates.readBundled()
        assertEquals(fromJson, fromBin)
    }

    @Test fun readsARealExport() {
        val path = System.getenv("ICOST_EXPORT")
        assumeTrue(path != null && File(path).exists())
        val table = File(path!!).inputStream().use(Xlsx::read)
        val bundled = File("../app/src/main/assets/ledger-rates.json").readText().let(Rates::parseSeries)
        val result = ICostImport.read(table, zone, Rates.EMPTY.with(bundled)) { "id${next++}" }
        println(result.report)
        result.accounts.forEach { println("${it.name}\t${it.kind}\t${it.currency}") }
        val ledger = Ledger(result.books, result.accounts, result.categories, result.txns.sortedByDescending { it.time }, Rates.EMPTY.with(bundled))
        result.books.forEach { book ->
            val s = summarize(ledger.entries.filter { it.txn.book == book.id }, ledger.rates, book.currency, null, null)
            println("${book.name}\texpense ${formatCents(s.expense)}\tincome ${formatCents(s.income)}\tunconverted ${s.unconverted}")
        }
        assertEquals(0, result.report.skipped.size)
        assertNotNull(result.txns.firstOrNull())
    }

    @Test
    fun keypadTypesAmounts() {
        fun typed(keys: String) = keys.fold("") { text, key -> typeKey(text, key) }
        assertEquals("12.5", typed("12.5"))
        assertEquals("0.5", typed(".5"))
        assertEquals("12.34", typed("12.345"))
        assertEquals("1.2", typed("1..2"))
        assertEquals("5", typed("05"))
        assertEquals("", typed("+"))
        assertEquals("12-3", typed("12+-3"))
        assertEquals("12+0.5", typed("12+.5"))
        assertEquals(1150L, parseAmount(typed("12-0.5")))
    }

    /** A record of iCost's database, its time an offset in minutes from a fixed day. */
    private fun record(id: String, type: Int, price: String, minutes: Int, ext: String = "{}", vararg columns: Pair<String, String?>): ICostRow =
        mapOf(
            "pKey" to id, "type" to "$type", "price" to price, "currency" to "CNY",
            "time" to "${1_790_000_000_000L + minutes * 60_000L}", "remark" to "", "mutipleBookPkey" to "", "extendedData" to ext,
        ) + columns

    private fun asset(id: String, name: String, type: Int, price: String, deposit: Int = 1, vararg flags: String): ICostRow =
        mapOf("pKey" to id, "accountName" to name, "classifyName" to name, "accountType" to "$type", "depositType" to "$deposit", "price" to price, "currency" to "CNY") +
            flags.map { it to "1" }

    private val backup = ICostBackup.Tables(
        books = listOf(mapOf("pKey" to "trip", "title" to "旅行账本", "currency" to "", "isArchived" to "0")),
        defaultBook = mapOf("title" to "默认账本", "currency" to "CNY"),
        accounts = listOf(
            // An old card hidden in iCost, one of the name in use after it.
            asset("old", "信用卡", 1, "0", 1, "isHidden", "isHiddenCount"),
            asset("cash", "现金", 0, "50"),
            asset("bank", "储蓄卡  ", 0, "1000.5"),
            asset("card", "信用卡", 1, "-80"),
            asset("lent", "小明", 2, "30", deposit = 1),
        ),
        categories = listOf(
            mapOf("pKey" to "food", "title" to "餐饮", "releatedTypePkey" to ""),
            mapOf("pKey" to "snack", "title" to "零食", "releatedTypePkey" to "food"),
            mapOf("pKey" to "salary", "title" to "工资", "releatedTypePkey" to ""),
            mapOf("pKey" to "work", "title" to "差旅", "releatedTypePkey" to ""),
        ),
        tags = listOf(mapOf("pKey" to "t1", "title" to "周末")),
        records = listOf(
            record("r1", 1, "500", 0, columns = arrayOf("typePkey" to "salary", "accountID" to "bank")),
            // One meal paid from two accounts, its parts in their own records.
            record("r2", 0, "30", 10, """{"combinationFlag":1,"combinationRelatedPkey":"r2a,r2b","tagKeys":"t1"}""", "typePkey" to "snack", "remark" to "零食"),
            record("r2a", 0, "20", 10, """{"combinationRelatedPkey":"r2"}""", "typePkey" to "snack", "accountID" to "cash"),
            record("r2b", 0, "10", 10, """{"combinationRelatedPkey":"r2"}""", "typePkey" to "snack", "accountID" to "card"),
            // Refunded past what it cost: the refund holds it all, 退款收入 the excess again.
            record("r3", 0, "40", 20, """{"refundRelatedPkey":"g1","refundPrice":"45"}""", "typePkey" to "food", "accountID" to "card"),
            record("r4", 5, "45", 30, """{"refundRelatedPkey":"g1"}""", "typePkey" to "food", "typeIconTitle" to "退款入账", "accountID" to "card"),
            record("r5", 5, "5", 30, """{"refundRelatedPkey":"g1"}""", "typePkey" to "salary", "typeIconTitle" to "退款收入", "accountID" to "card"),
            // A repayment with a discount iCost writes as a record of its own.
            record("r6", 3, "50", 40, """{"discountRelatedPkey":"r7"}""", "typeIconTitle" to "还款", "fromAccountID" to "bank", "toAccountID" to "card"),
            record("r7", 3, "2", 40, "{}", "typeIconTitle" to "还款优惠", "accountID" to "card"),
            record("r8", 3, "30", 50, "{}", "typeIconTitle" to "转账", "fromAccountID" to "cash", "toAccountID" to "lent"),
            // An expense claimed and paid back, in the travel book.
            record("r9", 4, "100", 60, """{"claimId":"c1","claimStatusType":1}""", "typePkey" to "work", "mutipleBookPkey" to "trip", "accountID" to "bank", "fromAccountID" to "bank", "toAccountID" to "bank"),
            record("r10", 4, "100", 70, """{"claimId":"c1","claimStatusType":2}""", "typeIconTitle" to "报销入账", "mutipleBookPkey" to "trip", "fromAccountID" to "bank", "toAccountID" to "bank"),
            record("r11", 2, "12", 80, "{}", "accountID" to "cash"),
        ),
    )

    @Test fun readsAnICostBackup() {
        val result = ICostBackup.read(backup, zone, Rates.EMPTY) { "id${next++}" }
        val ledger = Ledger(result.books, result.accounts, result.categories, result.txns.sortedByDescending { it.time })
        fun account(name: String) = result.accounts.single { it.name == name }
        fun bill(amount: Long, kind: TxnKind) = result.txns.single { it.amount == amount && it.kind == kind }

        assertEquals(listOf("默认账本", "旅行账本"), result.books.map { it.name })
        assertEquals(AccountKind.CREDIT, account("信用卡").kind)
        assertEquals(false, account("信用卡").archived)
        assertEquals(true, account("信用卡").counted)
        assertEquals(AccountKind.PERSON, account("小明").kind)

        val meal = bill(3000, TxnKind.EXPENSE)
        assertEquals(listOf(Split(account("现金").id, 2000), Split(account("信用卡").id, 1000)), meal.splits)
        assertEquals("零食 #周末", meal.note)
        assertEquals("餐饮 › 零食", ledger.categoryPath(meal.category))

        val refund = bill(4500, TxnKind.REFUND)
        assertEquals(bill(4000, TxnKind.EXPENSE).id, refund.related)
        assertTrue(result.txns.none { it.amount == 500L && it.kind == TxnKind.INCOME })

        val repay = bill(5000, TxnKind.TRANSFER)
        assertEquals(TransferType.REPAY, repay.transfer)
        assertEquals(200L, repay.discount)
        assertEquals(account("信用卡").id, repay.discountAccount)
        assertEquals(TransferType.LEND, bill(3000, TxnKind.TRANSFER).transfer)

        val claimed = result.txns.single { it.kind == TxnKind.EXPENSE && it.reimburse == Reimburse.DONE }
        assertEquals(claimed.id, bill(10000, TxnKind.REIMBURSEMENT).related)
        assertEquals(result.books.single { it.name == "旅行账本" }.id, claimed.book)

        // Every account ends at iCost's balance, the adjustment taken into its opening.
        assertEquals(mapOf("现金" to 5000L, "储蓄卡" to 100050L, "信用卡" to -8000L, "小明" to 3000L), result.accounts.associate { it.name to ledger.balances.getValue(it.id) })
        assertEquals(8, result.txns.size)
        assertEquals(1, result.report.adjusted)
        assertEquals(2, result.report.folded)
        assertTrue(result.report.skipped.isEmpty())

        // Imported again beside itself, nothing is new.
        val again = ICostBackup.read(backup, zone, Rates.EMPTY, ledger) { "id${next++}" }
        assertEquals(0, again.txns.size)
        assertEquals(0, again.accounts.size)

        // Beside a ledger of the same bills whose accounts were never calibrated, with a bill
        // kept only here, the accounts take iCost's balances and that bill moves its account on.
        val here = Txn("here", result.books.first().id, TxnKind.EXPENSE, 1_800_000_000_000L, 480, 700, "CNY", account = account("现金").id)
        val uncalibrated = ledger.copy(accounts = ledger.accounts.map { it.copy(opening = 0) }, txns = listOf(here) + ledger.txns)
        val merged = ICostBackup.read(backup, zone, Rates.EMPTY, uncalibrated) { "id${next++}" }
        assertEquals(0, merged.txns.size)
        assertEquals(3, merged.report.calibrated)
        val after = uncalibrated.copy(accounts = uncalibrated.accounts.map { old -> merged.accounts.firstOrNull { it.id == old.id } ?: old })
        assertEquals(mapOf("现金" to 4300L, "储蓄卡" to 100050L, "信用卡" to -8000L, "小明" to 3000L), after.accounts.associate { it.name to after.balances.getValue(it.id) })
    }

    /** The whole of a real backup, when `ICOST_BACKUP` names one; it stays out of the repository. */
    @Test fun readsARealBackup() {
        val path = System.getenv("ICOST_BACKUP")
        assumeTrue(path != null && File(path).exists())
        val dir = createTempDirectory("icost").toFile()
        try {
            assertTrue(ICostBackup.isBackup(File(path!!)))
            val database = File(dir, "database.db")
            ICostBackup.unpack(File(path), database)
            val tables = BundledSQLiteDriver().open(database.path).use { connection ->
                ICostBackup.tables { sql ->
                    connection.prepare(sql).use { rows ->
                        buildList {
                            while (rows.step()) add((0 until rows.getColumnCount()).associate { rows.getColumnName(it) to if (rows.isNull(it)) null else rows.getText(it) })
                        }
                    }
                }
            }
            val bundled = File("../app/src/main/assets/ledger-rates.json").readText().let(Rates::parseSeries)
            val result = ICostBackup.read(tables, zone, Rates.EMPTY.with(bundled)) { "id${next++}" }
            println(result.report)
            val ledger = Ledger(result.books, result.accounts, result.categories, result.txns.sortedByDescending { it.time }, Rates.EMPTY.with(bundled))
            result.books.forEach { book ->
                val s = summarize(ledger.entries.filter { it.txn.book == book.id }, ledger.rates, book.currency, null, null)
                println("${book.name}\texpense ${formatCents(s.expense)}\tincome ${formatCents(s.income)}\tunconverted ${s.unconverted}")
            }
            assertEquals(0, result.report.skipped.size)
            assertEquals(0, result.report.refundsLoose)
            assertEquals(0, result.report.reimbursementsLoose)
            // Each account's balance is iCost's, those of one name summed.
            val icost = tables.accounts.groupBy { it["accountName"].orEmpty().trim().ifBlank { it["classifyName"].orEmpty().trim() } }.mapValues { (_, rows) ->
                rows.sumOf { row -> parseCents(row["price"])!!.let { if (row["price"]!!.trim().startsWith("-")) -it else it } }
            }
            result.accounts.forEach { account -> assertEquals(account.name, icost[account.name], ledger.balances.getValue(account.id)) }
            // Beside a ledger imported from an export of the same bills, when `ICOST_EXPORT` names one,
            // only what is newer than the export is new.
            val export = System.getenv("ICOST_EXPORT")?.let(::File)?.takeIf { it.exists() } ?: return
            val earlier = ICostImport.read(export.inputStream().use(Xlsx::read), zone, Rates.EMPTY.with(bundled)) { "id${next++}" }
            val existing = Ledger(earlier.books, earlier.accounts, earlier.categories, earlier.txns.sortedByDescending { it.time }, Rates.EMPTY.with(bundled))
            val merged = ICostBackup.read(tables, zone, Rates.EMPTY.with(bundled), existing) { "id${next++}" }
            println(merged.report)
            val since = earlier.txns.maxOf { it.time }
            println("new before the export's last bill: ${merged.txns.count { it.time <= since }}, after: ${merged.txns.count { it.time > since }}")
            assertEquals(0, merged.txns.count { it.time <= since })
        } finally {
            dir.deleteRecursively()
        }
    }
}
