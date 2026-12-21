package com.nuvio.tv.livetv.sports

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private class StripCursor(var id: String?) {
    var index by mutableIntStateOf(0)
    var focused by mutableStateOf(false)
}

private class ShapedLabel(
    val text: CharSequence,
    val dx: Float,
    val dy: Float,
    val sizePx: Float,
    val color: Int
)

private class ShapedBand(
    val color: Int,
    val topOffset: Float,
    val height: Float,
    val name: ShapedLabel?,
    val score: ShapedLabel?
)

private class ShapedTile(
    val key: TileKey,
    val header: ShapedLabel?,
    val badge: ShapedLabel?,
    val bands: Array<ShapedBand>,
    val time: ShapedLabel?,
    val channel: ShapedLabel?
)

private data class BandKey(val text: String, val score: String, val color: Int)
private data class TileKey(
    val header: String,
    val badge: String,
    val bands: List<BandKey>,
    val time: String,
    val channel: String,
    val density: Float
)

private const val COLOR_WHITE = 0xfff8fbff.toInt()
private const val COLOR_DIM = 0xffc6d0e1.toInt()
private const val COLOR_CARD_BG = 0xff192231.toInt()
private const val COLOR_BADGE = 0xff72efcc.toInt()

private fun shapeLabel(
    paint: TextPaint,
    raw: String,
    mid: Float,
    sizePx: Float,
    maxWidth: Float,
    cardW: Float,
    cardH: Float,
    pad: Float,
    color: Int,
    right: Boolean
): ShapedLabel? {
    if (raw.isEmpty()) return null
    paint.textSize = sizePx
    val text = TextUtils.ellipsize(raw, paint, maxWidth, TextUtils.TruncateAt.END)
    if (text.isEmpty()) return null
    val dx = if (right) cardW - pad - paint.measureText(text, 0, text.length) else pad
    val dy = mid * cardH - (paint.ascent() + paint.descent()) * 0.5f
    return ShapedLabel(text, dx, dy, sizePx, color)
}

