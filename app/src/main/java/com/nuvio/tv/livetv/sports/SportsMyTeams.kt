package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * My Teams as rows, like a TV app's home: the next big game (with the video window beside it),
 * then "Live & Upcoming", a row per team or country you follow, a row per league on your top bar,
 * and a row per whole league or sport you follow. Up and down between rows, left and right
 * through a row's games. The hub routes OK and hold according to Game Autoplay.
 */

/** "Today", "Tomorrow", "Yesterday", or "Sat 24 Oct". */
internal fun dayWord(ms: Long, now: Long): String {
    fun day(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val diff = Math.round((day(ms) - day(now)) / 86_400_000.0).toInt()
    return when (diff) {
        0 -> "Today"
        1 -> "Tomorrow"
        -1 -> "Yesterday"
        else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ms))
    }
}

/** When a game is, for a card's footer: the clock when it's on, "Today 8:00 PM", "FT · Sat 17 Oct". */
internal fun whenLabel(ev: SportsEvent, now: Long, use24h: Boolean, hideScores: Boolean): String = when (ev.state) {
    GameState.LIVE -> cornerStatus(ev, use24h, hideScores)
    GameState.POST -> (ev.status?.takeIf { it.length <= 6 } ?: "Final") + " · " + dayWord(ev.startMs, now)
    GameState.OFF -> (ev.status ?: "Postponed") + " · " + dayWord(ev.startMs, now)
    GameState.PRE -> dayWord(ev.startMs, now) + if (ev.hasTime) " " + formatClock(ev.startMs, use24h) else ""
}

/** The round or week from a game's subtitle ("Round 12", "Week 8"), and the rest (the ground). */
private fun splitSubtitle(ev: SportsEvent): Pair<String?, String?> {
    val parts = ev.subtitle?.split(" · ").orEmpty()
    val round = parts.firstOrNull { it.startsWith("Round ") || it.startsWith("Week ") || it.startsWith("Matchday ") }
    val rest = parts.filter { it != round }.lastOrNull()
    return round to rest
}

// ------------------------------------------------------------------ the page

/** Where a highlighted row sits in the list: its heading just below the top, so two rows show whole. */
private val ROW_TOP_INSET = 33.dp

