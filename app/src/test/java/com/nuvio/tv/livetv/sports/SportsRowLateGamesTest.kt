package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A league row opened before this week's games had loaded must move back to them when they arrive. */
class SportsRowLateGamesTest {
    private fun game(id: String) = SportsEvent(id, "football/nfl", 0L, true, GameState.PRE, id, null, null, null, null)
    private fun row(vararg ids: String) = SportsRow("l:football/nfl", "NFL", SportsRow.Kind.LEAGUE, events = ids.map(::game))

    @Test fun gamesArrivingBeforeTheShownCardMoveTheRow() {
        // Opened on "next" (position 1); "live" then arrived at position 1.
        assertTrue(row("result", "live", "next").earlierGameArrived("next", at = 2, start = 1))
    }

    @Test fun movingAlongTheRowIsLeftAlone() {
        assertFalse(row("result", "live", "next", "later").earlierGameArrived("next", at = 3, start = 1))
    }

    @Test fun aGameFinishingIsNotAnEarlierGameArriving() {
        assertFalse(row("result", "done", "next").earlierGameArrived("done", at = 1, start = 2))
    }
}
