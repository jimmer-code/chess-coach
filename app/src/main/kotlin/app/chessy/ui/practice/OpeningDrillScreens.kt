package app.chessy.ui.practice

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.game.CoachBubble
import app.chessy.game.CoachUiState
import app.chessy.openings.OpeningCatalog
import app.chessy.openings.OpeningLine
import app.chessy.practice.OpeningDrillController
import app.chessy.practice.OpeningDrillEvent
import app.chessy.practice.OpeningDrillStatus
import app.chessy.practice.OpeningDrillUiState
import app.chessy.practice.OpeningRouteProgress
import app.chessy.ui.LocalAppSettings
import app.chessy.ui.LocalBoardSkin
import app.chessy.ui.LocalSounds
import app.chessy.ui.board.ChessBoard
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.PillButton
import app.chessy.ui.game.CoachBubbleView
import app.chessy.ui.sound.Haptics
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette
import java.util.concurrent.ConcurrentHashMap

// ───────────────────────────── 路线列表 ─────────────────────────────

private enum class SideFilter(val label: String) { ALL("全部"), WHITE("执白"), BLACK("执黑") }

/**
 * 路线列表：顶上是"到期复习"和"新手先练"，下面按常见程度列出各开局（OpeningCatalog），
 * 每个开局一行，变例收起来，点开才展开（原来 80 条平铺，翻不到头）。
 */
