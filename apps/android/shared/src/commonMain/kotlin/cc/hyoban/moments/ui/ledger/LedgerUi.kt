package cc.hyoban.moments.ui.ledger

import java.util.concurrent.ConcurrentHashMap

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.theme.tokens
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.ListItemDefaults
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.footprints.footprintPlace
import cc.hyoban.moments.ledger.Account
import cc.hyoban.moments.ledger.AccountKind
import cc.hyoban.moments.ledger.DISCOUNT_CATEGORY
import cc.hyoban.moments.ledger.FEE_CATEGORY
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Reimburse
import cc.hyoban.moments.ledger.TransferType
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.data.money.currencySymbol
import cc.hyoban.moments.data.money.formatMoney
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.format.formatDate
import cc.hyoban.moments.ui.format.formatDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.style.TextAlign
import cc.hyoban.moments.plugins.timeRange
import cc.hyoban.moments.ui.design.LocalContentColor
import cc.hyoban.moments.ui.design.LocalDesktop
import cc.hyoban.moments.ui.design.LocalIconSize
import cc.hyoban.moments.ui.theme.Corners

/** Where the ledger's pages lead, to each other and to the Moments' own. */
class LedgerNav(
    val bill: (String) -> Unit,
    val entry: (LedgerEntryArgs) -> Unit,
    val account: (String) -> Unit,
    val editAccount: (String?) -> Unit,
    val list: (LedgerFilter) -> Unit,
    val moment: (String) -> Unit,
    val place: (String) -> Unit,
    val trip: (String) -> Unit,
    val day: (String) -> Unit,
    /** 记账, the ledger's own settings, from its top bar. */
    val settings: () -> Unit,
    val back: () -> Unit,
)

/** What a new bill starts with: its kind, the expense it pays back, its Moment, its day. */
data class LedgerEntryArgs(
    val edit: String? = null,
    val kind: TxnKind? = null,
    val related: String? = null,
    val moment: String? = null,
    val date: String? = null,
    val account: String? = null,
    /** A payment read by 自动记账: its amount in cents, its time, its payee for the note, its category. */
    val amount: Long? = null,
    val time: Long? = null,
    val note: String? = null,
    val category: String? = null,
    /** When what it paid for ended, epoch milliseconds. */
    val end: Long? = null,
)

/** Which bills a list shows: all those matching every field given. */
data class LedgerFilter(
    val title: String? = null,
    val book: String? = null,
    val account: String? = null,
    /** A category by id, or one [billsUnder] knows. */
    val category: String? = null,
    /** A first-level category by name, in whichever book. */
    val categoryName: String? = null,
    val trip: String? = null,
    val place: String? = null,
    val day: String? = null,
    /** `YYYY-MM` or `YYYY`. */
    val period: String? = null,
    val search: Boolean = false,
    /** Counted as the statistics do: a spread expense is in each [day] or [period] it is spread over, for its share. */
    val spread: Boolean = false,
    /** With the expenses spread up to today, which the statistics may leave out. */
    val openSpread: Boolean = true,
) {
    /** The days of [day] or [period], the last not included; null for all time. */
    val stretch: Pair<LocalDate, LocalDate>? get() = when {
        day != null -> LocalDate.parse(day).let { it to it.plusDays(1) }
        period?.length == 4 -> LocalDate.of(period.toInt(), 1, 1).let { it to it.plusYears(1) }
        period != null -> LocalDate.parse("$period-01").let { it to it.plusMonths(1) }
        else -> null
    }
}

val LocalLedgerNav = staticCompositionLocalOf<LedgerNav?> { null }

/**
 * An amount as [formatMoney] writes it, or only its sign and currency in demo mode; shown, with
 * the minus sign (−) the design sets rather than a hyphen.
 */
@Composable
fun money(cents: Long, currency: String): String =
    if (LocalSettings.current.demo) (if (cents < 0) "−" else "") + currencySymbol(currency) + "****" else formatMoney(cents, currency).replaceFirst('-', '−')

/** An amount as a bill shows it: what was spent plain, what came in marked with a plus. */
@Composable
fun signedMoney(cents: Long, currency: String, incoming: Boolean): String =
    (if (incoming) "+" else "−") + money(cents, currency)

