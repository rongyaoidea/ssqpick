package com.ssqpick.rules

import com.ssqpick.model.TicketDraft
import java.security.SecureRandom
import java.util.Random
import kotlin.math.pow
import kotlin.math.round

/** 覆盖方案里的一注：6 个红球 + 1 个蓝球。 */
data class CoverageTicket(
    val reds: List<Int>,
    val blue: Int,
) {
    init {
        require(reds.size == 6 && reds.distinct().size == 6 && reds.all { it in 1..33 })
        require(blue in 1..16)
    }

    fun toDraft(): TicketDraft = TicketDraft(
        redPicked = reds.toSet(),
        bluePicked = setOf(blue),
    )
}

/**
 * 和值限定预设。[range] 是红球 6 个号之和的范围（除以 6 即号码均值）。
 *
 * [historyShare] 是 2013–2026 共 2101 期历史开奖落在该区间的占比；
 * [acceptance] 是全部 C(33,6)=1,107,568 个红球组合中落在该区间的比例（理论接受率）。
 * 两者都只作参照：历史占比高不代表下一期更容易出。
 */
enum class SumBand(val range: IntRange, val historyShare: Double, val acceptance: Double) {
    /** 均值 102 附近（红球均值 14.8–19.2）。 */
    NEAR_MEAN(89..115, 0.487, 0.4618),

    /** 常见区间（红球均值 13.3–20.7）。 */
    COMMON(80..124, 0.706, 0.6979),
}

/** 红球奇偶限定（每注奇数个数）。 */
enum class OddEvenRule(val label: String, val allowedOdd: IntRange, val historyShare: Double, val acceptance: Double) {
    /** 不极端：奇数 2–4 个（排除全奇/全偶/5:1/1:5）。 */
    NO_EXTREME("奇偶 2–4", 2..4, 0.837, 0.8252),

    /** 严格 3:3。 */
    THREE_THREE("奇偶 3:3", 3..3, 0.353, 0.3438),
}

/** 红球大小限定（小号 1–16，大号 17–33；每注大号个数）。 */
enum class BigSmallRule(val label: String, val allowedBig: IntRange, val historyShare: Double, val acceptance: Double) {
    /** 不极端：大号 2–4 个。 */
    NO_EXTREME("大小 2–4", 2..4, 0.842, 0.8252),

    /** 严格 3:3。 */
    THREE_THREE("大小 3:3", 3..3, 0.362, 0.3438),
}

/** 红球连号限定：6 个红球里是否允许出现相邻的两个号（如 12、13）。 */
enum class ConsecutiveRule(val label: String, val historyShare: Double, val acceptance: Double) {
    /** 含至少一组连号。 */
    HAS("含连号", 0.652, 0.6598),

    /** 不含连号。 */
    NONE("不含连号", 0.348, 0.3402),
}

/** 红球跨度（最大号 − 最小号）限定预设。 */
enum class SpanBand(val range: IntRange, val historyShare: Double, val acceptance: Double) {
    /** 18–28：历史跨度中段。 */
    COMMON(18..28, 0.670, 0.6833),

    /** 15–30：更宽松的一档。 */
    WIDE(15..30, 0.881, 0.8850),
}

/** 三区（1–11 / 12–22 / 23–33）限定。 */
enum class ThreeZoneRule(
    val label: String,
    val minPerZone: Int,
    val maxPerZone: Int,
    val historyShare: Double,
    val acceptance: Double,
) {
    /** 三区不空：每区至少 1 个。 */
    NOT_EMPTY("三区不空", 1, 6, 0.795, 0.7992),

    /** 每区 1–3 个，不扎堆（排除 4 个以上挤在一个区）。 */
    NO_CROWD("三区 1–3", 1, 3, 0.695, 0.6910),
}

