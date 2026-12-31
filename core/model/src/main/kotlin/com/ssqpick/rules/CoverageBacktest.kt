package com.ssqpick.rules

import com.ssqpick.model.Draw
import com.ssqpick.model.PrizeTier
import kotlinx.datetime.LocalDate

/** 一套覆盖方案在某一期开奖里的中奖明细（只记录至少中了一注的期）。 */
data class CoverageDrawHit(
    val code: String,
    val date: LocalDate,
    /** 这一期各奖级的中奖注数（只含 > 0 的奖级）。 */
    val tierCounts: Map<PrizeTier, Int>,
    /** 这一期按公告实付额累加的奖金（元）。 */
    val amountYuan: Long,
) {
    val winningTickets: Int get() = tierCounts.values.sum()

    val topTier: PrizeTier? get() = tierCounts.keys.maxByOrNull { it.rank }
}

/**
 * 一套预算覆盖方案的历史中奖回测：把这套号的每一注拿到历史开奖上逐注对奖。
 *
 * 口径与守号回测 / 官方奖级表同源（[TicketRules.tierFor] + [TicketRules.amountFor]）：
 * 一、二等奖按当期公告实付额计，固定奖按 [PrizeTier.fixedAmountYuan]。
 * 它回答的是“如果过去每期都买这一整套号会中些什么”，不预示下一期；
 * 奖金长期低于投入是数学，不是运气。
 */
data class CoverageBacktest(
    /** 参与对奖的期数。 */
    val draws: Int,
    /** 每期买的注数。 */
    val tickets: Int,
    /** 假设每期都买：总投入（元）= 注数 × 期数 × 2。 */
    val costYuan: Long,
    /** 总奖金（元）。 */
    val prizeYuan: Long,
    /** 至少中过一注的期数。 */
    val winningDraws: Int,
    /** 各奖级中奖总注数（只含实际中过的奖级）。 */
    val tierCounts: Map<PrizeTier, Long>,
    /** 中过奖的期，按期号从新到旧。 */
    val hits: List<CoverageDrawHit>,
) {
    /** 中奖总注数（注·期）。 */
    val winningTickets: Long get() = tierCounts.values.sum()

    /** 净收益（元）：总奖金 − 总投入。长期为负。 */
    val netYuan: Long get() = prizeYuan - costYuan

    /** 回报率：奖金 ÷ 投入。 */
    val roi: Double get() = if (costYuan > 0) prizeYuan.toDouble() / costYuan else 0.0

    /** 中过奖（至少一注）的期数占比。 */
    val winRate: Double get() = if (draws > 0) winningDraws.toDouble() / draws else 0.0

    companion object {
        fun empty(tickets: Int = 0, draws: Int = 0) = CoverageBacktest(
            draws = draws,
            tickets = tickets,
            costYuan = 0,
            prizeYuan = 0,
            winningDraws = 0,
            tierCounts = emptyMap(),
            hits = emptyList(),
        )
    }
}

/**
 * 把这套 [plan] 的每一注拿到 [draws] 的每一期上逐注对奖。
 *
 * 纯内存、无随机：50 注 × 2101 期约 10 万次位运算，毫秒级。
 * [draws] 顺序不限；命中记录按期号新→旧返回。
 */
fun backtestCoverage(plan: CoveragePlan, draws: List<Draw>): CoverageBacktest {
    val ticketCount = plan.tickets.size
    if (ticketCount == 0 || draws.isEmpty()) return CoverageBacktest.empty(ticketCount, draws.size)

    val ticketMasks = LongArray(ticketCount) { i -> maskOf(plan.tickets[i].reds) }
    val ticketBlues = IntArray(ticketCount) { i -> plan.tickets[i].blue }
    val ordered = draws.sortedWith(compareBy({ it.date }, { it.code })).asReversed()

    val tierTotals = LongArray(PrizeTier.entries.size)
    val hitsDesc = ArrayList<CoverageDrawHit>()
    var prize = 0L
    var winningDraws = 0

    for (d in ordered) {
        val drawMask = maskOf(d.red)
        var drawAmount = 0L
        var drawTickets = 0
        var perTier: IntArray? = null
        for (i in 0 until ticketCount) {
            val redHits = java.lang.Long.bitCount(ticketMasks[i] and drawMask)
            val tier = TicketRules.tierFor(redHits, ticketBlues[i] == d.blue) ?: continue
            val counts = perTier ?: IntArray(PrizeTier.entries.size).also { perTier = it }
            counts[tier.ordinal]++
            drawTickets++
            drawAmount += TicketRules.amountFor(tier, d)
        }
        if (drawTickets == 0) continue
        winningDraws++
        prize += drawAmount
        val counts = perTier!!
        val map = LinkedHashMap<PrizeTier, Int>()
        for (tier in PrizeTier.entries) {
            val c = counts[tier.ordinal]
            if (c > 0) {
                map[tier] = c
                tierTotals[tier.ordinal] += c
            }
        }
        hitsDesc += CoverageDrawHit(code = d.code, date = d.date, tierCounts = map, amountYuan = drawAmount)
    }

    val totals = LinkedHashMap<PrizeTier, Long>()
    for (tier in PrizeTier.entries) {
        if (tierTotals[tier.ordinal] > 0) totals[tier] = tierTotals[tier.ordinal]
    }
    return CoverageBacktest(
        draws = ordered.size,
        tickets = ticketCount,
        costYuan = ticketCount * TicketRules.PRICE_YUAN * ordered.size,
        prizeYuan = prize,
        winningDraws = winningDraws,
        tierCounts = totals,
        hits = hitsDesc,
    )
}
