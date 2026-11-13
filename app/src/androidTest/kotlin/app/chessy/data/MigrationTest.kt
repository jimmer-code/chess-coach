package app.chessy.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 1 → 2 迁移测试：手工建一个 v1 库（schema/1.json 的 DDL）写入旧数据，
 * 再经 Room + MIGRATION_1_2 打开，验证对局、等级分、开局记录都还在，新表能用。
 * 不用 room-testing 的 MigrationTestHelper（不加新依赖），原理相同。
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @Test(timeout = 60_000)
    fun migrate1to2KeepsOldData(): Unit = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration_test.db"
        ctx.getDatabasePath(name).delete()
        ctx.getDatabasePath("$name-journal").delete()

        // ---- 1. 手工建 v1 库（schema/1.json 的三张表），写旧数据 ----
        val raw = SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name), null)
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `games` (`id` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `opponentElo` INTEGER NOT NULL, `adaptive` INTEGER NOT NULL, `sideChoice` TEXT NOT NULL, `assist` TEXT NOT NULL, `personality` TEXT NOT NULL, `oppName` TEXT NOT NULL, `oppEloShown` INTEGER NOT NULL, `oppSubtitle` TEXT NOT NULL, `oppAvatar` TEXT, `humanColor` TEXT NOT NULL, `movesJson` TEXT NOT NULL, `result` TEXT NOT NULL, `endReason` TEXT NOT NULL, `rated` INTEGER NOT NULL, `ratingDelta` INTEGER NOT NULL, `ratingBefore` INTEGER NOT NULL, `undoCount` INTEGER NOT NULL, `lastDrawOfferPly` INTEGER NOT NULL, `abandoned` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        raw.execSQL(
            "INSERT INTO games VALUES (7, 1000, 2000, 1200, 0, 'WHITE', 'FULL', 'SOLID', '老周', 1200, '1200 分 · 初级', NULL, 'WHITE', '[]', 'ONGOING', 'NONE', 0, 0, -1, 1, -1, 0)"
        )
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `player_rating` (`id` INTEGER NOT NULL, `rating` INTEGER NOT NULL, `games` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        raw.execSQL("INSERT INTO player_rating VALUES (1, 1500, 30)")
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `opening_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `positionKey` TEXT NOT NULL, `uci` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        raw.execSQL("INSERT INTO opening_records (positionKey, uci, createdAt) VALUES ('pos1', 'e2e4', 3000)")
        raw.execSQL("PRAGMA user_version = 1")
        raw.close()

        // ---- 2. Room 按 v2 打开 → 跑 MIGRATION_1_2 ----
        val db = Room.databaseBuilder(ctx, ChessyDatabase::class.java, name)
            .addMigrations(ChessyDatabase.MIGRATION_1_2)
            .addMigrations(ChessyDatabase.MIGRATION_2_3)
            .build()

        // 旧数据都在
        val g = db.gameDao().byId(7)
        assertNotNull(g)
        assertEquals("老周", g.oppName)
        assertEquals(1200, g.opponentElo)
        assertEquals(1, g.undoCount)
        val r = db.ratingDao().get()
        assertNotNull(r)
        assertEquals(1500, r.rating)
        assertEquals(30, r.games)
        assertEquals(1, db.openingDao().all().size)

        // 新表建好且为空
        assertTrue(db.practiceDao().attempts().isEmpty())
        assertTrue(db.practiceDao().reviews().isEmpty())
        assertNull(db.practiceDao().skill())
        assertNull(db.practiceDao().dailySet("2026-11-14"))

        // 首次读题目分按对局分初始化（1500），不是默认 800
        val store = RoomPracticeStore(db)
        val s = store.skill()
        assertEquals(1500, s.rating)
        assertEquals(0, s.ratedCount)
        assertEquals(1500, db.practiceDao().skill()!!.rating)

        db.close()

        // ---- 3. 从真实 v2 库升级到 v3，旧数据和新表都保留 ----
        val db3 = Room.databaseBuilder(ctx, ChessyDatabase::class.java, name)
            .addMigrations(ChessyDatabase.MIGRATION_2_3)
            .build()
        assertNotNull(db3.gameDao().byId(7))
        assertEquals(1500, db3.ratingDao().get()!!.rating)
        assertTrue(db3.practiceDao().openingDrills().isEmpty())
        db3.close()
        ctx.getDatabasePath(name).delete()
    }
}