/** The top half of My Sports: the big card (or the video window) and the table beside it. */
private val TOP_HEIGHT = 186.dp
/** On TV the cards below are taller, so the big card gives up height to keep two rows on screen. */
private val TV_TOP_HEIGHT = 122.dp
private const val ROW_PREVIEW_DELAY_MS = 100L

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun MyTeamsRows(
    page: MyTeamsPage,
    loading: Boolean = false,
    /** Team key -> where it stands ("2nd in Premier League"), shown by its row's name. */
    places: Map<String, String> = emptyMap(),
    /** The sport picked on the top bar (null: everything you follow). */
    sport: Sport?,
    follows: SportsFollows,
    settings: SportsSettings,
    matches: Map<String, List<ChannelMatch>>,
    now: Long,
    use24h: Boolean,
    playingKey: String?,
    videoOn: Boolean,
    videoSlot: @Composable (Modifier) -> Unit,
    /** Something is playing in the video window: it takes the top left, the table stays beside it. */
    windowInUse: Boolean = false,
    /** For the table beside the big card (the highlighted game's league). */
    viewModel: SportsViewModel? = null,
    header: @Composable () -> Unit,
    columnState: LazyListState,
    rowState: (String, Int) -> LazyListState,
    requesterFor: (String) -> FocusRequester,
    lastFocus: String?,
    onFocusKey: (String) -> Unit,
    /** Put the highlight on the page (first visit, or back from a game); not when switching filters. */
    autoFocus: Boolean,
    returning: Boolean,
    onReturned: () -> Unit,
    /** Goes up each time My Sports (or a sport) is picked on the top bar: the highlight goes to the big card. */
    jumpToHero: Int = 0,
    onOpen: (SportsEvent) -> Unit,
    onQuickWatch: (SportsEvent) -> Unit,
    onPick: () -> Unit
) {
    val picked = playingKey?.let { SportsLaunch.pickedGame(it) }
    val playingId = remember(playingKey, picked, page, matches, now) {
        playingKey?.let { key -> playingEventId(key, page.heroes + page.rows.flatMap { it.events }, matches, now) }
    }
    fun playing(ev: SportsEvent) = ev.id == playingId
    fun channelOf(ev: SportsEvent) = matches[ev.id]?.firstOrNull()?.channel?.name ?: ev.broadcasts.firstOrNull()
    val tvRows = androidx.compose.ui.platform.LocalConfiguration.current.uiMode and
        android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION &&
        androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Ltr &&
        androidx.compose.ui.platform.LocalContext.current.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
    val hasHero = page.heroes.isNotEmpty()
    // Read only by the top half (MyTeamsTop): moving along a row mustn't redraw the rows.
    val heroIndex = remember { mutableIntStateOf(0) }
    val heroReq = requesterFor("hero")
    // The top half follows the card you're on: the big card shows the highlighted row game (the
    // next big game again when the highlight goes back up to it), the table beside it its league.
    val previewId = remember { mutableStateOf<String?>(null) }
    val showVideo = videoOn && windowInUse
    // No big card while the window is in use: the highlight starts on the first row instead.
    val firstRowReq: () -> FocusRequester? = {
        page.rows.firstOrNull { it.events.isNotEmpty() }?.let { r ->
            if (tvRows) requesterFor("strip|${r.key}") else requesterFor("${r.key}|${r.events[r.startIndex.coerceIn(0, r.events.size - 1)].id}")
        }
    }
    suspend fun focusTop(back: FocusRequester?): Boolean {
        val first = if (showVideo) firstRowReq() else heroReq
        return requestSportsFocus(back, first) || requestSportsFocus(heroReq, firstRowReq())
    }
    // A video can replace the focused hero. Move down when the first row attaches.
    var heroFocused by remember { mutableStateOf(false) }
    LaunchedEffect(showVideo) {
        if (!showVideo || !heroFocused) return@LaunchedEffect
        heroFocused = false
        requestSportsFocus(firstRowReq())
    }
    var focusedOnce by remember { mutableStateOf(false) }
    var handledJump by remember { mutableIntStateOf(0) }
    LaunchedEffect(loading, hasHero, page.rows.isNotEmpty(), jumpToHero) {
        if (loading) return@LaunchedEffect
        val jump = jumpToHero != handledJump
        if (!jump && (focusedOnce || !autoFocus)) return@LaunchedEffect
        if (!jump && !hasHero && page.rows.isEmpty() && !follows.isEmpty) return@LaunchedEffect
        val back = if (!jump && returning) lastFocus?.let {
            requesterFor(if (tvRows && it.startsWith("strip|")) it.substringBeforeLast('|') else it)
        } else null
        if (focusTop(back)) {
            handledJump = jumpToHero
            focusedOnce = true
            if (!jump) onReturned()
        }
    }

    // Scrolling like Home's rows: the highlighted row's heading stays near the top (two rows show
    // whole), and in a row the highlighted game sits at the left edge (earlier games off screen).
    val density = androidx.compose.ui.platform.LocalDensity.current
    val accessibility = androidx.compose.ui.platform.LocalContext.current
        .getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    val leftToRight = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Ltr
    val defaultSpec = androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current
    val verticalSpec = remember(density, defaultSpec, columnState) {
        val inset = with(density) { ROW_TOP_INSET.toPx() }
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = defaultSpec.scrollAnimationSpec
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val distance = offset - inset
                if (kotlin.math.abs(distance) < 1f) return 0f
                if (distance < 0f && !columnState.canScrollBackward) return 0f
                return distance
            }
        }
    }
    val rowSpec = remember(density, defaultSpec) {
        val start = with(density) { 6.dp.toPx() }
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = defaultSpec.scrollAnimationSpec
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val child = kotlin.math.abs(size)
                val leading = if (child <= containerSize && containerSize - start < child) containerSize - child else start
                return offset - leading
            }
        }
    }

    // Stops above the hint line at the bottom, so it never sits over a row.
    Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 28.dp, top = 20.dp, bottom = if (tvRows) 4.dp else SportsSpace.Bottom)) {
        header()
        // 12dp under the top bar, the same as every Sports page (the bar keeps 2dp of its own).
        Spacer(Modifier.height(SportsSpace.RowGap + SportsSpace.RowPad))
        MyTeamsTop(
            page = page,
            loading = loading,
            sport = sport,
            follows = follows,
            settings = settings,
            matches = matches,
            now = now,
            use24h = use24h,
            playingId = playingId,
            videoOn = videoOn,
            showVideo = showVideo,
            tvRows = tvRows,
            videoSlot = videoSlot,
            viewModel = viewModel,
            heroIndex = heroIndex,
            previewId = previewId,
            heroReq = heroReq,
            onHeroFocus = { focused ->
                heroFocused = focused
                if (focused) { previewId.value = null; onFocusKey("hero") }
            },
            onOpen = onOpen,
            onQuickWatch = onQuickWatch,
            onPick = onPick
        )
        Spacer(Modifier.height(6.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides verticalSpec) {
            LazyColumn(
                state = columnState,
                modifier = Modifier.weight(1f).keepFocusWhileHeld(horizontal = false),
                contentPadding = PaddingValues(bottom = 160.dp)
            ) {
                items(page.rows, key = { it.key }) { row ->
                    Column {
                        RowHeader(row, follows, row.team?.let { places[it.key] }, if (tvRows) lastResult(row, settings.hideScores) else null)
                        if (row.events.isEmpty()) {
                            LiveText(
                                "No games found for ${row.title} yet. They show here as soon as the schedule has them.",
                                color = SportsLook.Dim, size = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
                            )
                        } else if (tvRows) {
                            val id = "strip|${row.key}"
                            TvGameStrip(row, requesterFor(id), lastFocus?.takeIf { it.startsWith("$id|") }?.removePrefix("$id|"),
                                follows, matches, now, use24h, settings.hideScores, settings.cardLogos, playingId,
                                { onFocusKey("$id|${it.id}") }, { previewId.value = it.id }, onOpen, onQuickWatch)
                        } else {
                            val state = rowState(row.key, row.startIndex)
                            val keyAt: (Int) -> String = { i -> "${row.key}|${row.events[i].id}" }
                            // The card you left this row on, by game (not by position, which shifts).
                            val lastOnRow = remember(row.key) { arrayOfNulls<String>(1) }
                            val cursor = remember(row.events, state) { com.nuvio.tv.CanvasViewport(state) }
                            val navigation = androidx.compose.runtime.rememberCoroutineScope()
                            val pitch = with(density) { (222.dp + SportsSpace.Card).toPx() }
                            // LazyRow can remeasure after a modifier change. Reuse the draw
                            // node across layout passes and read updated labels only while drawing.
                            val labels = androidx.compose.runtime.rememberUpdatedState(now)
                            val hide = settings.hideScores
                            val gameLayer = remember(cursor, pitch, use24h, hide) {
                                val lines = android.util.LruCache<Int, Pair<String, String>>(12)
                                var stamp = Long.MIN_VALUE
                                fun line(i: Int): Pair<String, String> {
                                    val tick = labels.value
                                    if (stamp != tick) {
                                        stamp = tick
                                        lines.evictAll()
                                    }
                                    return lines.get(i) ?: (gameName(row.events[i]) to
                                        whenLabel(row.events[i], tick, use24h, hide)).also { lines.put(i, it) }
                                }
                                cursor.rowLayer(state) { canvas, w, h, selected ->
                                    games(canvas, w, h, selected, row.events.size, pitch,
                                        { line(it).first }, { line(it).second })
                                }
                            }
                            val landing = remember(cursor) { arrayOfNulls<kotlinx.coroutines.Job>(1) }
                            androidx.compose.runtime.DisposableEffect(cursor) {
                                onDispose {
                                    cursor.cancel()
                                    landing[0]?.cancel()
                                }
                            }
                            Box(Modifier.fillMaxWidth().then(gameLayer).onFocusChanged {
                                if (!it.hasFocus) cursor.cancel()
                            }) {
                                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rowSpec) {
                                    val focusIndices = com.nuvio.tv.ui.components.rememberVisibleFocusIndices(state)
                                    LazyRow(
                                        state = state,
                                        // Coming back to a row: the exact game you left it on; the first
                                        // time: the game on now or next (not whichever is under the row above).
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRestorer {
                                                val visible = focusIndices.value
                                                val back = lastOnRow[0]?.let { id -> row.events.indexOfFirst { it.id == id } }?.takeIf { it >= 0 && it in visible }
                                                val idx = back ?: row.startIndex.takeIf { it in visible } ?: visible.firstOrNull()
                                                idx?.let { requesterFor(keyAt(it)) } ?: FocusRequester.Default
                                            }
                                            .focusGroup(),
                                        horizontalArrangement = Arrangement.spacedBy(SportsSpace.Card),
                                        contentPadding = PaddingValues(start = 6.dp, end = 640.dp, top = 3.dp, bottom = 6.dp)
                                    ) {
                                        itemsIndexed(row.events, key = { _, ev -> ev.id }) { i, ev ->
                                            val key = keyAt(i)
                                            val focusOwner = remember(ev.id) { Any() }
                                            androidx.compose.runtime.DisposableEffect(focusOwner) {
                                                onDispose { GameFocus.changed(focusOwner, ev, false) }
                                            }
                                            RowCard(
                                                ev = ev,
                                                follows = follows,
                                                now = now,
                                                use24h = use24h,
                                                hideScores = settings.hideScores,
                                                channel = channelOf(ev),
                                                playing = playing(ev),
                                                columnState = columnState,
                                                rowState = state,
                                                onPreview = { previewId.value = ev.id },
                                                modifier = Modifier
                                                    .focusRequester(requesterFor(key))
                                                    .onFocusChanged {
                                                        if (it.isFocused) { lastOnRow[0] = ev.id; onFocusKey(key) }
                                                        GameFocus.changed(focusOwner, ev, it.isFocused)
                                                    }
                                                    .onPreviewKeyEvent { keyEvent ->
                                                        val event = keyEvent.nativeKeyEvent
                                                        val step = when (event.keyCode) {
                                                            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                                                            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                                                            else -> 0
                                                        }
                                                        if (event.action == android.view.KeyEvent.ACTION_DOWN) landing[0]?.cancel()
                                                        cursor.navigate(event, step, i, row.events.size, false,
                                                            leftToRight && accessibility?.isTouchExplorationEnabled != true,
                                                                { true }, { onOpen(row.events[it]) }) { target ->
                                                            if (target != i) {
                                                                landing[0] = navigation.launch {
                                                                    if (state.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                                                                        state.scrollToItem(target)
                                                                    }
                                                                    runCatching { requesterFor(keyAt(target)).requestFocus() }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    .steadyRowKeys(state, i, row.events.size) { j -> requesterFor(keyAt(j)) },
                                                onClick = { onOpen(ev) },
                                                onLongClick = { onQuickWatch(ev) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The big card (or the video window) and the table beside it, following the highlighted game. */
@Composable
private fun MyTeamsTop(
    page: MyTeamsPage,
    loading: Boolean,
    sport: Sport?,
    follows: SportsFollows,
    settings: SportsSettings,
    matches: Map<String, List<ChannelMatch>>,
    now: Long,
    use24h: Boolean,
    playingId: String?,
    videoOn: Boolean,
    showVideo: Boolean,
    tvRows: Boolean,
    videoSlot: @Composable (Modifier) -> Unit,
    viewModel: SportsViewModel?,
    heroIndex: androidx.compose.runtime.MutableIntState,
    previewId: androidx.compose.runtime.State<String?>,
    heroReq: FocusRequester,
    onHeroFocus: (Boolean) -> Unit,
    onOpen: (SportsEvent) -> Unit,
    onQuickWatch: (SportsEvent) -> Unit,
    onPick: () -> Unit
) {
    val heroes = page.heroes
    val heroAt = heroIndex.intValue.coerceIn(0, (heroes.size - 1).coerceAtLeast(0))
    val hero = heroes.getOrNull(heroAt)
    val preview = previewId.value?.let { page.byId[it] }
    val shownEv: SportsEvent? = preview ?: hero
    // The video window keeps its size; only the big card and table get shorter.
    Row(Modifier.fillMaxWidth().height(if (tvRows && !showVideo) TV_TOP_HEIGHT else TOP_HEIGHT)) {
        if (loading) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                com.nuvio.tv.livetv.ui.LoadingSpinner()
            }
        } else if (showVideo) {
            // Something playing: the window on the left, the highlighted game's table beside it.
            videoSlot(Modifier.fillMaxHeight().aspectRatio(16f / 9f))
            shownEv?.let { ev ->
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    OneLine(
                        listOfNotNull(gameName(ev), whenLabel(ev, now, use24h, settings.hideScores)).joinToString("  ·  "),
                        Color.White, 13.sp, FontWeight.Black, Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp)
                    )
                    viewModel?.let { vm ->
                        GameTablePanel(
                            ev, matches[ev.id].orEmpty(), settings, vm, Modifier.fillMaxWidth().weight(1f),
                            rowH = 20.dp, channelsWhenHidden = true, now = now, use24h = use24h
                        )
                    }
                }
            }
        } else if (hero != null && shownEv != null) {
            val previewing = preview != null
            val plays = if (tvRows && viewModel != null) rememberScoringPlays(shownEv, settings.hideScores, viewModel) else emptyList()
            HeroCard(
                wide = tvRows,
                latestPlay = plays.lastOrNull()?.let { p -> listOfNotNull(p.clock, p.teamAbbr, p.text).filter { it.isNotBlank() }.joinToString(" · ") },
                moreChannels = (matches[shownEv.id].orEmpty().size - 1).coerceAtLeast(0),
                ev = shownEv,
                index = if (previewing) 0 else heroAt,
                count = if (previewing) 1 else heroes.size,
                follows = follows,
                now = now,
                use24h = use24h,
                hideScores = settings.hideScores,
                channel = matches[shownEv.id]?.firstOrNull()?.channel?.name ?: shownEv.broadcasts.firstOrNull(),
                playing = shownEv.id == playingId,
                reminded = follows.reminders.any { it.eventId == shownEv.id },
                modifier = Modifier.weight(if (tvRows) 2.1f else 1.25f).fillMaxHeight().focusRequester(heroReq)
                    .onFocusChanged { onHeroFocus(it.isFocused) },
                // Round and round: past the last game back to the first (and left from the first to the last).
                onStep = { d -> heroIndex.intValue = Math.floorMod(heroAt + d, heroes.size) },
                onClick = { onOpen(hero) },
                onLongClick = { onQuickWatch(hero) }
            )
            viewModel?.let { vm ->
                Spacer(Modifier.width(16.dp))
                GameTablePanel(
                    shownEv, matches[shownEv.id].orEmpty(), settings, vm, Modifier.weight(1f).fillMaxHeight(),
                    rowH = 20.dp, channelsWhenHidden = true, now = now, use24h = use24h
                )
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxHeight().sportsFrame(false, accent = NuvioTheme.colors.Secondary).padding(18.dp),
                verticalArrangement = Arrangement.Center
            ) {
                LiveText(
                    when {
                        follows.isEmpty -> "Follow teams and leagues to see their games here."
                        sport != null -> "Nothing coming up in ${sport.label} yet."
                        else -> "Nothing coming up yet."
                    },
                    size = 18.sp, weight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                SportsAction("✎  Follow Teams & Leagues", modifier = Modifier.focusRequester(heroReq), onClick = onPick)
            }
            if (videoOn) {
                Spacer(Modifier.width(16.dp))
                videoSlot(Modifier.fillMaxHeight().aspectRatio(16f / 9f))
            }
        }
    }
}

/** A row's heading: the team's badge (or the league's mark), its name, and how many games. */
@Composable
private fun RowHeader(row: SportsRow, follows: SportsFollows, place: String? = null, last: String? = null) {
    Row(Modifier.fillMaxWidth().height(30.dp).padding(top = 6.dp, bottom = 2.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        when (row.kind) {
            SportsRow.Kind.UPCOMING -> Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(SportsLook.Live))
            SportsRow.Kind.TEAM -> row.team?.let { t ->
                TeamLogo(remember(t) { TeamInfo(t.leagueId, t.teamId, t.name, t.name, t.abbr, null, t.color, null, t.logo) }, 22.dp)
            }
            SportsRow.Kind.LEAGUE -> LeagueMark(row.league, 20.dp)
            SportsRow.Kind.WORD -> LiveText("★", color = Color(0xFFF5C400), size = 14.sp)
        }
        Spacer(Modifier.width(9.dp))
        LiveText(row.title, size = 15.sp, weight = FontWeight.Black)
        // Just to read (not a stop): where the team stands, from its league's table.
        place?.let { LiveText("  ·  $it", color = SportsLook.Dim, size = 12.sp, weight = FontWeight.Bold) }
        // The game just before the one the row opens on; Left goes back to it.
        last?.let {
            Spacer(Modifier.width(10.dp))
            LiveText(
                "‹ $it",
                modifier = Modifier.clip(RoundedCornerShape(50)).background(SportsLook.CardRaised).padding(horizontal = 8.dp, vertical = 1.dp),
                color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold
            )
        }
        Spacer(Modifier.weight(1f))
        val ahead = remember(row.events) { row.events.count { it.state != GameState.POST } }
        LiveText(
            when (row.kind) {
                SportsRow.Kind.UPCOMING -> "Everything you follow, soonest first"
                SportsRow.Kind.LEAGUE -> if (ahead == 1) "1 game ahead" else "$ahead games ahead"
                else -> if (ahead == 1) "1 game ahead" else "$ahead games ahead"
            },
            color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold
        )
    }
}

/** "DET 27 – 24 MIN" for the last finished game left of where [row] opens (no score when scores are hidden). */
internal fun lastResult(row: SportsRow, hideScores: Boolean): String? {
    val ev = row.events.take(row.startIndex.coerceIn(0, row.events.size)).lastOrNull { it.state == GameState.POST && it.hasScore }
        ?: return null
    val sides = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    val (a, b) = sides.map { it.team.abbr.ifBlank { it.team.name } to it.score.orEmpty() }
    return if (hideScores) "${a.first} – ${b.first}" else "${a.first} ${a.second} – ${b.second} ${b.first}"
}

// ------------------------------------------------------------------ cards

/**
 * A game in a row: the competition (and round) on top, the two teams on their colour bands with
 * the score, then when and where, and the channel. TODAY / TOMORROW / LIVE in the corner.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RowCard(
    ev: SportsEvent,
    follows: SportsFollows,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    channel: String?,
    playing: Boolean,
    columnState: LazyListState,
    rowState: LazyListState,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    // Moving focus still updates the highlight immediately. Only a card you stay on
    // updates the large preview and standings after both lists finish moving.
    if (focused) {
        LaunchedEffect(ev.id, columnState, rowState) {
            delay(ROW_PREVIEW_DELAY_MS)
            com.nuvio.tv.CanvasMotion.awaitIdle()
            snapshotFlow { !columnState.isScrollInProgress && !rowState.isScrollInProgress }.first { it }
            if (focused) onPreview()
        }
    }
    val accent = NuvioTheme.colors.Secondary
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = remember(ev, sport) { ev.ordered(sport) }
    val look = remember(ev, league) { if (sides.size != 2) eventLook(ev, league) else null }
    val premium = look?.premium == true
    val (round, place) = remember(ev.subtitle) { splitSubtitle(ev) }
    Column(
        modifier
            .width(222.dp)
            .height(96.dp)
            .sportsFrame(focused, premium, Color(0xFFFFCE54), radius = 12.dp)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(Modifier.fillMaxWidth().height(24.dp).padding(start = 8.dp, end = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            EventMark(ev, league, 14.dp)
            Spacer(Modifier.width(6.dp))
            OneLine(listOfNotNull(league?.name, round).joinToString(" · "), Color(0xFFB4B9C6), 9.sp, FontWeight.SemiBold, Modifier.weight(1f))
            CornerBadge(ev, now, playing)
        }
        if (sides.size == 2) {
            val showScore = ev.hasScore && !hideScores
            val lead = if (showScore) sides.maxByOrNull { it.score?.toDoubleOrNull() ?: 0.0 } else null
            val tied = showScore && sides[0].score == sides[1].score
            sides.forEach { side ->
                TeamBand(
                    eventId = ev.id,
                    side = side,
                    showScore = showScore,
                    dim = showScore && !tied && side != lead,
                    followed = follows.followsTeam(ev.leagueId, side.team.id),
                    modifier = Modifier.height(24.dp),
                    logo = 18.dp, name = 11.sp, score = 14.sp, extra = null,
                    offenseSport = sport.takeIf { ev.state == GameState.LIVE && !hideScores },
                    inlineRecord = sport == Sport.AMERICAN_FOOTBALL && !hideScores
                )
            }
        } else if (look != null) {
            val c = bandColor(look.color)
            Box(
                Modifier.fillMaxWidth().height(48.dp)
                    .background(Brush.horizontalGradient(0f to c.copy(alpha = 0.92f), 0.72f to c.copy(alpha = 0.25f), 1f to c.copy(alpha = 0.04f)))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Column {
                    look.label?.let { LiveText(it, color = if (premium) Color(0xFFFFCE54) else Color.White.copy(alpha = 0.7f), size = 7.sp, weight = FontWeight.Black) }
                    LiveText(look.headline, color = look.text, size = 15.sp, weight = FontWeight.Black, maxLines = 1, marquee = focused)
                }
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f).padding(start = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            LiveText(whenLabel(ev, now, use24h, hideScores), color = Color.White, size = 9.sp, weight = FontWeight.Black)
            Box(Modifier.weight(1f)) {
                (place ?: ev.note)?.let { OneLine(" · $it", SportsLook.Dim, 9.sp) }
            }
            channel?.let {
                LiveText(
                    it,
                    modifier = Modifier.widthIn(max = 72.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.1f)).padding(horizontal = 5.dp, vertical = 1.dp),
                    color = Color.White, size = 8.sp, weight = FontWeight.Black, maxLines = 1
                )
            }
        }
    }
}

/** LIVE, PLAYING, TODAY or TOMORROW in a card's top corner. */
@Composable
private fun CornerBadge(ev: SportsEvent, now: Long, playing: Boolean) {
    val colors = NuvioTheme.colors
    val rec = isRecording(ev)
    when {
        playing -> PlayingBadge()
        rec -> RecBadge()
        ev.state == GameState.LIVE -> SportsBadge("● LIVE", SportsLook.Live, Color.White)
        ev.state == GameState.PRE -> when (dayWord(ev.startMs, now)) {
            "Today" -> OutlineBadge("TODAY", colors.Secondary)
            "Tomorrow" -> OutlineBadge("TOMORROW", colors.Secondary)
            else -> Unit
        }
        else -> Unit
    }
}

@Composable
private fun OutlineBadge(text: String, color: Color) {
    val shape = RoundedCornerShape(5.dp)
    LiveText(
        text,
        modifier = Modifier.clip(shape).background(color.copy(alpha = 0.16f)).border(1.dp, color.copy(alpha = 0.6f), shape).padding(horizontal = 5.dp, vertical = 1.dp),
        color = Color.White, size = 8.sp, weight = FontWeight.Black
    )
}

/**
 * The big card: the next game for your teams (or the one on now), split in the two teams'
 * colours with their badges large, the score or "VS" between them, and when, where and which
 * channel along the bottom. ◀ ▶ go through your next few games (the dots show where you are).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroCard(
    /** TV: one line across (crests and score, then the game's details), with the teams' colours blended. */
    wide: Boolean,
    latestPlay: String?,
    moreChannels: Int,
    ev: SportsEvent,
    index: Int,
    count: Int,
    follows: SportsFollows,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    channel: String?,
    playing: Boolean,
    reminded: Boolean,
    modifier: Modifier,
    onStep: (Int) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val accent = NuvioTheme.colors.Secondary
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = remember(ev, sport) { ev.ordered(sport) }
    val mine = sides.firstOrNull { follows.followsTeam(ev.leagueId, it.team.id) }
    val look = remember(ev, league) { if (sides.size != 2) eventLook(ev, league) else null }
    // Dates are formatted when the game or the minute changes, not when the highlight moves.
    val label = remember(ev, mine, now) {
        when {
            ev.state == GameState.LIVE -> "● LIVE NOW"
            ev.state == GameState.POST -> "FINAL · ${dayWord(ev.startMs, now).uppercase()}"
            mine != null -> "NEXT FOR ${mine.team.name.uppercase()} · ${dayWord(ev.startMs, now).uppercase()}"
            else -> "COMING UP · ${dayWord(ev.startMs, now).uppercase()}"
        }
    }
    val (round, place) = remember(ev.subtitle) { splitSubtitle(ev) }
    val details = remember(ev, now, use24h, hideScores, channel) {
        listOfNotNull(league?.name, round, whenLabel(ev, now, use24h, hideScores), place, channel).joinToString("  ·  ")
    }
    // The card's colours: each team on its half, or the event's own.
    val tone: (Color) -> Color = if (wide) ::cardColor else ::bandColor
    val first = if (sides.size == 2) tone(teamColor(sides[0].team)) else look?.let { tone(it.color) }
    val second = if (sides.size == 2) tone(teamColor(sides[1].team)) else null
    Box(
        modifier
            .sportsFrame(focused, false, accent, radius = 16.dp)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    androidx.compose.ui.input.key.Key.DirectionLeft -> if (count > 1) { onStep(-1); true } else false
                    androidx.compose.ui.input.key.Key.DirectionRight -> if (count > 1) { onStep(1); true } else false
                    else -> false
                }
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .then(if (wide) Modifier.blendBackground(first, second) else Modifier.heroBackground(first, second))
    ) {
        if (wide && sides.size == 2) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TeamLogo(sides[0].team, 52.dp)
                Spacer(Modifier.width(10.dp))
                if (ev.hasScore && !hideScores) ScoreLabel(ev.id, "${sides[0].score} – ${sides[1].score}", dim = false, size = 28.sp)
                else LiveText(if (sport.homeFirst) "VS" else "AT", color = Color.White, size = 16.sp, weight = FontWeight.Black)
                Spacer(Modifier.width(10.dp))
                TeamLogo(sides[1].team, 52.dp)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SportsBadge(
                            if (ev.state == GameState.LIVE) "LIVE · " + cornerStatus(ev, use24h, hideScores) else whenLabel(ev, now, use24h, hideScores),
                            if (ev.state == GameState.LIVE) SportsLook.Live else Color.Black.copy(alpha = 0.45f), Color.White
                        )
                        league?.let {
                            Spacer(Modifier.width(6.dp))
                            SportsBadge(it.name, Color.Black.copy(alpha = 0.45f), Color.White)
                        }
                        if (reminded) LiveText("  🔔", size = 11.sp)
                        if (playing) LiveText("  ▶ PLAYING", color = Color.White, size = 10.sp, weight = FontWeight.Black)
                    }
                    OneLine(gameName(ev), Color.White, 18.sp, FontWeight.Black)
                    latestPlay?.takeIf { it.isNotBlank() }?.let { OneLine(it, Color.White.copy(alpha = 0.85f), 11.sp) }
                    channel?.let {
                        OneLine("On $it" + if (moreChannels > 0) "  ·  +$moreChannels more" else "", Color.White.copy(alpha = 0.85f), 11.sp)
                    }
                }
            }
            if (count > 1) Row(Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                repeat(count) { i ->
                    Box(
                        Modifier.padding(horizontal = 2.dp).size(if (i == index) 7.dp else 5.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (i == index) Color.White else Color.White.copy(alpha = 0.35f))
                    )
                }
            }
        } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveText(
                    label,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (ev.state == GameState.LIVE) SportsLook.Live else Color.Black.copy(alpha = 0.4f)).padding(horizontal = 8.dp, vertical = 2.dp),
                    color = Color.White, size = 10.sp, weight = FontWeight.Black
                )
                if (reminded) LiveText("  🔔", size = 11.sp)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.3f)), contentAlignment = Alignment.Center) {
                    EventMark(ev, league, 22.dp)
                }
            }
            Spacer(Modifier.weight(1f))
            if (sides.size == 2) {
                val showScore = ev.hasScore && !hideScores
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        TeamLogo(sides[0].team, 50.dp)
                        Spacer(Modifier.width(10.dp))
                        HeroTeamName(sides[0], sport, ev.state == GameState.LIVE, hideScores, Alignment.Start, Modifier.weight(1f, fill = false))
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showScore) ScoreLabel(ev.id, "${sides[0].score} – ${sides[1].score}", dim = false, size = 24.sp)
                        else LiveText(if (sport.homeFirst) "VS" else "AT", color = Color.White, size = 14.sp, weight = FontWeight.Black)
                    }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                        HeroTeamName(sides[1], sport, ev.state == GameState.LIVE, hideScores, Alignment.End, Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(10.dp))
                        TeamLogo(sides[1].team, 50.dp)
                    }
                }
            } else if (look != null) {
                look.label?.let { LiveText(it, color = if (look.premium) Color(0xFFFFCE54) else Color.White.copy(alpha = 0.75f), size = 10.sp, weight = FontWeight.Black) }
                LiveText(look.headline, color = look.text, size = 30.sp, weight = FontWeight.Black, maxLines = 1, marquee = focused)
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OneLine(details, Color.White, 12.sp, FontWeight.SemiBold, Modifier.weight(1f))
                if (count > 1) {
                    Spacer(Modifier.width(10.dp))
                    if (focused) LiveText("◀ ▶  ", color = Color.White.copy(alpha = 0.7f), size = 10.sp, weight = FontWeight.Bold)
                    repeat(count) { i ->
                        Box(
                            Modifier.padding(horizontal = 2.dp).size(if (i == index) 8.dp else 6.dp).clip(RoundedCornerShape(4.dp))
                                .background(if (i == index) Color.White else Color.White.copy(alpha = 0.35f))
                        )
                    }
                }
            }
        }
    }
}

