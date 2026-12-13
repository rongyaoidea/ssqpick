package com.ssqpick.feature.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ssqpick.designsystem.sketch.SketchBarRow
import com.ssqpick.designsystem.sketch.SketchButton
import com.ssqpick.designsystem.sketch.SketchCard
import com.ssqpick.designsystem.sketch.SketchChip
import com.ssqpick.designsystem.sketch.SketchDivider
import com.ssqpick.designsystem.sketch.SketchLineChart
import com.ssqpick.designsystem.sketch.SketchMetaRow
import com.ssqpick.designsystem.sketch.SketchMiniButton
import com.ssqpick.designsystem.sketch.SketchPalette
import com.ssqpick.designsystem.sketch.SketchSectionTitle
import com.ssqpick.model.PrizeTier
import com.ssqpick.rules.strategy.StrategyAutoWindow
import com.ssqpick.rules.strategy.StrategyBacktest

/**
 * 策略回测卡：按当前策略逐期 walk-forward，而不是固定一组号码守到底。
 *
 * 每期只用该期之前的开奖重新推荐，再与当期开奖对奖；复式按注计成本。
 */
@Composable
fun StrategyBacktestCard(
    strategy: StrategyUiState,
    drawCount: Long,
    onBacktest: () -> Unit,
    onCancel: () -> Unit,
    onLookback: (Int?) -> Unit,
    onAuto: () -> Unit,
) {
    val bt = strategy.backtest
    val busy = strategy.backtestBusy
    val enabled = !strategy.busy && !busy
    var expanded by rememberSaveable { mutableStateOf(false) }

    SketchCard(seed = "ticket-strategy-backtest", tilt = -0.2f) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SketchSectionTitle("策略回测", modifier = Modifier.weight(1f))
            SketchChip(label = "逐期", seed = "strategy-bt-tag", fill = null)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "每期只用该期之前的开奖重新推荐，再对当期开奖；不是预测。",
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.InkSoft,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "${strategy.kind.shortLabel} · ${strategy.lookbackLabel} · " +
                "${strategy.redCount} 红 ${strategy.blueCount} 蓝 · ${strategy.betCount} 注/期",
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.InkSoft,
        )
        Spacer(Modifier.height(10.dp))
        Text("回看窗口", style = MaterialTheme.typography.labelMedium, color = SketchPalette.InkSoft)
        Spacer(Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            StrategyChoice(
                label = "自动",
                selected = strategy.autoLookback,
                enabled = enabled,
                onClick = onAuto,
            )
            LOOKBACKS.forEach { window ->
                StrategyChoice(
                    label = window.second,
                    selected = !strategy.autoLookback && strategy.lookback == window.first,
                    enabled = enabled,
                    onClick = { onLookback(window.first) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "自动：前 ${(StrategyAutoWindow.EVALUATION_PERIODS * StrategyAutoWindow.TRAIN_RATIO).toInt()} 期选窗，" +
                "后 ${StrategyAutoWindow.EVALUATION_PERIODS - (StrategyAutoWindow.EVALUATION_PERIODS * StrategyAutoWindow.TRAIN_RATIO).toInt()} 期留出评估；" +
                "样本内择优，不代表未来最优。",
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkFaint,
        )
        Spacer(Modifier.height(10.dp))
        SketchButton(
            label = when {
                busy -> "取消回测"
                bt != null -> "重新回测"
                else -> "开始回测"
            },
            onClick = if (busy) onCancel else onBacktest,
            enabled = busy || (enabled && drawCount > 0),
            seed = "strategy-backtest-run",
            tilt = 0.3f,
        )
        if (drawCount <= 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                "先同步开奖数据，回测才有历史可算。",
                style = MaterialTheme.typography.bodySmall,
                color = SketchPalette.RedInk,
            )
        }
        strategy.backtestMessage?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = SketchPalette.InkSoft)
        }
        bt?.let {
            Spacer(Modifier.height(10.dp))
            SketchDivider(seed = "strategy-backtest-divider")
            Spacer(Modifier.height(8.dp))
            Text(
                "${it.periods} 期 · 中奖 ${it.winningPeriods} 期 · 回报率 %.1f%%".format(it.roi * 100),
                style = MaterialTheme.typography.bodyMedium,
                color = SketchPalette.Ink,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "回测区间 ${it.firstCode} → ${it.lastCode}",
                style = MaterialTheme.typography.labelSmall,
                color = SketchPalette.InkFaint,
            )
            Spacer(Modifier.height(6.dp))
            SketchMiniButton(
                label = if (expanded) "收起明细" else "展开明细",
                seed = "strategy-backtest-toggle",
                onClick = { expanded = !expanded },
            )
            if (expanded) {
                StrategyBacktestDetails(it)
            }
        }
    }
}