@Composable
fun OpeningRouteListScreen(
    controller: OpeningDrillController,
    onBack: () -> Unit,
    onStart: (String) -> Unit,
) {
    val home by controller.home.collectAsStateWithLifecycle()
    LaunchedEffect(controller) { controller.refreshHome() }
    val p = chessyPalette()
    var filterName by rememberSaveable { mutableStateOf(SideFilter.ALL.name) }
    val filter = SideFilter.valueOf(filterName)
    var expandedIds by rememberSaveable { mutableStateOf(listOf<String>()) }

    val now = System.currentTimeMillis()
    val routes = home.routes.filter {
        when (filter) {
            SideFilter.ALL -> true
            SideFilter.WHITE -> it.line.side == Color.WHITE
            SideFilter.BLACK -> it.line.side == Color.BLACK
        }
    }
    val due = routes.filter { it.due }.sortedBy { it.dueAt }
    val picks = routes.filter { OpeningCatalog.isBeginnerPick(it.line) }.sortedBy { OpeningCatalog.beginnerRank(it.line) }
    val groups = OpeningCatalog.GROUPS.mapNotNull { g ->
        val rs = routes.filter { it.line.familyId in g.families }
        if (rs.isEmpty()) null else g to rs
    }

    Column(
        Modifier.fillMaxSize().background(p.background).windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("opening_route_list"),
    ) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
            Text("路线训练", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (!home.loading) {
                Text(
                    "已练 ${home.trainedCount} / ${home.routes.size}",
                    color = p.textTertiary,
                    style = MonoNumberStyle.copy(fontSize = 11.sp),
                )
            }
        }
        // 执白 / 执黑：只想练黑方应对的时候不用看白方的路线
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SideFilter.entries.forEach { f ->
                FilterChip(f.label, selected = f == filter, side = when (f) {
                    SideFilter.WHITE -> Color.WHITE
                    SideFilter.BLACK -> Color.BLACK
                    SideFilter.ALL -> null
                }) { filterName = f.name }
            }
        }
        if (home.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = p.accent, strokeWidth = 2.5.dp)
            }
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).testTag("opening_route_scroll"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (due.isNotEmpty()) {
                item(key = "h_due") { SectionTitle("到期复习", "${due.size} 条", accent = true) }
                items(due, key = { "due_" + it.line.id }) { r ->
                    RouteRow(r, title = r.line.nameZh, now = now, onClick = { onStart(r.line.id) })
                }
            }
            if (picks.isNotEmpty()) {
                item(key = "h_picks") { SectionTitle("新手先练", "最常见、最好上手") }
                items(picks.chunked(2), key = { "pick_" + it.first().line.id }) { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { r -> PickCard(r, now, Modifier.weight(1f)) { onStart(r.line.id) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            item(key = "h_all") { SectionTitle("全部开局", "按常见程度排") }
            items(groups, key = { "g_" + it.first.id }) { (group, rs) ->
                val expanded = group.id in expandedIds
                GroupCard(
                    group = group,
                    routes = rs,
                    expanded = expanded,
                    now = now,
                    onToggle = {
                        if (rs.size == 1) onStart(rs.single().line.id)
                        else expandedIds = if (expanded) expandedIds - group.id else expandedIds + group.id
                    },
                    onStart = onStart,
                )
            }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, side: Color?, onClick: () -> Unit) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) p.accentSoft else p.raised)
            .border(1.dp, if (selected) p.accent else p.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp)
            .testTag("filter_$label"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (side != null) {
            SideDot(side)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = if (selected) p.accent else p.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SectionTitle(title: String, note: String, accent: Boolean = false) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(15.dp).background(if (accent) p.accent else p.textTertiary, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(8.dp))
        Text(title, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Text(note, color = if (accent) p.accent else p.textTertiary, fontSize = 11.sp)
    }
}

/** 执白 = 白圆点，执黑 = 黑圆点。比"执白 / 执黑"两个字扫一眼更快。 */
@Composable
private fun SideDot(side: Color, size: Int = 11) {
    val p = chessyPalette()
    val fill = if (side == Color.WHITE) androidx.compose.ui.graphics.Color(0xFFF4F1EA) else androidx.compose.ui.graphics.Color(0xFF1E1C1A)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(fill)
            .border(1.dp, if (p.dark) p.textTertiary else p.textSecondary.copy(alpha = 0.6f), CircleShape),
    )
}

private data class RouteStatus(val text: String, val kind: Int) // 0 没练过, 1 到期, 2 排着, 3 已掌握

private fun statusOf(r: OpeningRouteProgress, now: Long): RouteStatus = when {
    r.mastered -> RouteStatus("已掌握", 3)
    r.runs == 0 -> RouteStatus("新", 0)
    r.dueAt <= now -> RouteStatus("到期", 1)
    else -> RouteStatus("${((r.dueAt - now + 86_399_999L) / 86_400_000L).coerceAtLeast(1)} 天后", 2)
}

@Composable
private fun StatusPill(status: RouteStatus) {
    val p = chessyPalette()
    val (bg, fg) = when (status.kind) {
        1 -> p.accent to p.onAccent
        3 -> p.positive.copy(alpha = 0.16f) to p.positive
        0 -> p.sunken to p.textTertiary
        else -> p.sunken to p.textSecondary
    }
    Text(
        status.text,
        Modifier.clip(RoundedCornerShape(7.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun PickCard(r: OpeningRouteProgress, now: Long, modifier: Modifier, onClick: () -> Unit) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(p.raised)
            .border(1.dp, p.hairline, shape)
            .clickable(onClick = onClick)
            .padding(12.dp)
            .testTag("pick_${r.line.nameEn}"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SideDot(r.line.side)
            Spacer(Modifier.width(6.dp))
            Text(
                if (r.line.side == Color.WHITE) "执白" else "执黑",
                color = p.textTertiary, fontSize = 11.sp,
            )
            Spacer(Modifier.weight(1f))
            StatusPill(statusOf(r, now))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            pickTitle(r.line),
            color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            sanLine(r.line),
            color = p.textTertiary,
            style = MonoNumberStyle.copy(fontSize = 11.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 推荐卡空间小：主线用开局名，变例用"意大利 · 平静着法"这种短写。 */
private fun pickTitle(line: OpeningLine): String {
    val group = OpeningCatalog.groupOf(line)?.titleZh ?: return line.nameZh
    val short = OpeningCatalog.displayName(line)
    return when {
        short == "主线" -> group
        short != line.shortZh -> short // 同组里的另一个大类（后翼弃兵拒绝），全名已经够清楚
        else -> "${group.removeSuffix("开局")} · $short"
    }
}

@Composable
private fun GroupCard(
    group: OpeningCatalog.Group,
    routes: List<OpeningRouteProgress>,
    expanded: Boolean,
    now: Long,
    onToggle: () -> Unit,
    onStart: (String) -> Unit,
) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(14.dp)
    val trained = routes.count { it.runs > 0 }
    val dueCount = routes.count { it.due }
    val sides = routes.map { it.line.side }.distinct().sortedBy { it.ordinal }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(p.raised).border(1.dp, p.hairline, shape)
            .animateContentSize()
            .testTag("group_${group.id}"),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(group.titleZh, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    sides.forEach { SideDot(it, 9); Spacer(Modifier.width(3.dp)) }
                }
                Spacer(Modifier.height(3.dp))
                Text(group.blurb, color = p.textTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            if (routes.size == 1) {
                StatusPill(statusOf(routes.single(), now))
            } else {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "${routes.size} 条",
                        color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            dueCount > 0 -> "$dueCount 条到期"
                            trained > 0 -> "练过 $trained"
                            else -> ""
                        },
                        color = if (dueCount > 0) p.accent else p.textTertiary, fontSize = 10.sp,
                    )
                }
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = p.textTertiary,
                    modifier = Modifier.padding(start = 4.dp).size(22.dp),
                )
            }
        }
        if (expanded && routes.size > 1) {
            routes.forEach { r ->
                Box(Modifier.fillMaxWidth().height(1.dp).padding(horizontal = 14.dp).background(p.hairline))
                RouteRow(r, title = OpeningCatalog.displayName(r.line), now = now, flat = true, onClick = { onStart(r.line.id) })
            }
        }
    }
}

/** 一条路线一行：执哪方、名字、着法（1.e4 e5 2.Nf3…）、状态。 */
@Composable
private fun RouteRow(r: OpeningRouteProgress, title: String, now: Long, flat: Boolean = false, onClick: () -> Unit) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(14.dp)
    val base = if (flat) Modifier.fillMaxWidth()
    else Modifier.fillMaxWidth().clip(shape).background(p.raised).border(1.dp, p.hairline, shape)
    Row(
        base.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag("route_${r.line.nameEn}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SideDot(r.line.side)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                sanLine(r.line),
                color = p.textTertiary,
                style = MonoNumberStyle.copy(fontSize = 11.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        StatusPill(statusOf(r, now))
    }
}

private val sanCache = ConcurrentHashMap<String, String>()

/** "1.e4 e5 2.Nf3 Nc6 3.Bc4"。 */
private fun sanLine(line: OpeningLine): String = sanCache.getOrPut(line.id) { formatMoves(sanOf(line.moves)) }

private fun sanOf(ucis: List<String>): List<String> {
    var pos = Position.START
    return ucis.map { uci ->
        val m = Move.parseUci(uci)
        runCatching { pos.san(m) }.getOrDefault(uci).also { pos = pos.play(m) }
    }
}

private fun formatMoves(sans: List<String>): String = buildString {
    sans.forEachIndexed { i, s ->
        if (i > 0) append(' ')
        if (i % 2 == 0) append("${i / 2 + 1}.")
        append(s)
    }
}

// ───────────────────────────── 训练页 ─────────────────────────────

@Composable
fun OpeningDrillScreen(
    controller: OpeningDrillController,
    routeId: String,
    onBack: () -> Unit,
    /** 练完点"下一条"：换到另一条路线（替换当前页，返回键仍回列表）。 */
    onOpenRoute: (String) -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val settings = LocalAppSettings.current
    val latestSettings by rememberUpdatedState(settings)
    val sounds = LocalSounds.current
    val view = LocalView.current
    LaunchedEffect(controller, routeId) { controller.start(routeId) }
    DisposableEffect(controller) { onDispose { controller.leave() } }
    LaunchedEffect(controller) {
        controller.events.collect { e ->
            when (e) {
                is OpeningDrillEvent.Moved -> {
                    if (latestSettings.sound) sounds?.play(
                        when {
                            e.promotion -> "promote"
                            e.check -> "check"
                            e.castle -> "castle"
                            e.capture -> "capture"
                            else -> "move"
                        },
                    )
                    if (latestSettings.haptics) Haptics.perform(view, if (e.check) Haptics.EMPHASIS else Haptics.MOVE)
                }
                OpeningDrillEvent.Wrong, OpeningDrillEvent.Illegal -> {
                    if (latestSettings.sound) sounds?.play("illegal")
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.ILLEGAL)
                }
                OpeningDrillEvent.Finished -> {
                    if (latestSettings.sound) sounds?.play("game_win")
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.EMPHASIS)
                }
                is OpeningDrillEvent.Error -> Unit
            }
        }
    }
    val onLift: () -> Unit = {
        if (latestSettings.sound) sounds?.play("lift", volume = 0.35f)
        if (latestSettings.haptics) Haptics.perform(view, Haptics.LIFT)
    }
    val p = chessyPalette()
    BoxWithConstraints(
        Modifier.fillMaxSize().background(p.background).windowInsetsPadding(WindowInsets.safeDrawing).testTag("opening_drill"),
    ) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        val finished = state.status == OpeningDrillStatus.FINISHED
        if (wide) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight()) { DrillBoard(state, controller, onLift, Modifier.fillMaxSize(), 0.5f) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.width(360.dp).fillMaxHeight()) {
                    DrillHeader(state, onBack)
                    Spacer(Modifier.height(10.dp))
                    MoveStrip(state)
                    Spacer(Modifier.height(10.dp))
                    if (finished) {
                        FinishedPanel(state, Modifier.weight(1f))
                    } else {
                        DrillBubble(state, Modifier.fillMaxWidth().height(64.dp))
                        // 横屏侧栏有空间：学习遍时把这条路线的思路放在下面
                        if (state.learn) state.cardSummary?.let {
                            Spacer(Modifier.height(12.dp))
                            Text("这条路线的思路", color = p.textTertiary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(it, color = p.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    DrillActions(state, controller, onOpenRoute, onBack, vertical = true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                DrillHeader(state, onBack)
                Spacer(Modifier.height(4.dp))
                // 练完时棋盘缩小一些，把位置让给思路卡
                Box(Modifier.weight(if (finished) 0.8f else 1f).fillMaxWidth()) {
                    DrillBoard(state, controller, onLift, Modifier.fillMaxSize(), 0f)
                }
                Spacer(Modifier.height(4.dp))
                MoveStrip(state, Modifier.padding(horizontal = 8.dp))
                Spacer(Modifier.height(6.dp))
                if (finished) {
                    FinishedPanel(state, Modifier.weight(1f).padding(horizontal = 6.dp))
                } else {
                    DrillBubble(state, Modifier.fillMaxWidth().height(50.dp))
                }
                Spacer(Modifier.height(6.dp))
                DrillActions(state, controller, onOpenRoute, onBack, vertical = false, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
    }
}

@Composable
private fun DrillHeader(state: OpeningDrillUiState, onBack: () -> Unit) {
    val p = chessyPalette()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
            Column(Modifier.weight(1f)) {
                Text(
                    state.routeName,
                    color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("drill_title"),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SideDot(state.side, 9)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        (if (state.side == Color.WHITE) "你执白" else "你执黑") + " · " + if (state.learn) "跟着箭头走一遍" else "凭记忆走",
                        color = p.textTertiary, fontSize = 11.sp,
                    )
                    if (!state.learn && state.wrongSoFar > 0) {
                        Text(
                            " · 错 ${state.wrongSoFar}",
                            color = p.danger, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.testTag("drill_wrong"),
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (state.routeTotal > 0) {
                val (label, value) = if (!state.inExtension) "路线" to "${state.routeDone}/${state.routeTotal}"
                else "往下走" to "${state.extensionDone}/${state.extensionMax}"
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 8.dp)) {
                    Surface(color = p.accentSoft, shape = RoundedCornerShape(7.dp)) {
                        Text(
                            value,
                            Modifier.padding(horizontal = 8.dp, vertical = 2.dp).testTag("drill_progress"),
                            color = p.accent,
                            style = MonoNumberStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        )
                    }
                    Text(label, color = p.textTertiary, fontSize = 9.sp)
                }
            }
        }
        // 两段进度：前半条是路线本身，后半条是延伸
        if (state.routeTotal > 0) {
            val total = state.routeTotal + state.extensionMax
            val done = state.routeDone + state.extensionDone
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(p.sunken)) {
                Box(
                    Modifier.fillMaxWidth(if (state.status == OpeningDrillStatus.FINISHED) 1f else (done.toFloat() / total).coerceIn(0f, 1f))
                        .fillMaxHeight().background(p.accent),
                )
            }
        }
    }
}

@Composable
private fun DrillBoard(
    state: OpeningDrillUiState,
    controller: OpeningDrillController,
    onLift: () -> Unit,
    modifier: Modifier,
    verticalBias: Float,
) {
    val p = chessyPalette()
    if (state.status == OpeningDrillStatus.LOADING && state.moves.isEmpty() && state.routeId == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(26.dp), color = p.accent, strokeWidth = 2.5.dp)
        }
        return
    }
    ChessBoard(
        fen = state.fen,
        modifier = modifier.testTag("opening_board"),
        verticalBias = verticalBias,
        skin = LocalBoardSkin.current,
        flipped = state.flipped,
        lastMove = state.lastMove,
        checkSquare = state.checkSquare,
        legalMoves = state.legalMoves,
        overlay = state.overlay,
        showCoordinates = LocalAppSettings.current.showCoordinates,
        onMove = controller::play,
        onPieceLifted = { onLift() },
    )
}

/** 着法条：当前开局名 + 走过的着法，最后一步高亮，自动滚到最右。 */
@Composable
private fun MoveStrip(state: OpeningDrillUiState, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val scroll = rememberScrollState()
    LaunchedEffect(state.moves.size) { scroll.animateScrollTo(scroll.maxValue) }
    Column(modifier.fillMaxWidth()) {
        Text(
            state.openingName.ifBlank { state.routeName },
            color = p.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("drill_opening_name"),
        )
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth().height(24.dp).horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.moves.isEmpty()) {
                Text("1. …", color = p.textTertiary, style = MonoNumberStyle.copy(fontSize = 13.sp))
            }
            state.moves.forEachIndexed { i, san ->
                if (i % 2 == 0) {
                    Text("${i / 2 + 1}.", color = p.textTertiary, style = MonoNumberStyle.copy(fontSize = 12.sp))
                    Spacer(Modifier.width(3.dp))
                }
                val last = i == state.moves.lastIndex
                Text(
                    san,
                    Modifier.clip(RoundedCornerShape(5.dp))
                        .background(if (last) p.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    color = if (last) p.accent else p.textPrimary,
                    style = MonoNumberStyle.copy(fontSize = 13.sp, fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal),
                )
                Spacer(Modifier.width(if (i % 2 == 0) 2.dp else 8.dp))
            }
        }
    }
}

@Composable
private fun DrillBubble(state: OpeningDrillUiState, modifier: Modifier) {
    val fallback = when (state.status) {
        OpeningDrillStatus.LOADING, OpeningDrillStatus.OPPONENT -> "对方在走…"
        OpeningDrillStatus.YOUR_TURN ->
            if (state.inExtension) "路线走完了，接着走这个开局里常见的下一步"
            else "轮到你：走出这条路线的下一步"
        OpeningDrillStatus.EMPTY -> "找不到这条路线"
        else -> ""
    }
    CoachBubbleView(
        coach = CoachUiState(enabled = false, bubble = state.bubble?.let { CoachBubble(it.text, it.tone, null) }),
        fallbackText = fallback,
        onWhy = {},
        maxLines = 2,
        modifier = modifier,
    )
}

@Composable
private fun FinishedPanel(state: OpeningDrillUiState, modifier: Modifier) {
    val p = chessyPalette()
    val result = state.result
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(p.raised).border(1.dp, p.hairline, shape)
            .verticalScroll(rememberScrollState()).padding(16.dp)
            .testTag("drill_finished"),
    ) {
        val title = when {
            result == null -> "练完了"
            result.learn -> "看完一遍了"
            result.clean -> "一步没错"
            else -> "错了 ${result.wrongMoves} 步"
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            val next = when {
                result == null -> null
                result.learn -> "下一步：凭记忆走一遍"
                result.mastered -> "已掌握"
                result.nextDueAt != null -> {
                    val days = ((result.nextDueAt - System.currentTimeMillis() + 86_399_999L) / 86_400_000L).coerceAtLeast(1)
                    "$days 天后复习"
                }
                else -> null
            }
            next?.let {
                Text(it, color = if (result?.learn == true) p.accent else p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        state.cardSummary?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = p.textPrimary, fontSize = 14.sp, lineHeight = 21.sp)
        }
        if (state.cardIdeas.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("核心思路", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            state.cardIdeas.take(4).forEach { Bullet(it) }
        }
        if (state.cardTraps.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("常见陷阱", color = p.danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            state.cardTraps.take(3).forEach { Bullet(it) }
        }
    }
}

@Composable
private fun Bullet(text: String) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text("·", color = p.textTertiary, fontSize = 13.sp, modifier = Modifier.width(12.dp))
        Text(text, color = p.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

/**
 * 按钮尽量少：
 * 学习遍 → "我会了，直接考我"；凭记忆走 → "提示"（走错不用按钮，棋子自己弹回、箭头画出来）；
 * 学习遍走完 → 再看一遍 / 凭记忆走一遍；凭记忆走完 → 再练一次 / 下一条。
 */
@Composable
private fun DrillActions(
    state: OpeningDrillUiState,
    controller: OpeningDrillController,
    onOpenRoute: (String) -> Unit,
    onBack: () -> Unit,
    vertical: Boolean,
    modifier: Modifier = Modifier,
) {
    val id = state.routeId
    val buttons: @Composable (Modifier) -> Unit = { each ->
        when {
            state.status == OpeningDrillStatus.FINISHED && state.result?.learn == true -> {
                PillButton("再看一遍", { id?.let { controller.start(it, learn = true) } }, each.testTag("btn_learn_again"))
                PillButton("凭记忆走一遍", { id?.let { controller.start(it, learn = false) } }, each.testTag("btn_test"), primary = true)
            }
            state.status == OpeningDrillStatus.FINISHED -> {
                PillButton("再练一次", { id?.let { controller.start(it, learn = false) } }, each.testTag("btn_replay"))
                val next = state.next
                if (next != null) {
                    PillButton(
                        (if (next.due) "下一条复习：" else "下一条：") + next.name,
                        { onOpenRoute(next.id) }, each.testTag("btn_next"), primary = true,
                    )
                } else {
                    PillButton("返回列表", onBack, each.testTag("btn_list"), primary = true)
                }
            }
            state.learn -> PillButton(
                "我会了，直接考我",
                { id?.let { controller.start(it, learn = false) } },
                each.testTag("btn_skip_learn"),
                enabled = state.status != OpeningDrillStatus.LOADING,
            )
            else -> PillButton(
                "提示", controller::hint, each.testTag("btn_hint"),
                // 箭头已经在棋盘上（刚走错 / 刚提示过）就不用再提示
                enabled = state.status == OpeningDrillStatus.YOUR_TURN && state.overlay.arrows.isEmpty(),
                leadingIcon = Icons.Filled.Lightbulb,
            )
        }
    }
    if (vertical) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.fillMaxWidth()) }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.weight(1f)) }
    }
}
