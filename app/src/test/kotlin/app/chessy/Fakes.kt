package app.chessy

import app.chessy.data.GameStore
import app.chessy.data.StoredGame
import app.chessy.engine.EngineHost
import app.chessy.game.PlayerRating
import app.chessy.maia.MaiaMove
import app.chessy.maia.MaiaResult

/** 内存 GameStore：行为和 RoomGameStore 一致，供 JVM 单测用。 */
class InMemoryGameStore : GameStore {
    var ratingRow = PlayerRating()
    val games = LinkedHashMap<Long, StoredGame>()
    val openings = ArrayList<Pair<String, String>>()
    var savedCount = 0

    override suspend fun rating(): PlayerRating = ratingRow

    override suspend fun applyGameResult(delta: Int): PlayerRating {
        ratingRow = PlayerRating(maxOf(400, ratingRow.rating + delta), ratingRow.games + 1)
        return ratingRow
    }

    override suspend fun revertGameResult(ratingBefore: Int): PlayerRating {
        ratingRow = PlayerRating(ratingBefore, maxOf(0, ratingRow.games - 1))
        return ratingRow
    }

    override suspend fun saveGame(game: StoredGame) {
        savedCount++
        games[game.id] = game
    }

    override suspend fun latestActiveGame(): StoredGame? =
        games.values.filter { it.result == app.chessy.core.GameResult.ONGOING && !it.abandoned }
            .maxByOrNull { it.updatedAt }

    override suspend fun lastOpponentName(): String? =
        games.values.maxByOrNull { it.updatedAt }?.opponent?.name

    override suspend fun abandonOtherActiveGames(exceptId: Long) {
        games.replaceAll { _, g ->
            if (g.result == app.chessy.core.GameResult.ONGOING && !g.abandoned && g.id != exceptId) {
                g.copy(abandoned = true)
            } else {
                g
            }
        }
    }

    override suspend fun openingRecords(): List<Pair<String, String>> = openings.toList()

    override suspend fun appendOpeningRecords(records: List<Pair<String, String>>) {
        openings += records
        while (openings.size > 20) openings.removeAt(0)
    }
}

/**
 * 假引擎：predict 按给定的"偏好表"返回结果——偏好表里第一个出现在合法着法中的
 * 着法拿概率 1.0（其余 0，抽样必然选它）；没有偏好或都不合法时取第一个合法着法。
 * 想测抽样行为时用 [withResult] 换成固定分布。
 */
class FakeEngineHost(
    private val preferred: List<String> = emptyList(),
    var wdl: Triple<Float, Float, Float> = Triple(0.3f, 0.4f, 0.3f),
    var ready: Boolean = true,
) : EngineHost {
    var preloadCount = 0
        private set
    var predictCount = 0
        private set
    var backgrounds = 0
        private set
    var foregrounds = 0
        private set
    /** 非空时优先用它当 predict 结果（不动态适配合法着法，测试自己保证合法）。 */
    var fixedResult: MaiaResult? = null
    /** predict 抛错（测错误路径）。 */
    var failPredict: Throwable? = null

    override val isReady: Boolean get() = ready

    override fun preload() {
        preloadCount++
    }

    override suspend fun awaitReady(): Boolean = ready

    override fun onAppBackground() {
        backgrounds++
    }

    override fun onAppForeground() {
        foregrounds++
    }

    override suspend fun predict(
        history: List<String>,
        legalMoves: List<String>,
        selfElo: Int,
        oppoElo: Int,
    ): MaiaResult {
        predictCount++
        failPredict?.let { throw it }
        fixedResult?.let { return it }
        val pick = preferred.firstOrNull { it in legalMoves } ?: legalMoves.first()
        return MaiaResult(
            moves = legalMoves.map { MaiaMove(it, if (it == pick) 1f else 0f) },
            win = wdl.first, draw = wdl.second, loss = wdl.third,
        )
    }
}
