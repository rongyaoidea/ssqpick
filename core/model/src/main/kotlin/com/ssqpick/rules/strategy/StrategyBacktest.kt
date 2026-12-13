package com.ssqpick.rules.strategy

import com.ssqpick.model.Draw
import com.ssqpick.model.PrizeTier
import com.ssqpick.model.TicketDraft
import com.ssqpick.rules.TicketRules
import com.ssqpick.rules.redMaskOf
import com.ssqpick.rules.toMasks

/**
 * 一个策略的逐期 walk-forward 回测。
 *
 * 第 t 期只使用 `draws[0, t)` 重新推荐，再与 `draws[t]` 对奖；因此结果里
 * 不包含未来数据。它和「拿当前推荐回测全部历史」是两件事：后者是固定票
 * 回测，早于选号数据的期次会用到未来信息。
 *
 * 统计口径：
 * - [coverage]、[winningPeriods]、[blueHitPeriods] 按「期」；
 * - [winningBets]、[tierBets] 按「注」；复式一期含 [betsPerPeriod] 注。
 */
data class StrategyBacktest(
    val kind: StrategyKind,
    val redCount: Int,
    val blueCount: Int,
    val lookback: Int?,
    /** 实际评估的期数。 */
    val periods: Int,
    /** 每期买多少注：C(redCount, 6) × blueCount。 */
    val betsPerPeriod: Long,
    /** periods × betsPerPeriod。 */
    val totalBets: Long,
    val firstCode: String,
    val lastCode: String,
    /** 每期推荐红球覆盖的开奖红球数（0..6）→ 期数。 */
    val coverage: Map<Int, Long>,
    /** 所有注的红球命中总数；除以 [totalBets] 得每注平均。 */
    val redHits: Long,
    /** 至少命中一个蓝球的期数。 */
    val blueHitPeriods: Long,
    /** 所有注里蓝球命中的注数；除以 [totalBets] 得每注蓝球命中率。 */
    val blueHits: Long,
    /** 至少中一注的期数。 */
    val winningPeriods: Long,
    /** 中奖注数（注·期）。 */
    val winningBets: Long,
    /** 奖级 → 中奖注数。 */
    val tierBets: Map<PrizeTier, Long>,
    /** 奖级 → 至少中一次该奖级的期数。 */
    val tierPeriods: Map<PrizeTier, Long>,
    val costYuan: Long,
    val prizeYuan: Long,
    /** 逐期累计净收益（元），按时间升序；画图时再转 Float。 */
    val cumulativeNet: List<Double> = emptyList(),
) {
    val avgRedHitsPerBet: Double
        get() = if (totalBets > 0) redHits.toDouble() / totalBets else 0.0

    val avgCoverage: Double
        get() = if (periods > 0) coverage.entries.sumOf { it.key.toDouble() * it.value } / periods else 0.0

    val bluePeriodRate: Double
        get() = if (periods > 0) blueHitPeriods.toDouble() / periods else 0.0

    val blueBetRate: Double
        get() = if (totalBets > 0) blueHits.toDouble() / totalBets else 0.0

    val winPeriodRate: Double
        get() = if (periods > 0) winningPeriods.toDouble() / periods else 0.0

    val roi: Double
        get() = if (costYuan > 0) prizeYuan.toDouble() / costYuan else 0.0

    fun coverageRate(k: Int): Double = if (periods > 0) (coverage[k] ?: 0L).toDouble() / periods else 0.0

    fun periodsOf(tier: PrizeTier): Long = tierPeriods[tier] ?: 0L

    fun betsOf(tier: PrizeTier): Long = tierBets[tier] ?: 0L

    companion object {
        /** 至少要有 2 期历史，Markov 才有一阶转移可数。 */
        const val MIN_HISTORY = 2

        /** 单注 6 个红球在 33 选 6 里的期望命中数。 */
        val THEORETICAL_RED_HITS_PER_BET = TicketRules.RED_PICK.toDouble() * TicketRules.RED_PICK / TicketRules.RED_TOTAL

        /** 回测至少需要多少期开奖：窗口 + 1 期用于对奖。 */
        fun requiredDraws(config: StrategyConfig): Int = maxOf(config.lookback ?: MIN_HISTORY, MIN_HISTORY) + 1

        fun empty(config: StrategyConfig) = StrategyBacktest(
            kind = config.kind,
            redCount = config.redCount,
            blueCount = config.blueCount,
            lookback = config.lookback,
            periods = 0,
            betsPerPeriod = config.betCount,
            totalBets = 0L,
            firstCode = "",
            lastCode = "",
            coverage = emptyMap(),
            redHits = 0L,
            blueHitPeriods = 0L,
            blueHits = 0L,
            winningPeriods = 0L,
            winningBets = 0L,
            tierBets = emptyMap(),
            tierPeriods = emptyMap(),
            costYuan = 0L,
            prizeYuan = 0L,
            cumulativeNet = emptyList(),
        )

        /** 推荐 r 个红球时，开奖 6 个红球落在池中的个数分布（超几何）。 */
        fun theoreticalCoverage(redCount: Int): Map<Int, Double> {
            val total = TicketRules.binom(TicketRules.RED_TOTAL.toLong(), TicketRules.RED_PICK.toLong()).toDouble()
            return (0..TicketRules.RED_PICK).associateWith { k ->
                if (k > redCount || TicketRules.RED_PICK - k > TicketRules.RED_TOTAL - redCount) {
                    0.0
                } else {
                    TicketRules.binom(redCount.toLong(), k.toLong()) *
                        TicketRules.binom(
                            (TicketRules.RED_TOTAL - redCount).toLong(),
                            (TicketRules.RED_PICK - k).toLong(),
                        ) / total
                }
            }
        }

        /** 推荐 b 个不同蓝球时，一期至少中一个蓝球的概率；开奖蓝球均匀，直接 b/16。 */
        fun theoreticalBluePeriodRate(blueCount: Int): Double = blueCount.coerceIn(0, TicketRules.BLUE_TOTAL).toDouble() / TicketRules.BLUE_TOTAL

        /** 推荐 r 个红球时，一期覆盖的开奖红球期望数。 */
        fun theoreticalCoverageMean(redCount: Int): Double = TicketRules.RED_PICK.toDouble() * redCount / TicketRules.RED_TOTAL
    }
}

