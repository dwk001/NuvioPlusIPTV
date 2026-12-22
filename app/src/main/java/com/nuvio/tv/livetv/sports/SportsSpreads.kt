package com.nuvio.tv.livetv.sports

import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * The point spread of each game ("KC -3.5"), out of the scoreboards the app reads anyway: nothing more is asked
 * for. Kept beside the games rather than in them, so a line that moves is not a changed game (the rows and the
 * channel search are worked out again for those); only what shows the line looks here, and only with Point Spread
 * on in Sports settings.
 *
 * ESPN takes the line away once a game starts. The last one from before the start stays here for as long as the
 * page shows the game, so it can still be read during the game and next to the result.
 */
internal object SportsSpreads {
    /** [home]: the home team's line, -3.5 when it is favoured by 3.5. */
    data class Line(val home: Double, val startMs: Long)

    /** A finished game stays on My Sports for about a week. */
    private const val KEEP_MS = 8 * 24 * 3_600_000L

    private val _lines = MutableStateFlow<Map<String, Line>>(emptyMap())
    /** By event id. */
    val lines: StateFlow<Map<String, Line>> = _lines.asStateFlow()

    /** Lines just read; the same numbers again change nothing. */
    fun learn(found: Map<String, Line>) = _lines.update { old -> if (found.all { (id, line) -> old[id] == line }) old else old + found }

    /** [game]'s line in the scoreboard's [event] it was read from; null when ESPN gives none (yet), or it has started. */
    fun read(event: JSONObject, game: SportsEvent): Line? {
        if (game.state != GameState.PRE) return null
        val home = game.home?.team ?: return null
        val away = game.away?.team ?: return null
        val books = event.optJSONArray("competitions")?.optJSONObject(0)?.optJSONArray("odds") ?: return null
        for (i in 0 until books.length()) {
            val line = books.optJSONObject(i)?.let { homeLine(it, home.abbr, away.abbr) } ?: continue
            return Line(line, game.startMs)
        }
        return null
    }

    /**
     * "spread" is the home team's number. "details" names the favourite ("KC -3.5"), so when it gives the same number
     * it settles whose it is; in hockey, baseball and soccer it is the money line instead ("COL -162").
     */
    private fun homeLine(book: JSONObject, home: String, away: String): Double? {
        val spread = book.optDouble("spread", Double.NaN).takeIf { !it.isNaN() && abs(it) < MONEY_LINE }
        val (team, points) = FAVOURITE.matchEntire(book.optString("details").trim())?.destructured ?: return spread
        val number = points.toDouble()
        return when {
            abs(number) >= MONEY_LINE || (spread != null && abs(spread) != abs(number)) -> spread
            team.equals(home, ignoreCase = true) -> number
            team.equals(away, ignoreCase = true) -> -number
            else -> spread
        }
    }

    private val FAVOURITE = Regex("""^(\S+) ([+-]\d+(?:\.\d+)?)$""")
    /** A money line is at least 100 either way, and no spread comes near it. */
    private const val MONEY_LINE = 100.0

    /** "KC -3.5": the favourite and what it gives. "PK" when neither is favoured. */
    fun label(game: SportsEvent, line: Line): String? {
        val favourite = (if (line.home <= 0) game.home else game.away)?.team ?: return null
        val points = abs(line.home)
        if (points == 0.0) return "PK"
        val number = if (points % 1.0 == 0.0) points.toInt().toString() else points.toString()
        return "${favourite.abbr.ifBlank { favourite.name }} -$number"
    }

    fun encode(lines: Map<String, Line>): String =
        JSONObject().apply { lines.forEach { (id, l) -> put(id, JSONArray().put(l.home).put(l.startMs)) } }.toString()

    /** Lines saved by [encode], without games long over. What was read since the app started is newer and stays. */
    fun load(text: String, now: Long) {
        val saved = JSONObject(text)
        val kept = HashMap<String, Line>()
        saved.keys().forEach { id ->
            val l = saved.optJSONArray(id) ?: return@forEach
            val line = Line(l.optDouble(0, Double.NaN), l.optLong(1))
            if (!line.home.isNaN() && line.startMs > now - KEEP_MS) kept[id] = line
        }
        _lines.update { kept + it }
    }
}
