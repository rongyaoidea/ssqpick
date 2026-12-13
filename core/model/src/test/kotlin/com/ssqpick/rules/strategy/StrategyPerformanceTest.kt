package com.ssqpick.rules.strategy

import com.ssqpick.model.Draw
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class StrategyPerformanceTest {

    private fun sampleDraws(n: Int): List<Draw> = (0 until n).map { i ->
        Draw(
            code = "S%04d".format(i),
            date = LocalDate.parse("2026-01-01").plus(i, kotlinx.datetime.DateTimeUnit.DAY),
            red = (1..33).shuffled(Random(i)).take(6).sorted(),
            blue = (i % 16) + 1,
        )
    }

    @Test
    fun `自动选窗在2089期预算内完成`() {
        val draws = sampleDraws(2089)
        val config = StrategyConfig(kind = StrategyKind.ENSEMBLE, lookback = 100, autoLookback = true)

        val elapsed = measureTime { StrategyAutoWindow.choose(config, draws) }

        assertTrue("自动选窗耗时 $elapsed", elapsed < 30.seconds)
    }
}