/** 四区（1–8 / 9–16 / 17–24 / 25–33）限定。 */
enum class FourZoneRule(
    val label: String,
    val minPerZone: Int,
    val maxPerZone: Int,
    val historyShare: Double,
    val acceptance: Double,
) {
    /** 四区不空：每区至少 1 个。 */
    NOT_EMPTY("四区不空", 1, 6, 0.456, 0.4538),

    /** 四区不空且每区不超过 2 个，即 2/2/1/1 型。 */
    BALANCED("四区 1–2", 1, 2, 0.343, 0.3276),
}

/** 预设档位：普通 / 常见 / 均衡 / 自定义。 */
enum class CoveragePreset(val label: String) {
    FREE("普通"),
    COMMON("常见"),
    BALANCED("均衡"),
    CUSTOM("自定义"),
}

/**
 * 预算覆盖助手的**可选**形态限定。默认 [NONE] 是普通模式：不筛形态，形态真随机。
 *
 * 限定只决定“哪些红球组合能被选中”，不改变任何一注、任何奖级的概率：
 * 每个号码组合仍然等概率，开奖也仍然每期独立。
 *
 * 各维度都可以叠加；同维度内是单选（由枚举取值保证不会自相矛盾）。
 * [COMMON] / [BALANCED] 是两个现成预设，其余组合归为自定义。
 */
data class CoverageShape(
    /** 和值限定；null = 不限。 */
    val sumRange: IntRange? = null,
    /** 奇偶限定；null = 不限。 */
    val oddEven: OddEvenRule? = null,
    /** 大小限定；null = 不限。 */
    val bigSmall: BigSmallRule? = null,
    /** 连号限定；null = 不限。 */
    val consecutive: ConsecutiveRule? = null,
    /** 跨度限定；null = 不限。 */
    val spanRange: IntRange? = null,
    /** 三区限定；null = 不限。 */
    val threeZones: ThreeZoneRule? = null,
    /** 四区限定；null = 不限。 */
    val fourZones: FourZoneRule? = null,
    /** 蓝球互补对：相邻两注蓝球和为 17（可单独勾选，不必选均衡形态）。 */
    val bluePairing: Boolean = false,
    /**
     * 均衡形态：每注三区各 2 个、奇数 3 或 4 个，蓝球按互补对 (1,16)…(8,9) 交替。
     * 可以和上面的限定叠加（叠加时还要同时满足上面的条件）。
     */
    val balanced: Boolean = false,
) {
    /** 普通模式：没有任何限定。 */
    val isFree: Boolean get() = this == NONE

    /** 是否使用蓝球互补对：均衡形态自带，也可以单独勾选。 */
    val pairedBlues: Boolean get() = balanced || bluePairing

    /** 除均衡结构外，是否还有红球筛选条件（决定走普通随机还是带限定的抽取）。 */
    val hasExtraRedFilter: Boolean
        get() = sumRange != null || oddEven != null || bigSmall != null || consecutive != null ||
            spanRange != null || threeZones != null || fourZones != null

    /** 当前形状对应的预设档位；不是现成预设就是自定义。 */
    val preset: CoveragePreset
        get() = when (this) {
            NONE -> CoveragePreset.FREE
            COMMON -> CoveragePreset.COMMON
            BALANCED -> CoveragePreset.BALANCED
            else -> CoveragePreset.CUSTOM
        }

    /**
     * 红球筛选条件的近似理论接受率：各维度在全部红球组合里的占比相乘。
     *
     * 各维度并不完全独立，这里只用来在 UI 提示“限定是否叠得过窄”（低于约 15% 时
     * 重试会明显放宽红球的次数均衡）。均衡形态走结构化抽签，不计入这里。
     * 和值范围不是预设值时无法估计，按 1.0（不影响）处理。
     */
    val estimatedAcceptance: Double
        get() {
            var p = 1.0
            sumRange?.let { range -> p *= SumBand.entries.firstOrNull { it.range == range }?.acceptance ?: 1.0 }
            oddEven?.let { p *= it.acceptance }
            bigSmall?.let { p *= it.acceptance }
            consecutive?.let { p *= it.acceptance }
            spanRange?.let { range -> p *= SpanBand.entries.firstOrNull { it.range == range }?.acceptance ?: 1.0 }
            threeZones?.let { p *= it.acceptance }
            fourZones?.let { p *= it.acceptance }
            return p
        }

    companion object {
        val NONE = CoverageShape()

        /** 常见形态：和值 80–124 + 奇偶 2–4 + 三区不空（理论 51.3%，历史 52.2%）。 */
        val COMMON = CoverageShape(
            sumRange = SumBand.COMMON.range,
            oddEven = OddEvenRule.NO_EXTREME,
            threeZones = ThreeZoneRule.NOT_EMPTY,
        )

        /** 均衡形态：三区各 2 + 奇数 3–4 + 蓝球互补对。 */
        val BALANCED = CoverageShape(balanced = true)

        /** 三区分法：1–11 / 12–22 / 23–33，与选号指纹口径一致。 */
        val THREE_ZONES: List<IntRange> = listOf(1..11, 12..22, 23..33)

        /** 四区分法：1–8 / 9–16 / 17–24 / 25–33。 */
        val FOUR_ZONES: List<IntRange> = listOf(1..8, 9..16, 17..24, 25..33)
    }
}

