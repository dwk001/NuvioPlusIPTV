package com.nuvio.tv.livetv.sports

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.nuvio.tv.livetv.ui.formatClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Room for a card and the two lines under it. */
internal val TV_STRIP_HEIGHT = 134.dp

private class StripCursor(var id: String?) {
    var index by mutableIntStateOf(0)
    var focused by mutableStateOf(false)
}

private class ShapedLabel(val text: CharSequence, val x: Float, val y: Float, val sizePx: Float, val color: Int, val width: Float)

private class ShapedCrest(val url: String?, val cx: Float, val fallback: ShapedLabel?)

private class ShapedPill(val label: ShapedLabel, val box: RectF, val color: Int)

private class ShapedTile(
    val fill: Shader,
    val crests: Array<ShapedCrest>,
    val pill: ShapedPill?,
    val league: ShapedLabel?,
    val leagueLogo: String?,
    val inside: Array<ShapedLabel>,
    val scorePlate: RectF?,
    val title: ShapedLabel?,
    val day: ShapedLabel?,
    val channel: ShapedPill?,
    val more: ShapedLabel?
)

private class TileSide(val name: String, val abbr: String, val logo: String?, val color: Int)

private const val COLOR_WHITE = 0xfff8fbff.toInt()
private const val COLOR_DIM = 0xffc6d0e1.toInt()
private const val COLOR_CHIP = 0xff253046.toInt()
private const val COLOR_SHADE = 0xad000000.toInt()
private const val COLOR_LIVE = 0xffe5383b.toInt()
private const val COLOR_PLAYING = 0xff127a5e.toInt()
private const val COLOR_SPOT = 0x24ffffff

/** A label whose left edge is at [x] (or whose middle is, when [centre]), vertically centred on [midY]. */
private fun shapeLabel(
    paint: TextPaint, raw: String, x: Float, midY: Float, sizePx: Float, maxWidth: Float,
    color: Int, centre: Boolean = false
): ShapedLabel? {
    if (raw.isEmpty()) return null
    paint.textSize = sizePx
    val text = TextUtils.ellipsize(raw, paint, maxWidth, TextUtils.TruncateAt.END)
    if (text.isEmpty()) return null
    val width = paint.measureText(text, 0, text.length)
    val y = midY - (paint.ascent() + paint.descent()) * 0.5f
    return ShapedLabel(text, if (centre) x - width / 2f else x, y, sizePx, color, width)
}

