package com.ssqpick.rules.strategy

import com.ssqpick.model.Draw
import com.ssqpick.model.TicketDraft
import com.ssqpick.rules.TicketRules
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyBacktestTest {

    private fun sampleDraws(n: Int): List<Draw> = (0 until n).map { i ->
        val start = (i * 5) % 33 + 1
        val reds = (0 until 6).map { ((start - 1 + it) % 33) + 1 }
        Draw(
            code = "S%03d".format(i),
            date = LocalDate.parse("2026-01-01").plus(i, DateTimeUnit.DAY),
            red = reds,
            blue = (i % 16) + 1,
        )
    }

    @Test
    fun `逐期回测与手工 walk-forward 一致`() {
        val draws = sampleDraws(40)
        val config = StrategyConfig(
            kind = StrategyKind.BAYES,
            redCount = 7,
            blueCount = 2,
            lookback = 10,
        )
        val result = strategyBacktest(config, draws)

        assertEquals(30, result.periods)
        assertEquals(14L, result.betsPerPeriod)
        assertEquals(420L, result.totalBets)
        assertEquals(840L, result.costYuan)
        assertEquals(draws[10].code, result.firstCode)
        assertEquals(draws.last().code, result.lastCode)

        var cost = 0L
        var prize = 0L
        var winningPeriods = 0L
        var winningBets = 0L
        for (t in 10 until draws.size) {
            val pick = StrategyPicker.recommend(config, draws.subList(0, t))
            val draft = TicketDraft(redPicked = pick.reds.toSet(), bluePicked = pick.blues.toSet())
            val breakdown = TicketRules.prizeBreakdown(draft, draws[t])
            if (breakdown.isNotEmpty()) winningPeriods++
            winningBets += breakdown.values.sum()
            cost += draft.betCount * TicketRules.PRICE_YUAN
            for ((tier, count) in breakdown) {
                prize += TicketRules.amountFor(tier, draws[t]) * count
            }
        }

        assertEquals(cost, result.costYuan)
        assertEquals(prize, result.prizeYuan)
        assertEquals(winningPeriods, result.winningPeriods)
        assertEquals(winningBets, result.winningBets)
        assertEquals(result.winningBets, result.tierBets.values.sum())
        assertEquals(result.periods.toLong(), result.coverage.values.sum())
        assertTrue(result.blueHitPeriods <= result.periods)
        assertEquals((result.prizeYuan - result.costYuan).toDouble(), result.cumulativeNet.last().toDouble(), 1e-3)
    }

    @Test
    fun `截断后续开奖不改变已评估期的轨迹`() {
        val draws = sampleDraws(40)
        val config = StrategyConfig(kind = StrategyKind.MARKOV, lookback = 8)
        val short = strategyBacktest(config, draws.take(25))
        val long = strategyBacktest(config, draws)

        assertEquals(17, short.periods)
        assertEquals(short.cumulativeNet, long.cumulativeNet.take(short.periods))
    }

    @Test
    fun `输入顺序不影响结果`() {
        val draws = sampleDraws(30)
        val config = StrategyConfig(kind = StrategyKind.ENSEMBLE, lookback = 6)
        assertEquals(strategyBacktest(config, draws), strategyBacktest(config, draws.reversed()))
    }

    @Test
    fun `历史不足返回空回测`() {
        val config = StrategyConfig(lookback = 100)
        val result = strategyBacktest(config, sampleDraws(100))

        assertEquals(0, result.periods)
        assertEquals(0L, result.totalBets)
        assertEquals(0L, result.costYuan)
        assertTrue(result.cumulativeNet.isEmpty())
    }

    @Test
    fun `近期评估窗口只算最后N期`() {
        val draws = sampleDraws(60)
        val config = StrategyConfig(kind = StrategyKind.BAYES, lookback = 10)
        val recent = strategyBacktest(config, draws, evaluationPeriods = 20)

        assertEquals(20, recent.periods)
        assertEquals(draws[40].code, recent.firstCode)
        assertEquals(draws.last().code, recent.lastCode)

        var prize = 0L
        var winning = 0L
        for (t in 40 until draws.size) {
            val pick = StrategyPicker.recommend(config, draws.subList(0, t))
            val draft = TicketDraft(redPicked = pick.reds.toSet(), bluePicked = pick.blues.toSet())
            val breakdown = TicketRules.prizeBreakdown(draft, draws[t])
            if (breakdown.isNotEmpty()) winning++
            for ((tier, count) in breakdown) {
                prize += TicketRules.amountFor(tier, draws[t]) * count
            }
        }
        assertEquals(winning, recent.winningPeriods)
        assertEquals(prize, recent.prizeYuan)
        assertEquals(20L * 2L, recent.costYuan)
    }

    @Test
    fun `自动选窗按近期回测奖金选中最高候选`() {
        val draws = sampleDraws(80)
        val config = StrategyConfig(kind = StrategyKind.BAYES, lookback = 100)
        val choice = StrategyAutoWindow.choose(config, draws, evaluationPeriods = 20)

        val holdoutPeriods = maxOf(StrategyAutoWindow.MIN_HOLDOUT_PERIODS, (20 * 0.2).toInt())
        val trainPeriods = 20 - holdoutPeriods
        val candidates = StrategyAutoWindow.CANDIDATES.mapNotNull { lookback ->
            val bt = strategyBacktest(
                config.copy(lookback = lookback, autoLookback = false),
                draws.take(draws.size - holdoutPeriods),
                evaluationPeriods = trainPeriods,
            )
            if (bt.periods > 0) bt else null
        }
        assertTrue(choice.periods > 0)
        assertTrue("自动窗口不在候选里：${choice.lookback}", choice.lookback in StrategyAutoWindow.CANDIDATES)
        assertEquals(candidates.maxOf { it.prizeYuan.toDouble() / it.periods }, choice.avgPrizeYuan, 1e-9)
        assertEquals(holdoutPeriods, choice.holdoutPeriods)
        assertEquals(holdoutPeriods, choice.holdoutNet.size)
    }

    @Test
    fun `理论覆盖分布归一且与超几何一致`() {
        val dist6 = StrategyBacktest.theoreticalCoverage(6)
        assertEquals(1.0, dist6.values.sum(), 1e-9)
        assertEquals(58500.0 / 1107568.0, dist6[3] ?: -1.0, 1e-9)
        assertEquals(1.0 / 1107568.0, dist6[6] ?: -1.0, 1e-12)

        val dist8 = StrategyBacktest.theoreticalCoverage(8)
        assertEquals(1.0, dist8.values.sum(), 1e-9)
        assertEquals(48.0 / 33.0, StrategyBacktest.theoreticalCoverageMean(8), 1e-12)
        assertEquals(1.0 / 16.0, StrategyBacktest.theoreticalBluePeriodRate(1), 1e-12)
        assertEquals(2.0 / 16.0, StrategyBacktest.theoreticalBluePeriodRate(2), 1e-12)
        assertEquals(1.0, StrategyBacktest.theoreticalBluePeriodRate(16), 1e-12)
    }
}