/**
 * 预算内的覆盖方案。
 *
 * [anyPrizeProbability] 是“至少中一个奖”的理论估算：
 * - 蓝球命中必得六等奖；k 注不同蓝球的命中概率是 k/16；
 * - 蓝球不中时，n 注红球里至少一注中 4 个的概率用独立近似。
 *
 * 它描述的是覆盖，不是预测；成本仍按 2 元/注线性增加，期望回报不为正。
 * [shape] 记录本次生成用的形态限定（默认 [CoverageShape.NONE] = 普通模式）；
 * [unmetShapeCount] 是限定无法满足、被兜底放宽的注数，正常为 0。
 */
data class CoveragePlan(
    val budgetYuan: Long,
    val costYuan: Long,
    val tickets: List<CoverageTicket>,
    val anyPrizeProbability: Double,
    val coveredBlues: Int,
    val shape: CoverageShape = CoverageShape.NONE,
    val unmetShapeCount: Int = 0,
) {
    val fullBlueCoverage: Boolean get() = coveredBlues >= 16
    val leftoverYuan: Long get() = (budgetYuan - costYuan).coerceAtLeast(0L)
}

object CoveragePlanner {

    const val TICKET_PRICE_YUAN = 2L
    const val MAX_TICKETS = 50
    const val MAX_BUDGET_YUAN = MAX_TICKETS * TICKET_PRICE_YUAN

    /** C(6,4)·C(27,2) + C(6,5)·C(27,1) + C(6,6)，除以 C(33,6)。 */
    private const val RED_FOUR_PLUS_COUNT = 5_428L
    private const val ALL_RED_COMBINATIONS = 1_107_568L
    private val redFourPlusProbability = RED_FOUR_PLUS_COUNT.toDouble() / ALL_RED_COMBINATIONS

    /** 大号下限：17–33 为大号，1–16 为小号。 */
    private const val BIG_MIN = 17

    /** 均衡形态：每注 6 个红球里奇数个数的长期均值 = 6 × 17/33（号码池 17 奇 16 偶）。 */
    private const val ODD_TARGET_NUMERATOR = 102
    private const val POOL_SIZE = 33

    /** 普通模式 / 均衡形态下随机重试的次数；撞号时走兜底。 */
    private const val FREE_ATTEMPTS = 24
    private const val PICK_ATTEMPTS = 32

    /** 带限定时的重试节奏：先严格最少使用，再把候选池从 8 个逐级放宽到 31 个。 */
    private const val FILTER_STRICT_ATTEMPTS = 24
    private const val FILTER_RELAX_START = 8
    private const val FILTER_RELAX_STEP = 4
    private const val FILTER_ATTEMPTS = 120

    /** 放宽池子仍找不到时，均匀随机重试的次数；再不行才退回普通随机并如实计数。 */
    private const val FILTER_FALLBACK_ATTEMPTS = 64

