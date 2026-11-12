package app.chessy.ui.openings

import app.chessy.core.Position
import app.chessy.openings.OpeningBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** 界面要显示的开局信息。ply = 从起始局面起的半回合数。 */
data class OpeningUi(
    val nameZh: String,
    val nameEn: String,
    val eco: String,
    val ply: Int,
)

/**
 * 开局识别：开局库在后台线程加载（不阻塞首帧），每来一个新局面就在同一线程重算。
 * 只保留最深的命中；离开开局库后 identify 会退回上一个命中，所以名字会保留。
 */
class OpeningTracker {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val input = MutableStateFlow<List<String>>(emptyList())
    private val keyCache = HashMap<String, String>()
    private val _opening = MutableStateFlow<OpeningUi?>(null)

    val opening: StateFlow<OpeningUi?> = _opening

    init {
        scope.launch {
            input.collectLatest { fens ->
                if (fens.isEmpty()) return@collectLatest
                val keys = fens.map { fen -> keyCache.getOrPut(fen) { Position.fromFen(fen).positionKey() } }
                OpeningBook.load()
                val hit = OpeningBook.identify(keys)
                _opening.value = hit?.let { (info, ply) ->
                    OpeningUi(info.nameZh, info.nameEn, info.eco, ply)
                }
            }
        }
    }

    /** fens：起始局面 + 每一步之后的 FEN。 */
    fun update(fens: List<String>) {
        input.value = fens
    }

    fun close() {
        scope.cancel()
    }
}
