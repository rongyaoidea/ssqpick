package com.ssqpick.feature.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ssqpick.designsystem.component.NumberBall
import com.ssqpick.designsystem.sketch.SketchButton
import com.ssqpick.designsystem.sketch.SketchCard
import com.ssqpick.designsystem.sketch.SketchChip
import com.ssqpick.designsystem.sketch.SketchMiniButton
import com.ssqpick.designsystem.sketch.SketchPalette
import com.ssqpick.designsystem.sketch.SketchSectionTitle
import com.ssqpick.designsystem.sketch.SketchSheet
import com.ssqpick.designsystem.theme.SsqDimens
import com.ssqpick.model.Draw
import com.ssqpick.model.PrizeTier
import com.ssqpick.rules.BigSmallRule
import com.ssqpick.rules.ConsecutiveRule
import com.ssqpick.rules.CoverageBacktest
import com.ssqpick.rules.CoverageDrawHit
import com.ssqpick.rules.CoveragePlan
import com.ssqpick.rules.CoveragePlanner
import com.ssqpick.rules.CoveragePreset
import com.ssqpick.rules.CoverageShape
import com.ssqpick.rules.FourZoneRule
import com.ssqpick.rules.OddEvenRule
import com.ssqpick.rules.SpanBand
import com.ssqpick.rules.SumBand
import com.ssqpick.rules.ThreeZoneRule
import com.ssqpick.rules.backtestCoverage
import java.util.Locale
import kotlin.math.abs

