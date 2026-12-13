package com.ssqpick.rules

import com.ssqpick.model.Draw
import com.ssqpick.model.PrizeTier
import com.ssqpick.model.TicketDraft

/**
 * 一注草稿的历史回测：在本地全部开奖上跑一遍，回答三个问题——
 * 中过几次、蓝中过几次、如果期期都买是赚是赔。
 *
 * 单位是"注·期"（一张复式票一期含多注）：中 k 红的注数逐期用
 * [TicketRules.redMatchCounts] 的 O(1) 组合计数累加，不展开注。
 * 口径与 [HistoryScanner] 同源，同一份数据不会有两张卡打出架来。
 */
data class DraftBacktest(
    val draws: Int,
    val betsPerDraw: Long,
    /** 总注·期 = 注数 × 期数，一切占比的分母。 */
    val totalBetDraws: Long,
    /** 中 k 红 → 注·期（k = 0..6）。 */
    val redHitBets: Map<Int, Long>,
    /** 蓝命中的注·期。 */
    val blueHitBets: Long,
    /** 中过奖的注·期（任意奖级）。 */
    val winningBets: Long,
    /** 至少中过一注的期数。 */
    val winningDraws: Long,
    /** 各奖级命中注数（只含 >0 的奖级）。 */
    val tierCounts: Map<PrizeTier, Long>,
    /** 假装期期都买的总投入（元）。 */
    val costYuan: Long,
    /** 按各期实付额累加的总奖金（元）。 */
    val prizeYuan: Long,
    /** 逐期累计净收益（元）：奖金累计 − 投入累计；画图时再转 Float。 */
    val cumulativeNet: List<Double> = emptyList(),
) {
    fun redRate(k: Int): Double = if (totalBetDraws > 0) {
        (redHitBets[k] ?: 0L).toDouble() / totalBetDraws
    } else {
        0.0
    }

    val blueRate: Double get() = if (totalBetDraws > 0) blueHitBets.toDouble() / totalBetDraws else 0.0

    /** 回报率：奖金 ÷ 投入。长期看它小于 1 是数学，不是运气不好。 */
    val roi: Double get() = if (costYuan > 0) prizeYuan.toDouble() / costYuan else 0.0

    companion object {
        fun empty(draws: Int) = DraftBacktest(
            draws = draws,
            betsPerDraw = 0L,
            totalBetDraws = 0L,
            redHitBets = emptyMap(),
            blueHitBets = 0L,
            winningBets = 0L,
            winningDraws = 0L,
            tierCounts = emptyMap(),
            costYuan = 0L,
            prizeYuan = 0L,
        )
    }
}

/**
 * 固定票回测：同一组号码在每期都买一遍。
 *
 * [draws] 顺序不限；内部按日期升序累计，[DraftBacktest.cumulativeNet] 的
 * 时间轴因此总是从早到晚。
 */
fun backtest(draft: TicketDraft, draws: List<Draw>): DraftBacktest = backtestAscending(draft, draws.sortedWith(compareBy({ it.date }, { it.code })))

/** [asc] 必须按日期升序；ViewModel 复用升序列表，避免每次草稿变化都全库排序。 */
fun backtestAscending(draft: TicketDraft, asc: List<Draw>): DraftBacktest {
    if (!TicketRules.validate(draft).isValid) return DraftBacktest.empty(asc.size)
    val bets = TicketRules.betCount(draft)
    val costPerDraw = bets * TicketRules.PRICE_YUAN
    val redAcc = HashMap<Int, Long>()
    val tierAcc = HashMap<PrizeTier, Long>()
    val net = DoubleArray(asc.size)
    var netRun = 0L
    var blueHit = 0L
    var winning = 0L
    var winningDraws = 0L
    var prize = 0L
    for ((i, d) in asc.withIndex()) {
        for ((k, rc) in TicketRules.redMatchCounts(draft, d)) {
            redAcc[k] = (redAcc[k] ?: 0L) + rc
        }
        blueHit += TicketRules.blueMatchCounts(draft, d).first
        // 一次遍历同时拿奖级分布与金额：奖级分布与金额同源，避免 evaluate 再算一遍
        val breakdown = TicketRules.prizeBreakdown(draft, d)
        if (breakdown.isNotEmpty()) winningDraws++
        winning += breakdown.values.sum()
        var prizeThisDraw = 0L
        for ((tier, count) in breakdown) {
            tierAcc[tier] = (tierAcc[tier] ?: 0L) + count
            prizeThisDraw += TicketRules.amountFor(tier, d) * count
        }
        prize += prizeThisDraw
        netRun += prizeThisDraw - costPerDraw
        net[i] = netRun.toDouble()
    }
    return DraftBacktest(
        draws = asc.size,
        betsPerDraw = bets,
        totalBetDraws = bets * asc.size,
        redHitBets = redAcc,
        blueHitBets = blueHit,
        winningBets = winning,
        winningDraws = winningDraws,
        tierCounts = tierAcc,
        costYuan = bets * asc.size * TicketRules.PRICE_YUAN,
        prizeYuan = prize,
        cumulativeNet = net.toList(),
    )
}

/**
 * 中 k 红的理论概率（单次开奖）。
 *
 * 无胆：超几何分布 Hypergeometric(33, |池|, 6)。
 * 有胆（胆 b 个、拖 t 个）：全中 k = 先中 j 个胆 × 再从拖里中 k-j，
 * 对 j 求和。蓝（单注 1 蓝、无胆）理论命中率恒为 1/16，
 * 蓝胆拖每注 2 蓝则为 2/16——见 [theoreticalBlueHitRate]。
 */
fun theoreticalRedDistribution(draft: TicketDraft): Map<Int, Double> {
    val out = HashMap<Int, Double>()
    val b = draft.redBold.size
    val t = draft.redPicked.size
    for (k in 0..TicketRules.RED_PICK) {
        var p = 0.0
        if (b == 0) {
            p = hypergeometric(population = 33, successes = t, draws = 6, k = k)
        } else {
            for (j in 0..minOf(b, 6)) {
                val pBold = hypergeometric(population = 33, successes = b, draws = 6, k = j)
                if (pBold > 0) {
                    p += pBold * hypergeometric(population = 33 - b, successes = t, draws = 6 - j, k = k - j)
                }
            }
        }
        out[k] = p
    }
    return out
}

/** 每注蓝球命中率的理论值：无胆 1/16，蓝胆拖每注含胆+拖两个蓝 → 2/16。 */
fun theoreticalBlueHitRate(draft: TicketDraft): Double = if (draft.blueBold.isEmpty()) 1.0 / TicketRules.BLUE_TOTAL else 2.0 / TicketRules.BLUE_TOTAL

private fun hypergeometric(population: Int, successes: Int, draws: Int, k: Int): Double {
    if (k < 0 || k > draws || k > successes || draws - k > population - successes) return 0.0
    val total = TicketRules.binom(population.toLong(), draws.toLong()).toDouble()
    if (total <= 0) return 0.0
    return TicketRules.binom(successes.toLong(), k.toLong()) *
        TicketRules.binom((population - successes).toLong(), (draws - k).toLong()) / total
}