    /** 三区（1–11 / 12–22 / 23–33）的奇数堆与偶数堆，均衡形态按“区 × 奇偶”取号。 */
    private val zoneOdd: List<List<Int>> = CoverageShape.THREE_ZONES.map { zone -> zone.filter { it % 2 == 1 } }
    private val zoneEven: List<List<Int>> = CoverageShape.THREE_ZONES.map { zone -> zone.filter { it % 2 == 0 } }

    /** 蓝球互补对：(1,16)…(8,9)，每对和为 17，一奇一偶、一小一大。 */
    private val bluePairs: List<Pair<Int, Int>> = (1..8).map { it to (17 - it) }

    private val secureRandom = SecureRandom()

    /**
     * 生成 [budgetYuan] 元以内的方案；单次最多 [MAX_TICKETS] 注（100 元）。
     *
     * 覆盖规则始终生效：蓝球前 16 注铺满 1–16（之后从头循环），红球集合不重复，
     * 红球尽量按“被使用次数最少优先”分配、次数并列时随机。
     *
     * 形态交给 [shape] 决定，默认 [CoverageShape.NONE] = 普通模式：
     * - 普通模式：不筛形态，蓝球随机洗牌、红球随机抽，每注和值/奇偶/区间都是真随机形态；
     * - 可选限定（可多选叠加）：和值、奇偶、大小、连号、跨度、三区/四区、蓝球互补对、均衡形态；
     *   也等价于选预设 [CoverageShape.COMMON] / [CoverageShape.BALANCED]。
     *
     * 限定只筛形态，不改变任何一注、任何奖级的概率；带限定时“满足限定”优先于严格的次数均衡，
     * 极端情况下无法满足的注会退回普通随机并计入 [CoveragePlan.unmetShapeCount]。
     */
    fun plan(
        budgetYuan: Long,
        random: Random = secureRandom,
        shape: CoverageShape = CoverageShape.NONE,
    ): CoveragePlan {
        val budget = budgetYuan.coerceAtLeast(0L)
        val tickets = (budget / TICKET_PRICE_YUAN)
            .coerceAtMost(MAX_TICKETS.toLong())
            .toInt()
        if (tickets == 0) {
            return CoveragePlan(
                budgetYuan = budget,
                costYuan = 0,
                tickets = emptyList(),
                anyPrizeProbability = 0.0,
                coveredBlues = 0,
                shape = shape,
                unmetShapeCount = 0,
            )
        }

        val blues = if (shape.pairedBlues) balancedBlues(random) else shuffledBlues(random)
        val usage = IntArray(34)
        val usedRedSets = HashSet<List<Int>>()
        val result = ArrayList<CoverageTicket>(tickets)
        var unmet = 0

        if (shape.balanced) {
            // 累计奇数配额四舍五入取整：每注奇数只会在 3 / 4 之间切换，长期贴近 17:16。
            val phase = random.nextInt(POOL_SIZE)
            repeat(tickets) { index ->
                val before = (phase + index * ODD_TARGET_NUMERATOR + POOL_SIZE / 2) / POOL_SIZE
                val after = (phase + (index + 1) * ODD_TARGET_NUMERATOR + POOL_SIZE / 2) / POOL_SIZE
                // 均衡结构下满足不了叠加限定（极少）时，退回带限定的普通随机，并记为未满足均衡。
                val pick = pickBalancedReds(usage, usedRedSets, shape, after - before, random)
                    ?: pickFilteredReds(usage, usedRedSets, shape, random).copy(shapeSatisfied = false)
                if (!pick.shapeSatisfied) unmet++
                pick.reds.forEach { usage[it]++ }
                result += CoverageTicket(reds = pick.reds, blue = blues[index % 16])
            }
        } else {
            val filtered = shape.hasExtraRedFilter
            repeat(tickets) { index ->
                val reds = if (filtered) {
                    val pick = pickFilteredReds(usage, usedRedSets, shape, random)
                    if (!pick.shapeSatisfied) unmet++
                    pick.reds
                } else {
                    pickFreeReds(usage, usedRedSets, random)
                }
                reds.forEach { usage[it]++ }
                result += CoverageTicket(reds = reds, blue = blues[index % 16])
            }
        }

        val covered = result.map { it.blue }.toSet().size
        return CoveragePlan(
            budgetYuan = budget,
            costYuan = tickets * TICKET_PRICE_YUAN,
            tickets = result,
            anyPrizeProbability = anyPrizeProbability(tickets, covered),
            coveredBlues = covered,
            shape = shape,
            unmetShapeCount = unmet,
        )
    }