/** 选号页上的入口卡：预算覆盖是“多买覆盖”，不是预测。 */
@Composable
fun CoverageEntryCard(onOpen: () -> Unit) {
    SketchCard(seed = "coverage-entry", tilt = 0.2f) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SketchSectionTitle("预算覆盖", modifier = Modifier.weight(1f))
            SketchChip(label = "覆盖", seed = "coverage-tag", fill = null)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "把预算拆成多注：蓝球先铺满 16 个再循环，红球优先分给还没被用过的号。" +
                "默认普通模式不限定形态（真随机），也可选和值、奇偶、大小、连号、跨度、分区不空、" +
                "蓝球互补或均衡形态；出号后附历史中奖记录。" +
                "提高的是“至少中一个奖”的频率，不是每元期望。",
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.InkSoft,
        )
        Spacer(Modifier.height(8.dp))
        SketchMiniButton(
            label = "打开预算助手",
            seed = "coverage-open",
            onClick = onOpen,
            filled = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 预算覆盖助手。
 *
 * 默认普通模式：不限定形态，蓝球随机洗牌、红球最少使用优先随机抽（与原版一致）。
 * 形态限定全部可选：预设「常见 / 均衡」或自定义和值、奇偶、大小、连号、跨度、三区/四区、
 * 蓝球互补对、均衡形态，可叠加；只决定“哪些组合能被选中”，不改变任何一注、任何奖级的概率。
 * 方案生成后按本地历史开奖逐注对奖，给出历史中奖记录。
 * 保存后不自动记账，用户买完仍需点「记录购买」。
 */
@Composable
fun CoverageSheet(
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (CoveragePlan) -> Unit,
    initialBudgetYuan: Long = 10L,
    historyDraws: List<Draw> = emptyList(),
) {
    var budgetText by rememberSaveable { mutableStateOf(initialBudgetYuan.toString()) }
    var shape by remember { mutableStateOf(CoverageShape.NONE) }
    var customOpen by rememberSaveable { mutableStateOf(false) }
    var plan by remember { mutableStateOf<CoveragePlan?>(CoveragePlanner.plan(initialBudgetYuan)) }

    fun replan(budgetYuan: Long, with: CoverageShape) {
        val capped = budgetYuan.coerceIn(0L, CoveragePlanner.MAX_BUDGET_YUAN)
        budgetText = capped.toString()
        shape = with
        plan = if (capped >= CoveragePlanner.TICKET_PRICE_YUAN) {
            CoveragePlanner.plan(capped, shape = with)
        } else {
            null
        }
    }

    /** 切换形态限定：预算文本有效就立刻按新限定重出一组，不用再点「生成方案」。 */
    fun changeShape(with: CoverageShape) {
        shape = with
        val value = budgetText.toLongOrNull() ?: 0L
        plan = if (value >= CoveragePlanner.TICKET_PRICE_YUAN) {
            CoveragePlanner.plan(value.coerceAtMost(CoveragePlanner.MAX_BUDGET_YUAN), shape = with)
        } else {
            null
        }
    }

    /** 自定义面板里改任一维度：展开面板、切换为自定义并立刻重出。 */
    fun editShape(with: CoverageShape) {
        customOpen = true
        changeShape(with)
    }

    SketchSheet(onDismiss = { if (!saving) onDismiss() }) { _ ->
        Text("预算覆盖", style = MaterialTheme.typography.titleMedium, color = SketchPalette.Ink)
        Spacer(Modifier.height(4.dp))
        Text(
            "每注 2 元。蓝球按随机顺序铺满 16 个再循环；红球优先给还没被用过的号。" +
                "默认普通模式不限定形态，形态限定全部可选。",
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.InkSoft,
        )
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = budgetText,
            onValueChange = { text ->
                budgetText = text.filter { it.isDigit() }.take(3)
                plan = null
            },
            singleLine = true,
            label = { Text("预算（元）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(10L, 20L, 30L, 50L, 100L).forEach { preset ->
                SketchMiniButton(
                    label = "${preset}元",
                    seed = "coverage-preset-$preset",
                    onClick = { replan(preset, shape) },
                    filled = budgetText == preset.toString(),
                    enabled = !saving,
                )
            }
        }

        // ------------------------------------------------------------ 形态预设
        Spacer(Modifier.height(12.dp))
        Text(
            "形态预设（可选）",
            style = MaterialTheme.typography.labelMedium,
            color = SketchPalette.Ink,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "不选 = 普通模式，形态真随机；限定只筛号码形态，不改变任何一注的中奖概率。",
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkFaint,
        )
        Spacer(Modifier.height(6.dp))
        val activePreset = shape.preset
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CoveragePreset.entries.forEach { preset ->
                SketchMiniButton(
                    label = preset.label,
                    seed = "coverage-preset-${preset.name}",
                    onClick = {
                        when (preset) {
                            CoveragePreset.FREE -> {
                                customOpen = false
                                changeShape(CoverageShape.NONE)
                            }

                            CoveragePreset.COMMON -> {
                                customOpen = false
                                changeShape(CoverageShape.COMMON)
                            }

                            CoveragePreset.BALANCED -> {
                                customOpen = false
                                changeShape(CoverageShape.BALANCED)
                            }

                            CoveragePreset.CUSTOM -> customOpen = !customOpen
                        }
                    },
                    filled = activePreset == preset,
                    enabled = !saving,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "当前：" + shapeTitle(shape),
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkSoft,
        )
        val estimated = shape.estimatedAcceptance
        if (shape.hasExtraRedFilter && !shape.balanced && estimated < NARROW_ACCEPTANCE) {
            Text(
                String.format(
                    Locale.US,
                    "限定较窄：随机单注同时满足约 %.0f%%，重试会明显放宽红球的次数均衡。",
                    estimated * 100,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = SketchPalette.RedInk,
            )
        }

        // ------------------------------------------------------------ 自定义维度（同一行单选，再点取消）
        if (customOpen || activePreset == CoveragePreset.CUSTOM) {
            Spacer(Modifier.height(8.dp))
            Text(
                "自定义限定（同一行单选，再点已选中的可取消；不同行可叠加）",
                style = MaterialTheme.typography.labelSmall,
                color = SketchPalette.InkFaint,
            )
            Spacer(Modifier.height(6.dp))
            ShapeChoiceRow(
                label = "和值",
                enabled = !saving,
                options = SumBand.entries.map { band ->
                    ShapeChoice(
                        label = "${band.range.first}–${band.range.last}",
                        seed = "coverage-sum-${band.name}",
                        selected = shape.sumRange == band.range,
                        onClick = { editShape(shape.copy(sumRange = shape.sumRange.toggle(band.range))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "奇数",
                enabled = !saving,
                options = OddEvenRule.entries.map { rule ->
                    ShapeChoice(
                        label = if (rule == OddEvenRule.THREE_THREE) "3:3" else "2–4 个",
                        seed = "coverage-odd-${rule.name}",
                        selected = shape.oddEven == rule,
                        onClick = { editShape(shape.copy(oddEven = shape.oddEven.toggle(rule))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "大号",
                enabled = !saving,
                options = BigSmallRule.entries.map { rule ->
                    ShapeChoice(
                        label = if (rule == BigSmallRule.THREE_THREE) "3:3" else "2–4 个",
                        seed = "coverage-big-${rule.name}",
                        selected = shape.bigSmall == rule,
                        onClick = { editShape(shape.copy(bigSmall = shape.bigSmall.toggle(rule))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "连号",
                enabled = !saving,
                options = ConsecutiveRule.entries.map { rule ->
                    ShapeChoice(
                        label = rule.label,
                        seed = "coverage-consec-${rule.name}",
                        selected = shape.consecutive == rule,
                        onClick = { editShape(shape.copy(consecutive = shape.consecutive.toggle(rule))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "跨度",
                enabled = !saving,
                options = SpanBand.entries.map { band ->
                    ShapeChoice(
                        label = "${band.range.first}–${band.range.last}",
                        seed = "coverage-span-${band.name}",
                        selected = shape.spanRange == band.range,
                        onClick = { editShape(shape.copy(spanRange = shape.spanRange.toggle(band.range))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "三区",
                enabled = !saving,
                options = ThreeZoneRule.entries.map { rule ->
                    ShapeChoice(
                        label = if (rule == ThreeZoneRule.NOT_EMPTY) "不空" else "每区 1–3",
                        seed = "coverage-z3-${rule.name}",
                        selected = shape.threeZones == rule,
                        onClick = { editShape(shape.copy(threeZones = shape.threeZones.toggle(rule))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "四区",
                enabled = !saving,
                options = FourZoneRule.entries.map { rule ->
                    ShapeChoice(
                        label = if (rule == FourZoneRule.NOT_EMPTY) "不空" else "每区 1–2",
                        seed = "coverage-z4-${rule.name}",
                        selected = shape.fourZones == rule,
                        onClick = { editShape(shape.copy(fourZones = shape.fourZones.toggle(rule))) },
                    )
                },
            )
            ShapeChoiceRow(
                label = "其他",
                enabled = !saving,
                options = listOf(
                    ShapeChoice(
                        label = "蓝球互补对",
                        seed = "coverage-blue-pair",
                        selected = shape.bluePairing && !shape.balanced,
                        onClick = { editShape(shape.copy(bluePairing = !shape.bluePairing)) },
                    ),
                    ShapeChoice(
                        label = "均衡形态",
                        seed = "coverage-balanced",
                        selected = shape.balanced,
                        onClick = { editShape(shape.copy(balanced = !shape.balanced)) },
                    ),
                ),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "三区 1–11 / 12–22 / 23–33 · 四区 1–8 / 9–16 / 17–24 / 25–33 · 大号 17–33；" +
                    "均衡形态 = 三区各 2 + 奇数 3–4 + 蓝球互补对。",
                style = MaterialTheme.typography.labelSmall,
                color = SketchPalette.InkFaint,
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SketchMiniButton(
                label = "生成方案",
                seed = "coverage-generate",
                onClick = {
                    val value = budgetText.toLongOrNull() ?: 0L
                    replan(value, shape)
                },
                enabled = !saving,
                filled = true,
                modifier = Modifier.weight(1f),
            )
            SketchMiniButton(
                label = "换一组",
                seed = "coverage-reroll",
                onClick = {
                    val value = plan?.budgetYuan ?: (budgetText.toLongOrNull() ?: 0L)
                    if (value >= CoveragePlanner.TICKET_PRICE_YUAN) {
                        plan = CoveragePlanner.plan(
                            value.coerceAtMost(CoveragePlanner.MAX_BUDGET_YUAN),
                            shape = shape,
                        )
                    }
                },
                enabled = !saving && plan != null,
                modifier = Modifier.weight(1f),
            )
        }

        val current = plan
        if (current == null) {
            Spacer(Modifier.height(10.dp))
            Text(
                "至少 2 元；单次上限 100 元（50 注）。",
                style = MaterialTheme.typography.bodySmall,
                color = SketchPalette.RedInk,
            )
        } else {
            Spacer(Modifier.height(10.dp))
            Text(
                "${current.tickets.size} 注 · ${current.costYuan} 元 · 任意奖约 " +
                    String.format(Locale.US, "%.1f%%", current.anyPrizeProbability * 100),
                style = MaterialTheme.typography.titleSmall,
                color = SketchPalette.Ink,
            )
            Text(
                if (current.fullBlueCoverage) {
                    "蓝球已铺满 16 个；至少中一个奖的理论概率为 100%"
                } else {
                    "蓝球覆盖 ${current.coveredBlues}/16；再覆盖 ${16 - current.coveredBlues} 个蓝球可到 100%"
                },
                style = MaterialTheme.typography.bodySmall,
                color = SketchPalette.InkSoft,
            )
            val sums = current.tickets.map { it.reds.sum() }
            val odds = current.tickets.map { ticket -> ticket.reds.count { it % 2 == 1 } }
            val sumText = if (sums.min() == sums.max()) "${sums.min()}" else "${sums.min()}–${sums.max()}"
            val oddText = if (odds.min() == odds.max()) "${odds.min()}" else "${odds.min()}–${odds.max()}"
            Text(
                "红球和值 $sumText · 奇数 $oddText 个/注" +
                    if (current.shape.balanced) " · 三区各 2 个" else "",
                style = MaterialTheme.typography.bodySmall,
                color = SketchPalette.InkSoft,
            )
            if (current.unmetShapeCount > 0) {
                Text(
                    "有 ${current.unmetShapeCount} 注无法同时满足所选限定，已退回普通随机补足",
                    style = MaterialTheme.typography.labelSmall,
                    color = SketchPalette.RedInk,
                )
            }
            if (current.leftoverYuan > 0) {
                Text(
                    "预算剩余 ${current.leftoverYuan} 元（不足一注）",
                    style = MaterialTheme.typography.labelSmall,
                    color = SketchPalette.InkFaint,
                )
            }
            Spacer(Modifier.height(8.dp))
            current.tickets.take(8).forEachIndexed { index, ticket ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SketchPalette.InkFaint,
                        modifier = Modifier.width(18.dp),
                    )
                    ticket.reds.forEach { NumberBall(it, isBlue = false, size = SsqDimens.ballSizeSmall) }
                    Text("+", style = MaterialTheme.typography.labelSmall, color = SketchPalette.InkSoft)
                    NumberBall(ticket.blue, isBlue = true, size = SsqDimens.ballSizeSmall)
                }
            }
            if (current.tickets.size > 8) {
                Text(
                    "还有 ${current.tickets.size - 8} 注未预览，保存时会全部写入。",
                    style = MaterialTheme.typography.labelSmall,
                    color = SketchPalette.InkFaint,
                )
            }

            CoverageHistorySection(plan = current, draws = historyDraws)

            Spacer(Modifier.height(10.dp))
            SketchButton(
                label = if (saving) {
                    "保存中…"
                } else {
                    "保存全部（${current.tickets.size} 注 / ${current.costYuan} 元）"
                },
                onClick = { onSave(current) },
                enabled = !saving,
                seed = "coverage-save",
                tilt = -0.3f,
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "任意奖概率是理论估算，开奖每期独立。覆盖只提高中奖频率，不能提高每元期望；" +
                "保存后仍需在彩票店购买并手动记录。",
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkFaint,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "覆盖不等于预测 · 请勿超出预算",
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkFaint,
        )
    }
}

/** 窄限定的近似接受率阈值：低于它就在弹层里提醒次数均衡会变松。 */
private const val NARROW_ACCEPTANCE = 0.15

/** 自定义面板里的一行：左侧维度名，右侧若干单选芯片。 */
@Composable
private fun ShapeChoiceRow(
    label: String,
    enabled: Boolean,
    options: List<ShapeChoice>,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkSoft,
            modifier = Modifier.width(32.dp),
        )
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { option ->
                SketchMiniButton(
                    label = option.label,
                    seed = option.seed,
                    onClick = option.onClick,
                    filled = option.selected,
                    enabled = enabled,
                )
            }
        }
    }
}

private data class ShapeChoice(
    val label: String,
    val seed: String,
    val selected: Boolean,
    val onClick: () -> Unit,
)

/** 单选：当前值等于候选就取消（null），否则换成候选。 */
private fun <T : Any> T?.toggle(value: T): T? = if (this == value) null else value

/**
 * 历史中奖记录：把这套覆盖方案的每一注拿到本地历史开奖上逐期对奖。
 * 只是“如果过去每期都买了这套号会怎样”，不预示下一期。
 */
@Composable
private fun CoverageHistorySection(plan: CoveragePlan, draws: List<Draw>) {
    Spacer(Modifier.height(12.dp))
    SketchSectionTitle("历史中奖记录")
    Spacer(Modifier.height(6.dp))
    if (draws.isEmpty()) {
        Text(
            "同步开奖数据后，这里会把这 ${plan.tickets.size} 注逐期对奖，列出历史中奖记录。",
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.InkSoft,
        )
        return
    }
    val bt: CoverageBacktest = remember(plan, draws) { backtestCoverage(plan, draws) }
    var expanded by remember(plan) { mutableStateOf(false) }

    Text(
        "按本地 ${bt.draws} 期开奖逐注对奖（假设每期都买这 ${bt.tickets} 注）",
        style = MaterialTheme.typography.labelSmall,
        color = SketchPalette.InkFaint,
    )
    Spacer(Modifier.height(2.dp))
    if (bt.winningDraws == 0) {
        Text(
            String.format(Locale.US, "这 %d 期里这套号没有中过奖；投入 %,d 元。", bt.draws, bt.costYuan),
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.Ink,
        )
    } else {
        Text(
            "中奖 ${bt.winningDraws} 期（%.1f%%）· %d 注奖 · 奖金 %,d 元 / 投入 %,d 元".format(
                Locale.US,
                bt.winRate * 100,
                bt.winningTickets,
                bt.prizeYuan,
                bt.costYuan,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.Ink,
        )
        val netText = if (bt.netYuan < 0) "−%,d".format(Locale.US, abs(bt.netYuan)) else "+%,d".format(Locale.US, bt.netYuan)
        Text(
            "回报率 %.1f%% · 假设期期都买的净收益 %s 元".format(Locale.US, bt.roi * 100, netText),
            style = MaterialTheme.typography.bodySmall,
            color = if (bt.prizeYuan >= bt.costYuan) SketchPalette.Ink else SketchPalette.RedInk,
        )
        val tierLine = PrizeTier.entries
            .sortedByDescending { it.rank }
            .filter { (bt.tierCounts[it] ?: 0L) > 0L }
            .joinToString(" · ") { "${it.label} ${bt.tierCounts[it]} 注" }
        if (tierLine.isNotEmpty()) {
            Text(
                "各奖级：$tierLine",
                style = MaterialTheme.typography.labelSmall,
                color = SketchPalette.InkSoft,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (expanded) "最近中奖期（最多列 20 期）" else "最近中奖期",
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkSoft,
        )
        val shown = if (expanded) bt.hits.take(20) else bt.hits.take(5)
        shown.forEach { hit ->
            Text(
                "· ${hit.code} 期（${hit.date}）${hitTierSummary(hit)} · ${hit.amountYuan} 元",
                style = MaterialTheme.typography.labelSmall,
                color = SketchPalette.Ink,
            )
        }
        if (bt.hits.size > 5) {
            SketchMiniButton(
                label = if (expanded) "收起" else "展开更多（共 ${bt.hits.size} 期中奖）",
                seed = "coverage-history-more",
                onClick = { expanded = !expanded },
                enabled = true,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        "历史回测是“如果过去每期都买这套号”，不预示下一期；回报率长期低于 100% 是数学，不是运气。",
        style = MaterialTheme.typography.labelSmall,
        color = SketchPalette.InkFaint,
    )
}

private fun hitTierSummary(hit: CoverageDrawHit): String = PrizeTier.entries
    .sortedByDescending { it.rank }
    .filter { (hit.tierCounts[it] ?: 0) > 0 }
    .joinToString(" + ") { "${it.label}×${hit.tierCounts[it]}" }

/** 预设/自定义的一句话标题，显示在预设按钮下方。 */
private fun shapeTitle(shape: CoverageShape): String = when (shape.preset) {
    CoveragePreset.FREE -> "普通模式（不限定形态，真随机）"
    CoveragePreset.COMMON -> "常见形态：和值 80–124 + 奇偶 2–4 + 三区不空（历史约 52% 的期次满足）"
    CoveragePreset.BALANCED -> "均衡形态：三区各 2 + 奇数 3–4 + 蓝球互补对"
    CoveragePreset.CUSTOM -> shapeSummary(shape)
}

/** 自定义限定的简短文案。 */
private fun shapeSummary(shape: CoverageShape): String {
    val parts = ArrayList<String>()
    shape.sumRange?.let { parts += "和值 ${it.first}–${it.last}" }
    shape.oddEven?.let { parts += it.label }
    shape.bigSmall?.let { parts += it.label }
    shape.consecutive?.let { parts += it.label }
    shape.spanRange?.let { parts += "跨度 ${it.first}–${it.last}" }
    shape.threeZones?.let { parts += it.label }
    shape.fourZones?.let { parts += it.label }
    if (shape.bluePairing && !shape.balanced) parts += "蓝球互补对"
    if (shape.balanced) parts += "均衡形态（三区各 2 · 奇数 3–4 · 蓝球成对）"
    return parts.joinToString(" + ")
}
