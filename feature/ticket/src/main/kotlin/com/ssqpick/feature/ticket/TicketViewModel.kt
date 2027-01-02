package com.ssqpick.feature.ticket

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ssqpick.model.Draw
import com.ssqpick.model.Purchase
import com.ssqpick.model.Ticket
import com.ssqpick.model.TicketDraft
import com.ssqpick.rules.CoveragePlan
import com.ssqpick.rules.DraftBacktest
import com.ssqpick.rules.DraftFingerprint
import com.ssqpick.rules.HistoryRecord
import com.ssqpick.rules.HistoryScanner
import com.ssqpick.rules.HoldSwitchReport
import com.ssqpick.rules.MonthLedger
import com.ssqpick.rules.NumberCoverage
import com.ssqpick.rules.NumberGenerator
import com.ssqpick.rules.NumberStats
import com.ssqpick.rules.PurchaseDayEntry
import com.ssqpick.rules.PurchaseLedger
import com.ssqpick.rules.PurchaseOutcome
import com.ssqpick.rules.ShapeStats
import com.ssqpick.rules.SmsCommand
import com.ssqpick.rules.TicketPurchaseSummary
import com.ssqpick.rules.TicketRules
import com.ssqpick.rules.TicketStatus
import com.ssqpick.rules.computeShape
import com.ssqpick.rules.computeStats
import com.ssqpick.rules.dayEntriesOf
import com.ssqpick.rules.fingerprintOf
import com.ssqpick.rules.holdSwitchReport
import com.ssqpick.rules.ledgerOf
import com.ssqpick.rules.monthlyLedger
import com.ssqpick.rules.numberCoverage
import com.ssqpick.rules.outcomeOf
import com.ssqpick.rules.strategy.AutoWindowChoice
import com.ssqpick.rules.strategy.StrategyAutoWindow
import com.ssqpick.rules.strategy.StrategyBacktest
import com.ssqpick.rules.strategy.StrategyConfig
import com.ssqpick.rules.strategy.StrategyKind
import com.ssqpick.rules.strategy.StrategyPick
import com.ssqpick.rules.strategy.StrategyPicker
import com.ssqpick.rules.strategy.strategyBacktest
import com.ssqpick.rules.summaryOf
import com.ssqpick.rules.targetLabel
import com.ssqpick.store.DrawRepository
import com.ssqpick.store.PurchaseRepository
import com.ssqpick.store.SyncResult
import com.ssqpick.store.TicketRepository
import com.ssqpick.store.TicketSaveRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import com.ssqpick.rules.backtestAscending as runBacktestAscending

/** 复盘页的时间范围。 */
enum class ReviewRange(val label: String) {
    ALL("全部"),
    THIS_YEAR("今年"),
    LAST_90("近90天"),
    ;

    /** 窗口起点（毫秒）；[ALL] 返回 null。 */
    fun cutoffEpochMs(nowMs: Long = System.currentTimeMillis()): Long? {
        val zone = TimeZone.currentSystemDefault()
        return when (this) {
            ALL -> null

            THIS_YEAR -> {
                val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
                LocalDate(today.year, 1, 1).atStartOfDayIn(zone).toEpochMilliseconds()
            }

            LAST_90 -> nowMs - 90L * 24 * 60 * 60 * 1000
        }
    }
}

/** 一笔待开奖的购买（复盘页展示用）。 */
data class PendingEntry(
    val ticketId: Long,
    val costYuan: Long,
    /** 对应期号文案（"第 X 期"或"X月X日开奖"）。 */
    val periodLabel: String,
)

/** 守号回测的时间窗口。 */
enum class BacktestRange(val label: String, val draws: Int?) {
    ALL("全部", null),
    LAST_100("近100期", 100),
    LAST_30("近30期", 30),
}

/** 策略选号：参数与最近一次推荐。 */
data class StrategyUiState(
    val kind: StrategyKind = StrategyKind.BAYES,
    val lookback: Int? = StrategyPicker.DEFAULT_LOOKBACK,
    /** true = 每次生成/回测前按近期回测奖金自动选窗；lookback 只作兜底。 */
    val autoLookback: Boolean = true,
    val redCount: Int = 6,
    val blueCount: Int = 1,
    val busy: Boolean = false,
    val pick: StrategyPick? = null,
    val message: String? = null,
    /** 逐期 walk-forward 回测结果；改参数时清空。 */
    val backtest: StrategyBacktest? = null,
    val backtestBusy: Boolean = false,
    val backtestMessage: String? = null,
) {
    val betCount: Long get() = TicketRules.binom(redCount.toLong(), 6) * blueCount
    val priceYuan: Long get() = betCount * TicketRules.PRICE_YUAN
    val lookbackLabel: String
        get() = when {
            autoLookback -> (pick?.lookback ?: backtest?.lookback)?.let { "自动·$it 期" } ?: "自动"
            lookback != null -> "$lookback 期"
            else -> "全部"
        }
}

