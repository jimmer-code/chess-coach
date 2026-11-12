package app.chessy.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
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

@Database(
    entities = [GameEntity::class, RatingEntity::class, OpeningRecordEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class ChessyDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
    abstract fun ratingDao(): RatingDao
    abstract fun openingDao(): OpeningDao

    companion object {
        private const val NAME = "chessy.db"

        @Volatile
        private var instance: ChessyDatabase? = null

        fun get(context: Context): ChessyDatabase {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext, ChessyDatabase::class.java, NAME)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
