package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SportsSpreadsTest {
    private val nfl = SportsCatalog.league("football/nfl")!!
    private val nhl = SportsCatalog.league("hockey/nhl")!!

    /** KC at home to DEN, as ESPN's scoreboard gives it. Each test uses its own [id]: the lines are kept for the whole app. */
    private fun board(id: String, odds: String?, state: String = "pre") = """{"events":[{"id":"$id","date":"2026-12-27T18:00Z","name":"Denver at Kansas City",
        "status":{"type":{"name":"STATUS","state":"$state","shortDetail":"x"}},
        "competitions":[{"id":"$id","status":{"type":{"name":"STATUS","state":"$state","shortDetail":"x"}},"details":[{"type":{"text":"Touchdown"}}],
        "competitors":[{"homeAway":"home","score":"0","team":{"id":"12","name":"Chiefs","displayName":"Kansas City Chiefs","abbreviation":"KC"}},
        {"homeAway":"away","score":"0","team":{"id":"7","name":"Broncos","displayName":"Denver Broncos","abbreviation":"DEN"}}]
        ${if (odds == null) "" else ",\"odds\":$odds"}}]}]}"""

    private fun shown(id: String, odds: String?, state: String = "pre", league: League = nfl): String? {
        val game = SportsFeeds.parseScoreboard(league, SportsReply.of(board(id, odds, state))).single()
        return SportsSpreads.lines.value[game.id]?.let { SportsSpreads.label(game, it) }
    }

    private fun book(details: String?, spread: String?) = """[{"provider":{"id":"100","name":"DraftKings","priority":1},
        ${details?.let { "\"details\":\"$it\"," }.orEmpty()}"overUnder":44.5,${spread?.let { "\"spread\":$it," }.orEmpty()}
        "awayTeamOdds":{"favorite":false,"underdog":true,"team":{"id":"7","abbreviation":"DEN"}},"homeTeamOdds":{"favorite":true},
        "moneyline":{"home":{"close":{"odds":"-180"}}},"pointSpread":{"home":{"close":{"line":"-3.5","odds":"-110"}}}}]"""

    @Test
    fun `the favourite and its points are shown`() {
        assertEquals("home favoured", "KC -3.5", shown("1", book("KC -3.5", "-3.5")))
        assertEquals("away favoured: the number is the home team's", "DEN -3", shown("2", book("DEN -3.0", "3.0")))
        assertEquals("the name settles it when the sign disagrees", "DEN -7", shown("3", book("DEN -7", "-7.0")))
        assertEquals("no number of its own", "DEN -2.5", shown("4", book("DEN -2.5", null)))
        assertEquals("no text", "KC -10", shown("5", book(null, "-10.0")))
        assertEquals("even", "PK", shown("6", book("EVEN", "0.0")))
    }

    @Test
    fun `a money line is not a spread`() {
        assertEquals("KC -1.5", shown("11", book("KC -162", "-1.5"), league = nhl))
        assertEquals("DEN -1.5", shown("12", book("DEN +105", "1.5"), league = nhl))
        assertNull(shown("13", book("KC -162", null), league = nhl))
    }

    @Test
    fun `a game without a line shows none`() {
        assertNull(shown("21", null))
        assertNull(shown("22", "[]"))
        assertNull(shown("23", "[null]"))
        assertNull(shown("24", """[{"provider":{"name":"Book"}}]"""))
        assertEquals("the next book's", "KC -4", shown("25", """[null,{"spread":-4.0}]"""))
    }

    @Test
    fun `the last line from before the start stays`() {
        assertEquals("KC -3.5", shown("31", book("KC -3.5", "-3.5")))
        assertEquals("a line that moved", "KC -4.5", shown("31", book("KC -4.5", "-4.5")))
        assertEquals("taken away at the start", "KC -4.5", shown("31", null, state = "in"))
        assertEquals("one that moves with the score isn't taken", "KC -4.5", shown("31", book("DEN -9.5", "9.5"), state = "in"))
        assertEquals("KC -4.5", shown("31", null, state = "post"))
        assertNull("never seen before its start", shown("32", book("KC -3.5", "-3.5"), state = "in"))
    }

    @Test
    fun `the same line again changes nothing`() {
        shown("41", book("KC -3.5", "-3.5"))
        val before = SportsSpreads.lines.value
        shown("41", book("KC -3.5", "-3.5"))
        assertSame(before, SportsSpreads.lines.value)
    }

    @Test
    fun `a line that moves is not a changed game`() {
        fun game(points: String) = SportsFeeds.parseScoreboard(nfl, SportsReply.of(board("51", book("KC $points", points))))
        assertEquals(game("-3.5"), game("-6.5"))
    }

    @Test
    fun `lines outlive a restart, without games long over`() {
        val day = 24 * 3_600_000L
        val now = 1_800_000_000_000L
        shown("61", book("KC -3.5", "-3.5"))
        val live = SportsSpreads.lines.value
        val id = live.keys.first { it.endsWith(":61") }
        val saved = SportsSpreads.encode(mapOf(
            id to SportsSpreads.Line(-9.0, now), "a" to SportsSpreads.Line(2.5, now + day),
            "b" to SportsSpreads.Line(0.0, now - 2 * day), "old" to SportsSpreads.Line(-1.0, now - 30 * day),
        ))
        SportsSpreads.load(saved, now)
        val all = SportsSpreads.lines.value
        assertEquals("what was just read is newer", live[id], all[id])
        assertEquals(SportsSpreads.Line(2.5, now + day), all["a"])
        assertEquals(SportsSpreads.Line(0.0, now - 2 * day), all["b"])
        assertFalse("old" in all)
    }

    @Test
    fun `off until it is switched on`() {
        assertFalse(SportsSettings().showSpread)
        assertFalse(SportsSettings.fromJson("{}").showSpread)
        assertTrue(SportsSettings.fromJson(SportsSettings(showSpread = true).toJson()).showSpread)
    }
}