/** Both teams' colours blended across the card, shaded enough for white text over them. */
private fun Modifier.blendBackground(first: Color?, second: Color?): Modifier = drawWithCache {
    val a = first ?: SportsLook.Card
    val b = second ?: lerp(a, SportsLook.Ink, 0.45f)
    val blend = Brush.horizontalGradient(0f to a, 0.2f to a, 0.8f to b, 1f to b)
    onDrawBehind {
        drawRect(blend)
        drawRect(Color.Black.copy(alpha = 0.18f))
    }
}

/**
 * The big card's colours and the soft dark fade under its details line, drawn in one pass (no
 * layout of their own; the gradients are kept until the card's size or colours change). With a
 * [second] colour: [first] on the left half and [second] on the right, meeting in the middle.
 */
private fun Modifier.heroBackground(first: Color?, second: Color?): Modifier = drawWithCache {
    val width = size.width
    val divider = 2.dp.toPx()
    val half = (width - divider) / 2f
    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    // Each gradient keeps its team's direction (strongest at the card's outer edge when left to right).
    fun towards(c: Color, from: Float) = Brush.horizontalGradient(
        0f to c.copy(alpha = 0.98f), 0.7f to c.copy(alpha = 0.75f), 1f to c.copy(alpha = 0.45f),
        startX = from, endX = from + half
    )
    fun away(c: Color, from: Float) = Brush.horizontalGradient(
        0f to c.copy(alpha = 0.45f), 0.3f to c.copy(alpha = 0.75f), 1f to c.copy(alpha = 0.98f),
        startX = from, endX = from + half
    )
    val firstX = if (rtl) half + divider else 0f
    val secondX = if (rtl) 0f else half + divider
    val firstHalf = if (first != null && second != null) towards(first, firstX) else null
    val secondHalf = if (second != null) away(second, secondX) else null
    val whole = if (second == null) first?.let { c ->
        Brush.horizontalGradient(0f to c.copy(alpha = 0.98f), 0.7f to c.copy(alpha = 0.55f), 1f to c.copy(alpha = 0.25f))
    } else null
    val fadeHeight = 46.dp.toPx()
    val fade = Brush.verticalGradient(
        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
        startY = size.height - fadeHeight, endY = size.height
    )
    onDrawBehind {
        if (whole != null) drawRect(whole)
        if (firstHalf != null && secondHalf != null) {
            drawRect(firstHalf, Offset(firstX, 0f), Size(half, size.height))
            drawRect(Color.Black.copy(alpha = 0.35f), Offset(half, 0f), Size(divider, size.height))
            drawRect(secondHalf, Offset(secondX, 0f), Size(half, size.height))
        }
        drawRect(fade, Offset(0f, size.height - fadeHeight), Size(width, fadeHeight))
    }
}

