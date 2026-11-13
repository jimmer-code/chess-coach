package app.chessy.ui.practice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.core.Color
import app.chessy.practice.OpeningDrillController
import app.chessy.practice.OpeningDrillHome
import app.chessy.practice.OpeningDrillStatus
import app.chessy.practice.OpeningRouteProgress
import app.chessy.ui.LocalAppSettings
import app.chessy.ui.LocalBoardSkin
import app.chessy.ui.board.ChessBoard
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.theme.chessyPalette

@Composable
fun OpeningRouteListScreen(
    controller: OpeningDrillController,
    onBack: () -> Unit,
    onStart: (String) -> Unit,
) {
    val home by controller.home.collectAsStateWithLifecycle()
    LaunchedEffect(controller) { controller.refreshHome() }
    val p = chessyPalette()
    Column(
        Modifier.fillMaxSize().background(p.background).windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("opening_route_list"),
    ) {
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
            Text("路线训练", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            Text(if (home.dueCount > 0) "${home.dueCount} 条到期" else "选择一个开局路线", color = p.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            home.routes.groupBy { it.line.familyZh }.forEach { (family, routes) ->
                Text(family, color = p.textTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                routes.forEach { route ->
                    OpeningRouteCard(route, onClick = { onStart(route.line.id) })
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun OpeningRouteCard(route: OpeningRouteProgress, onClick: () -> Unit) {
    val p = chessyPalette()
    val status = when {
        route.mastered -> "已掌握"
        route.runs == 0 -> "没练过"
        route.dueAt <= System.currentTimeMillis() -> "到期"
        else -> "${((route.dueAt - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(1)} 天后"
    }
    Surface(
        color = p.raised,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, p.hairline, RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(route.line.nameZh, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text("${route.line.eco} · ${if (route.line.side == Color.WHITE) "执白" else "执黑"}", color = p.textTertiary, fontSize = 11.sp)
            }
            Text(status, color = if (status == "到期") p.accent else p.textSecondary, fontSize = 11.sp)
        }
    }
}

@Composable
fun OpeningDrillScreen(
    controller: OpeningDrillController,
    routeId: String,
    onBack: () -> Unit,
    onList: () -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    LaunchedEffect(controller, routeId) { controller.start(routeId) }
    val p = chessyPalette()
    BoxWithConstraints(Modifier.fillMaxSize().background(p.background).windowInsetsPadding(WindowInsets.safeDrawing).testTag("opening_drill")) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    OpeningDrillHeader(state, onBack)
                    ChessBoard(
                        fen = state.fen,
                        modifier = Modifier.weight(1f).fillMaxWidth().testTag("opening_board"),
                        skin = LocalBoardSkin.current,
                        flipped = state.flipped,
                        lastMove = state.lastMove,
                        legalMoves = state.legalMoves,
                        overlay = state.overlay,
                        showCoordinates = LocalAppSettings.current.showCoordinates,
                        onMove = controller::play,
                    )
                }
                Column(Modifier.width(340.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    Text(state.openingName, color = p.textSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(14.dp))
                    state.bubble?.let { Text(it.text, color = p.textSecondary, fontSize = 13.sp) }
                    Spacer(Modifier.height(20.dp))
                    OpeningDrillActions(state, controller, onList)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                OpeningDrillHeader(state, onBack)
                Text(state.openingName, Modifier.fillMaxWidth().padding(horizontal = 18.dp), color = p.textSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                ChessBoard(
                    fen = state.fen,
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("opening_board"),
                    skin = LocalBoardSkin.current,
                    flipped = state.flipped,
                    lastMove = state.lastMove,
                    legalMoves = state.legalMoves,
                    overlay = state.overlay,
                    showCoordinates = LocalAppSettings.current.showCoordinates,
                    onMove = controller::play,
                )
                Spacer(Modifier.height(8.dp))
                state.bubble?.let { Text(it.text, Modifier.fillMaxWidth().padding(horizontal = 18.dp), color = p.textSecondary, fontSize = 13.sp) }
                OpeningDrillActions(state, controller, onList)
            }
        }
    }
}

@Composable
private fun OpeningDrillHeader(state: app.chessy.practice.OpeningDrillUiState, onBack: () -> Unit) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
        Column(Modifier.weight(1f)) {
            Text("${state.routeName} · ${if (state.side == Color.WHITE) "你执白" else "你执黑"}", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("第 ${state.step} 步", color = p.textTertiary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun OpeningDrillActions(
    state: app.chessy.practice.OpeningDrillUiState,
    controller: OpeningDrillController,
    onList: () -> Unit,
) {
    val p = chessyPalette()
    when (state.status) {
        OpeningDrillStatus.YOUR_TURN -> Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(onClick = controller::hint, shape = RoundedCornerShape(12.dp), color = p.raised, modifier = Modifier.weight(1f)) { Text("提示", Modifier.padding(13.dp), color = p.textPrimary) }
            Surface(onClick = controller::showCommonMove, shape = RoundedCornerShape(12.dp), color = p.accent, modifier = Modifier.weight(1f)) { Text("看着法", Modifier.padding(13.dp), color = p.onAccent) }
        }
        OpeningDrillStatus.WRONG, OpeningDrillStatus.SOFT_MISS -> DrillButton("再走一次", controller::retry)
        OpeningDrillStatus.FINISHED -> Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("错了 ${state.result?.wrongMoves ?: 0} 步", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            state.cardSummary?.let { Text(it, Modifier.padding(top = 8.dp), color = p.textSecondary, fontSize = 12.sp) }
            state.cardIdeas.take(3).forEach { Text("· $it", Modifier.fillMaxWidth().padding(top = 4.dp), color = p.textTertiary, fontSize = 11.sp) }
            if (state.cardTraps.isNotEmpty()) {
                Text("常见陷阱", Modifier.fillMaxWidth().padding(top = 8.dp), color = p.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                state.cardTraps.take(3).forEach { Text("· $it", Modifier.fillMaxWidth().padding(top = 3.dp), color = p.textTertiary, fontSize = 11.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DrillButton("再练一次", controller::replay, compact = true)
                DrillButton("返回列表", onList, compact = true)
            }
        }
        else -> Unit
    }
}

@Composable
private fun DrillButton(text: String, onClick: () -> Unit, compact: Boolean = false) {
    val p = chessyPalette()
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = p.accent, modifier = Modifier.padding(horizontal = if (compact) 0.dp else 14.dp).fillMaxWidth().testTag("opening_action")) {
        Text(text, Modifier.padding(13.dp), color = p.onAccent, fontSize = 13.sp)
    }
}
