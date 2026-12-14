package com.ssqpick

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ssqpick.designsystem.sketch.SketchDivider
import com.ssqpick.designsystem.sketch.SketchPalette
import com.ssqpick.designsystem.theme.SsqMotion
import com.ssqpick.designsystem.theme.SsqTheme
import com.ssqpick.feature.check.CheckScreen
import com.ssqpick.feature.check.CheckViewModel
import com.ssqpick.feature.data.DataScreen
import com.ssqpick.feature.data.DataViewModel
import com.ssqpick.feature.ticket.ReviewScreen
import com.ssqpick.feature.ticket.SavedTicketsSection
import com.ssqpick.feature.ticket.TicketViewModel
import org.koin.compose.viewmodel.koinViewModel

/** 四个顶层页：摇号并入“选号”成为页内模式，底部只留四个主任务。 */
private enum class TopTab(
    val route: String,
    val label: String,
    val title: String,
    val subtitle: String,
) {
    PICK("pick", "选号", "选号", "手选 · 摇号机 · 策略"),
    CHECK("check", "对奖", "对奖", "按期核对 · 合计奖金"),
    REVIEW("review", "复盘", "复盘", "只读账本 · 预算回顾"),
    DATA("data", "数据", "数据", "开奖数据 · 历史统计"),
}

private fun TopTab.icon() = when (this) {
    TopTab.PICK -> Icons.Filled.FormatListNumbered
    TopTab.CHECK -> Icons.Filled.EmojiEvents
    TopTab.REVIEW -> Icons.Filled.QueryStats
    TopTab.DATA -> Icons.Filled.Insights
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // 主题只在这里包一层，feature 屏幕直接消费 MaterialTheme。
            // 纸墨是浅色语言（纸面暖白 + 墨线），深色下会整套反白失效，
            // 所以这里锁定浅色：整个应用就是一张纸，不跟随系统深色。
            SsqTheme(darkTheme = false) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppScaffold()
                }
            }
        }
    }
}

@Composable
private fun AppScaffold() {
    val navController = rememberNavController()
    // 选号/对奖/复盘共用一份：草稿、筛选、短信选择在三个页之间保持一致
    val ticketViewModel: TicketViewModel = koinViewModel()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination
    val active = TopTab.entries.firstOrNull { tab ->
        current?.hierarchy?.any { it.route == tab.route } == true
    } ?: TopTab.PICK

    fun select(tab: TopTab) {
        if (tab == active) return
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = SketchPalette.Canvas,
        topBar = { AppHeader(active) },
        bottomBar = { PaperBottomBar(active = active, onSelect = { select(it) }) },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = TopTab.PICK.route,
            modifier = Modifier.padding(padding),
            // 顶层 tab 切换：按序号方向做小幅横移 + 快速淡入淡出。
            // 库默认只有整屏淡入淡出，切页"几乎没动"，底栏四个 tab 的左右关系读不出来。
            enterTransition = { tabEnter() },
            exitTransition = { tabExit() },
            popEnterTransition = { tabEnter() },
            popExitTransition = { tabExit() },
        ) {
            composable(TopTab.PICK.route) {
                PickHubScreen(ticketViewModel = ticketViewModel)
            }
            composable(TopTab.CHECK.route) {
                val vm: CheckViewModel = koinViewModel()
                CheckScreen(
                    viewModel = vm,
                    savedTickets = {
                        SavedTicketsSection(
                            viewModel = ticketViewModel,
                            onTicketEdited = {
                                navController.navigate(TopTab.PICK.route) {
                                    launchSingleTop = true
                                }
                            },
                        )
                    },
                )
            }
            composable(TopTab.REVIEW.route) {
                ReviewScreen(viewModel = ticketViewModel)
            }
            composable(TopTab.DATA.route) {
                val vm: DataViewModel = koinViewModel()
                DataScreen(
                    viewModel = vm,
                    currentDraft = { ticketViewModel.ui.value.draft },
                )
            }
        }
    }
}