// ------------------------------------------------------------------ the top bar

/** A league's own button on the top bar: its logo (or short name) and name. */
@Composable
internal fun LeagueChip(league: League, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(
                when {
                    selected -> NuvioTheme.colors.Secondary
                    focused -> SportsLook.CardRaised
                    else -> SportsLook.Card
                }
            )
            .border(if (focused) NuvioTheme.focusRing.border(2.dp) else androidx.compose.foundation.BorderStroke(1.dp, SportsLook.Border), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(start = 5.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(11.dp)).background(if (selected) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
            LeagueMark(league, 18.dp)
        }
        Spacer(Modifier.width(6.dp))
        LiveText(league.short.takeIf { it.length <= 8 } ?: league.name, color = if (selected) NuvioTheme.colors.OnSecondary else Color.White, size = 12.sp, weight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** The thin line between groups of buttons on the top bar. */
@Composable
internal fun ChipGap(width: Dp = 2.dp) {
    Box(Modifier.padding(horizontal = width).width(1.dp).height(20.dp).background(SportsLook.Divider))
}

/** "Chelsea v Leeds United" (in the sport's order), or the event's own title (a race, a fight card). */
private fun gameName(ev: SportsEvent): String {
    val sport = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    return if (sides.size == 2) sides.joinToString(if (sport.homeFirst) " v " else " at ") { it.team.name } else ev.title
}