/**
 * 按时间升序做 walk-forward：第 t 期只用 `draws[0, t)` 推荐，再与 `draws[t]` 对奖。
 *
 * [draws] 顺序不限，函数内部按日期排序；[evaluationPeriods] 不为 null 时只评估
 * 最后 N 期，但每期仍然使用该期之前的**全部**历史，适合比较不同窗口的近期表现。
 * 历史期数不足时返回 [StrategyBacktest.empty]。
 */
fun strategyBacktest(
    config: StrategyConfig,
    draws: List<Draw>,
    evaluationPeriods: Int? = null,
): StrategyBacktest {
    require(!config.autoLookback) { "自动窗口需要先解析" }
    require(evaluationPeriods == null || evaluationPeriods > 0) { "evaluationPeriods=$evaluationPeriods" }
    val asc = draws.sortedWith(compareBy({ it.date }, { it.code }))
    val warmup = StrategyBacktest.requiredDraws(config) - 1
    val start = evaluationPeriods?.let { maxOf(warmup, asc.size - it) } ?: warmup
    if (asc.size <= start) return StrategyBacktest.empty(config)

    val periods = asc.size - start
    val betsPerPeriod = config.betCount
    val pricePerPeriod = betsPerPeriod * TicketRules.PRICE_YUAN
    val coverage = HashMap<Int, Long>()
    val tierBets = HashMap<PrizeTier, Long>()
    val tierPeriods = HashMap<PrizeTier, Long>()
    val cumulativeNet = DoubleArray(periods)
    var redHits = 0L
    var blueHits = 0L
    var blueHitPeriods = 0L
    var winningPeriods = 0L
    var winningBets = 0L
    var costYuan = 0L
    var prizeYuan = 0L
    var netRun = 0L

    for (t in start until asc.size) {
        val draw = asc[t]
        val pick = StrategyPicker.recommend(config, asc.subList(0, t))
        val draft = TicketDraft(redPicked = pick.reds.toSet(), bluePicked = pick.blues.toSet())
        val masks = draft.toMasks()
        val drawRedMask = redMaskOf(draw.red)
        val redHitsThisDraw = TicketRules.redHitTotal(masks, drawRedMask)
        val blueHit = TicketRules.blueMatchCounts(masks, draw.blue).first
        val tierHits = LongArray(PrizeTier.entries.size)
        TicketRules.accumulateTierCounts(masks, drawRedMask, draw.blue, tierHits)

        val covered = java.lang.Long.bitCount(masks.redPoolMask and drawRedMask)
        coverage[covered] = (coverage[covered] ?: 0L) + 1
        redHits += redHitsThisDraw
        blueHits += blueHit
        if (blueHit > 0) blueHitPeriods++

        var prizeThisDraw = 0L
        var wonThisDraw = false
        PrizeTier.entries.forEachIndexed { index, tier ->
            val count = tierHits[index]
            if (count > 0L) {
                wonThisDraw = true
                tierBets[tier] = (tierBets[tier] ?: 0L) + count
                tierPeriods[tier] = (tierPeriods[tier] ?: 0L) + 1
                winningBets += count
                prizeThisDraw += TicketRules.amountFor(tier, draw) * count
            }
        }
        if (wonThisDraw) winningPeriods++
        costYuan += pricePerPeriod
        prizeYuan += prizeThisDraw
        netRun += prizeThisDraw - pricePerPeriod
        cumulativeNet[t - start] = netRun.toDouble()
    }

    return StrategyBacktest(
        kind = config.kind,
        redCount = config.redCount,
        blueCount = config.blueCount,
        lookback = config.lookback,
        periods = periods,
        betsPerPeriod = betsPerPeriod,
        totalBets = periods.toLong() * betsPerPeriod,
        firstCode = asc[start].code,
        lastCode = asc.last().code,
        coverage = coverage,
        redHits = redHits,
        blueHitPeriods = blueHitPeriods,
        blueHits = blueHits,
        winningPeriods = winningPeriods,
        winningBets = winningBets,
        tierBets = tierBets,
        tierPeriods = tierPeriods,
        costYuan = costYuan,
        prizeYuan = prizeYuan,
        cumulativeNet = cumulativeNet.toList(),
    )
}

