package com.superin.apps.expenses

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.MonthNet
import com.superin.apps.expenses.generated.Repayment
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinSkeleton
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A row's glyph tile: the expense rows' 40 dp. */
private val AccountTileSize = 40.dp

/** Where a row's text starts: the row's inset, the tile, the gap. The separator lines up on it. */
private val AccountTextIndent = Spacing.base + AccountTileSize + Spacing.md

private val SparklineHeight = 48.dp
private val SparklineStroke = 2.dp

/** The net's smallest size: full digits on one line (spec §4.2) shrink to this before they would wrap. */
private val NetMinFontSize = 18.sp

/**
 * The Assets view (spec §4.2) under the large title and the switch, which [ExpensesViews] draws for both views: the
 * view's own state, so the user can switch back while it loads or fails. Data is the chips and the hero, the Assets
 * and Debts groups, the loans card ([loanItems]), and "＋ Add account"; with no account and no loan, the empty state.
 * Every key starts "assets-" or is "account-" or "loan-" and an id, never a Spending key, so a switch is one set of
 * rows leaving and another arriving.
 *
 * @param today the device's day, which the due pills count from.
 * @param doneOpen whether "Done (N)" shows the settled loans.
 * @param onAdd opens the account sheet for a new account of that kind.
 * @param onRepay the one-tap Repaid on an open loan.
 * @param onAddLoan opens the loan sheet for a new loan.
 */
internal fun LazyListScope.assetsItems(
    state: ScreenState<AssetsOut>,
    today: LocalDate,
    locale: Locale,
    doneOpen: Boolean,
    onRetry: () -> Unit,
    onSelectCurrency: (String) -> Unit,
    onOpenAccount: (AccountOut) -> Unit,
    onAdd: (String) -> Unit,
    onToggleDone: () -> Unit,
    onOpenLoan: (LoanOut) -> Unit,
    onRepay: (LoanOut) -> Unit,
    onAddLoan: () -> Unit,
) {
    val content = when (state) {
        ScreenState.Loading -> return item(key = "assets-loading") { SuperinSkeleton(rowMotion()) }
        is ScreenState.Error -> return item(key = "assets-error") {
            SuperinErrorRetry(state.message, onRetry, rowMotion().fillParentMaxHeight(FIRST_LOAD_ERROR_HEIGHT))
        }
        is ScreenState.Data -> state.value
    }
    if (content.currencies.isEmpty()) {
        item(key = "assets-empty") { AssetsEmpty(onAdd, onAddLoan, rowMotion()) }
        return
    }
    item(key = "assets-summary") {
        // No spacedBy: hidden chips must leave no gap.
        Column(rowMotion().padding(horizontal = Spacing.screenMargin)) {
            CurrencyChips(content.currencies, content.currency, onSelectCurrency)
            NetWorthHero(content, locale)
        }
    }
    accountGroup(
        "assets-assets",
        R.string.expenses_assets_title,
        assetAccounts(content.accounts),
        locale,
        onOpenAccount,
    )
    accountGroup("assets-debts", R.string.expenses_debts_title, debtAccounts(content.accounts), locale, onOpenAccount)
    loanItems(content.loans, today, locale, doneOpen, onToggleDone, onOpenLoan, onRepay, onAddLoan)
    item(key = "assets-add") {
        InsetGroup(rowMotion().padding(top = Spacing.xl, bottom = Spacing.base)) {
            // The plus is a symbol, the same in every language; the words are the resource.
            SettingsRow("＋ " + stringResource(R.string.expenses_account_add), onClick = { onAdd(ASSET) })
        }
    }
}

/** One kind's accounts under its header; none, no header. A kind change moves the row between groups. */
private fun LazyListScope.accountGroup(
    key: String,
    @StringRes title: Int,
    rows: List<AccountOut>,
    locale: Locale,
    onOpen: (AccountOut) -> Unit,
) {
    if (rows.isEmpty()) return
    // A header's key never starts "account-", so it cannot collide with a row's.
    item(key = key) { SectionHeader(stringResource(title), rowMotion()) }
    itemsIndexed(rows, key = { _, a -> "account-${a.id}" }) { i, account ->
        AccountRow(
            account,
            locale,
            onOpen = { onOpen(account) },
            modifier = rowMotion().insetGroupItem(i, rows.size),
            separator = i > 0,
        )
    }
}

