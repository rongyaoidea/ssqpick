package com.ssqpick.rules

import com.ssqpick.model.Draw
import com.ssqpick.model.DrawPrizeGrade
import com.ssqpick.model.PrizeTier
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class CoverageBacktestTest {

    private fun draw(
        code: String,
        day: Int,
        reds: List<Int>,
        blue: Int,
        firstYuan: Long = 0L,
        secondYuan: Long = 0L,
    ): Draw {
        val grades = ArrayList<DrawPrizeGrade>()
        if (firstYuan > 0) grades += DrawPrizeGrade(PrizeTier.FIRST, 1, firstYuan)
        if (secondYuan > 0) grades += DrawPrizeGrade(PrizeTier.SECOND, 1, secondYuan)
        return Draw(
            code = code,
            date = LocalDate.parse("2026-01-01").plus(day - 1, DateTimeUnit.DAY),
            red = reds,
            blue = blue,
            prizeGrades = grades,
        )
    }

    private fun planOf(vararg tickets: CoverageTicket): CoveragePlan = CoveragePlan(
        budgetYuan = tickets.size * 2L,
        costYuan = tickets.size * 2L,
        tickets = tickets.toList(),
        anyPrizeProbability = 0.0,
        coveredBlues = tickets.map { it.blue }.distinct().size,
    )

    @Test
    fun `单注方案对历史逐期对奖并列出中奖明细`() {
        val plan = planOf(CoverageTicket(listOf(1, 2, 3, 4, 5, 6), 1))
        val a = draw("A", 1, listOf(1, 2, 3, 4, 5, 6), 1, firstYuan = 5_000_000) // 6+1 一等奖
        val b = draw("B", 2, listOf(1, 2, 3, 4, 5, 6), 2, secondYuan = 150_000) // 6+0 二等奖
        val c = draw("C", 3, listOf(1, 2, 3, 7, 8, 9), 2) // 3+0 未中奖
        val d = draw("D", 4, listOf(1, 2, 7, 8, 9, 10), 1) // 2+1 六等奖 5 元
        val e = draw("E", 5, listOf(1, 2, 3, 7, 8, 9), 1) // 3+1 五等奖 10 元

        val bt = backtestCoverage(plan, listOf(d, a, e, c, b)) // 乱序输入
        assertEquals(5, bt.draws)
        assertEquals(1, bt.tickets)
        assertEquals(10L, bt.costYuan)
        assertEquals(5_000_000L + 150_000L + 10L + 5L, bt.prizeYuan)
        assertEquals(bt.prizeYuan - bt.costYuan, bt.netYuan)
        assertEquals(4, bt.winningDraws)
        assertEquals(4L, bt.winningTickets)
        assertEquals(0.8, bt.winRate, 1e-12)
        assertEquals(bt.prizeYuan.toDouble() / 10.0, bt.roi, 1e-12)
        assertEquals(
            mapOf(PrizeTier.FIRST to 1L, PrizeTier.SECOND to 1L, PrizeTier.FIFTH to 1L, PrizeTier.SIXTH to 1L),
            bt.tierCounts,
        )

        // 命中记录按期号从新到旧，未中奖的 C 不出现
        assertEquals(listOf("E", "D", "B", "A"), bt.hits.map { it.code })
        val hitE = bt.hits.first()
        assertEquals(mapOf(PrizeTier.FIFTH to 1), hitE.tierCounts)
        assertEquals(10L, hitE.amountYuan)
        assertEquals(PrizeTier.FIFTH, hitE.topTier)
        val hitA = bt.hits.last()
        assertEquals(5_000_000L, hitA.amountYuan)
        assertEquals(PrizeTier.FIRST, hitA.topTier)
        assertEquals(LocalDate.parse("2026-01-01"), hitA.date)
        assertEquals(bt.prizeYuan, bt.hits.sumOf { it.amountYuan })
    }

    @Test
    fun `多注在同一期分别中奖会汇总到同一条记录`() {
        val plan = planOf(
            CoverageTicket(listOf(1, 2, 3, 4, 5, 6), 1),
            CoverageTicket(listOf(7, 8, 9, 10, 11, 12), 1),
        )
        // 两注都是 3 红 + 蓝 → 各中五等奖 10 元
        val d = draw("X", 9, listOf(1, 2, 3, 7, 8, 9), 1)
        val bt = backtestCoverage(plan, listOf(d))
        assertEquals(1, bt.draws)
        assertEquals(2, bt.tickets)
        assertEquals(4L, bt.costYuan)
        assertEquals(20L, bt.prizeYuan)
        assertEquals(1, bt.winningDraws)
        assertEquals(2L, bt.winningTickets)
        assertEquals(mapOf(PrizeTier.FIFTH to 2L), bt.tierCounts)
        val hit = bt.hits.single()
        assertEquals(mapOf(PrizeTier.FIFTH to 2), hit.tierCounts)
        assertEquals(2, hit.winningTickets)
        assertEquals(20L, hit.amountYuan)
    }

    @Test
    fun `空方案或空开奖返回空回测`() {
        val ticket = CoverageTicket(listOf(1, 2, 3, 4, 5, 6), 1)
        val someDraw = draw("A", 1, listOf(1, 2, 3, 4, 5, 6), 1, firstYuan = 1_000_000)

        val noTickets = backtestCoverage(planOf(), listOf(someDraw))
        assertEquals(0, noTickets.tickets)
        assertEquals(1, noTickets.draws)
        assertEquals(0L, noTickets.costYuan)
        assertEquals(0L, noTickets.prizeYuan)
        assertTrue(noTickets.hits.isEmpty())

        val noDraws = backtestCoverage(planOf(ticket), emptyList())
        assertEquals(1, noDraws.tickets)
        assertEquals(0, noDraws.draws)
        assertEquals(0L, noDraws.costYuan)
        assertEquals(0.0, noDraws.roi, 1e-12)
        assertTrue(noDraws.hits.isEmpty())
    }

    @Test
    fun `口径与单票守号回测逐项一致`() {
        val plan = CoveragePlanner.plan(10, Random(42))
        val draws = ArrayList<Draw>()
        var day = 1
        for (ticket in plan.tickets) {
            val reds = ticket.reds
            val other = (1..33).filter { it !in reds }
            // 6+1 一等奖、6+0 二等奖、5+1 三等奖、5+0 四等奖、4+1 四等奖
            draws += draw("F$day", day++, reds, ticket.blue, firstYuan = 800_000, secondYuan = 120_000)
            draws += draw("S$day", day++, reds, (ticket.blue % 16) + 1, secondYuan = 120_000)
            draws += draw("T$day", day++, reds.take(5) + other.take(1), ticket.blue)
            draws += draw("U$day", day++, reds.take(5) + other.take(1), (ticket.blue % 16) + 1)
            draws += draw("V$day", day++, reds.take(4) + other.take(2), ticket.blue)
            // 4+0 五等奖、3+1 五等奖、2+1 六等奖、0+1 六等奖、未中奖
            draws += draw("W$day", day++, reds.take(4) + other.take(2), (ticket.blue % 16) + 1)
            draws += draw("X$day", day++, reds.take(3) + other.drop(1).take(3), ticket.blue)
            draws += draw("Y$day", day++, reds.take(2) + other.drop(1).take(4), ticket.blue)
            draws += draw("Z$day", day++, other.drop(1).take(6), ticket.blue)
            draws += draw("N$day", day++, other.drop(1).take(6), (ticket.blue % 16) + 1)
        }
        val bt = backtestCoverage(plan, draws.shuffled(Random(1)))

        // 用现有单票守号回测逐注累计，核对奖金、奖级分布、中奖注数
        val perTicket = plan.tickets.map { backtest(it.toDraft(), draws) }
        assertEquals(perTicket.sumOf { it.prizeYuan }, bt.prizeYuan)
        assertEquals(perTicket.sumOf { it.winningBets }, bt.winningTickets)
        val expectedTiers = perTicket
            .flatMap { it.tierCounts.entries }
            .groupBy({ it.key }, { it.value })
            .mapValues { (_, v) -> v.sum() }
        assertEquals(expectedTiers, bt.tierCounts)

        // 中奖期数 = 至少有一注中奖的期数（同一期多注中奖只算一期）
        val unionDraws = draws.count { d -> plan.tickets.any { TicketRules.prizeBreakdown(it.toDraft(), d).isNotEmpty() } }
        assertEquals(unionDraws, bt.winningDraws)
        assertEquals(unionDraws, bt.hits.size)
        assertEquals(5 * 2L * draws.size, bt.costYuan)
        // 从新到旧排序
        val dates = bt.hits.map { it.date }
        assertEquals(dates.sortedDescending(), dates)
    }

    @Test
    fun `十六注铺满蓝球时每期都至少中一注`() {
        val plan = CoveragePlanner.plan(32, Random(3))
        val draws = (0 until 50).map { i ->
            val start = i % 28
            val reds = (start + 1..start + 6).toList()
            draw("D$i", i % 28 + 1, reds, i % 16 + 1)
        }
        val bt = backtestCoverage(plan, draws)
        assertEquals(50, bt.draws)
        assertEquals(50, bt.winningDraws)
        assertEquals(50, bt.hits.size)
        assertTrue(bt.hits.all { it.winningTickets >= 1 })
        assertEquals(plan.costYuan * 50, bt.costYuan)
        // 长期回报率低于 1 是数学
        assertTrue("回报率异常：${bt.roi}", bt.roi < 1.0)
    }
}