/**
 * 顶层 tab 的切换方向：目标序号 ≥ 来源序号往右（+1），否则往左（-1）。
 * 底栏 tab 有固定顺序，横移方向与序号一致，切页才有"翻页"的空间感。
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabDirection(): Int {
    val from = TopTab.entries.firstOrNull { it.route == initialState.destination.route }?.ordinal ?: 0
    val to = TopTab.entries.firstOrNull { it.route == targetState.destination.route }?.ordinal ?: 0
    return if (to >= from) 1 else -1
}

/**
 * 进入的页面：从方向侧滑入 + 快速淡入。
 * 位移只给 1/10 屏宽——是"页面挪了一下"的暗示，不是整屏横推；
 * 弹簧沿用 [SsqMotion]（阻尼 0.86，过冲极小，禁止 bounce）。
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabEnter(): EnterTransition {
    val d = tabDirection()
    return slideInHorizontally(
        animationSpec = spring(
            dampingRatio = SsqMotion.SPRING_DAMPING,
            stiffness = SsqMotion.SPRING_STIFFNESS,
        ),
        initialOffsetX = { d * it / 10 },
    ) + fadeIn(tween(SsqMotion.QUICK_MS))
}

/** 退出的页面：向反方向滑出 + 快速淡出。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabExit(): ExitTransition {
    val d = tabDirection()
    return slideOutHorizontally(
        animationSpec = spring(
            dampingRatio = SsqMotion.SPRING_DAMPING,
            stiffness = SsqMotion.SPRING_STIFFNESS,
        ),
        targetOffsetX = { -d * it / 10 },
    ) + fadeOut(tween(SsqMotion.QUICK_MS))
}

/**
 * 刊头式应用头部：eyebrow 小标 + 大标题 + 页码 + 一句诚实副标题。
 *
 * 这是 Opus 5.5 作品里常见的 editorial masthead 结构：层级全靠字号、字距、
 * 发丝线和留白，不用色块和渐变。标题跟着页面切换做快速淡换。
 */
@Composable
private fun AppHeader(active: TopTab) {
    Surface(color = SketchPalette.Canvas) {
        // 这里有两个必须同时满足的约束，缺一不可：
        //
        // 1. **不能用 fillMaxSize**。Material3 的 Scaffold 用
        //    `Constraints.fixed(width, layoutHeight)` 测量 topBar —— 高度是**整个
        //    页面高度**。顶部再填满，NavHost 就被挤成 0 高度，整屏内容消失，
        //    只剩 Scaffold 自己的头部和底栏可见。
        // 2. **加 heightIn(max = ...)** 作为硬保险。即使以后有人再写成 fillMaxSize，
        //    头部也最多占这么高，不可能把 body 吃干净。
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp)
                .statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "SSQ PICK  /  双色球选号机",
                        style = MaterialTheme.typography.labelSmall,
                        color = SketchPalette.InkSoft,
                        letterSpacing = 1.4.sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    Crossfade(
                        targetState = active,
                        animationSpec = tween(SsqMotion.QUICK_MS),
                        label = "header-title",
                    ) { tab ->
                        Text(
                            tab.title,
                            style = MaterialTheme.typography.headlineLarge,
                            color = SketchPalette.Ink,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "%02d / %02d".format(active.ordinal + 1, TopTab.entries.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = SketchPalette.Ink,
                        letterSpacing = 1.2.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        active.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = SketchPalette.InkSoft,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SketchDivider(seed = "app-header", ink = SketchPalette.Rule, strokeWidth = 1.dp)
        }
    }
}

/**
 * 纸面底栏：不用 Material3 的 tonal indicator。
 *
 * 选中项是一个墨色小胶囊（图标反白）+ 加粗标签，未选中只有淡墨图标；
 * 颜色切换走 170ms tween，胶囊缩放走紧阻尼弹簧（不过冲）。
 */
@Composable
private fun PaperBottomBar(
    active: TopTab,
    onSelect: (TopTab) -> Unit,
) {
    Surface(color = SketchPalette.Paper) {
        Column {
            SketchDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                ink = SketchPalette.Rule,
                strokeWidth = 1.dp,
                seed = "paper-bottom-bar",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(62.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TopTab.entries.forEach { tab ->
                    val selected = tab == active
                    val tint by animateColorAsState(
                        targetValue = if (selected) SketchPalette.Paper else SketchPalette.InkSoft,
                        animationSpec = tween(SsqMotion.QUICK_MS),
                        label = "nav-tint",
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (selected) SketchPalette.Ink else SketchPalette.InkSoft,
                        animationSpec = tween(SsqMotion.QUICK_MS),
                        label = "nav-label",
                    )
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) SketchPalette.Ink else Color.Transparent,
                        animationSpec = tween(SsqMotion.QUICK_MS),
                        label = "nav-pill",
                    )
                    val pillScale by animateFloatAsState(
                        targetValue = if (selected) 1f else 0.92f,
                        animationSpec = spring(
                            dampingRatio = SsqMotion.SPRING_DAMPING_TIGHT,
                            stiffness = SsqMotion.SPRING_STIFFNESS_TIGHT,
                        ),
                        label = "nav-scale",
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = selected,
                                onClick = { onSelect(tab) },
                                role = Role.Tab,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(42.dp)
                                .height(28.dp)
                                .scale(pillScale)
                                .clip(RoundedCornerShape(14.dp))
                                .background(pillColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = tab.icon(),
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = labelColor,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