/** What an expense's refunds brought back of it, up to what it cost; what beyond is earned. */
fun Ledger.refunded(txn: Txn): Long =
    if (txn.kind != TxnKind.EXPENSE) 0
    else returns[txn.id].orEmpty().filter { it.kind == TxnKind.REFUND }.sumOf { it.amount }.coerceAtMost(txn.amount)

/** 退款 ¥5: what an expense's refunds brought back, as said beside it; null for one with none. */
@Composable
fun refundedText(txn: Txn, ledger: Ledger): String? =
    ledger.refunded(txn).takeIf { it > 0 }?.let { stringResource(Res.string.bill_refunded_amount, money(it, txn.currency)) }

/**
 * A bill's amount as a row ends: signed, a transfer's plain; an expense its refunds brought some
 * of back shows what it cost after them, what was paid struck through before it.
 */
@Composable
fun billAmount(txn: Txn, ledger: Ledger): AnnotatedString {
    val back = ledger.refunded(txn)
    if (back <= 0) return AnnotatedString(if (txn.kind == TxnKind.TRANSFER) money(txn.amount, txn.currency) else signedMoney(txn.amount, txn.currency, txn.incoming))
    val paid = money(txn.amount, txn.currency)
    val net = signedMoney(txn.amount - back, txn.currency, false)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = tokens.tx3, fontWeight = FontWeight.Normal, textDecoration = TextDecoration.LineThrough)) { append(paid) }
        append(" ")
        append(net)
    }
}

/** 退款 ¥5, a tag under a refunded expense's line; nothing for a bill with no refund. */
@Composable
fun RefundTag(txn: Txn, ledger: Ledger, modifier: Modifier = Modifier) {
    val text = refundedText(txn, ledger) ?: return
    Text(
        text,
        style = AppTheme.typography.caption,
        color = tokens.tx2,
        maxLines = 1,
        modifier = modifier.padding(top = Space.xs).background(tokens.fill, Corners.full).padding(horizontal = Space.s),
    )
}

/** 分摊至 2027年3月9日, a tag under an expense spread over days, or what [share] of it a list counts; nothing for another. */
@Composable
fun SpreadTag(txn: Txn, share: String?, modifier: Modifier = Modifier) {
    Text(
        share ?: spreadText(txn) ?: return,
        style = AppTheme.typography.caption,
        color = tokens.tx2,
        maxLines = 1,
        modifier = modifier.padding(top = Space.xs).background(tokens.fill, Corners.full).padding(horizontal = Space.s),
    )
}

/** Until when an expense is spread; null for one that isn't. */
@Composable
fun spreadText(txn: Txn): String? = if (txn.kind == TxnKind.EXPENSE && txn.spreadFrom != null) spreadText(txn.spreadTo) else null

/** 分摊至 2027年3月9日, or 分摊至今 with no last day ([to]). */
@Composable
fun spreadText(to: String?): String =
    if (to == null) stringResource(Res.string.ledger_spread_until_now) else stringResource(Res.string.ledger_spread_until, formatDate(to))

/** Whether a bill brings money in, as its amount is signed. */
val Txn.incoming: Boolean get() = kind == TxnKind.INCOME || kind == TxnKind.REFUND || kind == TxnKind.REIMBURSEMENT

/** The colour of a bill's amount: a transfer in the secondary text's, the rest plain, income told by its plus. */
@Composable
fun amountColor(txn: Txn): Color = when {
    txn.kind == TxnKind.TRANSFER -> tokens.tx2
    else -> tokens.tx
}

@Composable
fun kindLabel(kind: TxnKind): String = stringResource(
    when (kind) {
        TxnKind.EXPENSE -> Res.string.ledger_kind_expense
        TxnKind.INCOME -> Res.string.ledger_kind_income
        TxnKind.TRANSFER -> Res.string.ledger_kind_transfer
        TxnKind.REFUND -> Res.string.ledger_kind_refund
        TxnKind.REIMBURSEMENT -> Res.string.ledger_kind_reimbursement
    },
)

@Composable
fun transferLabel(type: TransferType): String = stringResource(
    when (type) {
        TransferType.TRANSFER -> Res.string.ledger_kind_transfer
        TransferType.REPAY -> Res.string.ledger_transfer_repay
        TransferType.BORROW -> Res.string.ledger_transfer_borrow
        TransferType.LEND -> Res.string.ledger_transfer_lend
        TransferType.COLLECT -> Res.string.ledger_transfer_collect
    },
)