    /** 至少中一个奖的概率估算；[coveredBlues] 为覆盖到的不同蓝球数。 */
    fun anyPrizeProbability(tickets: Int, coveredBlues: Int): Double {
        if (tickets <= 0 || coveredBlues <= 0) return 0.0
        if (coveredBlues >= 16) return 1.0
        val pBlue = coveredBlues / 16.0
        val pAnyRedFour = 1.0 - (1.0 - redFourPlusProbability).pow(tickets)
        return pBlue + (1.0 - pBlue) * pAnyRedFour
    }

    /** 普通模式的蓝球顺序：1–16 纯随机洗牌，前 16 注各一次，之后从头循环。 */
    private fun shuffledBlues(random: Random): List<Int> = (1..16).toMutableList().also { it.shuffle(random) }

    /**
     * 蓝球互补对顺序：互补对 (1,16)…(8,9) 随机排列，每对内部随机决定先出哪个。
     *
     * 每相邻两注的蓝球之和恒为 17：前 2m 注的蓝球均值恰为 8.5；
     * 前 16 注仍恰好覆盖 1–16 各一次，之后从头循环。
     */
    private fun balancedBlues(random: Random): List<Int> {
        val out = ArrayList<Int>(16)
        for ((lo, hi) in bluePairs.shuffled(random)) {
            if (random.nextBoolean()) {
                out += lo
                out += hi
            } else {
                out += hi
                out += lo
            }
        }
        return out
    }

    /** 普通模式的红球：只按“被使用次数最少优先”抽（次数并列随机），不做任何形态筛选。 */
    private fun pickFreeReds(
        usage: IntArray,
        usedRedSets: MutableSet<List<Int>>,
        random: Random,
    ): List<Int> {
        repeat(FREE_ATTEMPTS) {
            val reds = (1..POOL_SIZE).shuffled(random).sortedBy { usage[it] }.take(6).sorted()
            if (usedRedSets.add(reds)) return reds
        }
        while (true) {
            val reds = (1..POOL_SIZE).shuffled(random).take(6).sorted()
            if (usedRedSets.add(reds)) return reds
        }
    }

    /**
     * 带形态限定的红球：先按最少使用优先抽（次数并列随机），不满足限定就重抽；
     * 连续 [FILTER_STRICT_ATTEMPTS] 次不中，就把候选池从 8 个逐级放宽到 31 个（仍然是使用次数少的在前），
     * 让限定优先于严格的次数均衡。池子放宽后仍找不到时再均匀随机重试 [FILTER_FALLBACK_ATTEMPTS] 次；
     * 还不行才退回不限形态的普通随机，并把这一注记为未满足限定（正常预设不会走到这一步）。
     */
    private fun pickFilteredReds(
        usage: IntArray,
        usedRedSets: MutableSet<List<Int>>,
        shape: CoverageShape,
        random: Random,
    ): RedPick {
        repeat(FILTER_ATTEMPTS) { attempt ->
            val ordered = (1..POOL_SIZE).shuffled(random).sortedBy { usage[it] }
            val reds = if (attempt < FILTER_STRICT_ATTEMPTS) {
                ordered.take(6).sorted()
            } else {
                val poolSize = (FILTER_RELAX_START + (attempt - FILTER_STRICT_ATTEMPTS) / FILTER_RELAX_STEP)
                    .coerceAtMost(POOL_SIZE)
                ordered.take(poolSize).shuffled(random).take(6).sorted()
            }
            if (reds !in usedRedSets && matchesShape(reds, shape)) {
                usedRedSets.add(reds)
                return RedPick(reds, shapeSatisfied = true)
            }
        }
        repeat(FILTER_FALLBACK_ATTEMPTS) {
            val reds = (1..POOL_SIZE).shuffled(random).take(6).sorted()
            if (reds !in usedRedSets && matchesShape(reds, shape)) {
                usedRedSets.add(reds)
                return RedPick(reds, shapeSatisfied = true)
            }
        }
        return RedPick(pickFreeReds(usage, usedRedSets, random), shapeSatisfied = false)
    }

