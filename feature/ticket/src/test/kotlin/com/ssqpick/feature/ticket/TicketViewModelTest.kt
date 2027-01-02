package com.ssqpick.feature.ticket

import com.ssqpick.model.Draw
import com.ssqpick.model.Purchase
import com.ssqpick.model.Ticket
import com.ssqpick.model.TicketDraft
import com.ssqpick.model.TicketKind
import com.ssqpick.rules.CoveragePlanner
import com.ssqpick.rules.TicketRules
import com.ssqpick.rules.strategy.StrategyAutoWindow
import com.ssqpick.store.DrawRepository
import com.ssqpick.store.PurchaseRepository
import com.ssqpick.store.SyncResult
import com.ssqpick.store.TicketRepository
import com.ssqpick.store.TicketSaveRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Random

/**
 * 胆拖点选逻辑：胆与拖互斥、模式切换不丢号。
 *
 * 只测同步的 toggle 路径（不碰 save/sync 那些走 viewModelScope 的），
 * 但构造 ViewModel 本身就会踩 viewModelScope，所以还是要 setMain。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TicketViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeTicketRepo : TicketRepository {
        override fun observeAll(): Flow<List<Ticket>> = flowOf(emptyList())
        override suspend fun all(): List<Ticket> = emptyList()
        override suspend fun save(draft: TicketDraft, label: String?): Long = 1L
        override suspend fun rename(id: Long, label: String?) {}
        override suspend fun delete(id: Long) {}
    }

    private class FakeDrawRepo : DrawRepository {
        override fun observeAll(): Flow<List<Draw>> = flowOf(emptyList())
        override fun observeNewest(): Flow<Draw?> = flowOf(null)
        override suspend fun all(): List<Draw> = emptyList()
        override suspend fun count(): Long = 0L
        override suspend fun insertAll(draws: List<Draw>) {}
        override suspend fun syncFromOfficial(): SyncResult = SyncResult.AlreadyUpToDate
    }

    private class FakePurchaseRepo : PurchaseRepository {
        private val state = MutableStateFlow<List<Purchase>>(emptyList())
        private var nextId = 1L
        val rows: List<Purchase> get() = state.value

        override fun observeAll(): Flow<List<Purchase>> = state
        override suspend fun unsettled(): List<Purchase> = state.value.filter { !it.settled }
        override suspend fun record(ticketId: Long, costYuan: Long) {
            state.value += Purchase(id = nextId++, ticketId = ticketId, purchasedAtEpochMs = 0L, costYuan = costYuan)
        }

        override suspend fun settle(ids: List<Long>) {}
        override suspend fun delete(id: Long) {
            state.value = state.value.filter { it.id != id }
        }
    }

    private class FakeDraftStorage : DraftStorage {
        var saved: TicketDraft? = null
        override fun load(): TicketDraft = saved ?: TicketDraft()
        override fun save(draft: TicketDraft) {
            saved = draft
        }
    }

    private fun vm(
        purchaseRepo: FakePurchaseRepo = FakePurchaseRepo(),
        draftStorage: FakeDraftStorage = FakeDraftStorage(),
    ) = TicketViewModel(FakeTicketRepo(), FakeDrawRepo(), purchaseRepo, draftStorage)

    private fun sampleDraws(n: Int): List<Draw> = (0 until n).map { i ->
        val start = (i * 6) % 33 + 1
        val reds = (0 until 6).map { ((start - 1 + it) % 33) + 1 }
        Draw(
            code = "S$i",
            date = LocalDate.parse("2026-01-01").plus(i, DateTimeUnit.DAY),
            red = reds,
            blue = (i % 16) + 1,
        )
    }

    private fun reactiveVm(repo: ReactiveDrawRepo) = TicketViewModel(FakeTicketRepo(), repo, FakePurchaseRepo(), FakeDraftStorage(), computeDispatcher = dispatcher)

    private class ReactiveDrawRepo : DrawRepository {
        val state = MutableStateFlow<List<Draw>>(emptyList())
        override fun observeAll(): Flow<List<Draw>> = state.map { it.sortedByDescending { d -> d.date } }
        override fun observeNewest(): Flow<Draw?> = state.map { it.maxByOrNull { d -> d.date } }
        override suspend fun all(): List<Draw> = state.value
        override suspend fun count(): Long = state.value.size.toLong()
        override suspend fun insertAll(draws: List<Draw>) {
            state.value += draws
        }

        override suspend fun syncFromOfficial(): SyncResult = SyncResult.AlreadyUpToDate
    }

    @Test
    fun `策略数量夹取在注数上限内`() {
        val vm = TicketViewModel(FakeTicketRepo(), FakeDrawRepo(), FakePurchaseRepo(), FakeDraftStorage())
        vm.setStrategyRedCount(20)
        assertEquals(20, vm.ui.value.strategy.redCount)
        assertEquals(1, vm.ui.value.strategy.blueCount)
        vm.setStrategyBlueCount(16)
        assertEquals(14, vm.ui.value.strategy.redCount)
        assertEquals(16, vm.ui.value.strategy.blueCount)
        assertTrue(vm.ui.value.strategy.betCount <= TicketRules.EXPAND_LIMIT)
    }

    @Test
    fun `策略生成会填入选号草稿并可保存`() = runTest {
        val draws = (0 until 60).map { i ->
            val start = (i * 6) % 33 + 1
            val reds = (0 until 6).map { ((start - 1 + it) % 33) + 1 }
            Draw(
                code = "S$i",
                date = LocalDate.parse("2026-01-01").plus(i, DateTimeUnit.DAY),
                red = reds,
                blue = (i % 16) + 1,
            )
        }
        val repo = ReactiveDrawRepo()
        repo.state.value = draws
        val vm = TicketViewModel(
            FakeTicketRepo(),
            repo,
            FakePurchaseRepo(),
            FakeDraftStorage(),
            computeDispatcher = dispatcher,
        )
        advanceUntilIdle()
        vm.setStrategyRedCount(7)
        vm.setStrategyBlueCount(2)
        vm.generateStrategy()
        advanceUntilIdle()

        val state = vm.ui.value
        val pick = requireNotNull(state.strategy.pick) { "应生成推荐" }
        assertEquals(7, state.draft.redPicked.size)
        assertEquals(2, state.draft.bluePicked.size)
        assertEquals(pick.reds.toSet(), state.autoReds)
        assertEquals(pick.blues.toSet(), state.autoBlues)

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.ui.value.actionMessage?.contains("已保存") == true)
    }

    @Test
    fun `策略自动选窗会解析到候选窗口`() = runTest {
        val repo = ReactiveDrawRepo()
        repo.state.value = sampleDraws(60)
        val vm = TicketViewModel(
            FakeTicketRepo(),
            repo,
            FakePurchaseRepo(),
            FakeDraftStorage(),
            computeDispatcher = dispatcher,
        )
        advanceUntilIdle()
        vm.setStrategyAuto()
        vm.generateStrategy()
        advanceUntilIdle()

        val pick = requireNotNull(vm.ui.value.strategy.pick) { "应生成自动选窗推荐" }
        assertTrue(
            "自动窗口应在候选里：${pick.lookback}",
            pick.lookback in StrategyAutoWindow.CANDIDATES,
        )
        assertTrue(
            "提示应说明自动窗口：${vm.ui.value.strategy.message}",
            vm.ui.value.strategy.message?.contains("自动窗口") == true,
        )
    }

    @Test
    fun `策略回测按每期之前的历史生成推荐`() = runTest {
        val draws = sampleDraws(40)
        val repo = ReactiveDrawRepo()
        repo.state.value = draws
        val vm = TicketViewModel(
            FakeTicketRepo(),
            repo,
            FakePurchaseRepo(),
            FakeDraftStorage(),
            computeDispatcher = dispatcher,
        )
        advanceUntilIdle()
        vm.setStrategyLookback(10)
        vm.setStrategyRedCount(7)
        vm.setStrategyBlueCount(2)
        vm.runStrategyBacktest()
        advanceUntilIdle()

        val bt = requireNotNull(vm.ui.value.strategy.backtest) { "应生成逐期回测" }
        assertEquals(30, bt.periods)
        assertEquals(14L, bt.betsPerPeriod)
        assertEquals(30L * 14L * TicketRules.PRICE_YUAN, bt.costYuan)
        assertEquals(draws[10].code, bt.firstCode)
        assertEquals(draws.last().code, bt.lastCode)
        assertNull(vm.ui.value.strategy.backtestMessage)

        // 改回看窗口后旧结果必须失效，避免拿旧参数的绩效配新参数。
        vm.setStrategyLookback(20)
        assertNull(vm.ui.value.strategy.backtest)
    }

    @Test
    fun `策略回测历史不足给提示`() = runTest {
        val repo = ReactiveDrawRepo()
        repo.state.value = sampleDraws(5)
        val vm = TicketViewModel(
            FakeTicketRepo(),
            repo,
            FakePurchaseRepo(),
            FakeDraftStorage(),
            computeDispatcher = dispatcher,
        )
        advanceUntilIdle()
        vm.setStrategyLookback(100)
        vm.runStrategyBacktest()
        advanceUntilIdle()

        assertNull(vm.ui.value.strategy.backtest)
        assertTrue(vm.ui.value.strategy.backtestMessage?.contains("历史不足") == true)
    }

    @Test
    fun `新开奖数据进来后选号侧派生流同步重算`() = runTest {
        val repo = ReactiveDrawRepo()
        repo.state.value = listOf(
            Draw("2026001", kotlinx.datetime.LocalDate.parse("2026-01-01"), listOf(1, 2, 3, 4, 5, 6), 1),
            Draw("2026002", kotlinx.datetime.LocalDate.parse("2026-01-02"), listOf(1, 2, 3, 7, 8, 9), 2),
        )
        val vm = reactiveVm(repo)
        vm.toggleRed(7)
        backgroundScope.launch { vm.fingerprint.collect { } }
        advanceUntilIdle()
        assertEquals(2, vm.fingerprint.value!!.draws)

        repo.state.value += Draw(
            "2026003",
            kotlinx.datetime.LocalDate.parse("2026-01-03"),
            listOf(7, 10, 11, 12, 13, 14),
            3,
        )
        advanceUntilIdle()
        // 指纹（以及 statuses/summaries/ledger/histories/stats 等同源派生流）都基于共享的
        // draws 流，新数据一到即重算——指纹是最直接可断言的一个
        assertEquals(3, vm.fingerprint.value!!.draws)
    }

    @Test
    fun `覆盖助手历史开奖流按日期升序且随库更新`() = runTest {
        val repo = ReactiveDrawRepo()
        // 仓库 observeAll 按日期倒序给，coverageDraws 要转成升序供回测逐期累计
        repo.state.value = listOf(
            Draw("2026003", kotlinx.datetime.LocalDate.parse("2026-01-03"), listOf(7, 10, 11, 12, 13, 14), 3),
            Draw("2026001", kotlinx.datetime.LocalDate.parse("2026-01-01"), listOf(1, 2, 3, 4, 5, 6), 1),
            Draw("2026002", kotlinx.datetime.LocalDate.parse("2026-01-02"), listOf(1, 2, 3, 7, 8, 9), 2),
        )
        val vm = reactiveVm(repo)
        backgroundScope.launch { vm.coverageDraws.collect { } }
        advanceUntilIdle()
        assertEquals(listOf("2026001", "2026002", "2026003"), vm.coverageDraws.value.map { it.code })

        repo.state.value += Draw(
            "2026004",
            kotlinx.datetime.LocalDate.parse("2026-01-04"),
            listOf(8, 9, 10, 11, 12, 13),
            4,
        )
        advanceUntilIdle()
        assertEquals(
            listOf("2026001", "2026002", "2026003", "2026004"),
            vm.coverageDraws.value.map { it.code },
        )
    }

    @Test
    fun `新开奖数据进来后已存期数跟着涨`() = runTest {
        val repo = ReactiveDrawRepo()
        repo.state.value = listOf(
            Draw("2026001", kotlinx.datetime.LocalDate.parse("2026-01-01"), listOf(1, 2, 3, 4, 5, 6), 1),
        )
        val vm = reactiveVm(repo)
        advanceUntilIdle()
        assertEquals(1L, vm.ui.value.drawCount)

        // 模拟"每开一期"：库里多一期，卡片上的"已存 N 期"要立刻涨
        repo.state.value += Draw(
            "2026002",
            kotlinx.datetime.LocalDate.parse("2026-01-03"),
            listOf(7, 8, 9, 10, 11, 12),
            2,
        )
        advanceUntilIdle()
        assertEquals(2L, vm.ui.value.drawCount)
    }

    @Test
    fun `选号草稿会持久化并按存储恢复`() {
        val storage = FakeDraftStorage()
        val vm1 = vm(draftStorage = storage)
        vm1.toggleRed(3)
        vm1.toggleBlue(9)
        val persisted = storage.saved!!
        assertTrue(persisted.redPicked.contains(3))
        assertTrue(persisted.bluePicked.contains(9))

        // 新实例（模拟进程被杀后重开）从存储恢复
        val vm2 = vm(draftStorage = storage)
        assertTrue(vm2.ui.value.draft.redPicked.contains(3))
        assertTrue(vm2.ui.value.draft.bluePicked.contains(9))
    }

    @Test
    fun `新号码进胆码不进拖码`() {
        val vm = vm()
        vm.toggleRedBold(5)
        val d = vm.ui.value.draft
        assertEquals(setOf(5), d.redBold)
        assertTrue(d.redPicked.isEmpty())
        assertTrue(TicketRules.validate(d).let { !it.isValid }) // 胆1拖0还不合法，但不能是重叠错
        assertTrue(TicketRules.validate(d).error != TicketRules.ValidationError.RED_BOLD_OVERLAP)
    }

    @Test
    fun `胆码点两次取消`() {
        val vm = vm()
        vm.toggleRedBold(5)
        vm.toggleRedBold(5)
        assertTrue(vm.ui.value.draft.redBold.isEmpty())
    }

    @Test
    fun `拖码模式点胆码球降级为拖码不丢号`() {
        val vm = vm()
        vm.setBoldMode(true)
        vm.toggleRed(7)
        assertEquals(setOf(7), vm.ui.value.draft.redBold)
        vm.setBoldMode(false)
        vm.toggleRed(7)
        val d = vm.ui.value.draft
        assertTrue(7 !in d.redBold)
        assertEquals(setOf(7), d.redPicked)
    }

    @Test
    fun `蓝胆点别的号码是替换`() {
        val vm = vm()
        vm.toggleBlueBold(3)
        vm.toggleBlueBold(5)
        assertEquals(setOf(5), vm.ui.value.draft.blueBold)
        vm.toggleBlueBold(5)
        assertTrue(vm.ui.value.draft.blueBold.isEmpty())
    }

    @Test
    fun `走一遍红胆拖合法且注数正确`() {
        val vm = vm()
        vm.setBoldMode(true)
        vm.toggleRed(1)
        vm.setBoldMode(false)
        (2..8).forEach { vm.toggleRed(it) }
        vm.toggleBlue(9)
        val ui = vm.ui.value
        assertTrue(ui.isValid)
        assertEquals(TicketKind.RED_DAN_TUO, ui.draft.kind)
        // 胆1 + 拖7 = C(7,5) = 21
        assertEquals(21L, ui.draft.betCount)
    }

    @Test
    fun `机选两次不累计`() {
        val vm = vm()
        vm.randomFill()
        assertEquals(6, vm.ui.value.draft.redPicked.size)
        assertEquals(1, vm.ui.value.draft.bluePicked.size)
        vm.randomFill()
        assertEquals(6, vm.ui.value.draft.redPicked.size)
        assertEquals(1, vm.ui.value.draft.bluePicked.size)
        assertTrue(vm.ui.value.isValid)
    }

    @Test
    fun `机选保留手选只补缺`() {
        val vm = vm()
        vm.toggleRed(1)
        vm.toggleRed(2)
        vm.toggleRed(3)
        vm.randomFill()
        val d = vm.ui.value.draft
        assertTrue(d.redPicked.containsAll(setOf(1, 2, 3)))
        assertEquals(6, d.redPicked.size)
        assertEquals(1, d.bluePicked.size)
        assertTrue(vm.ui.value.isValid)
    }

    @Test
    fun `手选凑满后机选不动`() {
        val vm = vm()
        (1..6).forEach { vm.toggleRed(it) }
        vm.toggleBlue(1)
        val before = vm.ui.value.draft
        vm.randomFill()
        assertEquals(before, vm.ui.value.draft)
    }

    @Test
    fun `手碰过机选号就整组归手选`() {
        val vm = vm()
        vm.randomFill()
        val before = vm.ui.value.draft.redPicked
        assertEquals(6, before.size)
        val victim = before.first()
        vm.toggleRed(victim) // 亲手取消一个：剩下 5 个转手选
        val kept = vm.ui.value.draft.redPicked
        assertEquals(5, kept.size)
        vm.randomFill() // 只补 1 个新的，之前留下的都在
        val d = vm.ui.value.draft
        assertEquals(6, d.redPicked.size)
        assertTrue(d.redPicked.containsAll(kept))
    }

    @Test
    fun `多注勾选上限5_第6注被拒并提示`() {
        val vm = vm()
        val tickets = (1L..6L).map {
            Ticket(
                id = it,
                createdAtEpochMs = 0L,
                draft = TicketDraft(redPicked = setOf(1, 2, 3, 4, 5, 6), bluePicked = setOf(1)),
            )
        }
        tickets.forEach { vm.toggleCopySelection(it) }
        assertEquals(5, vm.ui.value.selectedCopyIds.size)
        assertTrue(vm.ui.value.actionMessage?.contains("5") == true)

        // 再点已勾选的票 → 取消
        vm.toggleCopySelection(tickets.first())
        assertEquals(4, vm.ui.value.selectedCopyIds.size)
        vm.clearCopySelection()
        assertTrue(vm.ui.value.selectedCopyIds.isEmpty())
    }

    @Test
    fun `记录购买两笔后撤销最近一笔`() = runTest {
        val purchases = FakePurchaseRepo()
        val vm = vm(purchaseRepo = purchases)
        // purchases 是 WhileSubscribed 的 stateIn：测试里得先有人订阅才会收集
        backgroundScope.launch { vm.purchases.collect { } }
        advanceUntilIdle()

        val ticket = Ticket(
            id = 1L,
            createdAtEpochMs = 0L,
            draft = TicketDraft(redPicked = setOf(1, 2, 3, 4, 5, 6), bluePicked = setOf(7)),
        )
        vm.recordPurchase(ticket)
        advanceUntilIdle()
        assertEquals(1, purchases.rows.size)
        assertEquals(2L, purchases.rows.first().costYuan)

        vm.recordPurchase(ticket)
        advanceUntilIdle()
        assertEquals(2, purchases.rows.size)

        vm.undoLastPurchase(ticket)
        advanceUntilIdle()
        assertEquals(1, purchases.rows.size)
        assertTrue(vm.ui.value.actionMessage?.contains("撤销") == true)
    }

    @Test
    fun `覆盖票整批一次事务保存_失败不落半套`() = runTest {
        val batches = mutableListOf<List<TicketSaveRequest>>()
        var fail = false
        val repo = object : TicketRepository {
            override fun observeAll(): Flow<List<Ticket>> = flowOf(emptyList())
            override suspend fun all(): List<Ticket> = emptyList()
            override suspend fun save(draft: TicketDraft, label: String?): Long = error("覆盖票不应逐条 save")
            override suspend fun rename(id: Long, label: String?) = Unit
            override suspend fun delete(id: Long) = Unit
            override suspend fun saveAll(requests: List<TicketSaveRequest>): List<Long> {
                batches += requests
                if (fail) error("disk full")
                return requests.indices.map { it + 1L }
            }
        }
        val vm = TicketViewModel(repo, FakeDrawRepo(), FakePurchaseRepo(), FakeDraftStorage(), computeDispatcher = dispatcher)
        val plan = CoveragePlanner.plan(10, Random(3))
        var message: String? = null

        vm.saveCoverage(plan) { message = it }
        advanceUntilIdle()
        assertEquals("整批只调用一次 saveAll（单事务）", 1, batches.size)
        assertEquals(5, batches.single().size)
        assertEquals("覆盖 10元 · 1/5", batches.single().first().label)
        assertEquals("覆盖 10元 · 5/5", batches.single().last().label)
        assertTrue(message!!.contains("已保存 5 注覆盖票"))
        assertEquals(message, vm.ui.value.actionMessage)

        // 事务失败：不逐条写，只报告失败；重试成功才会再次整批写入
        fail = true
        vm.saveCoverage(plan) { message = it }
        advanceUntilIdle()
        assertEquals(2, batches.size)
        assertTrue(message!!.contains("整批未写入"))
        assertEquals(message, vm.ui.value.actionMessage)

        fail = false
        vm.saveCoverage(plan) { message = it }
        advanceUntilIdle()
        assertEquals(3, batches.size)
        assertTrue(message!!.contains("已保存 5 注覆盖票"))
    }
}