// Keep one focus target. Draw pre-shaped visible games and notify preview consumers only after settling.
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun TvGameStrip(row: SportsRow, requester: FocusRequester, restored: String?,
    follows: SportsFollows, matches: Map<String, List<ChannelMatch>>, now: Long,
    use24h: Boolean, hide: Boolean, playing: String?, save: (SportsEvent) -> Unit,
    preview: (SportsEvent) -> Unit, open: (SportsEvent) -> Unit, quick: (SportsEvent) -> Unit) {
    val events = row.events
    if (events.isEmpty()) return
    val saved = rememberSaveable(row.key) { mutableStateOf(restored) }
    val cursor = remember(row.key) { StripCursor(saved.value) }
    remember(events, cursor) {
        val i = events.indexOfFirst { it.id == cursor.id }
        cursor.index = if (i >= 0) i else row.startIndex.coerceIn(events.indices)
        cursor.id = events[cursor.index].id
        Unit
    }
    val recordings by SportsRecordings.scheduled.collectAsState()
    val density = LocalDensity.current
    val densityValue = density.density
    val cardW = with(density) { 222.dp.toPx() }
    val cardH = with(density) { 96.dp.toPx() }
    val cardGap = with(density) { SportsSpace.Card.toPx() }
    val pad = with(density) { 8.dp.toPx() }
    val cornerRadius = with(density) { 11.dp.toPx() }
    val strokeW = with(density) { 2.dp.toPx() }
    val startX = with(density) { 6.dp.toPx() }
    val startY = with(density) { 3.dp.toPx() }
    val pitch = cardW + cardGap
    val szHeader = with(density) { 10.dp.toPx() }
    val szBadge = with(density) { 9.dp.toPx() }
    val szBand = with(density) { 12.dp.toPx() }
    val szScore = with(density) { 14.dp.toPx() }
    val szTime = with(density) { 10.dp.toPx() }
    val szChannel = with(density) { 9.dp.toPx() }

    val paint = remember {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    // Persistent cache keyed by event id; individual tiles are rebuilt only when their visible key changes.
    val tileCache = remember(row.key) { LruCache<String, ShapedTile>(32) }

    fun shapedTileFor(ev: SportsEvent): ShapedTile {
        val league = SportsCatalog.league(ev.leagueId)
        val sides = ev.ordered(league?.sport ?: Sport.OTHER)
        val bandKeys = if (sides.size == 2) {
            sides.map { s ->
                val star = if (follows.followsTeam(ev.leagueId, s.team.id)) "★ " else ""
                val score = if (hide || !ev.hasScore) "" else s.score.orEmpty()
                BandKey(star + s.rankedName(), score, bandColor(Color(s.team.color ?: 0xff263b54L)).toArgb())
            }
        } else {
            listOf(BandKey(ev.title, "", bandColor(Color(league?.color ?: 0xff263b54L)).toArgb()))
        }
        val badgeText = when {
            playing == ev.id -> "PLAYING"
            ev.state != GameState.POST && ev.hasTime && SportsRecordings.forEvent(ev, recordings) != null -> "● REC"
            ev.state == GameState.LIVE -> "● LIVE"
            else -> ""
        }
        val headerText = if (league?.name != null) {
            if (ev.subtitle != null) "${league.name} · ${ev.subtitle}" else league.name
        } else {
            ev.subtitle.orEmpty()
        }
        val timeText = whenLabel(ev, now, use24h, hide)
        val channelText = matches[ev.id]?.firstOrNull()?.channel?.name ?: ev.broadcasts.firstOrNull().orEmpty()
        val key = TileKey(headerText, badgeText, bandKeys, timeText, channelText, densityValue)
        val cached = tileCache.get(ev.id)
        if (cached != null && cached.key == key) return cached

        val bandCount = bandKeys.size
        val bh = cardH * 0.5f / bandCount
        val bands = Array(bandCount) { n ->
            val bk = bandKeys[n]
            val mid = 0.25f + (n + 0.5f) * 0.5f / bandCount
            val nameMax = cardW * (if (bk.score.isEmpty()) 0.9f else 0.72f)
            ShapedBand(
                color = bk.color,
                topOffset = cardH * 0.25f + n * bh,
                height = bh,
                name = shapeLabel(paint, bk.text, mid, szBand, nameMax, cardW, cardH, pad, COLOR_WHITE, false),
                score = shapeLabel(paint, bk.score, mid, szScore, cardW * 0.19f, cardW, cardH, pad, COLOR_WHITE, true)
            )
        }
        val tile = ShapedTile(
            key = key,
            header = shapeLabel(
                paint, headerText, 0.125f, szHeader,
                cardW * (if (badgeText.isEmpty()) 0.9f else 0.62f),
                cardW, cardH, pad, COLOR_DIM, false
            ),
            badge = shapeLabel(paint, badgeText, 0.125f, szBadge, cardW * 0.28f, cardW, cardH, pad, COLOR_BADGE, true),
            bands = bands,
            time = shapeLabel(paint, timeText, 0.875f, szTime, cardW * 0.55f, cardW, cardH, pad, COLOR_WHITE, false),
            channel = shapeLabel(paint, channelText, 0.875f, szChannel, cardW * 0.36f, cardW, cardH, pad, COLOR_DIM, true)
        )
        tileCache.put(ev.id, tile)
        return tile
    }

    val latest by rememberUpdatedState(preview)
    val owner = remember { Any() }
    LaunchedEffect(cursor, events) {
        snapshotFlow { if (cursor.focused) events.getOrNull(cursor.index) else null }.collectLatest { game ->
            if (game == null) return@collectLatest
            delay(225)
            com.nuvio.tv.CanvasMotion.awaitIdle()
            GameFocus.changed(owner, game, true)
            try {
                latest(game)
                kotlinx.coroutines.awaitCancellation()
            } finally { GameFocus.changed(owner, game, false) }
        }
    }
    fun selected() = events[cursor.index.coerceIn(events.indices)]
    Canvas(Modifier.fillMaxWidth().height(105.dp).focusRequester(requester)
        .onFocusChanged {
            cursor.focused = it.isFocused
            if (it.isFocused) save(selected())
        }
        .onPreviewKeyEvent {
            val event = it.nativeKeyEvent
            if (event.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                else -> return@onPreviewKeyEvent false
            }
            val next = cursor.index + step
            if (next !in events.indices) return@onPreviewKeyEvent event.repeatCount > 0 || step > 0
            cursor.id = events[next].id
            cursor.index = next
            saved.value = cursor.id
            save(events[next])
            true
        }
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onClick = { open(selected()) }, onLongClick = { quick(selected()) })) {
        val c = drawContext.canvas.nativeCanvas
        var x = startX
        val y = startY
        var i = cursor.index
        val focusedIndex = if (cursor.focused) cursor.index else -1
        while (x < size.width && i in events.indices) {
            val tile = shapedTileFor(events[i])
            paint.color = COLOR_CARD_BG
            c.drawRoundRect(x, y, x + cardW, y + cardH, cornerRadius, cornerRadius, paint)

            tile.header?.let {
                paint.color = it.color; paint.textSize = it.sizePx
                c.drawText(it.text, 0, it.text.length, x + it.dx, y + it.dy, paint)
            }
            tile.badge?.let {
                paint.color = it.color; paint.textSize = it.sizePx
                c.drawText(it.text, 0, it.text.length, x + it.dx, y + it.dy, paint)
            }
            for (n in tile.bands.indices) {
                val band = tile.bands[n]
                val top = y + band.topOffset
                paint.color = band.color
                c.drawRect(x, top, x + cardW, top + band.height, paint)
                band.name?.let {
                    paint.color = it.color; paint.textSize = it.sizePx
                    c.drawText(it.text, 0, it.text.length, x + it.dx, y + it.dy, paint)
                }
                band.score?.let {
                    paint.color = it.color; paint.textSize = it.sizePx
                    c.drawText(it.text, 0, it.text.length, x + it.dx, y + it.dy, paint)
                }
            }
            tile.time?.let {
                paint.color = it.color; paint.textSize = it.sizePx
                c.drawText(it.text, 0, it.text.length, x + it.dx, y + it.dy, paint)
            }
            tile.channel?.let {
                paint.color = it.color; paint.textSize = it.sizePx
                c.drawText(it.text, 0, it.text.length, x + it.dx, y + it.dy, paint)
            }
            if (i == focusedIndex) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeW
                paint.color = COLOR_WHITE
                c.drawRoundRect(x, y, x + cardW, y + cardH, cornerRadius, cornerRadius, paint)
                paint.style = Paint.Style.FILL
            }
            x += pitch
            i++
        }
    }
}