@Composable
fun accountKindLabel(kind: AccountKind): String = stringResource(
    when (kind) {
        AccountKind.CASH -> Res.string.ledger_account_cash
        AccountKind.DEBIT -> Res.string.ledger_account_debit
        AccountKind.CREDIT -> Res.string.ledger_account_credit
        AccountKind.WALLET -> Res.string.ledger_account_wallet
        AccountKind.STORED -> Res.string.ledger_account_stored
        AccountKind.INVESTMENT -> Res.string.ledger_account_investment
        AccountKind.LOAN -> Res.string.ledger_account_loan
        AccountKind.PERSON -> Res.string.ledger_account_person
        AccountKind.OTHER -> Res.string.ledger_account_other
    },
)

fun accountKindIcon(kind: AccountKind): ImageVector = when (kind) {
    AccountKind.CASH -> AppIcons.Atm
    AccountKind.DEBIT -> AppIcons.Bank
    AccountKind.CREDIT -> AppIcons.Card
    AccountKind.WALLET -> AppIcons.Wallet
    AccountKind.STORED -> AppIcons.GiftCard
    AccountKind.INVESTMENT -> AppIcons.TrendUp
    AccountKind.LOAN -> AppIcons.Cash
    AccountKind.PERSON -> AppIcons.Me
    AccountKind.OTHER -> AppIcons.Savings
}

/**
 * An account's icon: the mark of the bank or wallet its name says, else what its name or kind
 * says it is; in demo mode only its kind's, as a bank's mark says whose the account is.
 */
/** An account's name, or in demo mode only its kind. */
@Composable
fun accountName(account: Account): String = if (LocalSettings.current.demo) accountKindLabel(account.kind) else account.name

@Composable
fun accountIcon(account: Account): ImageVector {
    if (LocalSettings.current.demo) return accountKindIcon(account.kind)
    val name = account.name
    return brandIcon(name) ?: when {
        name.contains("红包") -> AppIcons.RedPacket
        name.contains("公积金") -> AppIcons.Home
        name.contains("电卡") -> AppIcons.Ev
        name.contains("车贷") -> AppIcons.Car
        else -> accountKindIcon(account.kind)
    }
}

/** The mark of a shop or service [name] names, one that says what was bought, so a bill's note may pick it. */
fun shopBrandIcon(name: String?): ImageVector? {
    val text = name.orEmpty()
    fun has(vararg words: String) = words.any { text.contains(it, ignoreCase = true) }
    return when {
        has("肯德基", "KFC") -> AppIcons.Kfc
        has("麦当劳", "McDonald") -> AppIcons.Mcdonalds
        has("蜜雪") -> AppIcons.Mixue
        has("喜茶", "HEYTEA") -> AppIcons.Heytea
        has("瑞幸", "luckin") -> AppIcons.Luckin
        has("星巴克", "Starbucks") -> AppIcons.Starbucks
        has("老乡鸡") -> AppIcons.Laoxiangji
        has("高德") -> AppIcons.Amap
        has("闲鱼") -> AppIcons.Xianyu
        has("GitHub") -> AppIcons.Github
        has("小米", "Redmi", "Xiaomi") -> AppIcons.Xiaomi
        has("Apple", "iCloud", "App Store") -> AppIcons.Apple
        has("联通") -> AppIcons.Unicom
        has("京东", "白条") -> AppIcons.Jd
        has("拼多多") -> AppIcons.Pinduoduo
        else -> null
    }
}

/** The mark of the brand a category's or an account's name says: a shop, a platform, a bank or a wallet. */
fun brandIcon(name: String?): ImageVector? {
    val text = name.orEmpty()
    fun has(vararg words: String) = words.any { text.contains(it, ignoreCase = true) }
    return shopBrandIcon(text) ?: when {
        has("支付宝", "余额宝", "花呗", "Alipay") -> AppIcons.Alipay
        has("微信", "WeChat") -> AppIcons.Wechat
        has("抖音") -> AppIcons.Douyin
        has("中国银行", "中行") -> AppIcons.Boc
        has("招商银行", "招行") -> AppIcons.Cmb
        ZA.containsMatchIn(text) -> AppIcons.ZaBank
        has("USDT") -> AppIcons.Usdt
        else -> null
    }
}

/** ZA Bank by its letters alone, not inside a word. */
private val ZA = Regex("""(?<![A-Za-z])ZA(?![A-Za-z])""")