    /**
     * 红球是否满足 [shape] 的全部筛选条件（和值、奇偶、大小、连号、跨度、三区、四区）；
     * 均衡结构由均衡抽签本身保证。
     */
    private fun matchesShape(reds: List<Int>, shape: CoverageShape): Boolean {
        shape.sumRange?.let { range -> if (reds.sum() !in range) return false }
        shape.oddEven?.let { rule -> if (reds.count { it % 2 == 1 } !in rule.allowedOdd) return false }
        shape.bigSmall?.let { rule -> if (reds.count { it >= BIG_MIN } !in rule.allowedBig) return false }
        shape.consecutive?.let { rule ->
            val hasConsecutive = reds.sorted().zipWithNext().any { (a, b) -> b - a == 1 }
            if (hasConsecutive != (rule == ConsecutiveRule.HAS)) return false
        }
        shape.spanRange?.let { range ->
            if (reds.max() - reds.min() !in range) return false
        }
        shape.threeZones?.let { rule ->
            for (zone in CoverageShape.THREE_ZONES) {
                if (reds.count { it in zone } !in rule.minPerZone..rule.maxPerZone) return false
            }
        }
        shape.fourZones?.let { rule ->
            for (zone in CoverageShape.FOUR_ZONES) {
                if (reds.count { it in zone } !in rule.minPerZone..rule.maxPerZone) return false
            }
        }
        return true
    }

    /**
     * 均衡形态的一注红球：三区各 2 个、奇数总数 = [targetOdds]，在区内奇/偶堆里取被使用次数最少的号；
     * 叠了其他限定时要同时满足。重试用尽时在同一配额下穷举所有未用且满足限定的组合（最小代价优先）。
     * 连穷举都没有候选时返回 null，由调用方退回带限定的普通随机。
     */
    private fun pickBalancedReds(
        usage: IntArray,
        usedRedSets: MutableSet<List<Int>>,
        shape: CoverageShape,
        targetOdds: Int,
        random: Random,
    ): RedPick? {
        val quota = chooseParityQuota(usage, targetOdds, random)
        repeat(PICK_ATTEMPTS) {
            val reds = ArrayList<Int>(6)
            for (z in 0..2) {
                reds += leastUsed(usage, zoneOdd[z], quota[z], random)
                reds += leastUsed(usage, zoneEven[z], 2 - quota[z], random)
            }
            val sorted = reds.sorted()
            if (sorted !in usedRedSets && matchesShape(sorted, shape)) {
                usedRedSets.add(sorted)
                return RedPick(sorted, shapeSatisfied = true)
            }
        }
        val fallback = fallbackBalancedReds(usage, usedRedSets, shape, quota, random) ?: return null
        return RedPick(fallback, shapeSatisfied = true)
    }

