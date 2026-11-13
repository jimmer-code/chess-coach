package app.chessy.practice

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import app.chessy.puzzles.Puzzle
import app.chessy.puzzles.PuzzlePhase
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * assets 里的只读谜题库（tools/puzzles/README.md 的表结构）。
 *
 * 第一次用时把 `assets/puzzles/puzzles.db` 复制到 `filesDir/puzzles/` 再
 * `SQLiteDatabase.openDatabase(..., OPEN_READONLY)` 打开（SQLite 不能直接读 assets）。
 * 复制出的文件名带 `meta.count` 和 `meta.built_at`（`puzzles-<count>-<builtAt>.db`）；
 * 指纹（APK 的 lastUpdateTime）变过 = 换了题库，重新复制并删掉旧文件。
 * 复制和查询都在 [io] 线程。
 */
class SqlitePuzzleBank(
    context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : PuzzleBank {

    private val appContext = context.applicationContext
    private val dir get() = File(appContext.filesDir, "puzzles")

    @Volatile private var db: SQLiteDatabase? = null

    /** 第一次复制题库耗时（毫秒，验收报告素材）；非首次为 0，-1 表示还没打开过。 */
    @Volatile var lastCopyMs: Long = -1
        private set

    override suspend fun count(filter: PickFilter): Int = query { d ->
        d.rawQuery("SELECT COUNT(*) FROM puzzles WHERE ${whereSql(filter)}", whereArgs(filter).toTypedArray()).use { c ->
            c.moveToFirst()
            c.getLong(0).toInt()
        }
    }

    override suspend fun topOpeningFamilies(limit: Int): List<Pair<String, Int>> = query { d ->
        val out = ArrayList<Pair<String, Int>>()
        d.rawQuery(
            "SELECT family, COUNT(*) FROM puzzles WHERE phase = 0 GROUP BY family ORDER BY COUNT(*) DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0) to c.getInt(1)
        }
        out
    }

    override suspend fun pick(
        filter: PickFilter,
        ratingLo: Int,
        ratingHi: Int,
        excludeIds: Set<String>,
    ): Puzzle? = query { d ->
        val args = (listOf(ratingLo.toString(), ratingHi.toString()) + whereArgs(filter)).toTypedArray()
        val where = "rating BETWEEN ? AND ? AND ${whereSql(filter)}"
        // 随机抽一小把先挑；做过的题太多把小把占满了就全量扫一遍兜底
        var id = firstFreeId(d, "SELECT id FROM puzzles WHERE $where ORDER BY RANDOM() LIMIT 200", args, excludeIds)
        if (id == null && excludeIds.isNotEmpty()) {
            id = firstFreeId(d, "SELECT id FROM puzzles WHERE $where", args, excludeIds)
        }
        id?.let { puzzleById(d, it) }
    }

    private fun firstFreeId(d: SQLiteDatabase, sql: String, args: Array<String>, excludeIds: Set<String>): String? {
        d.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                if (id !in excludeIds) return id
            }
        }
        return null
    }

    private fun puzzleById(d: SQLiteDatabase, id: String): Puzzle? =
        d.rawQuery("SELECT $COLS FROM puzzles WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.toPuzzle() else null
        }

    override suspend fun byId(id: String): Puzzle? = query { d -> puzzleById(d, id) }

    override suspend fun candidateIds(phase: PuzzlePhase, ratingLo: Int, ratingHi: Int): List<String> = query { d ->
        val out = ArrayList<String>()
        d.rawQuery(
            "SELECT id FROM puzzles WHERE phase = ? AND rating BETWEEN ? AND ? ORDER BY id",
            arrayOf(phase.ordinal.toString(), ratingLo.toString(), ratingHi.toString()),
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        out
    }

    // ---------- 内部 ----------

    private suspend fun <T> query(block: (SQLiteDatabase) -> T): T = withContext(io) {
        block(database())
    }

    /** 选题条件 SQL（rating 在外层加）。 */
    private fun whereSql(filter: PickFilter): String = when {
        filter.family != null -> "family = ? AND phase = 0"
        filter.themes.isNotEmpty() ->
            "phase = ? AND id IN (SELECT id FROM puzzle_themes WHERE theme IN (${filter.themes.joinToString(",") { "?" }}))"
        else -> "phase = ?"
    }

    private fun whereArgs(filter: PickFilter): List<String> = when {
        filter.family != null -> listOf(filter.family)
        filter.themes.isNotEmpty() -> listOf(filter.phase.ordinal.toString()) + filter.themes
        else -> listOf(filter.phase.ordinal.toString())
    }

    private fun android.database.Cursor.toPuzzle() = Puzzle(
        id = getString(0),
        fen = getString(1),
        moves = getString(2).split(' ').filter { it.isNotEmpty() },
        rating = getInt(3),
        phase = PuzzlePhase.entries[getInt(4)],
        themes = getString(5).split(' ').filter { it.isNotEmpty() }.toSet(),
        openingTags = getString(6)?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList(),
    )

    private fun database(): SQLiteDatabase = db ?: openPrepared().also { db = it }

    /** 题库文件的指纹：APK 装/升一次变一次；题库只随新 APK 换。 */
    private fun fingerprint(): String {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        return info.lastUpdateTime.toString()
    }

    /**
     * 找到或复制题库文件：先看 prepared.txt 指纹，没变直接用；
     * 变了就把 assets 复制到临时文件、读 meta 命名正式文件、清掉旧题库。
     */
    private fun openPrepared(): SQLiteDatabase {
        dir.mkdirs()
        val marker = File(dir, "prepared.txt")
        val key = fingerprint()
        runCatching { marker.readText() }.getOrNull()?.let { text ->
            val parts = text.trim().split('|')
            if (parts.size >= 2 && parts[0] == key) {
                val f = File(dir, parts[1])
                if (f.isFile) return SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
            }
        }

        val tmp = File(dir, "puzzles-copy.db")
        val t0 = SystemClock.elapsedRealtime()
        appContext.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        lastCopyMs = SystemClock.elapsedRealtime() - t0
        val tmpDb = SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READONLY)
        val meta = readMeta(tmpDb)
        tmpDb.close()
        val count = meta["count"]?.takeIf { it.isNotEmpty() } ?: "0"
        val built = meta["built_at"]?.replace(Regex("[^0-9A-Za-z]"), "")?.take(16) ?: "unknown"
        val target = File(dir, "puzzles-$count-$built.db")
        // 旧题库文件删掉（换题库自动换新文件、删旧文件）
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("puzzles-") && f.name != target.name && f != tmp) f.delete()
        }
        if (target.exists()) {
            tmp.delete()
        } else {
            check(tmp.renameTo(target)) { "题库文件改名失败：${tmp.path} → ${target.path}" }
        }
        marker.writeText("$key|${target.name}|$count|$built")
        return SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY)
    }

    private fun readMeta(d: SQLiteDatabase): Map<String, String> {
        val out = HashMap<String, String>()
        d.rawQuery("SELECT key, value FROM meta", emptyArray()).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    companion object {
        private const val ASSET = "puzzles/puzzles.db"
        private const val COLS = "id, fen, moves, rating, phase, themes, opening, family"
    }
}
