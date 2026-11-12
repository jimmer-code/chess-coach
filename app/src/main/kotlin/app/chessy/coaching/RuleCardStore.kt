package app.chessy.coaching

import android.content.Context
import app.chessy.game.RuleKind

/**
 * 规则卡已弹记录：一生每种（易位 / 吃过路兵 / 升变）只弹一次。
 * 单测用内存实现；生产用 SharedPreferences（单独一个文件，不动 chessy_settings）。
 */
interface RuleCardStore {
    fun seen(kind: RuleKind): Boolean
    fun markSeen(kind: RuleKind)
}

class PrefsRuleCardStore(context: Context) : RuleCardStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun seen(kind: RuleKind): Boolean = prefs.getBoolean(key(kind), false)

    override fun markSeen(kind: RuleKind) {
        prefs.edit().putBoolean(key(kind), true).apply()
    }

    private fun key(kind: RuleKind) = "seen_${kind.name.lowercase()}"

    private companion object {
        const val FILE_NAME = "chessy_rule_cards"
    }
}