/** 自动选窗结果：某个回看窗口在最近 [periods] 期 walk-forward 里的表现。 */
data class AutoWindowChoice(
    val lookback: Int?,
    /** 选窗用的训练期数。 */
    val periods: Int,
    val prizeYuan: Long,
    val costYuan: Long,
    /** 训练期之后独立的留出期表现。 */
    val holdoutPeriods: Int = 0,
    val holdoutPrizeYuan: Long = 0,
    val holdoutCostYuan: Long = 0,
    val holdoutNet: List<Double> = emptyList(),
) {
    val roi: Double
        get() = if (costYuan > 0) prizeYuan.toDouble() / costYuan else 0.0

    /** 每期平均奖金；不同候选评估期数不一致时用它比较，避免总奖金被期数放大。 */
    val avgPrizeYuan: Double
        get() = if (periods > 0) prizeYuan.toDouble() / periods else 0.0

    val holdoutRoi: Double
        get() = if (holdoutCostYuan > 0) holdoutPrizeYuan.toDouble() / holdoutCostYuan else 0.0

    /** 留出期 ROI 的 95% 正态近似区间；样本少时很宽，这正是要展示的。 */
    val holdoutRoiCi: Pair<Double, Double>
        get() {
            if (holdoutNet.size < 2 || holdoutCostYuan <= 0) return 0.0 to 0.0
            val mean = holdoutNet.average()
            val sd = kotlin.math.sqrt(holdoutNet.sumOf { (it - mean) * (it - mean) } / (holdoutNet.size - 1))
            val margin = 1.96 * sd / kotlin.math.sqrt(holdoutNet.size.toDouble())
            val costPerPeriod = holdoutCostYuan.toDouble() / holdoutNet.size
            if (costPerPeriod <= 0.0) return 0.0 to 0.0
            return (1.0 + (mean - margin) / costPerPeriod) to
                (1.0 + (mean + margin) / costPerPeriod)
        }

    val label: String
        get() = lookback?.let { "$it 期" } ?: "全部"
}

