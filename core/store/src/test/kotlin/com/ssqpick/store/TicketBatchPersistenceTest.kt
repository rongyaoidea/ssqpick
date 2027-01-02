package com.ssqpick.store

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ssqpick.model.Ticket
import com.ssqpick.model.TicketDraft
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * 批量写入的事务性：覆盖票保存、逐注保存、备份恢复都依赖 saveAll / importAll / PurchaseRepository.importAll。
 * 约定是"要么整批落库、要么一条不写"；失败后重试不会留下半套数据。
 */
class TicketBatchPersistenceTest {

    private class Fixture {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db: SsqDatabase

        init {
            SsqDatabase.Schema.create(driver)
            db = SsqDatabase(driver)
        }

        val tickets = TicketRepositoryImpl(db.ticketQueries, db.purchaseQueries)
        val purchases = PurchaseRepositoryImpl(db.purchaseQueries)
    }

    private fun draft(redBase: Int) = TicketDraft(
        redPicked = (redBase until redBase + 6).toSet(),
        bluePicked = setOf(1),
    )

    @Test
    fun `saveAll 按顺序返回自增 id 并保留备注`() = runBlocking {
        val f = Fixture()
        val ids = f.tickets.saveAll(
            listOf(
                TicketSaveRequest(draft(1), "覆盖 10元 · 1/3"),
                TicketSaveRequest(draft(7), "覆盖 10元 · 2/3"),
                TicketSaveRequest(draft(13), "覆盖 10元 · 3/3"),
            ),
        )
        assertEquals(listOf(1L, 2L, 3L), ids)
        val rows = f.tickets.all().sortedBy { it.id }
        assertEquals(3, rows.size)
        assertEquals(listOf("覆盖 10元 · 1/3", "覆盖 10元 · 2/3", "覆盖 10元 · 3/3"), rows.map { it.label })
        assertEquals(draft(1), rows[0].draft)
        assertEquals(draft(13), rows[2].draft)
    }

    @Test
    fun `saveAll 中途失败整批回滚`() = runBlocking {
        val f = Fixture()
        // 用触发器模拟第二条写入失败（例如磁盘满、约束冲突）
        f.driver.execute(
            null,
            """
            CREATE TRIGGER fail_second BEFORE INSERT ON ticket
            WHEN NEW.label = 'BOOM'
            BEGIN SELECT RAISE(ABORT, 'boom'); END;
            """.trimIndent(),
            0,
        )
        try {
            f.tickets.saveAll(
                listOf(
                    TicketSaveRequest(draft(1), "ok-1"),
                    TicketSaveRequest(draft(7), "BOOM"),
                    TicketSaveRequest(draft(13), "ok-3"),
                ),
            )
            fail("第二条应当触发失败")
        } catch (_: Exception) {
            // 期望：SQLite 触发器中止，事务整体回滚
        }
        assertEquals("失败的批次不应留下任何一票", 0, f.tickets.all().size)

        // 回滚后重试正常批次：能全部写入
        val ids = f.tickets.saveAll(listOf(TicketSaveRequest(draft(1), "retry-1"), TicketSaveRequest(draft(7), "retry-2")))
        assertEquals(2, ids.size)
        assertEquals(2, f.tickets.all().size)
    }

    @Test
    fun `importAll 保留创建时间与顺序`() = runBlocking {
        val f = Fixture()
        val ids = f.tickets.importAll(
            listOf(
                Ticket(createdAtEpochMs = 1_700_000_000_000L, label = "A", draft = draft(1)),
                Ticket(createdAtEpochMs = 1_690_000_000_000L, label = null, draft = draft(7)),
            ),
        )
        assertEquals(2, ids.size)
        assertEquals(ids, ids.distinct())
        val byId = f.tickets.all().associateBy { it.id }
        assertEquals(1_700_000_000_000L, byId.getValue(ids[0]).createdAtEpochMs)
        assertEquals("A", byId.getValue(ids[0]).label)
        assertEquals(1_690_000_000_000L, byId.getValue(ids[1]).createdAtEpochMs)
        assertEquals(null, byId.getValue(ids[1]).label)
    }

    @Test
    fun `购买批量导入中途失败整批回滚`() = runBlocking {
        val f = Fixture()
        val ticketId = f.tickets.saveAll(listOf(TicketSaveRequest(draft(1), "cover"))).single()
        f.driver.execute(
            null,
            """
            CREATE TRIGGER fail_purchase BEFORE INSERT ON purchase
            WHEN NEW.cost_yuan = 999
            BEGIN SELECT RAISE(ABORT, 'boom'); END;
            """.trimIndent(),
            0,
        )
        try {
            f.purchases.importAll(
                listOf(
                    PurchaseImport(ticketId, purchasedAtEpochMs = 1_700_000_100_000L, costYuan = 10, settled = false),
                    PurchaseImport(ticketId, purchasedAtEpochMs = 1_700_000_200_000L, costYuan = 999, settled = true),
                ),
            )
            fail("第二条应当触发失败")
        } catch (_: Exception) {
            // 期望整批回滚
        }
        assertEquals(0, f.purchases.all().size)

        f.purchases.importAll(
            listOf(
                PurchaseImport(ticketId, purchasedAtEpochMs = 1_700_000_100_000L, costYuan = 10, settled = false),
                PurchaseImport(ticketId, purchasedAtEpochMs = 1_700_000_200_000L, costYuan = 20, settled = true),
            ),
        )
        val rows = f.purchases.all().sortedBy { it.purchasedAtEpochMs }
        assertEquals(2, rows.size)
        assertEquals(ticketId, rows[0].ticketId)
        assertEquals(false, rows[0].settled)
        assertEquals(true, rows[1].settled)
        assertEquals(20L, rows[1].costYuan)
    }
}