/** A category's icon, guessed from its name, the categories being the user's own words. */
fun categoryIcon(name: String?): ImageVector = categoryIconOrNull(name) ?: AppIcons.Category

/** A category's icon when its name says what it is spent on, else null. More particular words come first. */
fun categoryIconOrNull(name: String?): ImageVector? {
    val text = name.orEmpty()
    fun has(vararg words: String) = words.any { text.contains(it, ignoreCase = true) }
    brandIcon(text)?.let { return it }
    return when {
        text == FEE_CATEGORY -> AppIcons.Receipt
        text == DISCOUNT_CATEGORY -> AppIcons.Discount
        has("手续费") -> AppIcons.Receipt
        has("酸奶", "奶茶", "茶饮", "果茶", "bubble tea") -> AppIcons.BubbleTea
        has("瓶装水", "矿泉水", "饮用水", "bottled") -> AppIcons.Bottle
        has("咖啡", "瑞幸", "星巴克", "coffee") -> AppIcons.Cafe
        has("饮料", "茶", "drink") -> AppIcons.BubbleTea
        has("零食", "snack") -> AppIcons.Snack
        has("水果", "fruit") -> AppIcons.Fruit
        has("买菜", "蔬菜", "菜场", "grocer") -> AppIcons.Vegetable
        has("聚餐", "请客", "餐厅", "dining") -> AppIcons.Cutlery
        has("餐", "饭", "食", "菜", "饺", "外卖", "food", "meal") -> AppIcons.Food
        has("快充") -> AppIcons.Bolt
        has("家充") -> AppIcons.HomeCharge
        has("充电宝") -> AppIcons.BatteryCharging
        has("充电") -> AppIcons.Ev
        has("加油") -> AppIcons.Fuel
        has("停车") -> AppIcons.Parking
        has("过路", "高速", "toll") -> AppIcons.Road
        has("洗车用具") -> AppIcons.Bucket
        has("洗车") -> AppIcons.CarWash
        has("修车", "保养", "车检", "维修", "repair") -> AppIcons.Wrench
        has("保险", "车险", "医保", "insurance") -> AppIcons.Shield
        has("罚单", "罚款") -> AppIcons.Alert
        has("车品") -> AppIcons.Steering
        has("打车", "顺风车", "taxi") -> AppIcons.Taxi
        has("火车", "高铁", "地铁", "train", "metro") -> AppIcons.Train
        has("飞机", "机票", "flight") -> AppIcons.Plane
        has("骑行", "单车", "bike") -> AppIcons.Bike
        has("车", "car") -> AppIcons.Car
        has("交通", "公交", "bus") -> AppIcons.Bus
        has("酒店", "宾馆", "hotel") -> AppIcons.Hotel
        has("住院", "门诊", "看病", "clinic") -> AppIcons.Stethoscope
        has("住宿", "民宿", "青旅", "stay") -> AppIcons.Bed
        has("露营", "camp") -> AppIcons.Tent
        has("寄存", "行李", "旅行", "travel") -> AppIcons.Luggage
        has("电费", "electric") -> AppIcons.Bolt
        has("水费") -> AppIcons.Drop
        has("住房", "房租", "home", "rent") -> AppIcons.Home
        has("话费", "手机", "phone", "mobile") -> AppIcons.Phone
        has("网络", "宽带", "internet") -> AppIcons.Wifi
        has("机场", "VPN", "proxy") -> AppIcons.Shield
        has("云", "存储") -> AppIcons.Cloud
        has("相机", "摄影") -> AppIcons.Camera
        has("数码", "电脑", "computer", "gadget") -> AppIcons.Laptop
        has("游戏", "game") -> AppIcons.Game
        has("麻将", "mahjong") -> AppIcons.Mahjong
        has("订阅", "会员", "买断", "subscription") -> AppIcons.Subscription
        has("药", "pharmacy") -> AppIcons.Pill
        has("医", "health") -> AppIcons.Hospital
        has("红包", "礼金", "压岁", "red packet") -> AppIcons.RedPacket
        has("家人", "家庭", "family") -> AppIcons.Family
        has("赞助", "捐", "donat") -> AppIcons.Heart
        has("礼", "人情", "福利", "gift", "present") -> AppIcons.Gift
        has("洗衣", "laundry") -> AppIcons.Washer
        has("服饰", "衣", "clothes") -> AppIcons.Clothes
        has("超市", "supermarket") -> AppIcons.Cart
        has("快递", "parcel") -> AppIcons.Package
        has("购物", "shopping") -> AppIcons.Bag
        has("日常", "日用", "daily") -> AppIcons.Basket
        has("理发", "haircut") -> AppIcons.Cut
        has("护肤", "化妆", "skincare") -> AppIcons.Lotion
        has("洗澡", "澡", "shower") -> AppIcons.Shower
        has("唱歌", "KTV", "karaoke") -> AppIcons.Mic
        has("电影", "movie") -> AppIcons.Film
        has("门票", "演唱会", "ticket") -> AppIcons.Ticket
        has("娱乐", "按摩", "fun") -> AppIcons.Party
        has("纪念品", "二手", "sell", "sold") -> AppIcons.Tag
        has("入职", "工作", "报销", "job") -> AppIcons.Briefcase
        has("坏账", "损失", "loss") -> AppIcons.TrendDown
        has("工资", "奖金", "年终", "salary", "bonus") -> AppIcons.Cash
        has("利息", "投资", "理财", "interest") -> AppIcons.TrendUp
        has("公积金", "退税") -> AppIcons.Bank
        has("AA", "借") -> AppIcons.People
        else -> null
    }
}