/**
 * 自动选窗：对每个回看窗口做最近 [evaluationPeriods] 期的 walk-forward，选奖金最高的一个。
 *
 * 这只是样本内择优，不是未来最优；调用方必须把这句话显示给用户。
 */
object StrategyAutoWindow {
    const val EVALUATION_PERIODS = 200
    const val TRAIN_RATIO = 0.8
    const val MIN_HOLDOUT_PERIODS = 10

    val CANDIDATES: List<Int?> = listOf(30, 50, 100, 200, 500, 1000, null)

    fun choose(
        config: StrategyConfig,
        draws: List<Draw>,
        evaluationPeriods: Int = EVALUATION_PERIODS,
    ): AutoWindowChoice {
        val desiredHoldout = (evaluationPeriods * (1.0 - TRAIN_RATIO))
            .toInt().coerceAtLeast(MIN_HOLDOUT_PERIODS)
        val holdoutPeriods = minOf(desiredHoldout, (draws.size - 31).coerceAtLeast(0))
        val trainPeriods = (evaluationPeriods - holdoutPeriods).coerceAtLeast(1)
        val cut = draws.size - holdoutPeriods
        if (holdoutPeriods < MIN_HOLDOUT_PERIODS || cut <= 30) {
            // 历史太短，无法留出评估：退化为按全部数据选窗，并明确标记为无留出。
            val bt = strategyBacktest(config.copy(autoLookback = false), draws, trainPeriods)
            return AutoWindowChoice(
                lookback = config.lookback,
                periods = bt.periods,
                prizeYuan = bt.prizeYuan,
                costYuan = bt.costYuan,
            )
        }
        val trainingDraws = draws.take(cut)
        val options = CANDIDATES.mapNotNull { lookback ->
            val bt = strategyBacktest(
                config = config.copy(lookback = lookback, autoLookback = false),
                draws = trainingDraws,
                evaluationPeriods = trainPeriods,
            )
            if (bt.periods > 0) {
                AutoWindowChoice(
                    lookback = lookback,
                    periods = bt.periods,
                    prizeYuan = bt.prizeYuan,
                    costYuan = bt.costYuan,
                )
            } else {
                null
            }
        }
        val best = options.sortedWith(
            compareByDescending<AutoWindowChoice> { it.avgPrizeYuan }
                .thenByDescending { it.prizeYuan }
                .thenBy { it.lookback ?: Int.MAX_VALUE },
        ).firstOrNull() ?: return AutoWindowChoice(config.lookback, 0, 0, 0)

        val resolved = config.copy(lookback = best.lookback, autoLookback = false)
        val holdout = strategyBacktest(resolved, draws, holdoutPeriods)
        val net = holdout.cumulativeNet
        val perPeriodNet = net.mapIndexed { i, value -> value - if (i == 0) 0.0 else net[i - 1] }
        return best.copy(
            holdoutPeriods = holdout.periods,
            holdoutPrizeYuan = holdout.prizeYuan,
            holdoutCostYuan = holdout.costYuan,
            holdoutNet = perPeriodNet,
        )
    }
}