/** No account and no loan yet (spec §4.2): an asset, a debt or a loan, each opening its sheet. */
@Composable
private fun AssetsEmpty(onAdd: (String) -> Unit, onAddLoan: () -> Unit, modifier: Modifier = Modifier) {
    IllustratedState(
        MascotPose.Present,
        title = stringResource(R.string.expenses_assets_empty_title),
        modifier = modifier,
        body = stringResource(R.string.expenses_assets_empty_body),
        action = {
            // Three buttons may not fit one line in Vietnamese: they wrap, centred.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                FilledTonalButton(onClick = { onAdd(ASSET) }, shape = PillShape) {
                    Text(stringResource(R.string.expenses_account_kind_asset))
                }
                FilledTonalButton(onClick = { onAdd(DEBT) }, shape = PillShape) {
                    Text(stringResource(R.string.expenses_assets_empty_debt))
                }
                FilledTonalButton(onClick = onAddLoan, shape = PillShape) {
                    Text(stringResource(R.string.expenses_loan_add))
                }
            }
        },
    )
}

/**
 * The hero (spec §4.2): "Net worth", the net counting to its value, the change since the end of last month, the
 * 12-month sparkline, then the split. Read aloud as one sentence: the parts are drawn, the description is spoken.
 */
@Composable
private fun NetWorthHero(content: AssetsOut, locale: Locale) {
    val currency = content.currency ?: return
    val title = stringResource(R.string.expenses_assets_net_worth)
    val net = formatMoney(content.net, currency, locale)
    // The month before the current one is the second-last point's.
    val previousPoint = content.months.getOrNull(content.months.size - 2)
    val previous = previousPoint?.month?.let(YearMonth::parse)
    val changed = content.changeVsLastMonth
    // A month starting after the 1st names the previous point's day, not a month (pay-period spec §2.5).
    val sinceDay = changeSinceDay(content.startDay, previousPoint, LocalDate.now(), locale)
    val change = if (changed != null && sinceDay != null) {
        stringResource(R.string.expenses_assets_change_day, signedMoney(changed, currency, locale), sinceDay)
    } else if (changed != null && previous != null) {
        stringResource(
            R.string.expenses_assets_change,
            signedMoney(changed, currency, locale),
            monthInSentence(previous, locale),
        )
    } else {
        null
    }
    val split = stringResource(
        R.string.expenses_assets_split,
        formatMoney(content.assetsTotal, currency, locale),
        formatMoney(content.debtsTotal, currency, locale),
    )
    val description = listOfNotNull(title, net, change, split).joinToString(". ")
    RaisedCard(
        Modifier
            .fillMaxWidth()
            .padding(top = Spacing.sm, bottom = Spacing.sm)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        // No spacedBy: the change line comes and goes with its own gap.
        Column(Modifier.padding(Spacing.base)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CountingMoney(content.net, currency, locale, Modifier.padding(top = Spacing.xs))
            AnimatedRow(change, topGap = Spacing.xs) {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Sparkline(
                content.months.map { it.net },
                Modifier.fillMaxWidth().padding(top = Spacing.md).height(SparklineHeight),
            )
            Text(
                split,
                Modifier.padding(top = Spacing.md),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The net, counting from the figure it showed to the new one (spec §4.6), at full digits on one line that shrinks to
 * fit (spec §4.2). A negative net keeps the neutral colour: red is for debts and an over budget. Another currency
 * shows at once: a count between two currencies would mean nothing.
 */
@Composable
private fun CountingMoney(amount: String, currency: String, locale: Locale, modifier: Modifier = Modifier) {
    var start by remember(currency) { mutableStateOf(amount) }
    var end by remember(currency) { mutableStateOf(amount) }
    val progress = remember(currency) { Animatable(1f) }
    LaunchedEffect(amount, currency) {
        if (amount == end) return@LaunchedEffect
        // From wherever the count stands, so a reload mid-count never jumps back.
        start = countedAmount(start, end, progress.value, currency)
        end = amount
        progress.snapTo(0f)
        progress.animateTo(1f, Motion.medium())
    }
    val style = MaterialTheme.typography.displaySmall
    BasicText(
        formatMoney(countedAmount(start, end, progress.value, currency), currency, locale),
        modifier,
        style = style.copy(color = MaterialTheme.colorScheme.onSurface),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = NetMinFontSize, maxFontSize = style.fontSize),
    )
}

/** The 12 month-ends as a line that draws in (spec §4.6), empty before the first point. Decorative: the hero speaks. */
@Composable
private fun Sparkline(nets: List<String?>, modifier: Modifier = Modifier) {
    val points = remember(nets) { sparkline(nets) }
    val color = MaterialTheme.colorScheme.primary
    // A preview draws the finished line: it runs no effects.
    val still = LocalInspectionMode.current
    val drawn = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(points) {
        if (still) return@LaunchedEffect
        drawn.snapTo(0f)
        drawn.animateTo(1f, Motion.medium())
    }
    Canvas(modifier) {
        val inset = SparklineStroke.toPx() * 2
        val width = size.width - 2 * inset
        val height = size.height - 2 * inset
        val path = Path()
        var last: Offset? = null
        points.forEach { p ->
            if (p == null) return@forEach
            val at = Offset(inset + p.x * width, inset + (1f - p.y) * height)
            if (last == null) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            last = at
        }
        val end = last ?: return@Canvas
        val measure = PathMeasure().apply { setPath(path, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * drawn.value, part, true)
        drawPath(
            part,
            color,
            style = Stroke(width = SparklineStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // Today's point, fading in as the line reaches it; a single month is just this dot.
        drawCircle(color, radius = SparklineStroke.toPx() * 1.5f, center = end, alpha = drawn.value)
    }
}

/** One account: a row of its kind's inset group, opening the sheet on its balance. */
@Composable
private fun AccountRow(
    account: AccountOut,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = AccountTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(AccountTileSize)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the name is the row's first line.
                Text(
                    accountGlyph(account.kind, account.type, account.emoji),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
                Text(
                    account.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val updated = shortDate(LocalDate.parse(account.balanceDate), locale)
                Text(
                    stringResource(R.string.expenses_account_updated, updated),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Debts in the error colour (spec §4.2); assets plain.
            val colors = MaterialTheme.colorScheme
            val tone = if (account.kind == ASSET) colors.onSurface else colors.error
            Text(
                formatMoney(account.balance, account.currency, locale),
                style = MaterialTheme.typography.titleSmall,
                color = tone,
            )
        }
    }
}

/** "Oct 1" / "1 thg 10": the locale's own month-and-day pattern (spec §4.2), never a hand-built string. */
internal fun shortDate(day: LocalDate, locale: Locale): String =
    day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale))

private fun previewMonths(nets: List<String?>) =
    nets.mapIndexed { i, net -> MonthNet(YearMonth.of(2025, 11).plusMonths(i.toLong()).toString(), net) }

// 152,000,000 + 750,000 + 2,400,000,000 in assets, 8,200,000 owed.
private val PREVIEW_ASSETS = AssetsOut(
    currencies = listOf("VND", "USD"),
    currency = "VND",
    net = "2544550000",
    assetsTotal = "2552750000",
    debtsTotal = "8200000",
    changeVsLastMonth = "12500000",
    months = previewMonths(
        listOf(
            null,
            null,
            "2390000000",
            "2402000000",
            "2398500000",
            "2415000000",
            "2460000000",
            "2471000000",
            "2488000000",
            "2510300000",
            "2532050000",
            "2544550000",
        ),
    ),
    accounts = listOf(
        AccountOut("a1", "VCB", null, ASSET, "bank", "VND", "152000000", "2026-10-12"),
        AccountOut("a2", "Ví MoMo", null, ASSET, "ewallet", "VND", "750000", "2026-10-03"),
        AccountOut("a3", "Nhà", "🏡", ASSET, "property", "VND", "2400000000", "2026-06-30"),
        AccountOut("a4", "Thẻ Visa", null, DEBT, "credit_card", "VND", "8200000", "2026-10-10"),
    ),
    // Today is 5 October in the previews: Nam 3 days overdue and partly repaid, Lan due today, Hùng in 3 days, Mai
    // settled. The hero's figures above leave the loans out: a preview.
    loans = listOf(
        LoanOut(
            "l1",
            "Nam",
            LENT,
            "5000000",
            "VND",
            "2026-09-01",
            "2026-10-02",
            null,
            listOf(Repayment("2000000", "2026-09-20")),
            "3000000",
            false,
        ),
        LoanOut(
            "l2",
            "Lan",
            BORROWED,
            "2000000",
            "VND",
            "2026-09-15",
            "2026-10-05",
            null,
            emptyList(),
            "2000000",
            false,
        ),
        LoanOut("l3", "Hùng", LENT, "500000", "VND", "2026-10-01", "2026-10-08", null, emptyList(), "500000", false),
        LoanOut(
            "l4",
            "Mai",
            LENT,
            "300000",
            "VND",
            "2026-08-01",
            null,
            null,
            listOf(Repayment("300000", "2026-09-01")),
            "0",
            true,
        ),
    ),
    people = listOf("Hùng", "Lan", "Nam", "Mai"),
)

private val PREVIEW_EMPTY = AssetsOut(
    currencies = emptyList(),
    currency = null,
    net = "0",
    assetsTotal = "0",
    debtsTotal = "0",
    changeVsLastMonth = null,
    months = previewMonths(List(12) { null }),
    accounts = emptyList(),
    loans = emptyList(),
    people = emptyList(),
)

@Preview(name = "Assets, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsViewPreviewLight() = AssetsViewPreview(darkTheme = false, PREVIEW_ASSETS)

@Preview(name = "Assets, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsViewPreviewDark() = AssetsViewPreview(darkTheme = true, PREVIEW_ASSETS)

@Preview(name = "Assets, empty", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsViewPreviewEmpty() = AssetsViewPreview(darkTheme = false, PREVIEW_EMPTY)

@Preview(name = "Assets, empty, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsViewPreviewEmptyDark() = AssetsViewPreview(darkTheme = true, PREVIEW_EMPTY)

/** The loans card at the foot of the view, the Done list open. */
@Preview(name = "Assets, loans", showBackground = true, widthDp = 360, heightDp = 1500)
@Composable
private fun AssetsViewPreviewLoans() = AssetsViewPreview(darkTheme = false, PREVIEW_ASSETS, doneOpen = true)

@Preview(name = "Assets, loans, dark", showBackground = true, widthDp = 360, heightDp = 1500)
@Composable
private fun AssetsViewPreviewLoansDark() = AssetsViewPreview(darkTheme = true, PREVIEW_ASSETS, doneOpen = true)

@Composable
private fun AssetsViewPreview(darkTheme: Boolean, content: AssetsOut, doneOpen: Boolean = false) {
    val locale = LocalConfiguration.current.locales[0]
    SuperinTheme(darkTheme = darkTheme) {
        Surface(color = SuperinTheme.colors.groupedBackground) {
            ExpensesViews(ExpensesView.Assets, onView = {}, PaddingValues(0.dp), refreshing = false, onRefresh = {}) {
                assetsItems(
                    ScreenState.Data(content),
                    LocalDate.of(2026, 10, 5),
                    locale,
                    doneOpen = doneOpen,
                    onRetry = {},
                    onSelectCurrency = {},
                    onOpenAccount = {},
                    onAdd = {},
                    onToggleDone = {},
                    onOpenLoan = {},
                    onRepay = {},
                    onAddLoan = {},
                )
            }
        }
    }
}
