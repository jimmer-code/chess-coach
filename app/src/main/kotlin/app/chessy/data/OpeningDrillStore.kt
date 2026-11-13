package app.chessy.data

/** 纯 Kotlin 可替换的开局路线存档接口。 */
data class OpeningDrillProgress(
    val routeId: String,
    val stage: Int,
    val dueAt: Long,
    val runs: Int,
    val cleanRuns: Int,
    val lastAt: Long,
    val mastered: Boolean,
)

interface OpeningDrillStore {
    suspend fun allOpeningDrills(): List<OpeningDrillProgress>
    suspend fun saveOpeningDrill(progress: OpeningDrillProgress)
}

class RoomOpeningDrillStore(private val db: ChessyDatabase) : OpeningDrillStore {
    override suspend fun allOpeningDrills(): List<OpeningDrillProgress> =
        db.practiceDao().openingDrills().map {
            OpeningDrillProgress(it.routeId, it.stage, it.dueAt, it.runs, it.cleanRuns, it.lastAt, it.mastered)
        }

    override suspend fun saveOpeningDrill(progress: OpeningDrillProgress) {
        db.practiceDao().upsertOpeningDrill(
            OpeningDrillEntity(
                routeId = progress.routeId,
                stage = progress.stage,
                dueAt = progress.dueAt,
                runs = progress.runs,
                cleanRuns = progress.cleanRuns,
                lastAt = progress.lastAt,
                mastered = progress.mastered,
            )
        )
    }
}
