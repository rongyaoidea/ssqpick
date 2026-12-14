package com.ssqpick

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ssqpick.designsystem.sketch.SketchDivider
import com.ssqpick.designsystem.sketch.SketchPalette
import com.ssqpick.designsystem.theme.SsqMotion
import com.ssqpick.feature.machine.MachineScreen
import com.ssqpick.feature.machine.MachineViewModel
import com.ssqpick.feature.ticket.TicketScreen
import com.ssqpick.feature.ticket.TicketSection
import com.ssqpick.feature.ticket.TicketViewModel
import org.koin.compose.viewmodel.koinViewModel

/** 合并后的“选号”入口：手选 / 摇号机 / 策略，同一 Tab 内切换。 */
enum class PickMode(val label: String) {
    HAND("手选"),
    MACHINE("摇号机"),
    STRATEGY("策略"),
}

@Composable
fun PickHubScreen(
    ticketViewModel: TicketViewModel,
    modifier: Modifier = Modifier,
) {
    val machineViewModel: MachineViewModel = koinViewModel()
    var mode by rememberSaveable { mutableStateOf(PickMode.HAND) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SketchPalette.Canvas),
    ) {
        PickModeBar(mode = mode, onSelect = { mode = it })
        Box(Modifier.weight(1f)) {
            when (mode) {
                PickMode.HAND -> TicketScreen(viewModel = ticketViewModel, section = TicketSection.MANUAL)
                PickMode.MACHINE -> MachineScreen(viewModel = machineViewModel)
                PickMode.STRATEGY -> TicketScreen(viewModel = ticketViewModel, section = TicketSection.STRATEGY)
            }
        }
    }
}

/** 三段式纸面切换：墨色胶囊为选中态，颜色 170ms tween、缩放紧阻尼弹簧（不过冲）。 */
@Composable
private fun PickModeBar(
    mode: PickMode,
    onSelect: (PickMode) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PickMode.entries.forEach { item ->
                val selected = item == mode
                val pill by animateColorAsState(
                    targetValue = if (selected) SketchPalette.Ink else Color.Transparent,
                    animationSpec = tween(SsqMotion.QUICK_MS),
                    label = "pick-pill",
                )
                val textColor by animateColorAsState(
                    targetValue = if (selected) SketchPalette.Paper else SketchPalette.InkSoft,
                    animationSpec = tween(SsqMotion.QUICK_MS),
                    label = "pick-text",
                )
                val scale by animateFloatAsState(
                    targetValue = if (selected) 1f else 0.96f,
                    animationSpec = spring(
                        dampingRatio = SsqMotion.SPRING_DAMPING_TIGHT,
                        stiffness = SsqMotion.SPRING_STIFFNESS_TIGHT,
                    ),
                    label = "pick-scale",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 3.dp)
                        .height(36.dp)
                        .scale(scale)
                        .clip(RoundedCornerShape(18.dp))
                        .background(pill)
                        .selectable(
                            selected = selected,
                            onClick = { onSelect(item) },
                            role = Role.Tab,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = textColor,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        SketchDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            ink = SketchPalette.Rule,
            strokeWidth = 1.dp,
            seed = "pick-mode-bar",
        )
        Spacer(Modifier.height(2.dp))
    }
}
