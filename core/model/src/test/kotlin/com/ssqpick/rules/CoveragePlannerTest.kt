package com.ssqpick.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class CoveragePlannerTest {

    private val balanced = CoverageShape(balanced = true)

    // ------------------------------------------------------------ 默认：普通模式（真实随机形态）

    @Test
    fun `十元方案是五注且蓝球不重复`() {
        val plan = CoveragePlanner.plan(10, Random(42))
        assertEquals(5, plan.tickets.size)
        assertEquals(10L, plan.costYuan)
        assertEquals(5, plan.tickets.map { it.blue }.distinct().size)
        assertEquals(5, plan.coveredBlues)
        assertEquals(0L, plan.leftoverYuan)
        assertTrue(plan.anyPrizeProbability in 0.32..0.34)
        assertEquals(CoverageShape.NONE, plan.shape)
        assertEquals(0, plan.unmetShapeCount)
        plan.tickets.forEach {
            assertEquals(6, it.reds.distinct().size)
            assertTrue(it.reds.all { n -> n in 1..33 })
            assertTrue(it.toDraft().isValid)
        }
    }

    @Test
    fun `五注覆盖三十个不同红球`() {
        val plan = CoveragePlanner.plan(10, Random(7))
        val reds = plan.tickets.flatMap { it.reds }
        assertEquals(30, reds.distinct().size)
    }

    @Test
    fun `六注可以覆盖全部红球`() {
        val plan = CoveragePlanner.plan(12, Random(7))
        val reds = plan.tickets.flatMap { it.reds }
        assertEquals(33, reds.distinct().size)
    }

    @Test
    fun `三十二元铺满十六个蓝球且任意奖为百分百`() {
        val plan = CoveragePlanner.plan(32, Random(3))
        assertEquals(16, plan.tickets.size)
        assertEquals((1..16).toSet(), plan.tickets.map { it.blue }.toSet())
        assertTrue(plan.fullBlueCoverage)
        assertEquals(1.0, plan.anyPrizeProbability, 1e-12)
    }

    @Test
    fun `预算不足两元返回空方案`() {
        val plan = CoveragePlanner.plan(1, Random(1))
        assertTrue(plan.tickets.isEmpty())
        assertEquals(0L, plan.costYuan)
        assertEquals(0.0, plan.anyPrizeProbability, 1e-12)
        assertEquals(0, plan.unmetShapeCount)
    }

    @Test
    fun `超过单次上限按五十注处理`() {
        val plan = CoveragePlanner.plan(999, Random(1))
        assertEquals(CoveragePlanner.MAX_TICKETS, plan.tickets.size)
        assertEquals(CoveragePlanner.MAX_BUDGET_YUAN, plan.costYuan)
        assertTrue(plan.fullBlueCoverage)
    }

    @Test
    fun `红球集合不重复`() {
        val plan = CoveragePlanner.plan(100, Random(11))
        val sets = plan.tickets.map { it.reds.toSet() }
        assertEquals(sets.size, sets.distinct().size)
    }

    @Test
    fun `普通模式与原版随机实现同种子同结果`() {
        // 原版（v1.7.0）CoveragePlanner.plan 的逐注输出：蓝球洗牌 + 红球最少使用优先。
        // 默认不传 shape 时必须逐注一致，证明“普通模式 = 不筛形态的真随机原版行为”。
        val ten = CoveragePlanner.plan(10, Random(42))
        assertEquals(
            listOf(
                CoverageTicket(listOf(2, 18, 20, 21, 28, 29), 16),
                CoverageTicket(listOf(8, 9, 12, 24, 25, 30), 5),
                CoverageTicket(listOf(1, 5, 10, 11, 27, 33), 1),
                CoverageTicket(listOf(4, 6, 13, 16, 19, 31), 2),
                CoverageTicket(listOf(3, 14, 17, 22, 23, 32), 8),
            ),
            ten.tickets,
        )
        val twelve = CoveragePlanner.plan(12, Random(7))
        assertEquals(
            listOf(
                CoverageTicket(listOf(5, 8, 14, 18, 23, 33), 4),
                CoverageTicket(listOf(2, 12, 17, 26, 27, 32), 13),
                CoverageTicket(listOf(3, 4, 15, 16, 20, 29), 2),
                CoverageTicket(listOf(10, 13, 19, 21, 22, 30), 7),
                CoverageTicket(listOf(6, 7, 9, 11, 24, 31), 3),
                CoverageTicket(listOf(1, 11, 21, 25, 28, 33), 1),
            ),
            twelve.tickets,
        )
    }

    @Test
    fun `普通模式不筛形态`() {
        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var sums = ArrayList<Int>()
        var oddOutside34 = 0
        var threeZoneEmpty = 0
        var fourZoneEmpty = 0
        var blueFarFromMean = 0
        repeat(40) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()))
            assertEquals(CoverageShape.NONE, plan.shape)
            assertEquals(0, plan.unmetShapeCount)
            plan.tickets.forEach { ticket ->
                val reds = ticket.reds
                val sum = reds.sum()
                sums.add(sum)
                minSum = minOf(minSum, sum)
                maxSum = maxOf(maxSum, sum)
                if (reds.count { it % 2 == 1 } !in 3..4) oddOutside34++
                if (CoverageShape.THREE_ZONES.any { z -> reds.none { it in z } }) threeZoneEmpty++
                if (CoverageShape.FOUR_ZONES.any { z -> reds.none { it in z } }) fourZoneEmpty++
            }
            val five = CoveragePlanner.plan(10, Random((seed + 1000).toLong())).tickets.map { it.blue }
            if (abs(five.average() - 8.5) > 1.5) blueFarFromMean++
        }
        // 形态是真随机：离群号、偏态奇偶、空区、蓝球偏一边都应该出现
        assertTrue("和值范围 $minSum..$maxSum 过窄，不像未筛形态", minSum < 75 && maxSum > 129)
        val mean = sums.average()
        val sd = kotlin.math.sqrt(sums.sumOf { (it - mean) * (it - mean) } / sums.size)
        assertTrue("和值标准差 $sd 过小，不像随机单注（理论约 21.4）", sd > 18.0)
        assertTrue("奇偶缺少 0-2/5-6 的偏态注", oddOutside34 > 0)
        assertTrue("缺少三区有空的注", threeZoneEmpty > 0)
        assertTrue("缺少四区有空的注", fourZoneEmpty > 0)
        assertTrue("5 注蓝球均值从未偏离 8.5 超过 1.5，不像纯随机洗牌", blueFarFromMean > 0)
    }

    @Test
    fun `同种子可重现且换种子会换号`() {
        val a = CoveragePlanner.plan(20, Random(5))
        val b = CoveragePlanner.plan(20, Random(5))
        val c = CoveragePlanner.plan(20, Random(6))
        assertEquals(a, b)
        assertTrue(a.tickets != c.tickets)
    }

    // ------------------------------------------------------------ 可选限定

    @Test
    fun `和值限定生效`() {
        SumBand.entries.forEach { band ->
            val shape = CoverageShape(sumRange = band.range)
            for (budget in listOf(10L, 50L, 100L)) {
                repeat(20) { seed ->
                    val plan = CoveragePlanner.plan(budget, Random(seed.toLong()), shape)
                    assertEquals(shape, plan.shape)
                    assertEquals(0, plan.unmetShapeCount)
                    plan.tickets.forEach { ticket ->
                        assertTrue(
                            "和值 ${ticket.reds.sum()} 不在 ${band.range}：${ticket.reds}",
                            ticket.reds.sum() in band.range,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `三区不空限定每区至少一个红球`() {
        val shape = CoverageShape(threeZonesNonEmpty = true)
        for (budget in listOf(10L, 50L, 100L)) {
            repeat(20) { seed ->
                val plan = CoveragePlanner.plan(budget, Random(seed.toLong()), shape)
                assertEquals(0, plan.unmetShapeCount)
                plan.tickets.forEach { ticket ->
                    CoverageShape.THREE_ZONES.forEach { zone ->
                        assertTrue("三区有空区：${ticket.reds}", ticket.reds.any { it in zone })
                    }
                }
            }
        }
    }

    @Test
    fun `四区不空限定每区至少一个红球`() {
        val shape = CoverageShape(fourZonesNonEmpty = true)
        for (budget in listOf(10L, 50L, 100L)) {
            repeat(20) { seed ->
                val plan = CoveragePlanner.plan(budget, Random(seed.toLong()), shape)
                assertEquals(0, plan.unmetShapeCount)
                plan.tickets.forEach { ticket ->
                    CoverageShape.FOUR_ZONES.forEach { zone ->
                        assertTrue("四区有空区：${ticket.reds}", ticket.reds.any { it in zone })
                    }
                }
            }
        }
    }

    @Test
    fun `限定可以叠加`() {
        val shape = CoverageShape(
            sumRange = SumBand.COMMON.range,
            threeZonesNonEmpty = true,
            fourZonesNonEmpty = true,
        )
        repeat(30) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()), shape)
            assertEquals(0, plan.unmetShapeCount)
            assertEquals(50, plan.tickets.size)
            plan.tickets.forEach { ticket ->
                val reds = ticket.reds
                assertTrue("和值越界：$reds", reds.sum() in 80..124)
                CoverageShape.THREE_ZONES.forEach { zone -> assertTrue("三区有空区：$reds", reds.any { it in zone }) }
                CoverageShape.FOUR_ZONES.forEach { zone -> assertTrue("四区有空区：$reds", reds.any { it in zone }) }
            }
        }
    }

    @Test
    fun `无法满足的限定会如实计数`() {
        // 和值 21–23 的 6 红组合只有 4 个，10 注不可能都满足
        val shape = CoverageShape(sumRange = 21..23)
        val plan = CoveragePlanner.plan(20, Random(3), shape)
        assertEquals(10, plan.tickets.size)
        assertEquals(10, plan.tickets.map { it.reds.toSet() }.distinct().size)
        assertEquals(10, plan.coveredBlues)
        assertTrue("未满足注数应被如实记录：${plan.unmetShapeCount}", plan.unmetShapeCount >= 6)
        assertTrue(plan.tickets.count { it.reds.sum() in 21..23 } <= 4)
    }

    // ------------------------------------------------------------ 可选：均衡形态

    @Test
    fun `均衡形态_每注三区各两个且和值落在常见区间`() {
        for (budget in listOf(2L, 10L, 20L, 30L, 50L, 100L)) {
            repeat(40) { seed ->
                val plan = CoveragePlanner.plan(budget, Random(seed.toLong()), balanced)
                assertEquals(0, plan.unmetShapeCount)
                plan.tickets.forEach { ticket ->
                    val reds = ticket.reds
                    assertEquals(2, reds.count { it in 1..11 })
                    assertEquals(2, reds.count { it in 12..22 })
                    assertEquals(2, reds.count { it in 23..33 })
                    assertTrue("和值越界：$reds", reds.sum() in 75..129)
                }
            }
        }
    }

    @Test
    fun `均衡形态_每注奇数三个或四个`() {
        repeat(40) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()), balanced)
            plan.tickets.forEach { ticket ->
                assertTrue("奇数个数越界：${ticket.reds}", ticket.reds.count { it % 2 == 1 } in 3..4)
            }
        }
    }

    @Test
    fun `均衡形态_五十注时和值九成靠近均值且奇数占比贴近号码池`() {
        repeat(40) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()), balanced)
            val sums = plan.tickets.map { it.reds.sum() }
            assertTrue("和值过于分散：$sums", sums.count { it in 89..115 } >= 32)
            val odds = plan.tickets.sumOf { ticket -> ticket.reds.count { it % 2 == 1 } }
            // 50 注 × 6 × 17/33 ≈ 154.5
            assertTrue("奇数总个数偏离 17:16：$odds", odds in 152..157)
        }
    }

    @Test
    fun `均衡形态_蓝色互补对随注数铺开`() {
        repeat(40) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()), balanced)
            val blues = plan.tickets.map { it.blue }
            for (i in 0 until 16 step 2) {
                assertEquals("蓝球未成互补对：$blues", 17, blues[i] + blues[i + 1])
            }
            assertEquals(8.5, blues.take(10).average(), 1e-9)
            assertEquals(8.5, blues.take(50).average(), 1e-9)
            val five = CoveragePlanner.plan(10, Random(seed.toLong()), balanced).tickets.map { it.blue }
            assertTrue(
                "五注蓝球均值偏离：$five",
                abs(five.average() - 8.5) <= 1.5 + 1e-9,
            )
        }
    }

    @Test
    fun `均衡形态_五十注时每个红球被用到九次或十次`() {
        repeat(20) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()), balanced)
            val usage = IntArray(34)
            plan.tickets.forEach { ticket -> ticket.reds.forEach { usage[it]++ } }
            assertEquals((1..33).toSet(), (1..33).filter { usage[it] > 0 }.toSet())
            assertTrue("次数不均衡：${usage.drop(1)}", (1..33).all { usage[it] in 9..10 })
        }
    }

    @Test
    fun `均衡形态可叠加四区不空与和值限定`() {
        val shape = CoverageShape(
            sumRange = SumBand.NEAR_MEAN.range,
            fourZonesNonEmpty = true,
            balanced = true,
        )
        repeat(30) { seed ->
            val plan = CoveragePlanner.plan(100, Random(seed.toLong()), shape)
            assertEquals(shape, plan.shape)
            assertEquals(0, plan.unmetShapeCount)
            val blues = plan.tickets.map { it.blue }
            for (i in 0 until 16 step 2) assertEquals(17, blues[i] + blues[i + 1])
            plan.tickets.forEach { ticket ->
                val reds = ticket.reds
                assertTrue("和值越界：$reds", reds.sum() in 89..115)
                assertEquals(2, reds.count { it in 1..11 })
                assertEquals(2, reds.count { it in 12..22 })
                assertEquals(2, reds.count { it in 23..33 })
                assertTrue("奇数个数越界：$reds", reds.count { it % 2 == 1 } in 3..4)
                CoverageShape.FOUR_ZONES.forEach { zone -> assertTrue("四区有空区：$reds", reds.any { it in zone }) }
            }
        }
    }
}
