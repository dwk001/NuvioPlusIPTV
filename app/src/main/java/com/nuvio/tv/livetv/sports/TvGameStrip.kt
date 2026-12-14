package com.nuvio.tv.livetv.sports

import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay

private class StripCursor(var id: String?) {
    var index by mutableIntStateOf(0)
    var focused by mutableStateOf(false)
}
private data class Band(val text: String, val score: String, val color: Int)
private data class Tile(val header: String, val badge: String, val bands: List<Band>,
                        val time: String, val channel: String)

// Keep one focus target. Draw the visible games and notify preview consumers only after settling.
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
    val tiles = remember(events, follows, matches, now, use24h, hide, playing, recordings) {
        object : android.util.LruCache<Int, Tile>(16) {
            override fun create(key: Int): Tile {
                val ev = events[key]
                val league = SportsCatalog.league(ev.leagueId)
                val sides = ev.ordered(league?.sport ?: Sport.OTHER)
                val bands = if (sides.size == 2) sides.map { s ->
                    val star = if (follows.followsTeam(ev.leagueId, s.team.id)) "★ " else ""
                    val score = if (hide || !ev.hasScore) "" else s.score.orEmpty()
                    Band(star + s.rankedName(), score, bandColor(Color(s.team.color ?: 0xff263b54L)).toArgb())
                } else listOf(Band(ev.title, "", bandColor(Color(league?.color ?: 0xff263b54L)).toArgb()))
                val badge = when {
                    playing == ev.id -> "PLAYING"
                    ev.state != GameState.POST && ev.hasTime && SportsRecordings.forEvent(ev, recordings) != null -> "● REC"
                    ev.state == GameState.LIVE -> "● LIVE"
                    else -> ""
                }
                return Tile(listOfNotNull(league?.name, ev.subtitle).joinToString(" · "), badge,
                    bands, whenLabel(ev, now, use24h, hide),
                    matches[ev.id]?.firstOrNull()?.channel?.name ?: ev.broadcasts.firstOrNull().orEmpty())
            }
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
    val paint = remember { TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true } }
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
        val pitch = (222.dp + SportsSpace.Card).toPx()
        val w = 222.dp.toPx()
        val h = 96.dp.toPx()
        val white = 0xfff8fbff.toInt()
        val dim = 0xffc6d0e1.toInt()
        val pad = 8.dp.toPx()
        var x = 6.dp.toPx()
        val y = 3.dp.toPx()
        var i = cursor.index
        fun label(s: String, mid: Float, px: Float, max: Float, color: Int, right: Boolean = false) {
            if (s.isEmpty()) return
            paint.color = color
            paint.textSize = px
            val text = TextUtils.ellipsize(s, paint, max, TextUtils.TruncateAt.END)
            val left = if (right) x + w - pad - paint.measureText(text, 0, text.length) else x + pad
            c.drawText(text, 0, text.length, left, y + mid * h - (paint.ascent() + paint.descent()) / 2, paint)
        }
        while (x < size.width && i in events.indices) {
            val tile = tiles.get(i) ?: break
            val r = 11.dp.toPx()
            paint.color = 0xff192231.toInt()
            c.drawRoundRect(x, y, x + w, y + h, r, r, paint)
            label(tile.header, .125f, 10.dp.toPx(), w * (if (tile.badge.isEmpty()) .9f else .62f), dim)
            label(tile.badge, .125f, 9.dp.toPx(), w * .28f, 0xff72efcc.toInt(), true)
            val bh = h * .5f / tile.bands.size
            tile.bands.forEachIndexed { n, band ->
                val top = y + h * .25f + n * bh
                paint.color = band.color
                c.drawRect(x, top, x + w, top + bh, paint)
                val mid = .25f + (n + .5f) * .5f / tile.bands.size
                label(band.text, mid, 12.dp.toPx(), w * (if (band.score.isEmpty()) .9f else .72f), white)
                label(band.score, mid, 14.dp.toPx(), w * .19f, white, true)
            }
            label(tile.time, .875f, 10.dp.toPx(), w * .55f, white)
            label(tile.channel, .875f, 9.dp.toPx(), w * .36f, dim, true)
            if (cursor.focused && i == cursor.index) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.dp.toPx()
                paint.color = white
                c.drawRoundRect(x, y, x + w, y + h, r, r, paint)
                paint.style = Paint.Style.FILL
            }
            x += pitch
            i++
        }
    }
}