/** 手选号码界面。 */
data class TicketUiState(
    val draft: TicketDraft = TicketDraft(),
    /** 红区取号模式：true=点选胆码，false=点选拖码。 */
    val boldMode: Boolean = false,
    /** 蓝区取号模式。 */
    val blueBoldMode: Boolean = false,
    /** 机选填的号码：再点机选整体替换，手选的不动。 */
    val autoReds: Set<Int> = emptySet(),
    val autoBlues: Set<Int> = emptySet(),
    /** 单式多注复制的勾选（最多 [SmsCommand.MAX_MULTI_BETS] 注）。 */
    val selectedCopyIds: Set<Long> = emptySet(),
    val syncMessage: String? = null,
    /** 购买/备注等操作的即时反馈。 */
    val actionMessage: String? = null,
    val drawCount: Long = 0L,
    val newestDraw: Draw? = null,
    val backtestRange: BacktestRange = BacktestRange.ALL,
    /** 策略选号参数与推荐。 */
    val strategy: StrategyUiState = StrategyUiState(),
) {
    val validation by lazy { TicketRules.validate(draft) }
    val isValid: Boolean get() = validation.isValid
    val betCount: Long get() = draft.betCount
    val priceYuan: Long get() = draft.priceYuan
}

class TicketViewModel(
    private val ticketRepository: TicketRepository,
    private val drawRepository: DrawRepository,
    private val purchaseRepository: PurchaseRepository,
    private val draftStorage: DraftStorage,
    /** 派生统计的计算调度器；测试注入虚拟调度器，生产用 Default。 */
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _ui = MutableStateFlow(TicketUiState())
    val ui: StateFlow<TicketUiState> = _ui.asStateFlow()

    private data class AutoWindowKey(
        val kind: StrategyKind,
        val redCount: Int,
        val blueCount: Int,
        val lookback: Int?,
        val drawCount: Int,
        val newestCode: String?,
    )

    private data class AutoWindowCache(val key: AutoWindowKey, val choice: AutoWindowChoice)

    private var autoWindowCache: AutoWindowCache? = null
    private var strategyJob: Job? = null

    /** 生成推荐与策略回测共用同一个自动选窗结果，避免重复跑 7 个候选。 */
    @Synchronized
    private fun resolveAutoWindow(
        config: StrategyConfig,
        history: List<Draw>,
    ): Pair<StrategyConfig, AutoWindowChoice?> {
        if (!config.autoLookback) return config to null
        val key = AutoWindowKey(
            kind = config.kind,
            redCount = config.redCount,
            blueCount = config.blueCount,
            lookback = config.lookback,
            drawCount = history.size,
            newestCode = history.lastOrNull()?.code,
        )
        val cached = autoWindowCache
        if (cached != null && cached.key == key) {
            return config.copy(lookback = cached.choice.lookback, autoLookback = false) to cached.choice
        }
        val choice = StrategyAutoWindow.choose(config, history)
        autoWindowCache = AutoWindowCache(key, choice)
        return config.copy(lookback = choice.lookback, autoLookback = false) to choice
    }

    /** 取消正在进行的自动选窗 / 生成 / 策略回测。 */
    fun cancelStrategyWork() {
        strategyJob?.cancel()
        strategyJob = null
        val s = _ui.value.strategy
        _ui.value = _ui.value.copy(
            strategy = s.copy(
                busy = false,
                backtestBusy = false,
                backtestMessage = if (s.backtestBusy) "已取消回测" else s.backtestMessage,
            ),
        )
    }

    /**
     * 开奖库的共享订阅：下面多条派生流共用一份——
     * SQLDelight 的 asFlow 是冷流，每 combine 一次就多一次独立查询，
     * 不共享的话每次库变更要跑 7 遍 selectAllDraws + 映射。
     */
    private val draws: SharedFlow<List<Draw>> = drawRepository.observeAll()
        // replay=1：晚加入的派生流能立刻拿到最近一次库快照
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    /** 回测用的升序副本：开奖库只变更时排序一次，草稿变化不再全库排序。 */
    private val ascDraws: SharedFlow<List<Draw>> = draws
        .map { list -> list.sortedWith(compareBy({ it.date }, { it.code })) }
        .flowOn(computeDispatcher)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    /** 覆盖助手「历史中奖记录」用：按日期升序的开奖列表，与守号回测同源，库变化时才更新。 */
    val coverageDraws: StateFlow<List<Draw>> = ascDraws
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tickets: StateFlow<List<Ticket>> = ticketRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val purchases: StateFlow<List<Purchase>> = purchaseRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 本月预算（元），0 = 不限。 */
    private val _monthlyBudget = MutableStateFlow(draftStorage.loadMonthlyBudgetYuan())
    val monthlyBudget: StateFlow<Long> = _monthlyBudget.asStateFlow()

    fun setMonthlyBudget(valueYuan: Long) {
        val value = valueYuan.coerceAtLeast(0L)
        _monthlyBudget.value = value
        draftStorage.saveMonthlyBudgetYuan(value)
    }

    /** 本月（本地时区）已记录的真实投入。 */
    val currentMonthCost: StateFlow<Long> = purchases
        .map { ps ->
            val today = Instant.fromEpochMilliseconds(System.currentTimeMillis())
                .toLocalDateTime(TimeZone.currentSystemDefault()).date
            ps.filter { p ->
                val d = Instant.fromEpochMilliseconds(p.purchasedAtEpochMs)
                    .toLocalDateTime(TimeZone.currentSystemDefault()).date
                d.year == today.year && d.month == today.month
            }.sumOf { it.costYuan }
        }
        .flowOn(computeDispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /**
     * 购买结算共享流：所有"这笔购买结果如何"的派生流都从这里取，
     * 一笔购买只结算一次。此前 statuses/summaries/ledger/calendar 各自
     * 调 outcomeOf，同一笔购买要重复算 4 遍。
     */
    private val settlements: StateFlow<Map<Long, PurchaseOutcome>> =
        combine(purchases, tickets, draws) { ps, ts, ds ->
            val byId = ts.associateBy { it.id }
            val asc = ds.asReversed()
            val out = HashMap<Long, PurchaseOutcome>(ps.size)
            for (p in ps) {
                val t = byId[p.ticketId] ?: continue
                out[p.id] = outcomeOf(p, t, asc)
            }
            out
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * 当前草稿的历史回测：随选号与区间切换实时更新。
     * 全库扫描是毫秒级，但仍扔到 Default 线程，别占主线程。
     */
    val backtest: StateFlow<DraftBacktest?> =
        combine(_ui, ascDraws) { u, asc ->
            // asc 已按日期升序；近 N 期取末尾 N 期。
            val window = u.backtestRange.draws?.let { n -> asc.takeLast(n) } ?: asc
            if (u.draft.isValid) runBacktestAscending(u.draft, window) else null
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * 每张存票的状态。
     *
     * 有购买记录：看最近一笔——绑定到哪期就报哪期的结果，没绑到就是未开奖。
     * 无购买记录：按**票自己绑定的那期**判（保存后第一期开奖）；不再随最新一期
     * 刷新，否则存给下一期的票会拿上一期的结果去对。
     */
    val statuses: StateFlow<Map<Long, TicketStatus>> =
        combine(tickets, purchases, settlements, draws) { ts, ps, settled, ds ->
            val asc = ds.asReversed()
            val byTicket = ps.groupBy { it.ticketId }
            ts.associate { t ->
                val mine = byTicket[t.id].orEmpty()
                t.id to if (mine.isEmpty()) {
                    // 没有购买记录：按票自己绑定的那一期判（不是最新一期）
                    TicketRules.statusOf(t, asc)
                } else {
                    val latest = mine.maxByOrNull { it.purchasedAtEpochMs }!!
                    when (val o = settled[latest.id]) {
                        null -> TicketStatus.NotDrawn

                        else -> when {
                            o.isPending -> TicketStatus.NotDrawn
                            o.hasWon -> TicketStatus.Won(o.amountYuan, o.topTier)
                            else -> TicketStatus.Missed
                        }
                    }
                }
            }
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 形态统计：库变化时算一次，指纹等派生流共用，避免每次选号重扫全库。 */
    private val shapeStats: StateFlow<ShapeStats> = draws
        .map(::computeShape)
        .flowOn(computeDispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), computeShape(emptyList()))

    /** 选号指纹：当前草稿在历史分布中的位置，随选号实时更新。 */
    val fingerprint: StateFlow<DraftFingerprint?> =
        combine(_ui, draws, shapeStats) { u, ds, shape ->
            fingerprintOf(u.draft, ds, shape)
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 号码遗漏：选号格下的小字用。开奖库变化时重算，毫秒级。 */
    val stats: StateFlow<NumberStats?> = draws
        .map(::computeStats)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 每张存票的购买汇总（笔数/投入/奖金/最近一笔）。 */
    val purchaseSummaries: StateFlow<Map<Long, TicketPurchaseSummary>> =
        combine(tickets, purchases, settlements) { ts, ps, settled ->
            val byTicket = ps.groupBy { it.ticketId }
            ts.associate { t -> t.id to summaryOf(byTicket[t.id].orEmpty(), settled) }
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _reviewRange = MutableStateFlow(ReviewRange.ALL)
    val reviewRange: StateFlow<ReviewRange> = _reviewRange.asStateFlow()

    fun setReviewRange(range: ReviewRange) {
        _reviewRange.value = range
    }

    /** 复盘页的时间范围：把购买记录裁到窗口内。 */
    private fun List<Purchase>.inReviewRange(range: ReviewRange): List<Purchase> {
        val cut = range.cutoffEpochMs() ?: return this
        return filter { it.purchasedAtEpochMs >= cut }
    }

    /** 真实账本：所选范围内的投入/奖金/累计净收益时间线。 */
    val ledger: StateFlow<PurchaseLedger> =
        combine(purchases, settlements, _reviewRange) { ps, settled, range ->
            ledgerOf(ps.inReviewRange(range), settled)
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PurchaseLedger(0, 0, 0L, 0L, emptyList()))

    /** 月度账单：按月汇总（最多 12 个月），同样受范围过滤。 */
    val monthlyBill: StateFlow<List<MonthLedger>> =
        combine(purchases, tickets, draws, _reviewRange) { ps, ts, ds, range ->
            monthlyLedger(ps.inReviewRange(range), ts.associateBy { it.id }, ds.asReversed())
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 号码覆盖：每个号被多少张存票买过。没有存票时为 null。 */
    val coverage: StateFlow<NumberCoverage?> = tickets
        .map { if (it.isEmpty()) null else numberCoverage(it) }
        .flowOn(computeDispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * 下一期覆盖：只统计**等开奖**的存票（口径与状态徽标同源，含没记购买的存票）。
     *
     * 用途是"买下一期前看一眼缺哪些号"：红/蓝各有几个号被覆盖、哪些还没。
     * 没有等开奖的票时为 null——那时卡片没有可说的内容，不占位。
     */
    val nextDrawCoverage: StateFlow<NumberCoverage?> =
        combine(tickets, statuses) { ts, st ->
            val waiting = ts.filter { st[it.id] == TicketStatus.NotDrawn }
            if (waiting.isEmpty()) null else numberCoverage(waiting)
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 守号 vs 换号的真实战绩。没有购买记录时为 null。 */
    val holdSwitch: StateFlow<HoldSwitchReport?> =
        combine(purchases, tickets, draws) { ps, ts, ds ->
            if (ps.isEmpty()) null else holdSwitchReport(ps, ts.associateBy { it.id }, ds.asReversed())
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * 待开奖的购买（含对应的期号文案）。
     *
     * 口径与账本/日历同源：**绑定的那期还没开**才算待开奖，不看 DB 的 settled
     * 标记——那个字段只有后台 Worker 会写，手动"同步并对奖"之后 UI 不能还挂在
     * "待开奖"上，否则同一笔在明细里已显示结果、这里还列着，两处互相矛盾。
     */
    val pending: StateFlow<List<PendingEntry>> =
        combine(purchases, settlements, draws) { ps, settled, ds ->
            val asc = ds.asReversed()
            ps.filter { settled[it.id]?.isPending == true }
                .map { PendingEntry(it.ticketId, it.costYuan, targetLabel(it.purchasedAtEpochMs, asc)) }
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 购票日历的当天明细：点某天能看到当天买了什么。 */
    val dayEntries: StateFlow<Map<LocalDate, List<PurchaseDayEntry>>> =
        combine(purchases, tickets, draws) { ps, ts, ds ->
            dayEntriesOf(ps, ts.associateBy { it.id }, ds.asReversed())
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 购票日历：购买日期 → 当日最高信号标记。 */
    val calendarMarks: StateFlow<Map<LocalDate, DayMark>> =
        combine(purchases, settlements) { ps, settled -> dayMarksOf(ps, settled) }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 每张存票的历史最佳：库或票变化时重算。 */
    val histories: StateFlow<Map<Long, HistoryRecord>> =
        combine(tickets, draws) { ts, draws ->
            ts.associate { it.id to HistoryScanner.scan(it.draft, draws) }
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * 每张票对应的期号文案：库里已有那期就写期号，否则写预计开奖日。
     *
     * 有购买记录时看**最近一笔**（和状态徽标同一口径）——守号票的行上期号
     * 不会和徽标指两期；没有购买记录才看保存时刻。
     */
    val ticketPeriods: StateFlow<Map<Long, String>> =
        combine(tickets, purchases, draws) { ts, ps, ds ->
            val asc = ds.asReversed()
            val latestByTicket = ps.groupBy { it.ticketId }
                .mapValues { (_, list) -> list.maxByOrNull { it.purchasedAtEpochMs }!! }
            ts.associate { t ->
                val anchor = latestByTicket[t.id]?.purchasedAtEpochMs ?: t.createdAtEpochMs
                t.id to targetLabel(anchor, asc)
            }
        }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        // 恢复上次的草稿：进程被杀或退出应用后，选了一半的号还在
        _ui.value = _ui.value.copy(draft = draftStorage.load())
        // 恢复上次策略参数：窗口/数量/方法不必每次重配
        draftStorage.loadStrategyConfig()?.let { cfg ->
            _ui.value = _ui.value.copy(
                strategy = _ui.value.strategy.copy(
                    kind = cfg.kind,
                    lookback = cfg.lookback,
                    autoLookback = cfg.autoLookback,
                    redCount = cfg.redCount,
                    blueCount = cfg.blueCount,
                ),
            )
        }
        // 已存期数跟着开奖库走：后台 Worker 每拉回一期，这里立刻涨。
        // 之前只在 init 查一次、手动同步成功时再写一次——Worker 先一步同步后，
        // "已存 N 期"会停在旧值（表现就是同步后"期数不更新"）。
        viewModelScope.launch {
            draws.collect { list -> _ui.value = _ui.value.copy(drawCount = list.size.toLong()) }
        }
        viewModelScope.launch {
            drawRepository.observeNewest().collect { newest ->
                _ui.value = _ui.value.copy(newestDraw = newest)
            }
        }
    }

    // ------------------------------------------------------------ 选号

    /**
     * 红球点选。两种模式互相搬运、互不丢号：在拖码模式点胆码球，
     * 是把它"降级"为拖码而不是删掉，反之亦然。
     *
     * 手一碰，这组红号就整组归手选（autoReds 清空）：否则下次机选
     * 会把你刚亲手留下的号也重摇掉。
     */
    fun toggleRed(number: Int) {
        _ui.value = _ui.value.copy(autoReds = emptySet())
        val d = _ui.value.draft
        if (_ui.value.boldMode) {
            toggleRedBold(number)
            return
        }
        _ui.value = _ui.value.copy(
            draft = when {
                number in d.redBold -> d.copy(redBold = d.redBold - number, redPicked = d.redPicked + number)
                number in d.redPicked -> d.withoutRed(number)
                else -> d.withRed(number)
            },
        )
        draftStorage.save(_ui.value.draft)
    }

    fun toggleBlue(number: Int) {
        _ui.value = _ui.value.copy(autoBlues = emptySet())
        val d = _ui.value.draft
        if (_ui.value.blueBoldMode) {
            toggleBlueBold(number)
            return
        }
        _ui.value = _ui.value.copy(
            draft = when {
                number in d.blueBold -> d.copy(blueBold = emptySet(), bluePicked = d.bluePicked + number)
                number in d.bluePicked -> d.withoutBlue(number)
                else -> d.withBlue(number)
            },
        )
        draftStorage.save(_ui.value.draft)
    }

    /**
     * 红球胆码切换：胆与拖互斥，点进来就从另一边摘掉。
     *
     * 之前这里有个 bug：新号码会同时进胆和拖，校验直接报重叠。
     */
    fun toggleRedBold(number: Int) {
        val d = _ui.value.draft
        _ui.value = _ui.value.copy(
            draft = if (number in d.redBold) {
                d.copy(redBold = d.redBold - number)
            } else {
                d.copy(redBold = d.redBold + number, redPicked = d.redPicked - number)
            },
        )
        draftStorage.save(_ui.value.draft)
    }

    /**
     * 蓝球胆码切换：最多 1 个，点别的号码是**替换**而不是报错——
     * 点两下才能换胆属于故意为难用户。
     */
    fun toggleBlueBold(number: Int) {
        val d = _ui.value.draft
        _ui.value = _ui.value.copy(
            draft = if (number in d.blueBold) {
                d.copy(blueBold = emptySet())
            } else {
                d.copy(blueBold = setOf(number), bluePicked = d.bluePicked - number)
            },
        )
        draftStorage.save(_ui.value.draft)
    }

    fun setBoldMode(on: Boolean) {
        _ui.value = _ui.value.copy(boldMode = on)
    }

    fun setBlueBoldMode(on: Boolean) {
        _ui.value = _ui.value.copy(blueBoldMode = on)
    }

    fun setBacktestRange(range: BacktestRange) {
        _ui.value = _ui.value.copy(backtestRange = range)
    }

    fun clear() {
        _ui.value = _ui.value.copy(
            draft = TicketDraft(),
            autoReds = emptySet(),
            autoBlues = emptySet(),
            strategy = _ui.value.strategy.copy(pick = null, message = null),
        )
        draftStorage.save(_ui.value.draft)
    }

    /**
     * 机选：只补齐缺的部分，替换上次机选填的号，手选的不动。
     *
     * 点一次出一组随机；再点是全新的一组，不会越点越多。
     * 手选已凑满时什么都不做——总不能把人选好的票再撑爆。
     */
    fun randomFill() {
        val state = _ui.value
        val d = state.draft
        val handPicked = d.redPicked - state.autoReds
        val handBluePool = d.bluePool - state.autoBlues
        val redNeed = (TicketRules.RED_PICK - d.redBold.size - handPicked.size).coerceAtLeast(0)
        val blueNeed = if (handBluePool.isEmpty()) 1 else 0
        if (redNeed == 0 && blueNeed == 0) return
        val redAvail = (1..TicketRules.RED_TOTAL).filter { it !in d.redPool || it in state.autoReds }
        val blueAvail = (1..TicketRules.BLUE_TOTAL).filter { it !in d.bluePool || it in state.autoBlues }
        val reds = NumberGenerator.sampleFrom(redAvail, redNeed).toSet()
        val blues = NumberGenerator.sampleFrom(blueAvail, blueNeed).toSet()
        _ui.value = state.copy(
            draft = d.copy(
                redPicked = handPicked + reds,
                bluePicked = (d.bluePicked - state.autoBlues) + blues,
            ),
            autoReds = reds,
            autoBlues = blues,
            strategy = state.strategy.copy(pick = null, message = null),
        )
        draftStorage.save(_ui.value.draft)
    }

    // ---------------------------------------------------------------- 策略选号

    fun setStrategyKind(kind: StrategyKind) {
        if (_ui.value.strategy.busy || _ui.value.strategy.backtestBusy) return
        _ui.value = _ui.value.copy(
            strategy = _ui.value.strategy.copy(
                kind = kind,
                pick = null,
                message = null,
                backtest = null,
                backtestMessage = null,
            ),
        )
        persistStrategy()
    }

    fun setStrategyLookback(lookback: Int?) {
        if (_ui.value.strategy.busy || _ui.value.strategy.backtestBusy) return
        _ui.value = _ui.value.copy(
            strategy = _ui.value.strategy.copy(
                lookback = lookback,
                autoLookback = false,
                pick = null,
                message = null,
                backtest = null,
                backtestMessage = null,
            ),
        )
        persistStrategy()
    }

    /** 自动选窗：每次生成/回测按近 200 期回测奖金挑一个窗口。 */
    fun setStrategyAuto() {
        if (_ui.value.strategy.busy || _ui.value.strategy.backtestBusy) return
        _ui.value = _ui.value.copy(
            strategy = _ui.value.strategy.copy(
                autoLookback = true,
                pick = null,
                message = null,
                backtest = null,
                backtestMessage = null,
            ),
        )
        persistStrategy()
    }

    fun setStrategyRedCount(value: Int) {
        if (_ui.value.strategy.busy || _ui.value.strategy.backtestBusy) return
        val red = value.coerceIn(TicketRules.RED_PICK, TicketRules.MAX_RED_COMPOUND)
        val maxBlue = maxBlueFor(red)
        val current = _ui.value.strategy
        val blue = current.blueCount.coerceIn(1, maxBlue)
        _ui.value = _ui.value.copy(
            strategy = current.copy(
                redCount = red,
                blueCount = blue,
                pick = null,
                message = null,
                backtest = null,
                backtestMessage = null,
            ),
        )
        persistStrategy()
    }

    fun setStrategyBlueCount(value: Int) {
        if (_ui.value.strategy.busy || _ui.value.strategy.backtestBusy) return
        val blue = value.coerceIn(1, TicketRules.BLUE_TOTAL)
        val maxRed = maxRedFor(blue)
        val current = _ui.value.strategy
        val red = current.redCount.coerceIn(TicketRules.RED_PICK, maxRed)
        _ui.value = _ui.value.copy(
            strategy = current.copy(
                redCount = red,
                blueCount = blue,
                pick = null,
                message = null,
                backtest = null,
                backtestMessage = null,
            ),
        )
        persistStrategy()
    }

    private fun persistStrategy() {
        val s = _ui.value.strategy
        draftStorage.saveStrategyConfig(
            StrategyConfig(
                kind = s.kind,
                redCount = s.redCount,
                blueCount = s.blueCount,
                lookback = s.lookback,
                autoLookback = s.autoLookback,
            ),
        )
    }

    /**
     * 用最近一次开奖之前的窗口打分，生成推荐并把草稿替换成它。
     * 不写死“最优窗口”：研究显示窗口差异在噪声内，默认 100 只是产品选择。
     */
    fun generateStrategy() {
        val state = _ui.value
        val cfg = state.strategy
        if (cfg.busy || cfg.backtestBusy) return
        val history = draws.replayCache.firstOrNull().orEmpty().asReversed()
        if (history.isEmpty()) {
            _ui.value = state.copy(
                strategy = cfg.copy(message = "先同步开奖数据，策略选号才有历史可算。"),
            )
            return
        }
        val config = StrategyConfig(
            kind = cfg.kind,
            redCount = cfg.redCount,
            blueCount = cfg.blueCount,
            lookback = cfg.lookback,
            autoLookback = cfg.autoLookback,
        )
        _ui.value = state.copy(strategy = cfg.copy(busy = true, message = null))
        strategyJob = viewModelScope.launch {
            try {
                val (resolved, autoChoice) = withContext(computeDispatcher) {
                    resolveAutoWindow(config, history)
                }
                val pick = withContext(computeDispatcher) {
                    StrategyPicker.recommend(resolved, history)
                }
                val draft = TicketDraft(
                    redPicked = pick.reds.toSet(),
                    bluePicked = pick.blues.toSet(),
                )
                val latest = _ui.value
                val autoSuffix = autoChoice?.let {
                    when {
                        it.periods <= 0 -> "；自动窗口 ${it.label}（历史不足，沿用手动窗口）"

                        it.holdoutPeriods > 0 ->
                            "；自动窗口 ${it.label}（训练 ${it.periods} 期奖金最高；" +
                                "留出 ${it.holdoutPeriods} 期 ROI %.1f%%）".format(it.holdoutRoi * 100)

                        else -> "；自动窗口 ${it.label}（近 ${it.periods} 期回测奖金最高）"
                    }
                }.orEmpty()
                _ui.value = latest.copy(
                    draft = draft,
                    autoReds = pick.reds.toSet(),
                    autoBlues = pick.blues.toSet(),
                    actionMessage = "已按${pick.kind.label}填入 ${pick.reds.size} 红 ${pick.blues.size} 蓝$autoSuffix",
                    strategy = latest.strategy.copy(
                        busy = false,
                        pick = pick,
                        message = "已填入选号草稿，可手改或直接保存。$autoSuffix",
                    ),
                )
                draftStorage.save(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(
                    strategy = _ui.value.strategy.copy(
                        busy = false,
                        message = e.message ?: "生成失败，请重试",
                    ),
                )
            } finally {
                strategyJob = null
            }
        }
    }

    /**
     * 逐期 walk-forward 回测：第 t 期只用 t 之前的开奖重新推荐，再与第 t 期对奖。
     *
     * 与下面的「守号回测」不同：守号回测固定一组号码，回答“这组号期期买会怎样”；
     * 这里回答“按这个策略每期换号，历史上会怎样”。
     */
    fun runStrategyBacktest() {
        val state = _ui.value
        val cfg = state.strategy
        if (cfg.busy || cfg.backtestBusy) return
        val history = draws.replayCache.firstOrNull().orEmpty().asReversed()
        val config = StrategyConfig(
            kind = cfg.kind,
            redCount = cfg.redCount,
            blueCount = cfg.blueCount,
            lookback = cfg.lookback,
            autoLookback = cfg.autoLookback,
        )
        val required = if (config.autoLookback) {
            (StrategyAutoWindow.CANDIDATES.filterNotNull().minOrNull() ?: 30) + 1
        } else {
            StrategyBacktest.requiredDraws(config)
        }
        if (history.isEmpty()) {
            _ui.value = state.copy(
                strategy = cfg.copy(
                    backtest = null,
                    backtestMessage = "先同步开奖数据，回测才有历史可算。",
                ),
            )
            return
        }
        if (history.size < required) {
            _ui.value = state.copy(
                strategy = cfg.copy(
                    backtest = null,
                    backtestMessage = "历史不足：当前 ${history.size} 期，至少需要 $required 期。",
                ),
            )
            return
        }
        _ui.value = state.copy(
            strategy = cfg.copy(backtest = null, backtestBusy = true, backtestMessage = null),
        )
        strategyJob = viewModelScope.launch {
            try {
                val (resolved, autoChoice) = withContext(computeDispatcher) {
                    resolveAutoWindow(config, history)
                }
                val result = withContext(computeDispatcher) {
                    strategyBacktest(resolved, history)
                }
                val latest = _ui.value
                val sameConfig = latest.strategy.kind == config.kind &&
                    latest.strategy.redCount == config.redCount &&
                    latest.strategy.blueCount == config.blueCount &&
                    latest.strategy.lookback == config.lookback &&
                    latest.strategy.autoLookback == config.autoLookback
                _ui.value = latest.copy(
                    strategy = latest.strategy.copy(
                        backtestBusy = false,
                        backtest = if (sameConfig) result.takeIf { it.periods > 0 } else null,
                        backtestMessage = when {
                            !sameConfig -> null

                            result.periods == 0 -> "历史期数不足，无法回测。"

                            autoChoice != null && autoChoice.holdoutPeriods > 0 ->
                                "自动选窗：${autoChoice.label}（训练 ${autoChoice.periods} 期奖金最高；" +
                                    "留出 ${autoChoice.holdoutPeriods} 期 ROI %.1f%%，95%% 区间 %.1f%%~%.1f%%）"
                                        .format(
                                            autoChoice.holdoutRoi * 100,
                                            autoChoice.holdoutRoiCi.first * 100,
                                            autoChoice.holdoutRoiCi.second * 100,
                                        )

                            autoChoice != null ->
                                "自动选窗：${autoChoice.label}（近 ${autoChoice.periods} 期回测奖金最高）。"

                            else -> null
                        },
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latest = _ui.value
                _ui.value = latest.copy(
                    strategy = latest.strategy.copy(
                        backtestBusy = false,
                        backtest = null,
                        backtestMessage = "回测失败：${e.message ?: e.javaClass.simpleName}",
                    ),
                )
            } finally {
                strategyJob = null
            }
        }
    }

    private fun maxBlueFor(red: Int): Int = (1..TicketRules.BLUE_TOTAL).last {
        TicketRules.binom(red.toLong(), TicketRules.RED_PICK.toLong()) * it <= TicketRules.EXPAND_LIMIT
    }

    private fun maxRedFor(blue: Int): Int = (TicketRules.RED_PICK..TicketRules.MAX_RED_COMPOUND).last {
        TicketRules.binom(it.toLong(), TicketRules.RED_PICK.toLong()) * blue <= TicketRules.EXPAND_LIMIT
    }

    fun save(label: String? = null) {
        val d = _ui.value.draft
        if (!TicketRules.validate(d).isValid) return
        viewModelScope.launch {
            val id = ticketRepository.save(d, label)
            val period = targetLabel(System.currentTimeMillis(), drawRepository.all().asReversed())
            _ui.value = _ui.value.copy(
                draft = TicketDraft(),
                autoReds = emptySet(),
                autoBlues = emptySet(),
                strategy = _ui.value.strategy.copy(pick = null, message = null),
                actionMessage = "已保存（#$id）· 对应 $period",
            )
            draftStorage.save(_ui.value.draft)
        }
    }

    // ------------------------------------------------------------ 票管理

    /** 把已保存的号码载回选号草稿；改动后另存为新票，不覆盖原票。 */
    fun loadForEdit(ticket: Ticket) {
        _ui.value = _ui.value.copy(
            draft = ticket.draft,
            autoReds = emptySet(),
            autoBlues = emptySet(),
            strategy = _ui.value.strategy.copy(pick = null, message = null),
            actionMessage = "已载入 #${ticket.id} 的号码，可修改后另存",
        )
        draftStorage.save(ticket.draft)
    }

    /**
     * 保存预算覆盖方案：每注一个 6+1，蓝球尽量不同。
     *
     * 整批在一个事务里写入（[TicketRepository.saveAll]）：要么全部保存、要么一条不写，
     * 不会出现"存了一半、重试又重复"的半套覆盖票。
     * 只保存号码，不自动记录购买——用户仍需在彩票店买完后再点「记录购买」。
     */
    fun saveCoverage(plan: CoveragePlan, onDone: (String) -> Unit = {}) {
        if (plan.tickets.isEmpty()) return
        viewModelScope.launch {
            val result = runCatching {
                ticketRepository.saveAll(
                    plan.tickets.mapIndexed { index, ticket ->
                        TicketSaveRequest(
                            draft = ticket.toDraft(),
                            label = "覆盖 ${plan.costYuan}元 · ${index + 1}/${plan.tickets.size}",
                        )
                    },
                )
            }
            val message = result.fold(
                onSuccess = { "已保存 ${plan.tickets.size} 注覆盖票（${plan.costYuan} 元）" },
                onFailure = { "覆盖票保存失败（整批未写入）：${it.message ?: "未知错误"}" },
            )
            _ui.value = _ui.value.copy(actionMessage = message)
            onDone(message)
        }
    }

    /** 复制一张票：同一组号码、同一备注加“副本”，不复制购买记录。 */
    fun duplicate(ticket: Ticket) {
        viewModelScope.launch {
            val label = ticket.label?.let { "$it（副本）" } ?: "号码 #${ticket.id} 副本"
            val id = ticketRepository.save(ticket.draft, label)
            _ui.value = _ui.value.copy(actionMessage = "已复制为 #$id")
        }
    }

    fun delete(ticket: Ticket) {
        viewModelScope.launch {
            ticketRepository.delete(ticket.id)
            _ui.value = _ui.value.copy(
                actionMessage = "已删除号码 #${ticket.id}",
                selectedCopyIds = _ui.value.selectedCopyIds - ticket.id,
            )
        }
    }

    /**
     * 单式多注复制：勾选/取消一张单式票。
     * 上限 [SmsCommand.MAX_MULTI_BETS] 注（单票最多 5 注），超了给明确提示而不是静默。
     */
    fun toggleCopySelection(ticket: Ticket) {
        val cur = _ui.value.selectedCopyIds
        _ui.value = when {
            ticket.id in cur -> _ui.value.copy(selectedCopyIds = cur - ticket.id)

            cur.size >= SmsCommand.MAX_MULTI_BETS -> _ui.value.copy(
                actionMessage = "单票最多勾选 ${SmsCommand.MAX_MULTI_BETS} 注（单式多注上限）",
            )

            else -> _ui.value.copy(selectedCopyIds = cur + ticket.id)
        }
    }

    fun clearCopySelection() {
        _ui.value = _ui.value.copy(selectedCopyIds = emptySet())
    }

    fun rename(ticket: Ticket, label: String?) {
        val clean = label?.trim()?.takeIf { it.isNotEmpty() }
        viewModelScope.launch {
            ticketRepository.rename(ticket.id, clean)
            _ui.value = _ui.value.copy(
                actionMessage = if (clean == null) "已清除 #${ticket.id} 的备注" else "备注已保存：$clean",
            )
        }
    }

    /** 记录一笔购买：花费按当前注数 × 2 元。 */
    fun recordPurchase(ticket: Ticket) {
        viewModelScope.launch {
            val cost = ticket.draft.priceYuan
            purchaseRepository.record(ticket.id, cost)
            _ui.value = _ui.value.copy(
                actionMessage = "已记录一笔购买（$cost 元）：下一期开奖后自动对奖",
            )
        }
    }

    /** 撤销最近一笔购买（手滑记错时用）。 */
    fun undoLastPurchase(ticket: Ticket) {
        val latest = purchases.value.filter { it.ticketId == ticket.id }
            .maxByOrNull { it.purchasedAtEpochMs } ?: return
        viewModelScope.launch {
            purchaseRepository.delete(latest.id)
            _ui.value = _ui.value.copy(actionMessage = "已撤销 #${ticket.id} 最近一笔购买")
        }
    }

    // ------------------------------------------------------------ 历史数据同步

    /** 从官方接口拉取开奖数据（首次会导入全部历史）。 */
    fun syncDraws() {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(syncMessage = "正在同步…")
            when (val r = drawRepository.syncFromOfficial()) {
                is SyncResult.Success ->
                    _ui.value = _ui.value.copy(
                        syncMessage = "新增 ${r.imported} 期，本地共 ${r.totalDraws} 期",
                    )

                SyncResult.AlreadyUpToDate ->
                    _ui.value = _ui.value.copy(syncMessage = "已是最新，共 ${_ui.value.drawCount} 期")

                is SyncResult.Failure ->
                    _ui.value = _ui.value.copy(syncMessage = "同步失败：${r.reason}")
            }
        }
    }
}

/** 购票日历的单日标记。 */
enum class DayMark { NONE, PENDING, MISS, WIN }

/** 购买日期 → 当日标记；同一天多笔取信息量最大的一个（中奖 > 未中 > 待开奖）。 */
fun dayMarksOf(
    purchases: List<Purchase>,
    outcomes: Map<Long, PurchaseOutcome>,
): Map<LocalDate, DayMark> {
    val out = HashMap<LocalDate, DayMark>()
    for (p in purchases) {
        val o = outcomes[p.id] ?: continue
        // 与购买绑定同一口径：本地时区的购买日期
        val date = Instant.fromEpochMilliseconds(p.purchasedAtEpochMs)
            .toLocalDateTime(TimeZone.currentSystemDefault()).date
        val mark = when {
            o.isPending -> DayMark.PENDING
            o.hasWon -> DayMark.WIN
            else -> DayMark.MISS
        }
        if (rankOf(mark) > rankOf(out[date] ?: DayMark.NONE)) out[date] = mark
    }
    return out
}

private fun rankOf(mark: DayMark): Int = when (mark) {
    DayMark.WIN -> 3
    DayMark.MISS -> 2
    DayMark.PENDING -> 1
    DayMark.NONE -> 0
}
