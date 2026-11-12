package app.chessy.engine

/**
 * 电脑性格（PLAN 3.2 / ⑦）。
 *
 * Jimmy 2026-11-12：「不要让我知道对方的性格」——只对局逻辑内部使用，
 * 每局 [app.chessy.game.RealGameController.newGame] 随机定（三种各 1/3），
 * 存进对局记录、恢复存档时沿用。**绝不**出现在 GameUiState / OpponentProfile /
 * GameEvent / PGN / 错误文案 / logcat 里（约定里也没有这个类型，界面拿不到）。
 */
enum class Personality { BALANCED, AGGRESSIVE, SOLID }