private val txnIconCache = ConcurrentHashMap<String, ImageVector>()

/**
 * A bill's icon: the brand its category names, else the shop its note names, else its second-level category's
 * when that names what it was, else its first-level one's, or what the bill is when it has none.
 */
fun txnIcon(txn: Txn, ledger: Ledger): ImageVector = when {
    txn.kind == TxnKind.TRANSFER -> if (txn.transfer == TransferType.TRANSFER) AppIcons.Swap else AppIcons.People
    txn.kind == TxnKind.REFUND -> AppIcons.Undo
    else -> {
        val catName = ledger.categoriesById[txn.category]?.name
        val topName = ledger.categoriesById[ledger.topCategory(txn.category)]?.name
        val key = "${catName.orEmpty()}|${topName.orEmpty()}|${txn.note}"
        txnIconCache[key] ?: (
            brandIcon(catName)
                ?: shopBrandIcon(txn.note)
                ?: ledger.categoriesById[txn.category]?.takeIf { it.parent != null }?.let { categoryIconOrNull(it.name) }
                ?: categoryIcon(topName ?: catName)
            ).also {
                if (txnIconCache.size > 2048) txnIconCache.clear()
                txnIconCache[key] = it
            }
    }
}

/** An icon in a circle of the pressed grey, as a list item's leading avatar. */
@Composable
fun LeadingIcon(icon: ImageVector, modifier: Modifier = Modifier, tonal: Boolean = true) {
    Box(
        modifier.size(40.dp).background(if (tonal) tokens.fill else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(22.dp))
    }
}

/** What a bill is called in a list: its category, or for a transfer the accounts it went between. */
@Composable
fun txnTitle(txn: Txn, ledger: Ledger): String = when (txn.kind) {
    TxnKind.TRANSFER -> {
        val from = txn.account?.let(ledger.accountsById::get)?.let { accountName(it) } ?: stringResource(Res.string.ledger_no_account)
        val to = txn.toAccount?.let(ledger.accountsById::get)?.let { accountName(it) } ?: stringResource(Res.string.ledger_no_account)
        "$from → $to"
    }
    else -> ledger.categoryPath(txn.category) ?: kindLabel(txn.kind)
}

val TIME = DateTimeFormatter.ofPattern("HH:mm")

/** A bill's time as its rows show it: `10:02`, or with its end `10:02–12:40` (the end's day too when it is another). */
fun Txn.timeText(): String = timeRange(at, endAt)

/**
 * What is said under a bill's name: its note, its account and its time, what sets it apart;
 * without the time when [withTime] is false, as a row that shows it beside the amount.
 */