// Keep one focus target. Draw pre-shaped visible games and notify preview consumers only after settling.
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun TvGameStrip(row: SportsRow, requester: FocusRequester, restored: String?,
    follows: SportsFollows, matches: Map<String, List<ChannelMatch>>, now: Long,
    use24h: Boolean, hide: Boolean, logos: Boolean, playing: String?, save: (SportsEvent) -> Unit,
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
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current
    val densityValue = density.density
    fun px(dp: Float) = dp * densityValue
    val cardW = px(168f)
    val artH = px(90f)
    val cardGap = px(SportsSpace.Card.value)
    val cornerRadius = px(11f)
    val strokeW = px(2f)
    val startX = px(6f)
    val startY = px(3f)
    val crest = px(44f)
    val crestY = artH * 0.6f
    val pitch = cardW + cardGap

    val paint = remember {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    // Gradients and pictures have their own paints, so text never inherits a shader.
    val fillPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val picturePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val box = remember { RectF() }
    // Shaped once per game and kept while moving; anything a card shows changing (the minute, a score,
    // a found channel) starts a new cache, so drawing only ever looks a card up.
    val tileCache = remember(row.key, events, follows, matches, now, use24h, hide, logos, playing, recordings, densityValue) {
        LruCache<String, ShapedTile>(32)
    }

    fun shapedTileFor(ev: SportsEvent, tiles: LruCache<String, ShapedTile>): ShapedTile {
        tiles.get(ev.id)?.let { return it }
        val league = SportsCatalog.league(ev.leagueId)
        val sport = league?.sport ?: Sport.OTHER
        val sides = ev.ordered(sport)
        val two = sides.size == 2
        // Tennis players have no crests, so their names are written on the card instead.
        val crests = two && sport != Sport.TENNIS
        val leagueColor = cardColor(Color(league?.color ?: 0xff263b54L)).toArgb()
        val teams = if (two) sides.map { s ->
            TileSide(
                (if (follows.followsTeam(ev.leagueId, s.team.id)) "★ " else "") + s.rankedName(),
                s.team.abbr.ifBlank { s.team.name.take(3) }.uppercase().take(4),
                s.team.logo,
                cardColor(teamColor(s.team)).toArgb()
            )
        } else emptyList()
        val recording = ev.state != GameState.POST && ev.hasTime && SportsRecordings.forEvent(ev, recordings) != null
        val pillText = when {
            playing == ev.id -> "▶ PLAYING"
            recording -> "● REC"
            ev.state == GameState.LIVE -> "LIVE · " + cornerStatus(ev, use24h, hide)
            ev.state == GameState.PRE -> if (ev.hasTime) formatClock(ev.startMs, use24h) else ""
            else -> cornerStatus(ev, use24h, hide)
        }
        val pillColor = when {
            playing == ev.id -> COLOR_PLAYING
            recording || ev.state == GameState.LIVE -> COLOR_LIVE
            else -> COLOR_SHADE
        }
        val score = if (crests && !hide && ev.hasScore) "${sides[0].score.orEmpty()} – ${sides[1].score.orEmpty()}" else ""
        val inside = when {
            crests -> ""
            two -> teams.joinToString("\n") { it.name } +
                if (!hide && ev.hasScore) "\n${sides[0].score.orEmpty()} – ${sides[1].score.orEmpty()}" else ""
            else -> ev.title
        }
        val title = if (two) teams.joinToString(if (sport.homeFirst) " v " else " at ") { it.name }
            else listOfNotNull(league?.name, ev.subtitle).joinToString(" · ")
        val today = dayWord(ev.startMs, now)
        val day = if (today == "Today") "" else today
        val channels = matches[ev.id].orEmpty()
        val channel = channels.firstOrNull()?.channel?.name ?: ev.broadcasts.firstOrNull().orEmpty()
        val more = (channels.size - 1).coerceAtLeast(0)
        val leagueLogo = league?.let(::leagueMarkUrl)
        val first = teams.getOrNull(0)?.color ?: leagueColor
        val second = teams.getOrNull(1)?.color ?: lerp(Color(leagueColor), SportsLook.Ink, 0.45f).toArgb()
        val fill = LinearGradient(0f, 0f, cardW, artH * 0.35f,
            intArrayOf(first, first, second, second), floatArrayOf(0f, 0.22f, 0.78f, 1f), Shader.TileMode.CLAMP)

        val pill = shapeLabel(paint, pillText, px(11f), px(13f), px(9f), cardW * 0.62f, COLOR_WHITE)?.let {
            ShapedPill(it, RectF(px(5f), px(5f), it.x + it.width + px(6f), px(21f)), pillColor)
        }
        // The competition sits top centre, clear of the pill on the left.
        val leagueLabel = shapeLabel(paint, league?.short.orEmpty(), cardW * 0.64f, px(13f), px(9f), cardW * 0.28f, COLOR_WHITE, true)
        val shapedCrests = if (crests) Array(2) { i ->
            val cx = cardW * if (i == 0) 0.2f else 0.8f
            ShapedCrest(teams[i].logo.takeIf { logos }, cx, shapeLabel(paint, teams[i].abbr, cx, crestY, px(if (logos) 11f else 16f), crest, COLOR_WHITE, true))
        } else emptyArray()
        val lines = if (crests) listOfNotNull(score.ifEmpty { null }) else inside.split('\n').filter { it.isNotEmpty() }
        val insideLabels = lines.mapIndexedNotNull { i, line ->
            val mid = if (crests) crestY else artH * 0.58f + (i - (lines.size - 1) / 2f) * px(17f)
            shapeLabel(paint, line, cardW / 2f, mid, px(if (crests) 14f else 12f),
                if (crests) cardW * 0.36f else cardW - px(16f), COLOR_WHITE, true)
        }.toTypedArray()
        val scorePlate = if (crests && score.isNotEmpty()) insideLabels.firstOrNull()?.let {
            RectF(it.x - px(5f), crestY - px(11f), it.x + it.width + px(5f), crestY + px(11f))
        } else null

        // Under the card: the game, then the day (other than today) and the channel.
        val subMid = artH + px(31f)
        val dayLabel = shapeLabel(paint, day, 0f, subMid, px(10f), cardW * 0.4f, COLOR_DIM)
        val moreLabel = shapeLabel(paint, if (more > 0) "+$more" else "", 0f, subMid, px(10f), cardW * 0.2f, COLOR_DIM)
        val chipPad = px(5f)
        val chipRoom = cardW - (dayLabel?.let { it.width + px(6f) } ?: 0f) -
            (moreLabel?.let { it.width + px(5f) } ?: 0f) - 2 * chipPad
        val chipText = shapeLabel(paint, channel, 0f, subMid, px(10f), chipRoom, COLOR_WHITE)
        // The three are centred under the card as one line.
        val total = (dayLabel?.let { it.width + px(6f) } ?: 0f) + (chipText?.let { it.width + 2 * chipPad } ?: 0f) +
            (moreLabel?.let { it.width + px(5f) } ?: 0f)
        var x = ((cardW - total) / 2f).coerceAtLeast(0f)
        fun ShapedLabel.at(left: Float) = ShapedLabel(text, left, y, sizePx, color, width)
        val placedDay = dayLabel?.at(x)?.also { x += it.width + px(6f) }
        val placedChip = chipText?.at(x + chipPad)?.let {
            val chip = ShapedPill(it, RectF(x, subMid - px(8f), x + it.width + 2 * chipPad, subMid + px(8f)), COLOR_CHIP)
            x = chip.box.right
            chip
        }
        val tile = ShapedTile(
            fill = fill,
            crests = shapedCrests,
            pill = pill,
            league = leagueLabel,
            leagueLogo = leagueLogo.takeIf { logos },
            inside = insideLabels,
            scorePlate = scorePlate,
            title = shapeLabel(paint, title, cardW / 2f, artH + px(12f), px(12f), cardW, COLOR_WHITE, true),
            day = placedDay,
            channel = placedChip,
            more = moreLabel?.at(x + px(5f))
        )
        tiles.put(ev.id, tile)
        return tile
    }

    // Pictures for the games on screen and the few either side, fetched before they're drawn.
    LaunchedEffect(cursor, events, logos) {
        if (!logos) return@LaunchedEffect
        snapshotFlow { cursor.index }.collectLatest { at ->
            val near = events.subList((at - 2).coerceIn(0, events.size), (at + 8).coerceIn(0, events.size))
            SportsCrests.load(context, near.flatMap { ev ->
                listOfNotNull(SportsCatalog.league(ev.leagueId)?.let(::leagueMarkUrl)) + ev.sides.mapNotNull { it.team.logo }
            }.distinct())
        }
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
    Canvas(Modifier.fillMaxWidth().height(TV_STRIP_HEIGHT).focusRequester(requester)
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
        SportsCrests.arrived.intValue // Draw again when a picture arrives.
        val tiles = tileCache // Read here, so a new cache draws the row again.
        fun text(label: ShapedLabel) {
            paint.color = label.color
            paint.textSize = label.sizePx
            c.drawText(label.text, 0, label.text.length, label.x, label.y, paint)
        }
        /** [url]'s picture fitted into a square [size] wide around (cx, cy); false while it isn't held. */
        fun picture(url: String?, cx: Float, cy: Float, size: Float): Boolean {
            val bitmap = SportsCrests.get(url) ?: return false
            val scale = size / maxOf(bitmap.width, bitmap.height)
            val w = bitmap.width * scale / 2f
            val h = bitmap.height * scale / 2f
            box.set(cx - w, cy - h, cx + w, cy + h)
            c.drawBitmap(bitmap, null, box, picturePaint)
            return true
        }
        fun rounded(rect: RectF, color: Int, radius: Float) {
            paint.color = color
            c.drawRoundRect(rect, radius, radius, paint)
        }
        var x = startX
        var i = cursor.index
        val focusedIndex = if (cursor.focused) cursor.index else -1
        while (x < size.width && i in events.indices) {
            val tile = shapedTileFor(events[i], tiles)
            c.save()
            c.translate(x, startY)
            fillPaint.shader = tile.fill
            c.drawRoundRect(0f, 0f, cardW, artH, cornerRadius, cornerRadius, fillPaint)
            for (team in tile.crests) {
                // A faint spot behind each crest keeps one that matches its team's colour visible.
                if (logos) {
                    paint.color = COLOR_SPOT
                    c.drawCircle(team.cx, crestY, crest * 0.55f, paint)
                }
                if (!picture(team.url, team.cx, crestY, crest)) team.fallback?.let(::text)
            }
            tile.pill?.let { rounded(it.box, it.color, it.box.height() / 2f); text(it.label) }
            if (!picture(tile.leagueLogo, cardW * 0.64f, px(13f), px(18f))) tile.league?.let(::text)
            tile.scorePlate?.let { rounded(it, COLOR_SHADE, px(6f)) }
            tile.inside.forEach(::text)
            tile.title?.let(::text)
            tile.day?.let(::text)
            tile.channel?.let { rounded(it.box, it.color, px(4f)); text(it.label) }
            tile.more?.let(::text)
            if (i == focusedIndex) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeW
                paint.color = COLOR_WHITE
                c.drawRoundRect(0f, 0f, cardW, artH, cornerRadius, cornerRadius, paint)
                paint.style = Paint.Style.FILL
            }
            c.restore()
            x += pitch
            i++
        }
    }
}