@Composable
private fun StrategyBacktestDetails(bt: StrategyBacktest) {
    Spacer(Modifier.height(8.dp))
    val theory = remember(bt.redCount) { StrategyBacktest.theoreticalCoverage(bt.redCount) }
    val rows = (6 downTo 3).map { k ->
        Triple("覆盖${k}红", bt.coverageRate(k), theory[k] ?: 0.0)
    } + Triple(
        "覆盖≤2红",
        (0..2).sumOf { bt.coverageRate(it) },
        1.0 - (3..6).sumOf { theory[it] ?: 0.0 },
    )
    val maxFrac = rows.maxOf { it.second }.coerceAtLeast(1e-9)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        rows.forEach { (label, rate, theoretical) ->
            SketchBarRow(
                label = label,
                fraction = (rate / maxFrac).toFloat(),
                valueText = "%.2f%%".format(rate * 100),
                subText = "理论 %.2f%%".format(theoretical * 100),
                seed = "strategy-bt-$label",
            )
        }
    }

    Spacer(Modifier.height(8.dp))
    SketchMetaRow(label = "回测窗口", value = bt.lookback?.let { "$it 期" } ?: "全部")
    SketchMetaRow(
        label = "推荐覆盖",
        value = "%.2f / 6 个（理论 %.2f）".format(
            bt.avgCoverage,
            StrategyBacktest.theoreticalCoverageMean(bt.redCount),
        ),
    )
    SketchMetaRow(
        label = "每注红球命中",
        value = "%.3f 个（理论 %.3f）".format(
            bt.avgRedHitsPerBet,
            StrategyBacktest.THEORETICAL_RED_HITS_PER_BET,
        ),
    )
    SketchMetaRow(
        label = "蓝球按期",
        value = "%.2f%%（理论 %.2f%%）".format(
            bt.bluePeriodRate * 100,
            StrategyBacktest.theoreticalBluePeriodRate(bt.blueCount) * 100,
        ),
    )
    SketchMetaRow(
        label = "中奖期数",
        value = "${bt.winningPeriods} / ${bt.periods}（%.1f%%）".format(bt.winPeriodRate * 100),
    )

    val tiers = PrizeTier.entries.sortedByDescending { it.rank }.filter { bt.periodsOf(it) > 0 }
    if (tiers.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(
            "奖级：" + tiers.joinToString(" · ") {
                "${it.label} ${bt.periodsOf(it)} 期 / ${bt.betsOf(it)} 注"
            },
            style = MaterialTheme.typography.bodySmall,
            color = SketchPalette.Ink,
        )
    }

    Spacer(Modifier.height(6.dp))
    SketchMetaRow(label = "总投入", value = "%,d 元".format(bt.costYuan))
    SketchMetaRow(
        label = "总奖金",
        value = "%,d 元".format(bt.prizeYuan),
        valueColor = if (bt.prizeYuan >= bt.costYuan) SketchPalette.Ink else SketchPalette.RedInk,
    )
    if (bt.cumulativeNet.size >= 2) {
        Spacer(Modifier.height(8.dp))
        Text(
            "逐期累计净收益",
            style = MaterialTheme.typography.labelSmall,
            color = SketchPalette.InkSoft,
        )
        val line = remember(bt.cumulativeNet) { downsampleFloats(bt.cumulativeNet.map { it.toFloat() }, 240) }
        SketchLineChart(
            values = line,
            baseline = 0f,
            includeZero = true,
            area = true,
            seed = "strategy-backtest-line",
        )
    }

    Spacer(Modifier.height(4.dp))
    Text(
        "复式按 C(${bt.redCount}, 6) × ${bt.blueCount} = ${bt.betsPerPeriod} 注/期计成本；" +
            "奖级按期中奖次数与中奖注数分开统计。",
        style = MaterialTheme.typography.labelSmall,
        color = SketchPalette.InkFaint,
    )
}