@Composable
fun txnSupporting(txn: Txn, ledger: Ledger, showDate: Boolean = false, withTime: Boolean = true, place: String? = null): String {
    // The account stays on the bill's own page: a list says what the bill was, not what paid it.
    val transfer = transferLabel(txn.transfer).takeIf { txn.kind == TxnKind.TRANSFER && txn.transfer != TransferType.TRANSFER }
    val state = when {
        txn.reimburse == Reimburse.PENDING -> stringResource(Res.string.ledger_reimburse_pending)
        txn.reimburse == Reimburse.DONE -> stringResource(Res.string.ledger_reimburse_done)
        // Without a category the title is already the kind.
        txn.kind == TxnKind.REFUND && ledger.categoryPath(txn.category) != null -> stringResource(Res.string.ledger_kind_refund)
        txn.kind == TxnKind.REIMBURSEMENT && ledger.categoryPath(txn.category) != null -> stringResource(Res.string.ledger_kind_reimbursement)
        else -> null
    }
    // The day first, so a long note doesn't cut it off; the time only where the row's end lacks it.
    val day = if (showDate) formatDay(txn.dateKey) else null
    val time = if (withTime) txn.timeText() else null
    return listOfNotNull(day, txn.note.takeIf { it.isNotBlank() }, place, state, transfer, time).joinToString(" ")
}

/**
 * A bill in a list, two lines: its category's icon, its name and what sets it apart in one line
 * under it (where the footprints put it among that, when it has no place of its own); at the end its amount, signed, and under that its time (and its book, where bills
 * of several books are listed), so every row stands as tall as the next.
 */
@Composable
fun TxnRow(txn: Txn, ledger: Ledger, onClick: () -> Unit, modifier: Modifier = Modifier, showDate: Boolean = false, showBook: Boolean = false, spreadShare: String? = null) {
    if (LocalDesktop.current) {
        DesktopTxnRow(txn, ledger, onClick, modifier, showDate, showBook, spreadShare)
        return
    }
    ListItem(
        headlineContent = { Text(txnTitle(txn, ledger), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(txnSupporting(txn, ledger, showDate, withTime = false, place = footprintPlace(txn)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                RefundTag(txn, ledger)
                SpreadTag(txn, spreadShare)
            }
        },
        leadingContent = { LeadingIcon(txnIcon(txn, ledger)) },
        // The amount, and under it the time, after the bill's book where bills of several books are listed.
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Text(billAmount(txn, ledger), style = AppTheme.typography.body.strong, color = amountColor(txn))
                val book = if (showBook) ledger.books.firstOrNull { it.id == txn.book }?.name else null
                Text(
                    listOfNotNull(book, txn.timeText()).joinToString(" "),
                    style = AppTheme.typography.caption,
                    color = tokens.tx2,
                    maxLines = 1,
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickableRow(onClick).testTag("bill_${txn.id}"),
    )
}

/** A row tapped as a whole, with Material 3's ripple across it. */
fun Modifier.clickableRow(onClick: () -> Unit): Modifier = clickable(onClick = onClick)

/**
 * A bill as a row of the desktop's table (D17): its time, its icon, what it was with its note,
 * its account, and its amount at the end in tabular figures, 40 tall.
 */
@Composable
private fun DesktopTxnRow(txn: Txn, ledger: Ledger, onClick: () -> Unit, modifier: Modifier, showDate: Boolean, showBook: Boolean, spreadShare: String?) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 40.dp).clickableRow(onClick).padding(horizontal = 12.dp).testTag("bill_${txn.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (showDate) txn.at.substring(5, 10) + " " + txn.timeText() else txn.timeText(),
            style = AppTheme.typography.caption,
            color = tokens.tx3,
            // A bill that ended takes its range, its column wider for it.
            modifier = Modifier.width((if (showDate) 88.dp else 44.dp) + (if (txn.end != null) 52.dp else 0.dp)),
        )
        CompositionLocalProvider(LocalIconSize provides 18.dp, LocalContentColor provides tokens.tx2) {
            Icon(txnIcon(txn, ledger), contentDescription = null)
        }
        Text(
            listOfNotNull(txnTitle(txn, ledger), txn.note.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }, spreadShare ?: spreadText(txn)).joinToString("\u3000"),
            style = AppTheme.typography.body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val book = if (showBook) ledger.books.firstOrNull { it.id == txn.book }?.name else null
        Text(
            listOfNotNull(book, txn.account?.let(ledger.accountsById::get)?.let { accountName(it) }).joinToString(" "),
            style = AppTheme.typography.caption,
            color = tokens.tx2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(140.dp),
        )
        Text(
            billAmount(txn, ledger),
            style = AppTheme.typography.body,
            color = amountColor(txn),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 110.dp),
        )
    }
}
