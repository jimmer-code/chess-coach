package app.chessy.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import android.content.Context

@Dao
interface GameDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(game: GameEntity)

    /** 最近一局未结束且未放弃的对局（"继续对局"用）。 */
    @Query("SELECT * FROM games WHERE result = 'ONGOING' AND abandoned = 0 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latestActive(): GameEntity?

    /** 开新局时把其它未结束的旧局标成放弃。 */
    @Query("UPDATE games SET abandoned = 1 WHERE result = 'ONGOING' AND abandoned = 0 AND id != :exceptId")
    suspend fun abandonOtherActive(exceptId: Long)

    @Query("SELECT * FROM games WHERE id = :id")
    suspend fun byId(id: Long): GameEntity?

    /** 最近碰过的一局的对手名字（新局取名不重名用）。 */
    @Query("SELECT oppName FROM games ORDER BY updatedAt DESC LIMIT 1")
    suspend fun lastOpponentName(): String?
}

@Dao
interface RatingDao {
    @Query("SELECT * FROM player_rating WHERE id = 1")
    suspend fun get(): RatingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: RatingEntity)
}

@Dao
interface OpeningDao {
    @Insert
    suspend fun insertAll(records: List<OpeningRecordEntity>)

    @Query("SELECT * FROM opening_records ORDER BY id")
    suspend fun all(): List<OpeningRecordEntity>

    /** 只留最近 20 条（5 局 × 4 步）。 */
    @Query("DELETE FROM opening_records WHERE id NOT IN (SELECT id FROM opening_records ORDER BY id DESC LIMIT 20)")
    suspend fun prune()
}

/** 练习模式的存档（题目分、做题记录、错题本、每日 10 题）。 */
@Dao
interface PracticeDao {
    @Query("SELECT * FROM puzzle_rating WHERE id = 1")
    suspend fun skill(): PuzzleRatingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSkill(entity: PuzzleRatingEntity)

    @Query("SELECT * FROM puzzle_attempts")
    suspend fun attempts(): List<PuzzleAttemptEntity>

    /** 只记第一次做的结果：同 id 已有时不动。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAttempt(entity: PuzzleAttemptEntity): Long

    @Query("SELECT * FROM review_items")
    suspend fun reviews(): List<ReviewItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReview(entity: ReviewItemEntity)

    @Query("DELETE FROM review_items WHERE puzzleId = :puzzleId")
    suspend fun deleteReview(puzzleId: String)

    @Query("SELECT * FROM daily_sets WHERE date = :date")
    suspend fun dailySet(date: String): DailySetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDailySet(entity: DailySetEntity)

    @Query("SELECT * FROM opening_drills")
    suspend fun openingDrills(): List<OpeningDrillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOpeningDrill(entity: OpeningDrillEntity)
}

@Database(
    entities = [
        GameEntity::class, RatingEntity::class, OpeningRecordEntity::class,
        PuzzleRatingEntity::class, PuzzleAttemptEntity::class, ReviewItemEntity::class, DailySetEntity::class,
        OpeningDrillEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class ChessyDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
    abstract fun ratingDao(): RatingDao
    abstract fun openingDao(): OpeningDao
    abstract fun practiceDao(): PracticeDao

    companion object {
        private const val NAME = "chessy.db"

        /**
         * 1 → 2：练习模式加 4 张表（puzzle_rating / puzzle_attempts / review_items / daily_sets），
         * 只加表不动旧数据（Jimmy 手机里有对局存档和等级分，不能 destructive）。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `puzzle_rating` (`id` INTEGER NOT NULL, `rating` INTEGER NOT NULL, `ratedCount` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `puzzle_attempts` (`puzzleId` TEXT NOT NULL, `phase` INTEGER NOT NULL, `themes` TEXT NOT NULL, `family` TEXT, `solved` INTEGER NOT NULL, `rated` INTEGER NOT NULL, `at` INTEGER NOT NULL, `day` TEXT NOT NULL, PRIMARY KEY(`puzzleId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `review_items` (`puzzleId` TEXT NOT NULL, `stage` INTEGER NOT NULL, `dueAt` INTEGER NOT NULL, `fen` TEXT NOT NULL, `moves` TEXT NOT NULL, `rating` INTEGER NOT NULL, `phase` INTEGER NOT NULL, `themes` TEXT NOT NULL, `opening` TEXT, PRIMARY KEY(`puzzleId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_sets` (`date` TEXT NOT NULL, `ids` TEXT NOT NULL, `doneCount` INTEGER NOT NULL, PRIMARY KEY(`date`))"
                )
            }
        }

        /** 2 → 3：开局路线训练进度，保留所有旧表和旧数据。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `opening_drills` (`routeId` TEXT NOT NULL, `stage` INTEGER NOT NULL, `dueAt` INTEGER NOT NULL, `runs` INTEGER NOT NULL, `cleanRuns` INTEGER NOT NULL, `lastAt` INTEGER NOT NULL, `mastered` INTEGER NOT NULL, PRIMARY KEY(`routeId`))"
                )
            }
        }

        @Volatile
        private var instance: ChessyDatabase? = null

        fun get(context: Context): ChessyDatabase {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext, ChessyDatabase::class.java, NAME)
                    .addMigrations(MIGRATION_1_2)
                    .addMigrations(MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