    /**
     * 均衡形态的兜底：同一配额下枚举所有未用且满足限定的组合，取“号码累计使用次数之和”最小的一组，并列随机。
     * 单注候选至少几千种、总注数最多 50，不加额外限定时必定有解。
     */
    private fun fallbackBalancedReds(
        usage: IntArray,
        usedRedSets: MutableSet<List<Int>>,
        shape: CoverageShape,
        quota: IntArray,
        random: Random,
    ): List<Int>? {
        val zoneOptions = (0..2).map { z ->
            zoneCombinations(zoneOdd[z], quota[z], zoneEven[z], 2 - quota[z])
        }
        var bestCost = Int.MAX_VALUE
        val best = ArrayList<List<Int>>()
        for (a in zoneOptions[0]) {
            for (b in zoneOptions[1]) {
                for (c in zoneOptions[2]) {
                    val reds = (a + b + c).sorted()
                    if (reds in usedRedSets || !matchesShape(reds, shape)) continue
                    val cost = reds.sumOf { usage[it] }
                    if (cost < bestCost) {
                        bestCost = cost
                        best.clear()
                        best += reds
                    } else if (cost == bestCost) {
                        best += reds
                    }
                }
            }
        }
        if (best.isEmpty()) return null
        val chosen = best[random.nextInt(best.size)]
        usedRedSets += chosen
        return chosen
    }

    /**
     * 给当前这一注分配三区各自的奇数个数（0..2），总和为 [targetOdds]。
     *
     * 在所有可行配额里选“奇/偶号码平均使用次数差距”最小的一组，并列时随机。
     * 一、三区是 6 奇 5 偶，二区是 5 奇 6 偶，所以配额会自然在区间之间轮换，
     * 长周期里每个号码被用到的次数只差 1。
     */
    private fun chooseParityQuota(usage: IntArray, targetOdds: Int, random: Random): IntArray {
        val oddSum = IntArray(3) { z -> zoneOdd[z].sumOf { usage[it] } }
        val evenSum = IntArray(3) { z -> zoneEven[z].sumOf { usage[it] } }
        var bestCost = Double.MAX_VALUE
        val candidates = ArrayList<IntArray>()
        for (o0 in 0..2) {
            for (o1 in 0..2) {
                val o2 = targetOdds - o0 - o1
                if (o2 !in 0..2) continue
                val quota = intArrayOf(o0, o1, o2)
                var cost = 0.0
                for (z in 0..2) {
                    val oddAvg = (oddSum[z] + quota[z]).toDouble() / zoneOdd[z].size
                    val evenAvg = (evenSum[z] + 2 - quota[z]).toDouble() / zoneEven[z].size
                    cost += (oddAvg - evenAvg) * (oddAvg - evenAvg)
                }
                val key = round(cost * 1e9) / 1e9
                if (key < bestCost) {
                    bestCost = key
                    candidates.clear()
                    candidates += quota
                } else if (key == bestCost) {
                    candidates += quota
                }
            }
        }
        return candidates[random.nextInt(candidates.size)]
    }

    /** 从 [pool] 里取 [count] 个当前被用得最少的号码；次数并列时随机打破（稳定排序保留洗牌顺序）。 */
    private fun leastUsed(usage: IntArray, pool: List<Int>, count: Int, random: Random): List<Int> {
        if (count <= 0) return emptyList()
        return pool.shuffled(random).sortedBy { usage[it] }.take(count)
    }

    /** 一个区内“取 [oddCount] 个奇数 + [evenCount] 个偶数”的全部组合。 */
    private fun zoneCombinations(
        odds: List<Int>,
        oddCount: Int,
        evens: List<Int>,
        evenCount: Int,
    ): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        for (o in combinations(odds, oddCount)) {
            for (e in combinations(evens, evenCount)) {
                out += o + e
            }
        }
        return out
    }

    private fun <T> combinations(items: List<T>, size: Int): List<List<T>> {
        if (size == 0) return listOf(emptyList())
        if (size > items.size) return emptyList()
        val out = ArrayList<List<T>>()
        val acc = ArrayList<T>(size)
        fun walk(start: Int) {
            if (acc.size == size) {
                out += acc.toList()
                return
            }
            val last = items.size - (size - acc.size)
            for (i in start..last) {
                acc += items[i]
                walk(i + 1)
                acc.removeAt(acc.size - 1)
            }
        }
        walk(0)
        return out
    }

    /** 一注红球的抽取结果；[shapeSatisfied] = false 表示限定无法满足、已退回普通随机。 */
    private data class RedPick(
        val reds: List<Int>,
        val shapeSatisfied: Boolean,
    )
}
