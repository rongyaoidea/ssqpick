package com.ssqpick.feature.check

import com.ssqpick.model.Draw
import com.ssqpick.model.Purchase
import com.ssqpick.model.Ticket
import com.ssqpick.model.TicketDraft
import com.ssqpick.store.DrawRepository
import com.ssqpick.store.PurchaseRepository
import com.ssqpick.store.SyncResult
import com.ssqpick.store.TicketRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone
import kotlin.time.Instant

/**
 * 对奖页的期号跟随逻辑：
 * - 没核对过时，目标跟着最新开奖走；
 * - 手动核对旧的一期后，新开奖到来不能把目标卡悄悄换成最新一期；
 * - 正在看当时的最新一期时，新开奖到来要连目标带结果一起重算到新一期。
 *
 * 绑定口径按本地时区 21:15 截止，这里固定 UTC（与 TicketBindingTest 一致）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CheckViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private var originalTz: TimeZone? = null

    @Before
    fun setup() {
        originalTz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        originalTz?.let { TimeZone.setDefault(it) }
    }

    private class FakeDraws : DrawRepository {
        val state = MutableStateFlow<List<Draw>>(emptyList())
        override fun observeAll(): Flow<List<Draw>> = state.map { list -> list.sortedByDescending { it.date } }
        override fun observeNewest(): Flow<Draw?> = state.map { list -> list.maxByOrNull { it.date } }
        override suspend fun all(): List<Draw> = state.value.sortedBy { it.date }
        override suspend fun count(): Long = state.value.size.toLong()
        override suspend fun insertAll(draws: List<Draw>) {
            state.value += draws
        }
        override suspend fun syncFromOfficial(): SyncResult = SyncResult.AlreadyUpToDate
    }

    private class FakeTickets(initial: List<Ticket> = emptyList()) : TicketRepository {
        val state = MutableStateFlow(initial)
        override fun observeAll(): Flow<List<Ticket>> = state
        override suspend fun all(): List<Ticket> = state.value
        override suspend fun save(draft: TicketDraft, label: String?): Long = error("本测试不保存新票")
        override suspend fun rename(id: Long, label: String?) = Unit
        override suspend fun delete(id: Long) = Unit
    }

    private class FakePurchases : PurchaseRepository {
        override fun observeAll(): Flow<List<Purchase>> = MutableStateFlow(emptyList())
        override suspend fun unsettled(): List<Purchase> = emptyList()
        override suspend fun record(ticketId: Long, costYuan: Long) = Unit
        override suspend fun settle(ids: List<Long>) = Unit
        override suspend fun delete(id: Long) = Unit
    }

    // 2026-01-01 周四、01-04 周日、01-06 周二：都是开奖日
    private val d1 = Draw("2026001", LocalDate.parse("2026-01-01"), listOf(1, 2, 3, 4, 5, 6), 7)
    private val d2 = Draw("2026002", LocalDate.parse("2026-01-04"), listOf(1, 2, 3, 10, 11, 12), 7)
    private val d3 = Draw("2026003", LocalDate.parse("2026-01-06"), listOf(1, 2, 3, 4, 5, 6), 7)

    private fun ticket(id: Long, createdIso: String, reds: Set<Int> = setOf(1, 2, 3, 4, 5, 6)) = Ticket(
        id = id,
        createdAtEpochMs = Instant.parse(createdIso).toEpochMilliseconds(),
        draft = TicketDraft(redPicked = reds, bluePicked = setOf(7)),
    )

    @Test
    fun `未核对时目标跟随最新开奖`() = runTest {
        val draws = FakeDraws().apply { state.value = listOf(d3, d1) }
        val vm = CheckViewModel(FakeTickets(), draws)
        advanceUntilIdle()
        assertEquals("2026003", vm.ui.value.target?.code)
        assertNull(vm.ui.value.selectedCode)
        assertEquals(2, vm.ui.value.availableDraws.size)
    }

    @Test
    fun `核对旧期后新开奖到来不打断当前核对`() = runTest {
        val draws = FakeDraws().apply { state.value = listOf(d2, d1) }
        // 2026-01-01 10:00 UTC 保存 → 绑 2026001（6+1 一等奖）
        val tickets = FakeTickets(listOf(ticket(1, "2026-01-01T10:00:00Z")))
        val vm = CheckViewModel(tickets, draws)
        advanceUntilIdle()
        assertEquals("2026002", vm.ui.value.target?.code)

        vm.checkAgainst("2026001")
        advanceUntilIdle()
        assertEquals("2026001", vm.ui.value.selectedCode)
        assertEquals("2026001", vm.ui.value.target?.code)
        assertEquals(1, vm.ui.value.results.size)
        assertEquals("2026001", vm.ui.value.results.single().drawCode)

        // 新一期开奖进来：目标卡与结果必须仍停在用户选的那期，只更新可选列表
        draws.state.value = listOf(d3, d2, d1)
        advanceUntilIdle()
        assertEquals("2026001", vm.ui.value.target?.code)
        assertEquals("2026001", vm.ui.value.selectedCode)
        assertEquals(1, vm.ui.value.results.size)
        assertEquals("2026001", vm.ui.value.results.single().drawCode)
        assertEquals(3, vm.ui.value.availableDraws.size)
    }

    @Test
    fun `看最新一期时新开奖到来会重新核对到新一期`() = runTest {
        val draws = FakeDraws().apply { state.value = listOf(d2, d1) }
        val tickets = FakeTickets(
            listOf(
                ticket(1, "2026-01-01T10:00:00Z"), // 绑 2026001
                ticket(3, "2026-01-02T10:00:00Z"), // 绑 2026002
                ticket(2, "2026-01-04T22:00:00Z"), // 过了 21:15 → 绑 2026003
            ),
        )
        val vm = CheckViewModel(tickets, draws)
        advanceUntilIdle()
        assertEquals("2026002", vm.ui.value.target?.code)

        vm.checkAgainst(null) // 核对当时的最新一期 2026002
        advanceUntilIdle()
        assertEquals("2026002", vm.ui.value.selectedCode)
        assertEquals(1, vm.ui.value.results.size)
        assertEquals("2026002", vm.ui.value.results.single().drawCode)

        draws.state.value = listOf(d3, d2, d1)
        advanceUntilIdle()
        // 目标、选中期号、结果一起切到新一期 2026003（#2 的 6+1 中一等奖）
        assertEquals("2026003", vm.ui.value.target?.code)
        assertEquals("2026003", vm.ui.value.selectedCode)
        assertEquals(1, vm.ui.value.results.size)
        assertEquals("2026003", vm.ui.value.results.single().drawCode)
        assertEquals(2L, vm.ui.value.results.single().ticketId)
        assertTrue(vm.ui.value.results.single().hasWon)
    }
}
